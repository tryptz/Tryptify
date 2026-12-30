package tf.monochrome.android.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import tf.monochrome.android.data.db.dao.DownloadDao
import tf.monochrome.android.data.db.dao.FavoriteDao
import tf.monochrome.android.data.db.dao.HistoryDao
import tf.monochrome.android.data.db.dao.PlayEventDao
import tf.monochrome.android.data.db.dao.PlaylistDao
import tf.monochrome.android.data.db.dao.PlaylistTrackReplacement
import tf.monochrome.android.data.db.entity.DownloadedTrackEntity
import tf.monochrome.android.data.db.entity.FavoriteAlbumEntity
import tf.monochrome.android.data.db.entity.FavoriteArtistEntity
import tf.monochrome.android.data.db.entity.FavoriteTrackEntity
import tf.monochrome.android.data.db.entity.HistoryTrackEntity
import tf.monochrome.android.data.db.entity.PlayEventEntity
import tf.monochrome.android.data.db.entity.PlaylistTrackEntity
import tf.monochrome.android.data.db.entity.UserPlaylistEntity
import tf.monochrome.android.data.device.DeviceRegistry
import tf.monochrome.android.data.sync.SupabaseSyncRepository
import tf.monochrome.android.data.sync.SyncKind
import tf.monochrome.android.data.sync.SyncOp
import tf.monochrome.android.data.sync.playlistTrackKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tf.monochrome.android.data.api.QobuzIdRegistry
import tf.monochrome.android.domain.model.Album
import tf.monochrome.android.domain.model.Artist
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.player.PlaySessionManager
import tf.monochrome.android.player.UnifiedTrackRegistry
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LibraryRepository @Inject constructor(
    private val favoriteDao: FavoriteDao,
    private val historyDao: HistoryDao,
    private val playEventDao: PlayEventDao,
    private val playlistDao: PlaylistDao,
    private val downloadDao: DownloadDao,
    private val supabaseSync: SupabaseSyncRepository,
    private val deviceRegistry: DeviceRegistry,
    private val playSessionManager: PlaySessionManager,
    private val unifiedTrackRegistry: UnifiedTrackRegistry,
    private val qobuzIdRegistry: QobuzIdRegistry,
    private val preferences: tf.monochrome.android.data.preferences.PreferencesManager,
    private val downloadManager: tf.monochrome.android.data.downloads.DownloadManager,
    private val localTrackLocator: tf.monochrome.android.player.LocalTrackLocator,
    private val subsonic: tf.monochrome.android.data.subsonic.SubsonicRepository,
) {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // ignoreUnknownKeys lets older serialized rows survive forward-compatible
    // schema changes to UnifiedTrack / PlaybackSource.
    private val historyJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    // --- Favorites ---

    fun getFavoriteTracks(): Flow<List<Track>> = favoriteDao.getFavoriteTracks().map { entities ->
        entities.map { rememberSource(it.id, it.source); it.toDomain() }
    }

    fun getFavoriteAlbums(): Flow<List<Album>> = favoriteDao.getFavoriteAlbums().map { entities ->
        entities.map { it.toDomain() }
    }

    fun getFavoriteArtists(): Flow<List<Artist>> = favoriteDao.getFavoriteArtists().map { entities ->
        entities.map { it.toDomain() }
    }

    // Every library edit below is written to Room first and then queued for
    // the cloud with supabaseSync.queueChange, which holds it until Supabase
    // accepts it. Before, none of these reached the cloud except through the
    // manual Sync button, and deletes never did — so the launch-time pull
    // brought unliked songs and deleted playlists straight back.

    /**
     * Teaches this device's registry a saved song's service, so a row synced
     * from another device (or kept from before a reinstall) plays from where
     * it came from instead of falling through to TIDAL.
     */
    private fun rememberSource(id: Long, source: String?) {
        when (source) {
            TrackSource.QOBUZ -> qobuzIdRegistry.registerTrack(id)
            TrackSource.DEEZER -> qobuzIdRegistry.registerDeezerTrack(id)
            TrackSource.RETIRED -> qobuzIdRegistry.registerRetiredTrack(id)
            TrackSource.YOUTUBE, TrackSource.SOUNDCLOUD -> unifiedTrackRegistry.markScxytHash(id)
            TrackSource.LOCAL -> unifiedTrackRegistry.markLocalHash(id)
        }
    }

    /**
     * The service [track]'s id belongs to, kept with a liked or playlisted
     * song (FavoriteTrackEntity.source): Qobuz, Deezer and TIDAL ids
     * are plain numbers in overlapping ranges, and the registry that tells
     * them apart lives on this device only, so a fresh install or the website
     * would otherwise read every one as TIDAL's. What the queued track plays
     * from says it outright; a bare Track falls back to the registry, as
     * toUnifiedTrackAuto does.
     */
    private fun sourceOf(track: Track): String = when (val source = unifiedTrackRegistry[track.id]?.source) {
        is PlaybackSource.LocalFile -> TrackSource.LOCAL
        is PlaybackSource.QobuzCached -> TrackSource.QOBUZ
        is PlaybackSource.DeezerPreview -> TrackSource.DEEZER
        is PlaybackSource.Retired -> TrackSource.RETIRED
        is PlaybackSource.Subsonic -> TrackSource.SUBSONIC
        // Its id is a hash: filed as TIDAL's, other devices would play whatever has that number there.
        is PlaybackSource.Scxyt ->
            if (tf.monochrome.android.data.scxyt.ScxytSource.ofId(source.mediaId) == tf.monochrome.android.data.scxyt.ScxytSource.SOUNDCLOUD) {
                TrackSource.SOUNDCLOUD
            } else {
                TrackSource.YOUTUBE
            }
        is PlaybackSource.HiFiApi -> TrackSource.TIDAL
        else -> when {
            track.deezerId != null || qobuzIdRegistry.isDeezerTrack(track.id) -> TrackSource.DEEZER
            qobuzIdRegistry.isRetiredTrack(track.id) -> TrackSource.RETIRED
            qobuzIdRegistry.isQobuzTrack(track.id) -> TrackSource.QOBUZ
            // A local file's id is a hash and its cover a file in the app's storage.
            track.id <= 0 || track.album?.cover?.startsWith("/") == true -> TrackSource.LOCAL
            else -> TrackSource.TIDAL
        }
    }

    /**
     * [sourceOf] for a song being liked or put in a playlist. A YouTube or
     * SoundCloud one is marked in the registry as reading the list would mark
     * it, which keeps its entry for good from now: the saved row holds only
     * the hash, and the entry is how this run plays it.
     */
    private fun savedSourceOf(track: Track): String = sourceOf(track).also {
        if (it == TrackSource.YOUTUBE || it == TrackSource.SOUNDCLOUD) unifiedTrackRegistry.markScxytHash(track.id)
    }

    suspend fun toggleFavoriteTrack(track: Track) {
        if (favoriteDao.isFavoriteTrack(track.id)) {
            favoriteDao.deleteFavoriteTrack(track.id)
            supabaseSync.queueChange(SyncKind.FAVORITE_TRACK, track.id.toString(), SyncOp.DELETE)
            starOnServer(track.id, starred = false)
        } else {
            favoriteDao.insertFavoriteTrack(track.toFavoriteEntity().copy(source = savedSourceOf(track)))
            supabaseSync.queueChange(SyncKind.FAVORITE_TRACK, track.id.toString(), SyncOp.UPSERT)
            autoDownloadOnLike(track)
            starOnServer(track.id, starred = true)
        }
    }

    /**
     * A song on the listener's own server is starred there when liked here,
     * and unstarred when unliked, so the server and its other clients agree.
     * Detached, like [autoDownloadOnLike]: the like never waits on the server.
     */
    private fun starOnServer(trackId: Long, starred: Boolean) {
        val songId = (unifiedTrackRegistry[trackId]?.source as? PlaybackSource.Subsonic)?.songId ?: return
        syncScope.launch { subsonic.setStarred(songId, starred) }
    }

    /**
     * "Automatically download liked songs": queue this song if the setting is
     * on and it isn't already on the device.
     *
     * Hangs off the like itself rather than off the setting, which is the whole
     * safety property — the toggle never looks at songs liked before it was
     * switched on, so flipping it can't enqueue a whole Liked Songs library's
     * worth of workers in one go. Downloads then arrive at the rate the user
     * actually likes things.
     *
     * Runs detached and swallows its own failures: liking a song must succeed
     * even when the download can't be queued.
     */
    private fun autoDownloadOnLike(track: Track) {
        syncScope.launch {
            runCatching {
                if (!preferences.autoDownloadLikedSongs.first()) return@launch
                if (downloadDao.isDownloaded(track.id)) return@launch
                // Already playable from disk — a scanned library file, a previous
                // download under another catalogue's id — so there's nothing to fetch.
                if (unifiedTrackRegistry[track.id]?.source is PlaybackSource.LocalFile) return@launch
                val onDisk = localTrackLocator.findLocalSource(
                    title = track.title,
                    artist = track.displayArtist,
                    albumTitle = track.album?.title,
                    durationSeconds = track.duration,
                    catalogTrackId = track.id,
                )
                if (onDisk != null) return@launch
                downloadManager.downloadTrack(track)
            }
        }
    }

    /** Explicit bulk unlike (idempotent — no toggle race on already-removed ids). */
    suspend fun removeFavoriteTracks(trackIds: Collection<Long>) {
        trackIds.forEach {
            favoriteDao.deleteFavoriteTrack(it)
            supabaseSync.queueChange(SyncKind.FAVORITE_TRACK, it.toString(), SyncOp.DELETE)
            starOnServer(it, starred = false)
        }
    }

    fun isFavoriteTrack(trackId: Long): Flow<Boolean> = favoriteDao.isFavoriteTrackFlow(trackId)
    fun isFavoriteAlbum(albumId: Long): Flow<Boolean> = favoriteDao.isFavoriteAlbumFlow(albumId)
    fun isFavoriteArtist(artistId: Long): Flow<Boolean> = favoriteDao.isFavoriteArtistFlow(artistId)

    // --- History ---

    internal fun discoverPlays() = playEventDao.discoverPlays()

    /** Never infer the route of a local or remote replay from a bare number. */
    internal fun discoverReplays(): Flow<List<UnifiedTrack>> = historyDao.getHistory(80).map { rows ->
        rows.mapNotNull { row ->
            row.unifiedJson?.let { json ->
                runCatching { historyJson.decodeFromString<UnifiedTrack>(json) }.getOrNull()
                    ?.takeIf { it.legacyId == row.id }
            }
        }
    }

    fun getHistory(): Flow<List<Track>> = historyDao.getHistory().map { entities ->
        entities.map { row ->
            // Re-hydrate the in-memory routing registries so a tap on a
            // Recently-Played row after process death plays the same source it
            // was added under (Qobuz/local/collection) instead of falling
            // through to TIDAL with a wrong id.
            row.unifiedJson?.let { json ->
                runCatching { historyJson.decodeFromString<UnifiedTrack>(json) }
                    .getOrNull()
                    ?.let { unified ->
                        unifiedTrackRegistry.put(row.id, unified)
                        if (unified.source is PlaybackSource.QobuzCached) {
                            qobuzIdRegistry.registerTrack(row.id)
                        }
                    }
            }
            row.toDomain()
        }
    }

    /** [track] started: Recently Played shows it, even if it is then skipped. */
    suspend fun addToHistory(track: Track, unified: UnifiedTrack? = null) {
        val historyRow = track.toHistoryEntity().copy(
            unifiedJson = unified?.let {
                runCatching { historyJson.encodeToString(it) }.getOrNull()
            }
        )
        historyDao.addToHistory(historyRow)
    }

    /**
     * What the player has to say about plays, handled one at a time and in
     * order, on a scope that outlives the playback service.
     */
    private val playLog = Channel<suspend () -> Unit>(Channel.UNLIMITED).also { log ->
        syncScope.launch {
            for (entry in log) {
                try {
                    entry()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.e("PlaySession", "play not recorded: ${e.message}")
                }
            }
        }
    }

    /** One play in the stats, from being heard long enough to count until it is over. */
    inner class RecordedPlay internal constructor(private val track: Track, private val unified: UnifiedTrack?) {
        private var rowId: Long? = null

        internal suspend fun insert(event: PlayEventEntity) {
            val id = playEventDao.insert(event)
            rowId = id
            supabaseSync.playUnderWay = id
            // One song closer to the tip bar. Counted here rather than in the
            // service because this is the app's own definition of "a track
            // was played".
            preferences.recordPlayTowardsDonatePrompt()
        }

        /** [seconds] of it heard so far. */
        fun heard(seconds: Int) {
            playLog.trySend { rowId?.let { playEventDao.setHeard(it, seconds) } }
        }

        /** It is over, with [seconds] heard, and goes to the cloud: a no-op when signed out. */
        fun finish(seconds: Int) {
            playLog.trySend {
                rowId?.let { id ->
                    playEventDao.setHeard(id, seconds)
                    if (supabaseSync.playUnderWay == id) supabaseSync.playUnderWay = null
                    syncScope.launch { supabaseSync.pushFinishedPlay(id) { push(it) } }
                }
            }
        }

        private suspend fun push(event: PlayEventEntity): Long? {
            // A YouTube or SoundCloud song's id is a hash, not TIDAL's: it is
            // kept in the catalogue the way a file's is, by its tags.
            val sourceType = track.cloudSourceType(event.source == "local" || unified?.source is PlaybackSource.Scxyt)
            return supabaseSync.pushPlayEvent(
                event = event,
                sessionId = playSessionManager.sessionFor(event.playedAt),
                deviceId = deviceRegistry.snapshotRemoteId(),
                sourceType = sourceType,
                sourceRef = track.cloudSourceRef(sourceType),
            )
        }
    }

    /**
     * [track], started at [startedAtMs], has been heard long enough to be a
     * play: it goes into the stats now, and says how much was heard as it goes
     * on. It used to go in when the song started, with the song's whole
     * length, so skipping through a queue added minutes of listening a tap.
     */
    fun recordPlay(track: Track, unified: UnifiedTrack?, startedAtMs: Long, heardSeconds: Int): RecordedPlay {
        val play = RecordedPlay(track, unified)
        val event = track.toPlayEventEntity(isLocalPlay(track.id, unified?.source))
            .copy(playedAt = startedAtMs, heardSeconds = heardSeconds)
        playLog.trySend { play.insert(event) }
        return play
    }

    suspend fun clearHistory() {
        historyDao.clearHistory()
        playEventDao.clearAll()
    }

    /** Remove individual entries from listening history (play-event stats are kept). */
    suspend fun removeFromHistory(trackIds: Collection<Long>) {
        trackIds.forEach { historyDao.deleteByTrackId(it) }
    }

    // --- Play events / stats ---

    suspend fun getMostPlayed(limit: Int = 50): List<Track> {
        return historyDao.getMostPlayed(limit).map { it.toDomain() }
    }

    /**
     * Artist names the user has shown taste for, ordered by signal strength:
     * explicitly hearted artists first, then artists of hearted tracks, then
     * the most-played artists from history. De-duped case-insensitively and
     * capped at [limit]. Used to seed the personalized discovery feed; names
     * (not ids) keep the downstream Qobuz lookups in one namespace.
     */
    suspend fun getSeedArtistNames(limit: Int = 6): List<String> {
        val favArtists = favoriteDao.getFavoriteArtistsSnapshot().map { it.name }
        val favTrackArtists = favoriteDao.getFavoriteTracksSnapshot().map { it.artistName }
        val historyArtists = historyDao.getTopArtists(limit).first().map { it.name }
        return (favArtists + favTrackArtists + historyArtists)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .take(limit)
    }

    // --- Playlists ---

    fun getAllPlaylists(): Flow<List<UserPlaylistEntity>> = playlistDao.getAllPlaylists()

    suspend fun createPlaylist(name: String, description: String? = null): String {
        val id = UUID.randomUUID().toString()
        playlistDao.insertPlaylist(
            UserPlaylistEntity(
                id = id,
                name = name,
                description = description
            )
        )
        supabaseSync.queueChange(SyncKind.PLAYLIST, id, SyncOp.UPSERT)
        return id
    }

    suspend fun updatePlaylist(playlistId: String, name: String, description: String?, isPublic: Boolean = false) {
        playlistDao.getPlaylist(playlistId)?.let { playlist ->
            playlistDao.updatePlaylist(
                playlist.copy(
                    name = name,
                    description = description,
                    isPublic = isPublic,
                    updatedAt = System.currentTimeMillis()
                )
            )
            supabaseSync.queueChange(SyncKind.PLAYLIST, playlistId, SyncOp.UPSERT)
        }
    }

    suspend fun deletePlaylist(playlistId: String) {
        playlistDao.deletePlaylist(playlistId)
        supabaseSync.queueChange(SyncKind.PLAYLIST, playlistId, SyncOp.DELETE)
    }

    fun getPlaylistTracks(playlistId: String): Flow<List<Track>> {
        return playlistDao.getPlaylistTracks(playlistId).map { entities ->
            entities.map { rememberSource(it.trackId, it.source); it.toDomain() }
        }
    }

    suspend fun addTrackToPlaylist(playlistId: String, track: Track) {
        playlistDao.addTrackToPlaylist(playlistId, track.toPlaylistTrackEntity(playlistId).copy(source = savedSourceOf(track)))
        supabaseSync.queueChange(SyncKind.PLAYLIST_TRACK, playlistTrackKey(playlistId, track.id), SyncOp.UPSERT)
    }

    /**
     * [addTrackToPlaylist] for many songs at once (an imported playlist):
     * one write to the database and one to the sync queue, where a song at a
     * time is one of each per song. Returns how many were added; a song
     * already in the playlist is not added twice.
     *
     * [source] is the [TrackSource] of every one of them, for a caller that
     * knows it (an M3U's songs are all local files); null works it out song
     * by song, as [addTrackToPlaylist] does.
     */
    suspend fun addTracksToPlaylist(playlistId: String, tracks: List<Track>, source: String? = null): Int {
        val added = playlistDao.addTracksToPlaylist(
            playlistId,
            tracks.map { it.toPlaylistTrackEntity(playlistId).copy(source = source ?: savedSourceOf(it)) },
        )
        supabaseSync.queueChanges(SyncKind.PLAYLIST_TRACK, added.map { playlistTrackKey(playlistId, it) }, SyncOp.UPSERT)
        return added.size
    }

    suspend fun removeTrackFromPlaylist(playlistId: String, trackId: Long) {
        playlistDao.removeTrackFromPlaylist(playlistId, trackId)
        supabaseSync.queueChange(SyncKind.PLAYLIST_TRACK, playlistTrackKey(playlistId, trackId), SyncOp.DELETE)
    }

    /**
     * Puts the playlist in the order of [orderedTrackIds] (see
     * [PlaylistDao.reorderTracks]). Every row that moved is queued, since a
     * row's position travels with the row; one flush sends them all.
     */
    suspend fun reorderPlaylist(playlistId: String, orderedTrackIds: List<Long>) {
        val moved = playlistDao.reorderTracks(playlistId, orderedTrackIds)
        supabaseSync.queueChanges(SyncKind.PLAYLIST_TRACK, moved.map { playlistTrackKey(playlistId, it) }, SyncOp.UPSERT)
    }

    /** The playlist's rows as stored, in order — ids, positions and all. */
    suspend fun getPlaylistTrackRows(playlistId: String): List<PlaylistTrackEntity> =
        playlistDao.getPlaylistTracksSnapshot(playlistId)

    /**
     * Swaps the row [oldTrackId] for [replacement] in place (see
     * [PlaylistDao.replacePlaylistTrack]). Both keys are queued: the old one's
     * delete, so no pull brings the wrong id back, and the new one's upsert.
     */
    suspend fun replacePlaylistTrack(
        playlistId: String,
        oldTrackId: Long,
        replacement: Track,
    ): PlaylistTrackReplacement {
        val outcome = playlistDao.replacePlaylistTrack(
            playlistId, oldTrackId, replacement.toPlaylistTrackEntity(playlistId).copy(source = savedSourceOf(replacement))
        )
        if (outcome == PlaylistTrackReplacement.REPLACED || outcome == PlaylistTrackReplacement.MERGED) {
            supabaseSync.queueChange(SyncKind.PLAYLIST_TRACK, playlistTrackKey(playlistId, oldTrackId), SyncOp.DELETE)
        }
        if (outcome == PlaylistTrackReplacement.REPLACED) {
            supabaseSync.queueChange(SyncKind.PLAYLIST_TRACK, playlistTrackKey(playlistId, replacement.id), SyncOp.UPSERT)
        }
        return outcome
    }

    // --- Downloads ---

    fun getDownloadedTracks(): Flow<List<DownloadedTrackEntity>> = downloadDao.getDownloadedTracks()

    suspend fun isDownloaded(trackId: Long): Boolean = downloadDao.isDownloaded(trackId)

    fun isDownloadedFlow(trackId: Long): Flow<Boolean> = downloadDao.isDownloadedFlow(trackId)

    suspend fun getDownloadedTrack(trackId: Long): DownloadedTrackEntity? =
        downloadDao.getDownloadedTrack(trackId)

    fun getTotalDownloadSize(): Flow<Long?> = downloadDao.getTotalDownloadSize()
}

