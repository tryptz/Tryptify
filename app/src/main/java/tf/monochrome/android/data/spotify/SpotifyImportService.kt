package tf.monochrome.android.data.spotify

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tf.monochrome.android.data.db.dao.SpotifyDao
import tf.monochrome.android.data.db.entity.SpotifyCollectionEntity
import tf.monochrome.android.data.db.entity.SpotifyCollectionKind
import tf.monochrome.android.data.db.entity.SpotifyImportEntity
import tf.monochrome.android.data.db.entity.SpotifyMatchState
import tf.monochrome.android.data.db.entity.SpotifyPlaylistEntity
import tf.monochrome.android.data.db.entity.SpotifyPlaylistItemEntity
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Counts for one surface of an import, before and after matching. */
data class SpotifyImportSurfaceReport(
    val surface: String,
    val imported: Int,
    val matched: Int = 0,
    val ambiguous: Int = 0,
    val unmatched: Int = 0,
)

/** What a picked file holds, shown before anything is written. */
data class SpotifyImportPreview(
    val fileName: String,
    val formatLabel: String,
    val likedSongs: Int,
    val playlists: Int,
    val playlistTracks: Int,
    val savedAlbums: Int,
    val followedArtists: Int,
    val topTracks: Int,
    val recentlyPlayed: Int,
    val historyPlays: Int,
    val uniqueTracks: Int,
    val skipped: SpotifyImportSkipped,
    /** This exact file was imported before; importing again adds nothing. */
    val alreadyImportedAt: Long? = null,
)

/** What an import did, per surface, with the skips said out loud. */
data class SpotifyImportReport(
    val fileName: String,
    val formatLabel: String,
    val surfaces: List<SpotifyImportSurfaceReport>,
    val skipped: SpotifyImportSkipped,
    val alreadyImported: Boolean = false,
)

sealed interface SpotifyImportProgress {
    data object Idle : SpotifyImportProgress
    data object Reading : SpotifyImportProgress
    data class PreviewReady(val preview: SpotifyImportPreview) : SpotifyImportProgress
    data class Storing(val surface: String, val count: Int) : SpotifyImportProgress
    data class Matching(val done: Int, val total: Int, val matched: Int) : SpotifyImportProgress
    data class Done(val report: SpotifyImportReport) : SpotifyImportProgress
    data class Failed(val message: String) : SpotifyImportProgress
}

/**
 * The one-shot importer: pick an export file, preview it, import everything
 * in it once. No Spotify login, no token, no Premium, and no sync state —
 * nothing here ever re-reads Spotify or the file. Importing a newer export
 * later is add-only: songs and playlists already in the library keep their
 * places and the listener's edits, new ones append, nothing is deleted.
 * The identical file is recognised by hash and reported as already
 * imported instead of being written twice.
 *
 * Storage, matching, and Library population are the login sync's own
 * ([SpotifySyncService.matchAndPopulate] and the same Room tables), so an
 * imported library and a synced one are the same library.
 */
