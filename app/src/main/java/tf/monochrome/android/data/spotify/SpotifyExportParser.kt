package tf.monochrome.android.data.spotify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import tf.monochrome.android.data.import_.ExportifyFiles
import tf.monochrome.android.data.import_.PlaylistCsv
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * The one-shot importer: everything a Spotify export file holds, read once,
 * with no login, no token, and no sync state left behind.
 *
 * Three export shapes reach here, and a ZIP may mix them:
 *
 *  - **Exportify** (exportify.app): "Export All" is a ZIP of one CSV per
 *    playlist, plus Liked Songs and `saved_albums.csv`. Columns are
 *    Exportify's own (Track URI, Track Name, Artist URI(s), Artist Name(s),
 *    Album URI, Album Name, Album Image URL, Track Duration (ms), Explicit,
 *    ISRC, Added By, Added At, …). A single CSV is one playlist or Liked
 *    Songs. This is the richest shape: ISRC and duration ride along.
 *  - **Spotify account data** (privacy settings → Download your data):
 *    `YourLibrary.json` (saved tracks/albums/artists/shows/episodes),
 *    `Playlist*.json` (created playlists, items in order with `addedDate`,
 *    `episode`/`audiobook`/`localTrack` beside `track`), `Follow.json`, and
 *    basic `StreamingHistory*.json` (`endTime`/`artistName`/`trackName`/
 *    `msPlayed`, no album, no track id). No ISRC, no durations.
 *  - **Extended streaming history**: `endsong_*.json` or
 *    `Streaming_History_Audio_*.json` (`ts`/`ms_played`/
 *    `master_metadata_*`/`spotify_track_uri`, episode fields beside them).
 *
 * Listening history becomes Recently Played and Top Tracks/Artists (the
 * surfaces the login sync shows), derived here so the import covers the
 * same library in one shot. A play counts at 30 s, Spotify's own stream
 * threshold; top ranges are the last 28 days, last 182 days, and all time,
 * counted back from the newest play in the file.
 *
 * Nothing here touches the network or Android: bytes and a file name in,
 * a [SpotifyImportBundle] out, so every format rule is unit-tested against
 * fixtures. Malformed rows are counted and skipped, never fatal; a file
 * with nothing readable in it is the only hard failure.
 */

/** Which export a file turned out to be, for the preview the listener sees. */
enum class SpotifyImportFormat(val label: String) {
    EXPORTIFY_ZIP("Exportify export (all playlists)"),
    EXPORTIFY_CSV("Exportify playlist CSV"),
    SPOTIFY_DATA_ZIP("Spotify data download"),
    SPOTIFY_LIBRARY_JSON("Spotify YourLibrary.json"),
    SPOTIFY_PLAYLISTS_JSON("Spotify playlists JSON"),
    SPOTIFY_HISTORY_JSON("Spotify streaming history"),
    MIXED_ZIP("Spotify export (mixed files)"),
}

/** One imported song and when it was added/liked, where the export says. */
data class SpotifyImportedTrack(
    val track: SpotifyTrackData,
    val addedAt: String? = null,
)

data class SpotifyImportedPlaylist(
    /** Stable across re-imports of a newer export: what dedupe keys on. */
    val key: String,
    val name: String,
    val description: String? = null,
    val items: List<SpotifyImportedTrack>,
)

/** What an import skipped, and why — shown in the report, never silent. */
data class SpotifyImportSkipped(
    val localTracks: Int = 0,
    val episodes: Int = 0,
    val malformedRows: Int = 0,
    val otherEntries: Int = 0,
) {
    operator fun plus(other: SpotifyImportSkipped) = SpotifyImportSkipped(
        localTracks + other.localTracks,
        episodes + other.episodes,
        malformedRows + other.malformedRows,
        otherEntries + other.otherEntries,
    )

    val total: Int get() = localTracks + episodes + malformedRows + otherEntries
}

/** Everything one file held, normalised into the sync store's shapes. */
data class SpotifyImportBundle(
    val format: SpotifyImportFormat,
    val likedSongs: List<SpotifyImportedTrack> = emptyList(),
    val playlists: List<SpotifyImportedPlaylist> = emptyList(),
    val savedAlbums: List<SpotifySaved<SpotifyAlbumData>> = emptyList(),
    val followedArtists: List<SpotifyArtistData> = emptyList(),
    /** Top tracks per range key ("short_term"/"medium_term"/"long_term"). */
    val topTracks: Map<String, List<SpotifyTrackData>> = emptyMap(),
    val topArtists: Map<String, List<SpotifyArtistData>> = emptyMap(),
    val recentlyPlayed: List<SpotifyImportedTrack> = emptyList(),
    /** Plays read from streaming history, before the 30 s threshold. */
    val historyPlays: Int = 0,
    val skipped: SpotifyImportSkipped = SpotifyImportSkipped(),
) {
    /** Every unique song in the bundle, first sighting wins. */
    fun uniqueTracks(): List<SpotifyTrackData> = SpotifySyncLogic.dedupe(
        buildList {
            addAll(likedSongs.map { it.track })
            playlists.forEach { playlist -> addAll(playlist.items.map { it.track }) }
            topTracks.values.forEach { addAll(it) }
            addAll(recentlyPlayed.map { it.track })
        },
    )

    val isEmpty: Boolean
        get() = likedSongs.isEmpty() && playlists.isEmpty() && savedAlbums.isEmpty() &&
            followedArtists.isEmpty() && topTracks.isEmpty() && recentlyPlayed.isEmpty()
}