// --- Entity <-> Domain conversion ---

private fun FavoriteTrackEntity.toDomain() = Track(
    id = id,
    title = title,
    duration = duration,
    artist = Artist(id = artistId ?: 0, name = artistName),
    album = albumId?.let { Album(id = it, title = albumTitle ?: "", cover = albumCover) },
    audioQuality = audioQuality,
    explicit = explicit,
    trackNumber = trackNumber,
    deezerId = id.takeIf { source == TrackSource.DEEZER },
)

private fun FavoriteAlbumEntity.toDomain() = Album(
    id = id,
    title = title,
    artist = Artist(id = artistId ?: 0, name = artistName),
    cover = cover,
    numberOfTracks = numberOfTracks,
    releaseDate = releaseDate,
    type = type
)

private fun FavoriteArtistEntity.toDomain() = Artist(
    id = id,
    name = name,
    picture = picture
)

private fun HistoryTrackEntity.toDomain() = Track(
    id = id,
    title = title,
    duration = duration,
    artist = Artist(id = artistId ?: 0, name = artistName),
    album = albumId?.let { Album(id = it, title = albumTitle ?: "", cover = albumCover) },
    audioQuality = audioQuality
)

private fun PlaylistTrackEntity.toDomain() = Track(
    id = trackId,
    title = title,
    duration = duration,
    artist = Artist(id = 0, name = artistName),
    album = albumId?.let { Album(id = it, title = albumTitle ?: "", cover = albumCover) },
    deezerId = trackId.takeIf { source == TrackSource.DEEZER },
)