@Singleton
class SpotifyImportService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: SpotifyDao,
    private val syncService: SpotifySyncService,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _progress = MutableStateFlow<SpotifyImportProgress>(SpotifyImportProgress.Idle)
    val progress: StateFlow<SpotifyImportProgress> = _progress.asStateFlow()

    @Volatile private var running = false

    /** The parsed file waiting between preview and confirm. */
    @Volatile private var pending: PendingImport? = null

    private data class PendingImport(
        val fileName: String,
        val fileHash: String,
        val bundle: SpotifyImportBundle,
        val alreadyImportedAt: Long?,
    )

    /** Reads and parses the picked file; writes nothing. */
    fun preview(uri: Uri) {
        if (running) return
        running = true
        scope.launch {
            try {
                _progress.value = SpotifyImportProgress.Reading
                val fileName = displayName(uri) ?: "Spotify export"
                val bytes = readBytes(uri)
                val hash = sha256(bytes)
                val bundle = withContext(Dispatchers.Default) {
                    SpotifyExportParser.parse(fileName, bytes)
                }
                val already = dao.importByHash(hash)?.importedAt
                pending = PendingImport(fileName, hash, bundle, already)
                _progress.value = SpotifyImportProgress.PreviewReady(
                    SpotifyImportPreview(
                        fileName = fileName,
                        formatLabel = bundle.format.label,
                        likedSongs = bundle.likedSongs.size,
                        playlists = bundle.playlists.size,
                        playlistTracks = bundle.playlists.sumOf { it.items.size },
                        savedAlbums = bundle.savedAlbums.size,
                        followedArtists = bundle.followedArtists.size,
                        topTracks = bundle.topTracks["long_term"]?.size ?: 0,
                        recentlyPlayed = bundle.recentlyPlayed.size,
                        historyPlays = bundle.historyPlays,
                        uniqueTracks = bundle.uniqueTracks().size,
                        skipped = bundle.skipped,
                        alreadyImportedAt = already,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Spotify import preview failed", e)
                _progress.value = SpotifyImportProgress.Failed(
                    e.message ?: "That file could not be read as a Spotify export.",
                )
            } finally {
                running = false
            }
        }
    }

    /** Imports the previewed file, whole, once. */
    fun confirmImport() {
        val import = pending ?: return
        if (running) return
        running = true
        scope.launch {
            try {
                _progress.value = SpotifyImportProgress.Done(import(import))
                pending = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Spotify import failed", e)
                _progress.value = SpotifyImportProgress.Failed(
                    "The import stopped: ${e.message}. What already imported stays in your library.",
                )
            } finally {
                running = false
            }
        }
    }

    fun dismiss() {
        if (running) return
        pending = null
        _progress.value = SpotifyImportProgress.Idle
    }

    private suspend fun import(import: PendingImport): SpotifyImportReport {
        val bundle = import.bundle
        val now = System.currentTimeMillis()

        if (import.alreadyImportedAt != null) {
            // Identical file: recognised, reported, not rewritten.
            return report(import, alreadyImported = true)
        }

        // Songs first, whole, so matching sees each unique song once.
        _progress.value = SpotifyImportProgress.Storing("songs", bundle.uniqueTracks().size)
        syncService.upsertTracks(
            bundle.uniqueTracks(),
            likedAtById = bundle.likedSongs.associate { it.track.spotifyId to it.addedAt },
            now = now,
            source = "import",
        )

        // Playlists: add-only merge into the store. A playlist the login
        // sync already made under the same name keeps its TrypT playlist,
        // so importing after syncing does not double the library.
        val existingPlaylists = dao.allPlaylists()
        val byKey = existingPlaylists.associateBy { it.spotifyId }
        val tryptIdByName = existingPlaylists
            .filter { it.tryptPlaylistId != null }
            .associateBy({ it.name.lowercase() }, { it.tryptPlaylistId })
        for (playlist in bundle.playlists) {
            _progress.value = SpotifyImportProgress.Storing(playlist.name, playlist.items.size)
            val previous = byKey[playlist.key]
            val existingIds = dao.playlistTracksOnce(playlist.key).map { it.spotifyId }
            val mergedIds = SpotifyExportParser.mergePlaylistItems(
                existingIds,
                playlist.items.map { it.track.spotifyId },
            )
            dao.upsertPlaylists(
                listOf(
                    SpotifyPlaylistEntity(
                        spotifyId = playlist.key,
                        name = playlist.name,
                        description = playlist.description,
                        // The merged store count, not just this file's:
                        // an add-only merge can hold more than the export.
                        totalTracks = mergedIds.size,
                        metadataOnly = false,
                        tryptPlaylistId = previous?.tryptPlaylistId
                            ?: tryptIdByName[playlist.name.lowercase()],
                        archived = false,
                        lastSyncedAt = now,
                        source = previous?.source ?: "import",
                    ),
                ),
            )
            // Added dates for the appended rows, in export order: the
            // occurrences mergePlaylistItems appended are the ones past
            // the stored count of each song.
            val storedCounts = existingIds.groupingBy { it }.eachCount().toMutableMap()
            val appendedAddedAt = mutableListOf<String?>()
            for (item in playlist.items) {
                val stored = storedCounts[item.track.spotifyId] ?: 0
                if (stored > 0) {
                    storedCounts[item.track.spotifyId] = stored - 1
                } else {
                    appendedAddedAt += item.addedAt
                }
            }
            dao.replacePlaylistItems(
                playlist.key,
                mergedIds.mapIndexed { position, trackId ->
                    SpotifyPlaylistItemEntity(
                        playlistId = playlist.key,
                        position = position,
                        spotifyTrackId = trackId,
                        // Existing rows keep their places; their added
                        // dates are not re-derived on a merge.
                        addedAt = if (position < existingIds.size) {
                            null
                        } else {
                            appendedAddedAt.getOrNull(position - existingIds.size)
                        },
                    )
                },
            )
        }

        // Saved albums and followed artists merge add-only; top and recent
        // are snapshots of the history in this file, so they replace.
        mergeCollection(
            SpotifyCollectionKind.SAVED_ALBUM,
            bundle.savedAlbums.mapIndexed { index, saved ->
                SpotifyCollectionEntity(
                    kind = SpotifyCollectionKind.SAVED_ALBUM,
                    spotifyId = saved.item.spotifyId,
                    name = saved.item.name,
                    subtitle = saved.item.artists.joinToString(", "),
                    imageUrl = saved.item.imageUrl,
                    addedAt = saved.addedAt,
                    position = index,
                    lastSyncedAt = now,
                )
            },
        )
        mergeCollection(
            SpotifyCollectionKind.FOLLOWED_ARTIST,
            bundle.followedArtists.mapIndexed { index, artist ->
                SpotifyCollectionEntity(
                    kind = SpotifyCollectionKind.FOLLOWED_ARTIST,
                    spotifyId = artist.spotifyId,
                    name = artist.name,
                    subtitle = artist.genres.take(3).joinToString(", "),
                    imageUrl = artist.imageUrl,
                    position = index,
                    lastSyncedAt = now,
                )
            },
        )
        for ((range, tracks) in bundle.topTracks) {
            val kind = SpotifyCollectionKind.topTrack(range)
            dao.replaceCollection(
                kind,
                tracks.mapIndexed { index, track -> collectionRow(kind, track, index, null, now) },
            )
        }
        for ((range, artists) in bundle.topArtists) {
            val kind = SpotifyCollectionKind.topArtist(range)
            dao.replaceCollection(
                kind,
                artists.mapIndexed { index, artist ->
                    SpotifyCollectionEntity(
                        kind = kind,
                        spotifyId = artist.spotifyId,
                        name = artist.name,
                        subtitle = "",
                        imageUrl = artist.imageUrl,
                        position = index,
                        lastSyncedAt = now,
                    )
                },
            )
        }
        if (bundle.recentlyPlayed.isNotEmpty()) {
            dao.replaceCollection(
                SpotifyCollectionKind.RECENT,
                bundle.recentlyPlayed.mapIndexed { index, played ->
                    collectionRow(SpotifyCollectionKind.RECENT, played.track, index, played.addedAt, now)
                },
            )
        }

        // Match and fill the TrypT playlists, exactly as a sync does.
        syncService.matchAndPopulate(bundle.likedSongs.map { it.track.spotifyId }) { done, total, matched ->
            _progress.value = SpotifyImportProgress.Matching(done, total, matched)
        }
        refreshCollectionMatchStates(bundle)

        val report = report(import, alreadyImported = false)
        val uniqueStates = bundle.uniqueTracks().map { it.spotifyId }.chunked(BATCH)
            .flatMap { dao.tracksById(it) }
            .groupingBy { it.matchState }.eachCount()
        dao.recordImport(
            SpotifyImportEntity(
                fileHash = import.fileHash,
                fileName = import.fileName,
                format = bundle.format.name,
                importedAt = now,
                likedSongs = bundle.likedSongs.size,
                playlists = bundle.playlists.size,
                playlistTracks = bundle.playlists.sumOf { it.items.size },
                savedAlbums = bundle.savedAlbums.size,
                followedArtists = bundle.followedArtists.size,
                uniqueTracks = bundle.uniqueTracks().size,
                matchedTracks = uniqueStates[SpotifyMatchState.ON_TRYPT] ?: 0,
                ambiguousTracks = uniqueStates[SpotifyMatchState.AMBIGUOUS] ?: 0,
                unmatchedTracks = uniqueStates[SpotifyMatchState.NOT_ON_TRYPT] ?: 0,
                skipped = bundle.skipped.total,
            ),
        )
        return report
    }

    /** Per-surface counts with match outcomes read back from the store. */
    private suspend fun report(
        import: PendingImport,
        alreadyImported: Boolean,
    ): SpotifyImportReport {
        val bundle = import.bundle
        suspend fun surface(name: String, ids: List<String>): SpotifyImportSurfaceReport {
            val unique = ids.distinct()
            val states = unique.chunked(BATCH)
                .flatMap { dao.tracksById(it) }
                .associateBy({ it.spotifyId }, { it.matchState })
            return SpotifyImportSurfaceReport(
                surface = name,
                imported = ids.size,
                matched = unique.count { states[it] == SpotifyMatchState.ON_TRYPT },
                ambiguous = unique.count { states[it] == SpotifyMatchState.AMBIGUOUS },
                unmatched = unique.count { states[it] == SpotifyMatchState.NOT_ON_TRYPT },
            )
        }
        val surfaces = buildList {
            if (bundle.likedSongs.isNotEmpty()) {
                add(surface("Liked Songs", bundle.likedSongs.map { it.track.spotifyId }))
            }
            if (bundle.playlists.isNotEmpty()) {
                add(
                    surface(
                        "${bundle.playlists.size} playlists",
                        bundle.playlists.flatMap { playlist ->
                            playlist.items.map { it.track.spotifyId }
                        },
                    ),
                )
            }
            if (bundle.savedAlbums.isNotEmpty()) {
                add(SpotifyImportSurfaceReport("Saved albums", bundle.savedAlbums.size))
            }
            if (bundle.followedArtists.isNotEmpty()) {
                add(SpotifyImportSurfaceReport("Followed artists", bundle.followedArtists.size))
            }
            val top = bundle.topTracks["long_term"].orEmpty()
            if (top.isNotEmpty()) {
                add(surface("Top tracks (all time)", top.map { it.spotifyId }))
            }
            if (bundle.recentlyPlayed.isNotEmpty()) {
                add(surface("Recently played", bundle.recentlyPlayed.map { it.track.spotifyId }))
            }
        }
        return SpotifyImportReport(
            fileName = import.fileName,
            formatLabel = bundle.format.label,
            surfaces = surfaces,
            skipped = bundle.skipped,
            alreadyImported = alreadyImported,
        )
    }

    /**
     * Add-only collection merge: rows already stored keep their places, new
     * ones append after them. Used for saved albums and followed artists,
     * where a newer export should only ever add.
     */
    private suspend fun mergeCollection(kind: String, rows: List<SpotifyCollectionEntity>) {
        if (rows.isEmpty()) return
        val existing = dao.collectionOnce(kind)
        val existingIds = existing.map { it.spotifyId }.toSet()
        val nextPosition = (existing.maxOfOrNull { it.position } ?: -1) + 1
        val fresh = rows.filter { it.spotifyId !in existingIds }
            .mapIndexed { index, row -> row.copy(position = nextPosition + index) }
        if (fresh.isNotEmpty()) dao.upsertCollection(fresh)
    }

    /** Top/recent rows carry their song's match state for the Library. */
    private suspend fun refreshCollectionMatchStates(bundle: SpotifyImportBundle) {
        val kinds = bundle.topTracks.keys.map { SpotifyCollectionKind.topTrack(it) } +
            listOf(SpotifyCollectionKind.RECENT)
        for (kind in kinds) {
            val rows = dao.collectionOnce(kind)
            if (rows.isEmpty()) continue
            val tracks = rows.map { it.spotifyId }.chunked(BATCH)
                .flatMap { dao.tracksById(it) }
                .associateBy { it.spotifyId }
            for (row in rows) {
                val track = tracks[row.spotifyId] ?: continue
                dao.setCollectionMatch(kind, row.spotifyId, track.matchState, track.catalogId)
            }
        }
    }

    private fun collectionRow(
        kind: String,
        track: SpotifyTrackData,
        position: Int,
        addedAt: String?,
        now: Long,
    ) = SpotifyCollectionEntity(
        kind = kind,
        spotifyId = track.spotifyId,
        name = track.title,
        subtitle = track.artistLine,
        imageUrl = track.imageUrl,
        addedAt = addedAt,
        position = position,
        lastSyncedAt = now,
    )

    private fun readBytes(uri: Uri): ByteArray {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("That file could not be opened.")
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read <= 0) break
                out.write(chunk, 0, read)
                if (out.size() > SpotifyExportParser.MAX_FILE_BYTES) {
                    throw IllegalArgumentException(
                        "That file is larger than " +
                            "${SpotifyExportParser.MAX_FILE_BYTES / (1024 * 1024)} MB — " +
                            "it is probably not a Spotify export.",
                    )
                }
            }
            out.toByteArray()
        }
    }

    private fun displayName(uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index != -1) return cursor.getString(index)
                }
            }
        }
        return uri.path?.substringAfterLast('/')
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "SpotifyImport"
        const val BATCH = 500
    }
}