object SpotifyExportParser {

    /** A picked file may be a lifetime of history; it may not be unbounded. */
    const val MAX_FILE_BYTES: Long = 256L * 1024 * 1024
    private const val MAX_TOTAL_UNCOMPRESSED: Long = 768L * 1024 * 1024
    private const val MAX_ENTRY_BYTES: Long = 160L * 1024 * 1024
    private const val MAX_ENTRIES = 5_000
    private const val MAX_ROWS = 500_000
    private const val MAX_HISTORY_PLAYS = 2_000_000

    /** Spotify counts a stream at 30 seconds; top/recent derivation does too. */
    private const val PLAY_THRESHOLD_MS = 30_000L
    private const val TOP_LIMIT = 50
    private const val RECENT_LIMIT = 50

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Reads [bytes] as whatever Spotify export [fileName] says it is.
     * Throws [IllegalArgumentException] with a message to show when nothing
     * readable is in there.
     */
    fun parse(fileName: String, bytes: ByteArray): SpotifyImportBundle {
        if (bytes.isEmpty()) throw IllegalArgumentException("That file is empty.")
        if (bytes.size > MAX_FILE_BYTES) {
            throw IllegalArgumentException(
                "That file is larger than ${MAX_FILE_BYTES / (1024 * 1024)} MB — " +
                    "it is probably not a Spotify export.",
            )
        }
        val lower = fileName.lowercase()
        val bundle = when {
            lower.endsWith(".zip") || isZip(bytes) -> parseZip(bytes)
            lower.endsWith(".csv") -> parseCsvFile(fileName, PlaylistCsv.decode(bytes))
            lower.endsWith(".json") -> parseJsonFile(fileName, PlaylistCsv.decode(bytes))
            else -> sniff(fileName, bytes)
        }
        if (bundle.isEmpty) {
            throw IllegalArgumentException(
                "Nothing importable in that file. Pick an Exportify ZIP or CSV, " +
                    "or the ZIP from Spotify's \"Download your data\".",
            )
        }
        return bundle
    }

    private fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            bytes[2] == 3.toByte() && bytes[3] == 4.toByte()

    /** No useful extension: ZIP magic, then JSON brace, then CSV headers. */
    private fun sniff(fileName: String, bytes: ByteArray): SpotifyImportBundle {
        if (isZip(bytes)) return parseZip(bytes)
        val text = PlaylistCsv.decode(bytes)
        val first = text.firstOrNull { !it.isWhitespace() }
        return if (first == '{' || first == '[') {
            parseJsonFile(fileName, text)
        } else {
            parseCsvFile(fileName, text)
        }
    }

    // --- ZIP: Exportify Export All, Spotify MyData, extended history, mixed ---