private fun Track.toFavoriteEntity() = FavoriteTrackEntity(
    id = id,
    title = title,
    duration = duration,
    artistId = artist?.id,
    artistName = displayArtist,
    albumId = album?.id,
    albumTitle = album?.title,
    albumCover = album?.cover,
    audioQuality = audioQuality,
    explicit = explicit,
    trackNumber = trackNumber
)

private fun Album.toFavoriteEntity() = FavoriteAlbumEntity(
    id = id,
    title = title,
    artistId = artist?.id,
    artistName = displayArtist,
    cover = cover,
    numberOfTracks = numberOfTracks,
    releaseDate = releaseDate,
    type = type
)

private fun Artist.toFavoriteEntity() = FavoriteArtistEntity(
    id = id,
    name = name,
    picture = picture
)

private fun Track.toHistoryEntity() = HistoryTrackEntity(
    id = id,
    title = title,
    duration = duration,
    artistId = artist?.id,
    artistName = displayArtist,
    albumId = album?.id,
    albumTitle = album?.title,
    albumCover = album?.cover,
    audioQuality = audioQuality
)

/**
 * Whether a play is of a file in the local library: what the queued track
 * says it plays from. A local file is always queued with its [UnifiedTrack],
 * so a track without one is a catalogue stream, and the old rule (positive
 * ids are the catalogue's) stands for it. The id alone can't tell a local
 * file: its id is the hash of "local_<n>", positive about half the time.
 */
