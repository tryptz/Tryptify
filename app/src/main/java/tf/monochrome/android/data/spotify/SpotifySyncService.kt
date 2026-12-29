package tf.monochrome.android.data.spotify

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tf.monochrome.android.data.db.dao.SpotifyDao
import tf.monochrome.android.data.db.entity.SpotifyCollectionEntity
import tf.monochrome.android.data.db.entity.SpotifyCollectionKind
import tf.monochrome.android.data.db.entity.SpotifyMatchState
import tf.monochrome.android.data.db.entity.SpotifyPlaylistEntity
import tf.monochrome.android.data.db.entity.SpotifyPlaylistItemEntity
import tf.monochrome.android.data.db.entity.SpotifyTrackEntity
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.data.repository.LibraryRepository
import tf.monochrome.android.data.repository.MusicRepository
import tf.monochrome.android.domain.model.Album
import tf.monochrome.android.domain.model.Artist
import tf.monochrome.android.domain.model.Track
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** Where a sync is, in counts a listener can read. */
sealed interface SpotifySyncProgress {
    data object Idle : SpotifySyncProgress

    /** Reading one surface from Spotify; [count] is how many so far. */
    data class Reading(val surface: String, val count: Int) : SpotifySyncProgress

    /** Matching synced songs against the TrypT catalogue. */
    data class Matching(val done: Int, val total: Int, val matched: Int) : SpotifySyncProgress

    data class Done(val counts: SpotifySyncCounts) : SpotifySyncProgress
    data class Failed(val message: String) : SpotifySyncProgress
}

data class SpotifySyncCounts(
    val likedSongs: Int = 0,
    val playlists: Int = 0,
    val metadataOnlyPlaylists: Int = 0,
    val playlistTracks: Int = 0,
    val savedAlbums: Int = 0,
    val followedArtists: Int = 0,
    val uniqueTracks: Int = 0,
    val matchedTracks: Int = 0,
    val ambiguousTracks: Int = 0,
    val unmatchedTracks: Int = 0,
)

/**
 * The full sync: everything the account holds, into the library.
 *
 * Order matters. Spotify is read first and stored whole — profile, Liked
 * Songs, every playlist with its songs in order, saved albums, followed
 * artists, top tracks/artists, recently played — so an interrupted sync
 * still leaves a library that says what it has. Matching runs after, once
 * per unique song however many playlists it sits in, and its result is
 * stored beside the song so a re-sync only matches what is new or still
 * unmatched. Last, the TrypT playlists are filled: Liked Songs and each
 * Spotify playlist become a normal library playlist of their matched
 * songs, in Spotify's order.
 *
 * What a sync never does: delete. A song removed on Spotify stays in the
 * TrypT playlist it was synced into, a playlist Spotify stops listing is
 * archived in the sync store and kept in the library, and edits the
 * listener made to a synced playlist are theirs — re-sync only adds songs
 * that are newly matched. The Spotify section of the Library always shows
 * Spotify's current truth, greyed where TrypT has no twin.
 *
 * Runs in its own scope, like the CSV import: leaving Settings mid-sync
 * does not stop it, and [progress] is how any screen watches.
 */
