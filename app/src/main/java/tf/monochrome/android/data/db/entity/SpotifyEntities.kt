package tf.monochrome.android.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * What a Spotify sync brought in, kept beside the library it populates.
 *
 * The TrypT playlists a sync creates hold only matched songs — a playlist
 * row needs a catalogue number, and an unmatched Spotify song has none.
 * These tables hold the whole of what Spotify said, matched or not, so the
 * Library's Spotify section can show every song with its state instead of
 * the unmatched ones silently vanishing, and a re-sync can tell what is
 * new, what changed, and what Spotify no longer lists.
 *
 * Device-local on purpose: this is the listener's Spotify library mirrored
 * on their phone, never synced to the account backend.
 */

/** Whether a Spotify song was found in the TrypT catalogue. */
object SpotifyMatchState {
    /** Found, one clear twin: [SpotifyTrackEntity.catalogId] plays it. */
    const val ON_TRYPT = "on_trypt"
    /** Candidates exist but none is clearly the same recording. Never substituted. */
    const val AMBIGUOUS = "ambiguous"
    /** No candidate worth the name. */
    const val NOT_ON_TRYPT = "not_on_trypt"
    /** Synced, not yet matched (a sync stopped before matching finished). */
    const val PENDING = "pending"
}

@Entity(tableName = "spotify_tracks", indices = [Index("isrc"), Index("matchState")])
data class SpotifyTrackEntity(
    @PrimaryKey val spotifyId: String,
    val uri: String,
    val title: String,
    /** Artists joined with ", ", as rows show them. */
    val artists: String,
    val album: String,
    val albumId: String? = null,
    val durationMs: Long = 0,
    val explicit: Boolean = false,
    val isrc: String? = null,
    val imageUrl: String? = null,
    val isLocal: Boolean = false,
    /** When the listener liked it, for Liked Songs rows; else null. */
    val likedAt: String? = null,
    /** One of [SpotifyMatchState]. */
    val matchState: String = SpotifyMatchState.PENDING,
    /** The TrypT catalogue number it matched, when it matched. */
    val catalogId: Long? = null,
    /** Which catalogue [catalogId] belongs to ("qobuz", "tidal", …). */
    val catalogSource: String? = null,
    val lastSyncedAt: Long = 0,
    /** "sync" (login) or "import" (one-shot export file). */
    @ColumnInfo(defaultValue = "'sync'") val source: String = "sync",
)

@Entity(tableName = "spotify_playlists")
data class SpotifyPlaylistEntity(
    @PrimaryKey val spotifyId: String,
    val name: String,
    val description: String? = null,
    val ownerId: String? = null,
    val ownerName: String? = null,
    val isPublic: Boolean? = null,
    val collaborative: Boolean = false,
    /** Spotify's version stamp; an unchanged one skips the items read. */
    val snapshotId: String? = null,
    val totalTracks: Int = 0,
    val imageUrl: String? = null,
    /**
     * True when Spotify serves this playlist's name but not its songs —
     * followed and editorial playlists, since the Feb 2026 restriction.
     * Shown as such, never as an empty playlist.
     */
    val metadataOnly: Boolean = false,
    /** The TrypT playlist this syncs into, once created. */
    val tryptPlaylistId: String? = null,
    /**
     * Spotify no longer lists it. The TrypT playlist is kept — a sync never
     * deletes the listener's library — and this row says why it stopped
     * updating.
     */
    val archived: Boolean = false,
    val lastSyncedAt: Long = 0,
    /** "sync" (login) or "import" (one-shot export file). */
    @ColumnInfo(defaultValue = "'sync'") val source: String = "sync",
)

@Entity(
    tableName = "spotify_playlist_items",
    primaryKeys = ["playlistId", "position"],
    indices = [Index("playlistId"), Index("spotifyTrackId")],
)
data class SpotifyPlaylistItemEntity(
    val playlistId: String,
    val position: Int,
    val spotifyTrackId: String,
    val addedAt: String? = null,
)

/**
 * The surfaces that are lists of things rather than playlists: saved
 * albums, followed artists, top tracks/artists per range, recently
 * played. [kind] says which list; [position] is its order. Denormalised
 * name/subtitle so the Library section renders without joins.
 */
@Entity(
    tableName = "spotify_collections",
    primaryKeys = ["kind", "spotifyId"],
    indices = [Index("kind")],
)
data class SpotifyCollectionEntity(
    /** "saved_album", "followed_artist", "top_track_short", …, "recent". */
    val kind: String,
    val spotifyId: String,
    val name: String,
    val subtitle: String = "",
    val imageUrl: String? = null,
    val addedAt: String? = null,
    val position: Int = 0,
    /** One of [SpotifyMatchState], for rows that were matched. */
    val matchState: String = SpotifyMatchState.PENDING,
    val catalogId: Long? = null,
    val lastSyncedAt: Long = 0,
)

object SpotifyCollectionKind {
    const val SAVED_ALBUM = "saved_album"
    const val FOLLOWED_ARTIST = "followed_artist"
    const val RECENT = "recent"
    fun topTrack(range: String) = "top_track_$range"
    fun topArtist(range: String) = "top_artist_$range"
    val TOP_RANGES = listOf("short_term", "medium_term", "long_term")
}

/**
 * One one-shot import of a Spotify export file. The hash is the file's
 * SHA-256: picking the identical file again is recognised before anything
 * is written, and re-importing it is a no-op rather than a second copy.
 * There is deliberately no sync state here — an import happens once, and
 * a newer export is simply imported again, add-only.
 */
@Entity(tableName = "spotify_imports")
data class SpotifyImportEntity(
    @PrimaryKey val fileHash: String,
    val fileName: String,
    /** SpotifyImportFormat's name. */
    val format: String,
    val importedAt: Long,
    val likedSongs: Int = 0,
    val playlists: Int = 0,
    val playlistTracks: Int = 0,
    val savedAlbums: Int = 0,
    val followedArtists: Int = 0,
    val uniqueTracks: Int = 0,
    val matchedTracks: Int = 0,
    val ambiguousTracks: Int = 0,
    val unmatchedTracks: Int = 0,
    val skipped: Int = 0,
)