internal fun isLocalPlay(trackId: Long, source: PlaybackSource?): Boolean =
    if (source == null) trackId <= 0 else source is PlaybackSource.LocalFile

/**
 * A play as the stats keep it. A local file's play says so ("local"); a stream
 * leaves the source empty, as before, since which service it came from is not
 * known here (see StatsReport's sourceOf).
 */
private fun Track.toPlayEventEntity(local: Boolean) = PlayEventEntity(
    trackId = id,
    title = title,
    duration = duration,
    artistId = artist?.id,
    artistName = displayArtist,
    albumId = album?.id,
    albumTitle = album?.title,
    albumCover = album?.cover,
    audioQuality = audioQuality,
    source = if (local) "local" else null,
    playedAt = System.currentTimeMillis()
)

private fun Track.toPlaylistTrackEntity(playlistId: String) = PlaylistTrackEntity(
    playlistId = playlistId,
    trackId = id,
    title = title,
    duration = duration,
    artistName = displayArtist,
    albumId = album?.id,
    albumTitle = album?.title,
    albumCover = album?.cover
)

/**
 * Best-effort mapping from a Track to the canonical-catalog `source` tag
 * used by `public.catalog_track_sources`. A local file is "local", whatever
 * its id ([isLocalPlay]: a local id is a hash, often positive, and was filed
 * as a TIDAL track). Otherwise positive `id` values come from the HiFi (TIDAL)
 * backend. Collection-direct playback uses its own repository path (not this
 * one).
 */
private fun Track.cloudSourceType(local: Boolean): String = if (!local && id > 0) "tidal" else "local"

/**
 * Stable per-source identifier for catalog upsert. Must be deterministic
 * so the same physical track always resolves to the same catalog_tracks.id.
 */
private fun Track.cloudSourceRef(sourceType: String): String = when (sourceType) {
    "tidal" -> id.toString()
    else -> sha1("local:${artist?.id ?: 0}:${album?.id ?: 0}:$title:$duration")
}

private fun sha1(input: String): String {
    val bytes = MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
    return bytes.joinToString("") { "%02x".format(it) }
}

/** The values of FavoriteTrackEntity.source and PlaylistTrackEntity.source, as synced. */
object TrackSource {
    const val TIDAL = "tidal"
    const val QOBUZ = "qobuz"
    const val DEEZER = "deezer"
    // A service the app no longer has, under the name older builds saved: a
    // row with it plays only from a downloaded copy (QobuzIdRegistry.registerRetiredTrack).
    const val RETIRED = "apple"
    const val SUBSONIC = "subsonic"
    const val YOUTUBE = "youtube"
    const val SOUNDCLOUD = "soundcloud"
    const val LOCAL = "local"
}