    private fun parseZip(bytes: ByteArray): SpotifyImportBundle {
        val parts = mutableListOf<SpotifyImportBundle>()
        val history = mutableListOf<HistoryPlay>()
        var skipped = SpotifyImportSkipped()
        var sawCsv = false
        var sawDataJson = false
        var entries = 0
        var total = 0L

        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                if (++entries > MAX_ENTRIES) {
                    throw IllegalArgumentException("That ZIP has too many files to import.")
                }
                val name = entry.name.replace('\\', '/')
                // Zip-slip: entries are only ever read into memory, never
                // written to disk, but a traversal name marks a file that is
                // not a Spotify export — skip it and say so in the report.
                if (name.startsWith("/") || name.split('/').any { it == ".." }) {
                    skipped += SpotifyImportSkipped(otherEntries = 1)
                    continue
                }
                val base = name.substringAfterLast('/')
                val lower = base.lowercase()
                val wanted = lower.endsWith(".csv") || lower.endsWith(".json")
                if (!wanted) {
                    skipped += SpotifyImportSkipped(otherEntries = 1)
                    continue
                }
                val limit = minOf(MAX_ENTRY_BYTES, MAX_TOTAL_UNCOMPRESSED - total)
                val data = ExportifyFiles.readAtMost(zip, limit)
                    ?: throw IllegalArgumentException("That export is too large to import.")
                total += data.size
                val text = PlaylistCsv.decode(data)
                when {
                    lower.endsWith(".csv") -> {
                        sawCsv = true
                        parts += parseCsvFile(base, text)
                    }
                    isHistoryFile(lower) -> {
                        sawDataJson = true
                        val parsed = parseHistory(text)
                        history += parsed.plays
                        skipped += parsed.skipped
                    }
                    else -> {
                        val part = runCatching { parseJsonFile(base, text) }.getOrNull()
                        if (part == null || part.isEmpty) {
                            // Userdata.json, SearchQueries.json, …: real files
                            // in a real export, just not library data.
                            skipped += SpotifyImportSkipped(otherEntries = 1)
                        } else {
                            sawDataJson = true
                            parts += part
                        }
                    }
                }
            }
        }

        val merged = merge(parts, history, skipped)
        val format = when {
            sawCsv && sawDataJson -> SpotifyImportFormat.MIXED_ZIP
            sawCsv -> SpotifyImportFormat.EXPORTIFY_ZIP
            else -> SpotifyImportFormat.SPOTIFY_DATA_ZIP
        }
        return merged.copy(format = format)
    }

    private fun isHistoryFile(lowerBase: String): Boolean =
        lowerBase.startsWith("streaminghistory") ||
            lowerBase.startsWith("streaming_history") ||
            lowerBase.startsWith("endsong")

    /** Folds per-file bundles and raw history into one bundle. */
    private fun merge(
        parts: List<SpotifyImportBundle>,
        history: List<HistoryPlay>,
        skipped: SpotifyImportSkipped,
    ): SpotifyImportBundle {
        val liked = LinkedHashMap<String, SpotifyImportedTrack>()
        val playlists = LinkedHashMap<String, SpotifyImportedPlaylist>()
        val albums = LinkedHashMap<String, SpotifySaved<SpotifyAlbumData>>()
        val artists = LinkedHashMap<String, SpotifyArtistData>()
        var allSkipped = skipped
        var plays = 0
        for (part in parts) {
            part.likedSongs.forEach { liked.putIfAbsent(it.track.spotifyId, it) }
            for (playlist in part.playlists) {
                val existing = playlists[playlist.key]
                playlists[playlist.key] = if (existing == null) {
                    playlist
                } else {
                    // Same playlist in two files of one ZIP (Playlist1.json
                    // and an Exportify CSV): keep the longer listing.
                    if (playlist.items.size > existing.items.size) playlist else existing
                }
            }
            part.savedAlbums.forEach { albums.putIfAbsent(it.item.spotifyId, it) }
            part.followedArtists.forEach { artists.putIfAbsent(it.spotifyId, it) }
            allSkipped += part.skipped
            plays += part.historyPlays
        }
        val derived = deriveFromHistory(history)
        return SpotifyImportBundle(
            format = SpotifyImportFormat.MIXED_ZIP,
            likedSongs = liked.values.toList(),
            playlists = playlists.values.toList(),
            savedAlbums = albums.values.toList(),
            followedArtists = artists.values.toList(),
            topTracks = derived.topTracks,
            topArtists = derived.topArtists,
            recentlyPlayed = derived.recentlyPlayed,
            historyPlays = plays + history.size,
            skipped = allSkipped + derived.skipped,
        )
    }

    // --- Exportify CSV ---

    /**
     * One Exportify CSV: a playlist, Liked Songs, or saved albums, told
     * apart by file name first and headers second. Columns are Exportify's
     * (see the file header); optional cog columns are ignored.
     */
    fun parseCsvFile(fileName: String, text: String): SpotifyImportBundle {
        val cleaned = text.replace("\uFEFF", "")
        val headerLine = cleaned.lineSequence().firstOrNull { it.isNotBlank() }
            ?: throw IllegalArgumentException("That CSV is empty.")
        val rows = PlaylistCsv.splitRows(cleaned, PlaylistCsv.detectDelimiter(headerLine))
        if (rows.isEmpty()) throw IllegalArgumentException("That CSV is empty.")
        val headers = rows.first().map { it.trim().lowercase() }
        fun col(vararg names: String): Int {
            for (name in names) {
                val idx = headers.indexOf(name)
                if (idx >= 0) return idx
            }
            return -1
        }
        val base = fileName.substringAfterLast('/').lowercase()
        val isSavedAlbums = base.contains("saved_albums") || base.contains("saved albums") ||
            (col("track name") < 0 && col("album name") >= 0 && col("album uri") >= 0)
        if (isSavedAlbums) return parseSavedAlbumsCsv(rows, ::col)

        val titleIdx = col("track name", "title", "name")
        val artistIdx = col("artist name(s)", "artist name", "artists", "artist")
        if (titleIdx < 0 || artistIdx < 0) {
            throw IllegalArgumentException(
                "That CSV has no Track Name / Artist Name(s) columns, so it is " +
                    "not an Exportify playlist export.",
            )
        }
        val uriIdx = col("track uri", "uri")
        val artistUriIdx = col("artist uri(s)", "artist uri")
        val albumIdx = col("album name", "album")
        val albumUriIdx = col("album uri")
        val imageIdx = col("album image url", "image url")
        val durationIdx = col("track duration (ms)", "duration (ms)", "duration")
        val explicitIdx = col("explicit", "explicit?")
        val isrcIdx = col("isrc", "track isrc")
        val addedIdx = col("added at", "added date")

        val items = mutableListOf<SpotifyImportedTrack>()
        var skipped = SpotifyImportSkipped()
        for (fields in rows.drop(1).take(MAX_ROWS)) {
            val title = fields.getOrNull(titleIdx)?.trim().orEmpty()
            val uri = if (uriIdx >= 0) fields.getOrNull(uriIdx)?.trim().orEmpty() else ""
            when {
                title.isEmpty() -> skipped += SpotifyImportSkipped(malformedRows = 1)
                // A truncated row: no track URI and no artist either.
                idFromUri(uri, "track") == null &&
                    !uri.startsWith("spotify:local:") &&
                    !uri.startsWith("spotify:episode:") &&
                    !uri.startsWith("spotify:show:") &&
                    fields.getOrNull(artistIdx).isNullOrBlank() ->
                    skipped += SpotifyImportSkipped(malformedRows = 1)
                uri.startsWith("spotify:local:") ->
                    skipped += SpotifyImportSkipped(localTracks = 1)
                uri.startsWith("spotify:episode:") || uri.startsWith("spotify:show:") ->
                    skipped += SpotifyImportSkipped(episodes = 1)
                else -> {
                    val artists = fields.getOrNull(artistIdx)?.trim().orEmpty()
                        .split(", ").map { it.trim() }.filter { it.isNotEmpty() }
                    val artistIds = if (artistUriIdx >= 0) {
                        fields.getOrNull(artistUriIdx).orEmpty()
                            .split(", ").mapNotNull { idFromUri(it.trim(), "artist") }
                    } else {
                        emptyList()
                    }
                    val album = if (albumIdx >= 0) fields.getOrNull(albumIdx)?.trim().orEmpty() else ""
                    items += SpotifyImportedTrack(
                        track = SpotifyTrackData(
                            spotifyId = idFromUri(uri, "track")
                                ?: syntheticTrackId(title, artists.firstOrNull().orEmpty(), album),
                            uri = uri.ifBlank { "spotify:track:" + syntheticTrackId(title, artists.firstOrNull().orEmpty(), album) },
                            title = title,
                            artists = artists,
                            artistIds = artistIds,
                            album = album,
                            albumId = if (albumUriIdx >= 0) {
                                idFromUri(fields.getOrNull(albumUriIdx)?.trim().orEmpty(), "album")
                            } else {
                                null
                            },
                            durationMs = if (durationIdx >= 0) {
                                PlaylistCsv.parseDurationMs(
                                    fields.getOrNull(durationIdx).orEmpty(),
                                    headers[durationIdx],
                                )
                            } else {
                                0L
                            },
                            explicit = explicitIdx >= 0 &&
                                fields.getOrNull(explicitIdx)?.trim().equals("true", ignoreCase = true),
                            isrc = if (isrcIdx >= 0) {
                                fields.getOrNull(isrcIdx)?.trim()?.takeIf { it.isNotEmpty() }
                            } else {
                                null
                            },
                            imageUrl = if (imageIdx >= 0) {
                                fields.getOrNull(imageIdx)?.trim()?.takeIf { it.isNotEmpty() }
                            } else {
                                null
                            },
                        ),
                        addedAt = if (addedIdx >= 0) {
                            fields.getOrNull(addedIdx)?.trim()?.takeIf { it.isNotEmpty() }
                        } else {
                            null
                        },
                    )
                }
            }
        }
        if (rows.size - 1 > MAX_ROWS) {
            skipped += SpotifyImportSkipped(malformedRows = rows.size - 1 - MAX_ROWS)
        }

        val isLiked = base.contains("liked_songs") || base.contains("liked songs") ||
            ExportifyFiles.titleFrom(fileName).equals("Liked Songs", ignoreCase = true)
        return if (isLiked) {
            SpotifyImportBundle(
                format = SpotifyImportFormat.EXPORTIFY_CSV,
                likedSongs = items,
                skipped = skipped,
            )
        } else {
            val name = ExportifyFiles.titleFrom(fileName)
            SpotifyImportBundle(
                format = SpotifyImportFormat.EXPORTIFY_CSV,
                playlists = listOf(
                    SpotifyImportedPlaylist(
                        key = playlistKey(name),
                        name = name,
                        items = items,
                    ),
                ),
                skipped = skipped,
            )
        }
    }

    /** Exportify's saved_albums.csv: one row per album, most recent first. */
    private fun parseSavedAlbumsCsv(
        rows: List<List<String>>,
        col: (Array<out String>) -> Int,
    ): SpotifyImportBundle {
        val nameIdx = col(arrayOf("album name", "album", "name"))
        val uriIdx = col(arrayOf("album uri", "uri"))
        val artistIdx = col(arrayOf("artist name(s)", "artist name", "artist"))
        val releaseIdx = col(arrayOf("album release date", "release date"))
        val imageIdx = col(arrayOf("album image url", "image url"))
        val addedIdx = col(arrayOf("added at", "added date"))
        val albums = mutableListOf<SpotifySaved<SpotifyAlbumData>>()
        var skipped = SpotifyImportSkipped()
        for (fields in rows.drop(1).take(MAX_ROWS)) {
            val name = if (nameIdx >= 0) fields.getOrNull(nameIdx)?.trim().orEmpty() else ""
            if (name.isEmpty()) {
                skipped += SpotifyImportSkipped(malformedRows = 1)
                continue
            }
            val artists = if (artistIdx >= 0) {
                fields.getOrNull(artistIdx)?.trim().orEmpty()
                    .split(", ").map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                emptyList()
            }
            val uri = if (uriIdx >= 0) fields.getOrNull(uriIdx)?.trim().orEmpty() else ""
            albums += SpotifySaved(
                addedAt = if (addedIdx >= 0) {
                    fields.getOrNull(addedIdx)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                },
                item = SpotifyAlbumData(
                    spotifyId = idFromUri(uri, "album")
                        ?: syntheticId("album", name, artists.firstOrNull().orEmpty()),
                    name = name,
                    artists = artists,
                    releaseDate = if (releaseIdx >= 0) {
                        fields.getOrNull(releaseIdx)?.trim()?.takeIf { it.isNotEmpty() }
                    } else {
                        null
                    },
                    totalTracks = null,
                    imageUrl = if (imageIdx >= 0) {
                        fields.getOrNull(imageIdx)?.trim()?.takeIf { it.isNotEmpty() }
                    } else {
                        null
                    },
                    upc = null,
                ),
            )
        }
        return SpotifyImportBundle(
            format = SpotifyImportFormat.EXPORTIFY_CSV,
            savedAlbums = albums,
            skipped = skipped,
        )
    }

    // --- Spotify data-download JSON ---

    /**
     * One JSON file from the data download, told apart by its shape:
     * `YourLibrary.json`, `Playlist*.json`, `Follow.json`, or a streaming
     * history array. Unknown shapes come back empty (the ZIP reader counts
     * them as other entries; a directly picked unknown file fails in
     * [parse] with the nothing-importable message).
     */
    fun parseJsonFile(fileName: String, text: String): SpotifyImportBundle {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull()
            ?: throw IllegalArgumentException("That JSON file could not be read.")
        return when {
            root is JsonArray -> {
                val parsed = parseHistory(text)
                val derived = deriveFromHistory(parsed.plays)
                SpotifyImportBundle(
                    format = SpotifyImportFormat.SPOTIFY_HISTORY_JSON,
                    topTracks = derived.topTracks,
                    topArtists = derived.topArtists,
                    recentlyPlayed = derived.recentlyPlayed,
                    historyPlays = parsed.plays.size,
                    skipped = parsed.skipped + derived.skipped,
                )
            }
            root is JsonObject && root["playlists"] is JsonArray -> parsePlaylistsJson(root)
            root is JsonObject && (root["tracks"] is JsonArray || root["albums"] is JsonArray ||
                root["artists"] is JsonArray) -> parseYourLibraryJson(root)
            root is JsonObject && root["followingArtists"] is JsonArray -> parseFollowJson(root)
            else -> SpotifyImportBundle(format = SpotifyImportFormat.SPOTIFY_DATA_ZIP)
        }
    }

    /**
     * YourLibrary.json: `{tracks:[{artist,album,track,uri}], albums:[{artist,
     * album,uri}], artists:[{name,uri}], shows:[…], episodes:[…],
     * bannedTracks:[…], other:[…]}`. No ISRC, no duration, no dates — the
     * matcher leans on title + artist for these.
     */
    private fun parseYourLibraryJson(root: JsonObject): SpotifyImportBundle {
        var skipped = SpotifyImportSkipped()
        val liked = mutableListOf<SpotifyImportedTrack>()
        for (entry in root.array("tracks").take(MAX_ROWS)) {
            val obj = entry as? JsonObject
            val title = obj?.str("track").orEmpty()
            if (obj == null || title.isBlank()) {
                skipped += SpotifyImportSkipped(malformedRows = 1)
                continue
            }
            val artist = obj.str("artist").orEmpty()
            val album = obj.str("album").orEmpty()
            val uri = obj.str("uri").orEmpty()
            liked += SpotifyImportedTrack(
                track = SpotifyTrackData(
                    spotifyId = idFromUri(uri, "track") ?: syntheticTrackId(title, artist, album),
                    uri = uri.ifBlank { "spotify:track:" + syntheticTrackId(title, artist, album) },
                    title = title,
                    artists = listOf(artist).filter { it.isNotBlank() },
                    artistIds = emptyList(),
                    album = album,
                    albumId = null,
                    durationMs = 0,
                    explicit = false,
                    isrc = null,
                    imageUrl = null,
                ),
            )
        }
        val albums = root.array("albums").mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val name = obj.str("album")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = obj.str("artist").orEmpty()
            SpotifySaved(
                addedAt = null,
                item = SpotifyAlbumData(
                    spotifyId = idFromUri(obj.str("uri").orEmpty(), "album")
                        ?: syntheticId("album", name, artist),
                    name = name,
                    artists = listOf(artist).filter { it.isNotBlank() },
                    releaseDate = null,
                    totalTracks = null,
                    imageUrl = null,
                    upc = null,
                ),
            )
        }
        val artists = root.array("artists").mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            SpotifyArtistData(
                spotifyId = idFromUri(obj.str("uri").orEmpty(), "artist")
                    ?: syntheticId("artist", name, ""),
                name = name,
                genres = emptyList(),
                imageUrl = null,
            )
        }
        // Shows and saved episodes are podcasts: counted, not imported.
        skipped += SpotifyImportSkipped(
            episodes = root.array("shows").size + root.array("episodes").size,
            otherEntries = root.array("bannedTracks").size + root.array("other").size,
        )
        return SpotifyImportBundle(
            format = SpotifyImportFormat.SPOTIFY_LIBRARY_JSON,
            likedSongs = liked,
            savedAlbums = albums,
            followedArtists = artists,
            skipped = skipped,
        )
    }

    /**
     * Playlist*.json: `{playlists:[{name,lastModifiedDate,numberOfFollowers,
     * items:[{track:{trackName,artistName,albumName,trackUri},episode,
     * audiobook,localTrack,addedDate}]}]}`. Older exports omit `trackUri`;
     * those songs get a synthetic id from title/artist/album. Only created
     * playlists are in this file — followed ones never were.
     */
    private fun parsePlaylistsJson(root: JsonObject): SpotifyImportBundle {
        var skipped = SpotifyImportSkipped()
        val playlists = mutableListOf<SpotifyImportedPlaylist>()
        val seenKeys = mutableMapOf<String, Int>()
        for (entry in root.array("playlists")) {
            val obj = entry as? JsonObject ?: continue
            val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: "Spotify playlist"
            val items = mutableListOf<SpotifyImportedTrack>()
            for (itemEntry in obj.array("items").take(MAX_ROWS)) {
                val item = itemEntry as? JsonObject
                if (item == null) {
                    skipped += SpotifyImportSkipped(malformedRows = 1)
                    continue
                }
                when {
                    item["episode"] is JsonObject || item["audiobook"] is JsonObject ->
                        skipped += SpotifyImportSkipped(episodes = 1)
                    item["localTrack"] is JsonObject ->
                        skipped += SpotifyImportSkipped(localTracks = 1)
                    else -> {
                        val track = item["track"] as? JsonObject
                        val title = track?.str("trackName").orEmpty()
                        if (track == null || title.isBlank()) {
                            skipped += SpotifyImportSkipped(malformedRows = 1)
                            continue
                        }
                        val artist = track.str("artistName").orEmpty()
                        val album = track.str("albumName").orEmpty()
                        val uri = track.str("trackUri").orEmpty()
                        items += SpotifyImportedTrack(
                            track = SpotifyTrackData(
                                spotifyId = idFromUri(uri, "track")
                                    ?: syntheticTrackId(title, artist, album),
                                uri = uri.ifBlank {
                                    "spotify:track:" + syntheticTrackId(title, artist, album)
                                },
                                title = title,
                                artists = listOf(artist).filter { it.isNotBlank() },
                                artistIds = emptyList(),
                                album = album,
                                albumId = null,
                                durationMs = 0,
                                explicit = false,
                                isrc = null,
                                imageUrl = null,
                            ),
                            addedAt = item.str("addedDate")?.takeIf { it.isNotBlank() },
                        )
                    }
                }
            }
            // Two playlists can share a name; the second keeps its own key
            // so a re-import still lands each in its own playlist.
            val baseKey = playlistKey(name)
            val seen = seenKeys.getOrDefault(baseKey, 0)
            seenKeys[baseKey] = seen + 1
            playlists += SpotifyImportedPlaylist(
                key = if (seen == 0) baseKey else "$baseKey-${seen + 1}",
                name = name,
                items = items,
            )
        }
        return SpotifyImportBundle(
            format = SpotifyImportFormat.SPOTIFY_PLAYLISTS_JSON,
            playlists = playlists,
            skipped = skipped,
        )
    }

    /** Follow.json: `{followingArtists:[{name,uri}], …counts}`. */
    private fun parseFollowJson(root: JsonObject): SpotifyImportBundle {
        val artists = root.array("followingArtists").mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            SpotifyArtistData(
                spotifyId = idFromUri(obj.str("uri").orEmpty(), "artist")
                    ?: syntheticId("artist", name, ""),
                name = name,
                genres = emptyList(),
                imageUrl = null,
            )
        }
        return SpotifyImportBundle(
            format = SpotifyImportFormat.SPOTIFY_DATA_ZIP,
            followedArtists = artists,
        )
    }

    // --- Streaming history → top / recent ---

    /** One play, whichever history shape it came from. */
    data class HistoryPlay(
        val track: SpotifyTrackData,
        /** ISO-ish end time as written; sorts lexicographically within a shape. */
        val endedAt: String,
        val msPlayed: Long,
    )

    data class ParsedHistory(val plays: List<HistoryPlay>, val skipped: SpotifyImportSkipped)

    /**
     * Both history shapes: extended (`ts`, `ms_played`,
     * `master_metadata_track_name`, `master_metadata_album_artist_name`,
     * `master_metadata_album_album_name`, `spotify_track_uri`, episode
     * fields) and basic account data (`endTime`, `artistName`, `trackName`,
     * `msPlayed`; podcasts use `podcastName`/`episodeName`).
     */
    fun parseHistory(text: String): ParsedHistory {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonArray
            ?: return ParsedHistory(emptyList(), SpotifyImportSkipped(malformedRows = 1))
        val plays = mutableListOf<HistoryPlay>()
        var skipped = SpotifyImportSkipped()
        for (entry in root.take(MAX_HISTORY_PLAYS)) {
            val obj = entry as? JsonObject
            if (obj == null) {
                skipped += SpotifyImportSkipped(malformedRows = 1)
                continue
            }
            val extendedTitle = obj.str("master_metadata_track_name")
            val basicTitle = obj.str("trackName")
            when {
                !obj.str("episode_name").isNullOrBlank() ||
                    !obj.str("spotify_episode_uri").isNullOrBlank() ||
                    !obj.str("podcastName").isNullOrBlank() ->
                    skipped += SpotifyImportSkipped(episodes = 1)
                !extendedTitle.isNullOrBlank() -> {
                    val artist = obj.str("master_metadata_album_artist_name").orEmpty()
                    val album = obj.str("master_metadata_album_album_name").orEmpty()
                    val uri = obj.str("spotify_track_uri").orEmpty()
                    plays += HistoryPlay(
                        track = historyTrack(extendedTitle, artist, album, uri),
                        endedAt = obj.str("ts").orEmpty(),
                        msPlayed = obj.long("ms_played") ?: 0L,
                    )
                }
                !basicTitle.isNullOrBlank() -> {
                    val artist = obj.str("artistName").orEmpty()
                    plays += HistoryPlay(
                        track = historyTrack(basicTitle, artist, "", ""),
                        endedAt = obj.str("endTime").orEmpty(),
                        msPlayed = obj.long("msPlayed") ?: 0L,
                    )
                }
                else -> skipped += SpotifyImportSkipped(malformedRows = 1)
            }
        }
        if (root.size > MAX_HISTORY_PLAYS) {
            skipped += SpotifyImportSkipped(malformedRows = root.size - MAX_HISTORY_PLAYS)
        }
        return ParsedHistory(plays, skipped)
    }

    private fun historyTrack(
        title: String,
        artist: String,
        album: String,
        uri: String,
    ) = SpotifyTrackData(
        spotifyId = idFromUri(uri, "track") ?: syntheticTrackId(title, artist, album),
        uri = uri.ifBlank { "spotify:track:" + syntheticTrackId(title, artist, album) },
        title = title,
        artists = listOf(artist).filter { it.isNotBlank() },
        artistIds = emptyList(),
        album = album,
        albumId = null,
        // ms_played is how long it played, not how long the song is.
        durationMs = 0,
        explicit = false,
        isrc = null,
        imageUrl = null,
    )

    data class DerivedHistory(
        val topTracks: Map<String, List<SpotifyTrackData>>,
        val topArtists: Map<String, List<SpotifyArtistData>>,
        val recentlyPlayed: List<SpotifyImportedTrack>,
        val skipped: SpotifyImportSkipped,
    )

    /**
     * Recently Played (latest distinct songs) and Top Tracks/Artists for
     * the three ranges the login sync shows, from raw plays. Ranges count
     * back from the newest play, so an old export still derives its own
     * last month rather than emptying against today.
     */
    fun deriveFromHistory(plays: List<HistoryPlay>): DerivedHistory {
        val counted = plays.filter { it.msPlayed >= PLAY_THRESHOLD_MS && it.endedAt.isNotBlank() }
        if (counted.isEmpty()) {
            return DerivedHistory(emptyMap(), emptyMap(), emptyList(), SpotifyImportSkipped())
        }
        val newest = counted.maxOf { it.endedAt }
        val newestMs = parseTimeMs(newest)
        fun inRange(play: HistoryPlay, days: Long?): Boolean {
            if (days == null || newestMs == null) return true
            val at = parseTimeMs(play.endedAt) ?: return false
            return at >= newestMs - days * 24 * 60 * 60 * 1000
        }
        val ranges = listOf(
            "short_term" to 28L,
            "medium_term" to 182L,
            "long_term" to null,
        )
        val topTracks = mutableMapOf<String, List<SpotifyTrackData>>()
        val topArtists = mutableMapOf<String, List<SpotifyArtistData>>()
        for ((range, days) in ranges) {
            val inWindow = counted.filter { inRange(it, days) }
            topTracks[range] = inWindow
                .groupBy { it.track.spotifyId }
                .values
                .sortedWith(
                    compareByDescending<List<HistoryPlay>> { it.size }
                        .thenByDescending { group -> group.sumOf { it.msPlayed } },
                )
                .take(TOP_LIMIT)
                .map { it.first().track }
            topArtists[range] = inWindow
                .filter { it.track.artists.isNotEmpty() }
                .groupBy { it.track.artists.first() }
                .entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, List<HistoryPlay>>> { it.value.size }
                        .thenByDescending { entry -> entry.value.sumOf { it.msPlayed } },
                )
                .take(TOP_LIMIT)
                .map { (name, _) ->
                    SpotifyArtistData(
                        spotifyId = syntheticId("artist", name, ""),
                        name = name,
                        genres = emptyList(),
                        imageUrl = null,
                    )
                }
        }
        val recent = counted
            .sortedByDescending { it.endedAt }
            .distinctBy { it.track.spotifyId }
            .take(RECENT_LIMIT)
            .map { SpotifyImportedTrack(track = it.track, addedAt = it.endedAt) }
        return DerivedHistory(topTracks, topArtists, recent, SpotifyImportSkipped())
    }

    /** "2024-03-15T14:23:45Z" or basic history's "2024-03-15 14:23", as epoch ms. */
    private fun parseTimeMs(raw: String): Long? {
        val normalized = raw.trim().replace(' ', 'T').removeSuffix("Z")
        val parts = normalized.split('T')
        if (parts.size != 2) return null
        val date = parts[0].split('-').map { it.toIntOrNull() ?: return null }
        val time = parts[1].split(':').map { it.toIntOrNull() ?: return null }
        if (date.size != 3 || time.size < 2) return null
        // Days-from-civil (Howard Hinnant's algorithm): no java.time, so the
        // parser stays plain Kotlin the unit tests can run anywhere.
        val y = if (date[1] <= 2) date[0] - 1 else date[0]
        val era = if (y >= 0) y else y - 399
        val yoe = y - era * 400
        val mp = (date[1] + 9) % 12
        val doy = (153 * mp + 2) / 5 + date[2] - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        val days = era.toLong() * 146097 + doe - 719468
        val seconds = time[0] * 3600L + time[1] * 60 + (time.getOrNull(2) ?: 0)
        return (days * 86400 + seconds) * 1000
    }

    // --- Identity helpers ---

    /** "spotify:track:abc" → "abc", only when the type is the wanted one. */
    fun idFromUri(uri: String, type: String): String? {
        val prefix = "spotify:$type:"
        return uri.takeIf { it.startsWith(prefix) }
            ?.removePrefix(prefix)
            ?.substringBefore('?')
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * A stable id for a song the export gives no URI for (basic history,
     * older Playlist JSON): same title/artist/album, same id, every import.
     */
    fun syntheticTrackId(title: String, artist: String, album: String): String =
        syntheticId("track", title, "$artist|$album")

    fun syntheticId(kind: String, name: String, extra: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$kind|${name.lowercase().trim()}|${extra.lowercase().trim()}".toByteArray())
        return "import:" + digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    /** Playlist identity across re-imports: its name, normalised. */
    fun playlistKey(name: String): String =
        "import:playlist:" + name.lowercase().trim().replace(Regex("\\s+"), " ")

    /**
     * Add-only playlist merge for a re-imported newer export: existing rows
     * keep their order and places (listener edits and earlier imports are
     * never undone), and imported occurrences beyond the count already
     * stored append in export order. Importing the same file twice is a
     * no-op; a playlist that gained songs gains exactly those.
     */
    fun mergePlaylistItems(existingIds: List<String>, importedIds: List<String>): List<String> {
        val storedCounts = existingIds.groupingBy { it }.eachCount().toMutableMap()
        val appended = mutableListOf<String>()
        for (id in importedIds) {
            val stored = storedCounts[id] ?: 0
            if (stored > 0) {
                storedCounts[id] = stored - 1
            } else {
                appended += id
            }
        }
        return existingIds + appended
    }

    // --- JsonElement shorthand ---

    private fun JsonObject.array(key: String): JsonArray =
        (this[key] as? JsonArray) ?: JsonArray(emptyList())

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
}
