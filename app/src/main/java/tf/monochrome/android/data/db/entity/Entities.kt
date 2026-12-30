package tf.monochrome.android.data.db.entity

import androidx.room.DatabaseView
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "favorite_tracks")
data class FavoriteTrackEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val duration: Int = 0,
    val artistId: Long? = null,
    val artistName: String = "",
    val albumId: Long? = null,
    val albumTitle: String? = null,
    val albumCover: String? = null,
    val audioQuality: String? = null,
    val explicit: Boolean = false,
    val trackNumber: Int? = null,
    val addedAt: Long = System.currentTimeMillis(),
    /**
     * The service [id] belongs to: "tidal", "qobuz", "deezer", or a service
     * the app no longer has (TrackSource). Their ids are plain numbers in
     * overlapping ranges, so
     * the id alone does not say; null for a row saved before this was kept.
     */
    val source: String? = null,
)

@Serializable
@Entity(tableName = "favorite_albums")
data class FavoriteAlbumEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val artistId: Long? = null,
    val artistName: String = "",
    val cover: String? = null,
    val numberOfTracks: Int? = null,
    val releaseDate: String? = null,
    val type: String? = null,
    val addedAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "favorite_artists")
data class FavoriteArtistEntity(
    @PrimaryKey val id: Long,
    val name: String,
    val picture: String? = null,
    val addedAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "history_tracks",
    indices = [Index("playedAt")]
)
data class HistoryTrackEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val duration: Int = 0,
    val artistId: Long? = null,
    val artistName: String = "",
    val albumId: Long? = null,
    val albumTitle: String? = null,
    val albumCover: String? = null,
    val audioQuality: String? = null,
    val playedAt: Long = System.currentTimeMillis(),
    // Source-routing hint: when present, on read we register the original
    // UnifiedTrack back into the in-memory registries so re-resolution after
    // process death doesn't fall back to TIDAL with a Qobuz id / file-path
    // hash and fetch the wrong song. Null for legacy rows + plain TIDAL.
    val unifiedJson: String? = null,
)

/**
 * Per-play scrobble log. Unlike [HistoryTrackEntity] (which holds one row per track),
 * this table records one row per playback so we can compute listening statistics over time.
 */
@Entity(
    tableName = "play_events",
    indices = [
        Index("trackId"),
        Index("playedAt"),
        Index(value = ["cloudRowId"], unique = true)
    ]
)
data class PlayEventEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val trackId: Long,
    val title: String,
    val duration: Int = 0,
    val artistId: Long? = null,
    val artistName: String = "",
    val albumId: Long? = null,
    val albumTitle: String? = null,
    val albumCover: String? = null,
    val audioQuality: String? = null,
    val source: String? = null,
    val playedAt: Long = System.currentTimeMillis(),
    /** Supabase play_events.id for rows pulled from / pushed to cloud. */
    val cloudRowId: Long? = null,
    /**
     * Seconds of the song actually heard, or null for a play recorded before
     * this was kept that nothing shows was cut short. [duration] is the
     * song's length, whatever was heard of it.
     */
    val heardSeconds: Int? = null,
)

/**
 * The plays the stats count, and how long each was listened to. Read this, not
 * `play_events`, for anything a listener is shown.
 *
 * A play counts once half the song or four minutes of it was heard, the rule
 * ScrobbleTracker holds new plays to before they are written. Older plays were
 * written the moment a song started, so a skip is in the table as a play of the
 * whole song: PlayEventDao.measureOldPlays gives those what was heard, and they
 * are left out here.
 */
@DatabaseView(
    viewName = "counted_plays",
    value = "SELECT rowId, trackId, title, duration, COALESCE(heardSeconds, duration) AS listenedSeconds, " +
        "artistId, artistName, albumId, albumTitle, albumCover, audioQuality, source, playedAt FROM play_events " +
        "WHERE heardSeconds IS NULL OR duration <= 0 OR heardSeconds >= MIN(duration / 2, 240)",
)
data class CountedPlay(
    val rowId: Long,
    val trackId: Long,
    val title: String,
    val duration: Int,
    val listenedSeconds: Int,
    val artistId: Long?,
    val artistName: String,
    val albumId: Long?,
    val albumTitle: String?,
    val albumCover: String?,
    val audioQuality: String?,
    val source: String?,
    val playedAt: Long,
)

@Serializable
@Entity(tableName = "user_playlists")
data class UserPlaylistEntity(
    @PrimaryKey val id: String, // UUID
    val name: String,
    val description: String? = null,
    val coverTrackId: Long? = null,
    val isPublic: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackId"],
    foreignKeys = [
        ForeignKey(
            entity = UserPlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("playlistId"), Index("trackId")]
)
@Serializable
data class PlaylistTrackEntity(
    val playlistId: String,
    val trackId: Long,
    val title: String,
    val duration: Int = 0,
    val artistName: String = "",
    val albumId: Long? = null,
    val albumTitle: String? = null,
    val albumCover: String? = null,
    val position: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
    /** The service [trackId] belongs to, as on [FavoriteTrackEntity.source]. */
    val source: String? = null,
)

@Entity(
    tableName = "downloaded_tracks",
    indices = [Index("filePath")]
)
@Serializable
data class DownloadedTrackEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val duration: Int = 0,
    val artistName: String = "",
    val albumTitle: String? = null,
    val albumCover: String? = null,
    val filePath: String,
    val quality: String,
    val sizeBytes: Long = 0,
    val downloadedAt: Long = System.currentTimeMillis(),
    // Raw Qobuz release version string (e.g. "THX Spatial Audio version").
    val version: String? = null,
    // THX Spatial Audio release — survives offline so the badge persists.
    val isThxSpatialAudio: Boolean = false,
    // TIDAL's Dolby Atmos mix (E-AC-3 JOC) is what was downloaded, not stereo.
    val isDolbyAtmos: Boolean = false
)

@Entity(
    tableName = "cached_lyrics",
    indices = [Index("cachedAt")]
)
@Serializable
data class CachedLyricsEntity(
    @PrimaryKey val trackId: Long,
    val lyricsJson: String,
    val isSynced: Boolean = false,
    val cachedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "eq_presets",
    indices = [Index("id"), Index("isCustom"), Index("eqType")]
)
@Serializable
data class EqPresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val bandsJson: String = "[]",  // Serialized List<EqBand>
    // Right-channel bands for per-ear calibration; null = mono preset (the
    // left list drives both ears). Nullable so every pre-v11 row is a valid
    // mono preset with no data rewrite.
    val bandsRJson: String? = null,
    val preamp: Float = 0f,
    val targetId: String = "",
    val targetName: String = "",
    val isCustom: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val eqType: Int = 0,  // 0 = AutoEQ, 1 = Parametric
    // Serialized PresetHeadphone: the headphone and measured curves an AutoEQ
    // preset was fitted from. Null on rows from before v25 and on Parametric.
    val headphoneJson: String? = null,
)