@Singleton
class SpotifySyncService @Inject constructor(
    private val api: SpotifyApi,
    private val dao: SpotifyDao,
    private val preferences: PreferencesManager,
    private val libraryRepository: LibraryRepository,
    private val musicRepository: MusicRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _progress = MutableStateFlow<SpotifySyncProgress>(SpotifySyncProgress.Idle)
    val progress: StateFlow<SpotifySyncProgress> = _progress.asStateFlow()

    @Volatile private var running = false

    fun syncNow() {
        if (running) return
        running = true
        scope.launch {
            try {
                _progress.value = SpotifySyncProgress.Done(sync())
            } catch (e: CancellationException) {
                throw e
            } catch (e: SpotifyApiException) {
                _progress.value = SpotifySyncProgress.Failed(e.message ?: "Spotify sync failed.")
            } catch (e: Exception) {
                Log.e(TAG, "Spotify sync failed", e)
                _progress.value = SpotifySyncProgress.Failed(
                    "Spotify sync stopped: ${e.message}. What already synced stays in your library.",
                )
            } finally {
                running = false
            }
        }
    }

    /**
     * The importer's half of a sync: match everything stored that is not
     * yet matched, then fill the TrypT playlists. The one-shot importer
     * stores its bundle first and calls this; no Spotify account, token,
     * or sync state is involved.
     */
    suspend fun matchAndPopulate(
        likedSpotifyIds: List<String>,
        onMatching: (done: Int, total: Int, matched: Int) -> Unit,
    ) {
        val matched = matchUnmatched(onMatching)
        populatePlaylists(likedSpotifyIds, matched)
    }

    fun resetProgress() {
        if (!running) _progress.value = SpotifySyncProgress.Idle
    }

    /** Takes the synced Spotify rows out. TrypT playlists already made stay. */
    suspend fun forgetSyncedData() {
        dao.clearAll()
    }

    private suspend fun sync(): SpotifySyncCounts {
        val now = System.currentTimeMillis()
        var counts = SpotifySyncCounts()

        // Profile first: playlist ownership is judged against this account.
        _progress.value = SpotifySyncProgress.Reading("profile", 0)
        val profile = api.profile()
        preferences.setSpotifyAccount(profile)

        // Liked Songs.
        val liked = api.savedTracks { n ->
            _progress.value = SpotifySyncProgress.Reading("Liked Songs", n)
        }
        upsertTracks(liked.map { it.item }, likedAtById = liked.associate { it.item.spotifyId to it.addedAt }, now)
        counts = counts.copy(likedSongs = liked.size)

        // Playlists and their songs.
        val playlists = api.playlists { n ->
            _progress.value = SpotifySyncProgress.Reading("playlists", n)
        }
        val stored = dao.allPlaylists().associateBy { it.spotifyId }
        var playlistTrackRows = 0
        var metadataOnly = 0
        for (playlist in playlists) {
            val mine = playlist.ownerId == profile.userId || playlist.collaborative
            val previous = stored[playlist.spotifyId]
            if (!mine) metadataOnly++
            dao.upsertPlaylists(
                listOf(
                    SpotifyPlaylistEntity(
                        spotifyId = playlist.spotifyId,
                        name = playlist.name,
                        description = playlist.description,
                        ownerId = playlist.ownerId,
                        ownerName = playlist.ownerName,
                        isPublic = playlist.isPublic,
                        collaborative = playlist.collaborative,
                        // Advance the snapshot only after all pages have been stored.
                        // An interrupted refresh must retry the changed playlist.
                        snapshotId = if (mine) previous?.snapshotId else null,
                        totalTracks = playlist.totalTracks,
                        imageUrl = playlist.imageUrl,
                        metadataOnly = !mine,
                        tryptPlaylistId = previous?.tryptPlaylistId,
                        archived = false,
                        lastSyncedAt = now,
                    ),
                ),
            )
            if (!mine) continue
            val hasItems = dao.playlistTracksOnce(playlist.spotifyId).isNotEmpty()
            if (SpotifySyncLogic.shouldSkipPlaylist(previous?.snapshotId, playlist.snapshotId, hasItems)) {
                playlistTrackRows += previous?.totalTracks ?: 0
                continue
            }
            val items = api.playlistItems(playlist.spotifyId) { n ->
                _progress.value = SpotifySyncProgress.Reading(playlist.name, n)
            }
            upsertTracks(items.map { it.track }, likedAtById = emptyMap(), now)
            dao.replacePlaylistItems(
                playlist.spotifyId,
                items.map {
                    SpotifyPlaylistItemEntity(
                        playlistId = playlist.spotifyId,
                        position = it.position,
                        spotifyTrackId = it.track.spotifyId,
                        addedAt = it.addedAt,
                    )
                },
            )
            dao.markSnapshot(playlist.spotifyId, playlist.snapshotId)
            playlistTrackRows += items.size
        }
        // Playlists Spotify no longer lists: archived, never deleted.
        val gone = stored.filterValues { it.source == "sync" }.keys -
            playlists.map { it.spotifyId }.toSet() - LIKED_PLAYLIST_ID
        for (chunk in gone.chunked(UPSERT_BATCH)) dao.archivePlaylists(chunk)
        counts = counts.copy(
            playlists = playlists.size,
            metadataOnlyPlaylists = metadataOnly,
            playlistTracks = playlistTrackRows,
        )

        // Saved albums and followed artists.
        val albums = api.savedAlbums { n ->
            _progress.value = SpotifySyncProgress.Reading("saved albums", n)
        }
        dao.replaceCollection(
            SpotifyCollectionKind.SAVED_ALBUM,
            albums.mapIndexed { index, saved ->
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
        val artists = api.followedArtists { n ->
            _progress.value = SpotifySyncProgress.Reading("followed artists", n)
        }
        dao.replaceCollection(
            SpotifyCollectionKind.FOLLOWED_ARTIST,
            artists.mapIndexed { index, artist ->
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
        counts = counts.copy(savedAlbums = albums.size, followedArtists = artists.size)

        // Top tracks/artists per range, and recently played. Their songs
        // join the track store, so matching and the Library see them too.
        for (range in SpotifyCollectionKind.TOP_RANGES) {
            val topTracks = api.topTracks(range)
            upsertTracks(topTracks, likedAtById = emptyMap(), now)
            dao.replaceCollection(
                SpotifyCollectionKind.topTrack(range),
                topTracks.mapIndexed { index, track ->
                    collectionRow(SpotifyCollectionKind.topTrack(range), track, index, null, now)
                },
            )
            val topArtists = api.topArtists(range)
            dao.replaceCollection(
                SpotifyCollectionKind.topArtist(range),
                topArtists.mapIndexed { index, artist ->
                    SpotifyCollectionEntity(
                        kind = SpotifyCollectionKind.topArtist(range),
                        spotifyId = artist.spotifyId,
                        name = artist.name,
                        subtitle = artist.genres.take(3).joinToString(", "),
                        imageUrl = artist.imageUrl,
                        position = index,
                        lastSyncedAt = now,
                    )
                },
            )
        }
        val recent = api.recentlyPlayed()
        upsertTracks(recent.map { it.item }, likedAtById = emptyMap(), now)
        dao.replaceCollection(
            SpotifyCollectionKind.RECENT,
            recent.mapIndexed { index, played ->
                collectionRow(SpotifyCollectionKind.RECENT, played.item, index, played.addedAt, now)
            },
        )

        // Matching: every song not already matched, once each.
        val matchedBySpotifyId = matchUnmatched()

        // Populate the library playlists.
        populatePlaylists(liked.map { it.item.spotifyId }, matchedBySpotifyId)

        // Final counts from the store, so they say what the library holds.
        val byState = dao.matchStateCounts().associate { it.kind to it.n }
        preferences.setSpotifyLastSyncAt(System.currentTimeMillis())
        return counts.copy(
            uniqueTracks = dao.trackCountOnce(),
            matchedTracks = byState[SpotifyMatchState.ON_TRYPT] ?: 0,
            ambiguousTracks = byState[SpotifyMatchState.AMBIGUOUS] ?: 0,
            unmatchedTracks = byState[SpotifyMatchState.NOT_ON_TRYPT] ?: 0,
        )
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

    /**
     * Stores tracks whole, keeping any match already decided: re-reading a
     * song from Spotify must not un-match it and make the next sync search
     * for it again.
     */
    internal suspend fun upsertTracks(
        tracks: List<SpotifyTrackData>,
        likedAtById: Map<String, String?>,
        now: Long,
        source: String = "sync",
    ) {
        val unique = SpotifySyncLogic.dedupe(tracks)
        if (unique.isEmpty()) return
        // Batched: a lifetime export is tens of thousands of songs, and one
        // IN (...) for all of them is how SQLite variable limits get hit.
        for (chunk in unique.chunked(UPSERT_BATCH)) {
            upsertTrackChunk(chunk, likedAtById, now, source)
        }
    }

    private suspend fun upsertTrackChunk(
        unique: List<SpotifyTrackData>,
        likedAtById: Map<String, String?>,
        now: Long,
        source: String,
    ) {
        val existing = dao.tracksById(unique.map { it.spotifyId }).associateBy { it.spotifyId }
        dao.upsertTracks(
            unique.map { track ->
                val before = existing[track.spotifyId]
                SpotifyTrackEntity(
                    spotifyId = track.spotifyId,
                    uri = track.uri,
                    title = track.title,
                    artists = track.artistLine,
                    album = track.album,
                    albumId = track.albumId,
                    durationMs = track.durationMs,
                    explicit = track.explicit,
                    isrc = track.isrc ?: before?.isrc,
                    imageUrl = track.imageUrl,
                    isLocal = track.isLocal,
                    likedAt = likedAtById[track.spotifyId] ?: before?.likedAt,
                    matchState = before?.matchState ?: SpotifyMatchState.PENDING,
                    catalogId = before?.catalogId,
                    catalogSource = before?.catalogSource,
                    lastSyncedAt = now,
                    // A song first seen by login sync stays "sync" even if
                    // an export also lists it, and the other way round.
                    source = before?.source ?: source,
                )
            },
        )
    }

    /**
     * Matches every stored song that is not already on TrypT. Returns the
     * catalogue tracks found this run, by Spotify id, so playlist
     * population adds the real catalogue rows (source registry and all)
     * rather than reconstructions.
     */
    private suspend fun matchUnmatched(
        onProgress: ((done: Int, total: Int, matched: Int) -> Unit)? = null,
    ): Map<String, Track> {
        val toMatch = dao.unmatchedTracks().filter { !it.isLocal }
        if (toMatch.isEmpty()) return emptyMap()
        val done = AtomicInteger(0)
        val found = AtomicInteger(0)
        val results = mutableMapOf<String, Track>()
        if (onProgress == null) {
            _progress.value = SpotifySyncProgress.Matching(0, toMatch.size, 0)
        } else {
            onProgress(0, toMatch.size, 0)
        }
        coroutineScope {
            // Bound both the requests and the number of suspended jobs on a large export.
            val next = AtomicInteger()
            val jobs = List(minOf(MATCH_PARALLELISM, toMatch.size)) {
                async {
                    while (true) {
                        val entity = toMatch.getOrNull(next.getAndIncrement()) ?: break
                        val song = entity.asSong()
                        val (match, source) = matchOne(song)
                        dao.setTrackMatch(
                            entity.spotifyId,
                            match.state,
                            match.track?.id,
                            if (match.track != null) source else null,
                        )
                        if (match.track != null) {
                            found.incrementAndGet()
                            synchronized(results) { results[entity.spotifyId] = match.track }
                        }
                        val doneNow = done.incrementAndGet()
                        if (onProgress == null) {
                            _progress.value =
                                SpotifySyncProgress.Matching(doneNow, toMatch.size, found.get())
                        } else {
                            onProgress(doneNow, toMatch.size, found.get())
                        }
                    }
                }
            }
            jobs.forEach { it.await() }
        }
        return results
    }

    private fun SpotifyTrackEntity.asSong() = SpotifyTrackData(
        spotifyId = spotifyId,
        uri = uri,
        title = title,
        artists = artists.split(", ").filter { it.isNotBlank() },
        artistIds = emptyList(),
        album = album,
        albumId = albumId,
        durationMs = durationMs,
        explicit = explicit,
        isrc = isrc,
        imageUrl = imageUrl,
        isLocal = isLocal,
    )

    /**
     * The catalogue's own song for one stored here, looked for now: what a tap
     * in the Library's Spotify section plays. Null when nothing is clearly the
     * same recording. A song that got a match since the last sync keeps it.
     */
    suspend fun findTrack(spotifyId: String): Track? {
        val entity = dao.tracksById(listOf(spotifyId)).firstOrNull() ?: return null
        val (match, source) = matchOne(entity.asSong())
        val track = match.track ?: return null
        if (entity.matchState != SpotifyMatchState.ON_TRYPT) {
            dao.setTrackMatch(spotifyId, match.state, track.id, source)
        }
        return track
    }

    /** The catalogue's album for a saved one, by title and artist, Qobuz first as songs are; null when there is none. */
    suspend fun findAlbum(title: String, artists: String): Album? {
        val query = "$title $artists"
        return SpotifySyncLogic.matchAlbum(title, artists, musicRepository.searchQobuz(query).getOrNull()?.albums.orEmpty())
            ?: SpotifySyncLogic.matchAlbum(title, artists, musicRepository.searchAlbums(query).getOrNull().orEmpty())
    }

    /**
     * One song against the catalogue: Qobuz first (its search registers the
     * ids playback routes by), TIDAL behind it — the import pipeline's
     * order. A TIDAL match with a known ISRC that disagrees with Spotify's
     * is demoted to ambiguous: same title, same length, different
     * recording is exactly the substitution to refuse.
     */
    private suspend fun matchOne(song: SpotifyTrackData): Pair<SpotifySyncLogic.Match, String?> {
        val query = "${song.title} ${song.artistLine}"
        val qobuz = musicRepository.searchQobuz(query).getOrNull()?.tracks.orEmpty()
        val first = SpotifySyncLogic.match(song, qobuz)
        if (first.track != null) return first to "qobuz"
        val candidates = musicRepository.searchTracks(query).getOrNull().orEmpty()
        val match = SpotifySyncLogic.match(song, candidates)
        val track = match.track
        if (track == null && first.state == SpotifyMatchState.AMBIGUOUS) return first to null
        if (track != null && !song.isrc.isNullOrBlank()) {
            val catalogIsrc = runCatching { musicRepository.getTidalIsrc(track.id) }.getOrNull()
            if (!catalogIsrc.isNullOrBlank() &&
                !catalogIsrc.equals(song.isrc, ignoreCase = true)
            ) {
                return SpotifySyncLogic.Match(SpotifyMatchState.AMBIGUOUS, null) to null
            }
        }
        return match to "tidal"
    }

    /**
     * Fills the TrypT playlists: "Liked Songs (Spotify)" and one per synced
     * Spotify playlist, created on first sync and reused after. Only
     * matched songs go in, in Spotify's order; adding is all that happens,
     * so listener edits and songs Spotify later removes both stay.
     */
    private suspend fun populatePlaylists(
        likedSpotifyIds: List<String>,
        matchedThisRun: Map<String, Track>,
    ) {
        suspend fun fill(tryptPlaylistId: String, spotifyIdsInOrder: List<String>) {
            if (spotifyIdsInOrder.isEmpty()) return
            val entities = spotifyIdsInOrder.chunked(UPSERT_BATCH)
                .flatMap { dao.tracksById(it) }
                .associateBy { it.spotifyId }
            // A track matched this run carries its catalogue source in the
            // registry; one matched on an earlier sync is rebuilt from the
            // stored id, and its source must be said out loud or the row
            // would claim TIDAL for a Qobuz number.
            val fresh = mutableListOf<Track>()
            val rebuilt = mutableMapOf<String?, MutableList<Track>>()
            for (spotifyId in spotifyIdsInOrder) {
                val entity = entities[spotifyId] ?: continue
                if (entity.matchState != SpotifyMatchState.ON_TRYPT) continue
                val matched = matchedThisRun[spotifyId]
                if (matched != null) {
                    fresh += matched
                    continue
                }
                val catalogId = entity.catalogId ?: continue
                rebuilt.getOrPut(entity.catalogSource) { mutableListOf() } += Track(
                    id = catalogId,
                    title = entity.title,
                    duration = (entity.durationMs / 1000).toInt(),
                    artist = Artist(id = 0, name = entity.artists),
                    album = Album(
                        id = 0,
                        title = entity.album,
                        cover = entity.imageUrl,
                    ),
                    explicit = entity.explicit,
                )
            }
            if (fresh.isNotEmpty()) {
                libraryRepository.addTracksToPlaylist(tryptPlaylistId, fresh)
            }
            for ((source, tracks) in rebuilt) {
                libraryRepository.addTracksToPlaylist(tryptPlaylistId, tracks, source = source)
            }
        }

        val likedPlaylistId = ensureLikedPlaylist()
        fill(likedPlaylistId, likedSpotifyIds)

        for (playlist in dao.allPlaylists()) {
            if (playlist.metadataOnly || playlist.archived) continue
            val tryptId = playlist.tryptPlaylistId ?: run {
                val created = libraryRepository.createPlaylist(
                    playlist.name,
                    if (playlist.source == "import") {
                        "Imported from Spotify"
                    } else {
                        "Synced from Spotify"
                    },
                )
                dao.upsertPlaylists(listOf(playlist.copy(tryptPlaylistId = created)))
                created
            }
            val orderedIds = dao.playlistTracksOnce(playlist.spotifyId).map { it.spotifyId }
            fill(tryptId, orderedIds)
        }
    }

    /**
     * The Liked Songs TrypT playlist, found by the marker description a
     * previous sync left, else created. Kept in the sync store as a
     * playlist row of its own so its id survives renames.
     */
    private suspend fun ensureLikedPlaylist(): String {
        val existing = dao.allPlaylists().firstOrNull { it.spotifyId == LIKED_PLAYLIST_ID }
        existing?.tryptPlaylistId?.let { return it }
        val created = libraryRepository.createPlaylist(
            "Liked Songs (Spotify)",
            "Synced from Spotify",
        )
        dao.upsertPlaylists(
            listOf(
                SpotifyPlaylistEntity(
                    spotifyId = LIKED_PLAYLIST_ID,
                    name = "Liked Songs (Spotify)",
                    description = "Synced from Spotify",
                    collaborative = false,
                    totalTracks = 0,
                    metadataOnly = false,
                    tryptPlaylistId = created,
                    lastSyncedAt = System.currentTimeMillis(),
                ),
            ),
        )
        return created
    }

    private companion object {
        const val TAG = "SpotifySync"
        const val MATCH_PARALLELISM = 6
        const val UPSERT_BATCH = 500
        const val LIKED_PLAYLIST_ID = "spotify:liked-songs"
    }
}
