package tf.monochrome.android.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import tf.monochrome.android.data.db.entity.SpotifyCollectionEntity
import tf.monochrome.android.data.db.entity.SpotifyImportEntity
import tf.monochrome.android.data.db.entity.SpotifyPlaylistEntity
import tf.monochrome.android.data.db.entity.SpotifyPlaylistItemEntity
import tf.monochrome.android.data.db.entity.SpotifyTrackEntity

/** The Spotify sync's store; see SpotifyEntities for what each table holds. */
@Dao
interface SpotifyDao {

    // --- Tracks ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracks(tracks: List<SpotifyTrackEntity>)

    @Query("SELECT * FROM spotify_tracks WHERE spotifyId IN (:ids)")
    suspend fun tracksById(ids: List<String>): List<SpotifyTrackEntity>

    @Query("SELECT * FROM spotify_tracks WHERE matchState != 'on_trypt'")
    suspend fun unmatchedTracks(): List<SpotifyTrackEntity>

    @Query("SELECT matchState AS kind, COUNT(*) AS n FROM spotify_tracks GROUP BY matchState")
    suspend fun matchStateCounts(): List<SpotifyKindCount>

    @Query("SELECT COUNT(*) FROM spotify_tracks")
    suspend fun trackCountOnce(): Int

    @Query(
        "UPDATE spotify_tracks SET matchState = :state, catalogId = :catalogId, " +
            "catalogSource = :catalogSource WHERE spotifyId = :spotifyId",
    )
    suspend fun setTrackMatch(spotifyId: String, state: String, catalogId: Long?, catalogSource: String?)

    @Query("SELECT COUNT(*) FROM spotify_tracks")
    fun trackCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM spotify_tracks WHERE matchState = 'on_trypt'")
    fun matchedTrackCount(): Flow<Int>

    @Query("SELECT * FROM spotify_tracks WHERE likedAt IS NOT NULL ORDER BY likedAt DESC")
    fun likedTracks(): Flow<List<SpotifyTrackEntity>>

    // --- Playlists ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylists(playlists: List<SpotifyPlaylistEntity>)

    @Query("SELECT * FROM spotify_playlists WHERE archived = 0 AND spotifyId != 'spotify:liked-songs' ORDER BY name COLLATE NOCASE")
    fun playlists(): Flow<List<SpotifyPlaylistEntity>>

    @Query("SELECT * FROM spotify_playlists")
    suspend fun allPlaylists(): List<SpotifyPlaylistEntity>

    @Query("UPDATE spotify_playlists SET snapshotId = :snapshot WHERE spotifyId = :id")
    suspend fun markSnapshot(id: String, snapshot: String?)

    @Query("UPDATE spotify_playlists SET archived = 1 WHERE source = 'sync' AND spotifyId IN (:ids)")
    suspend fun archivePlaylists(ids: List<String>)

    @Query("SELECT COUNT(*) FROM spotify_playlists WHERE archived = 0 AND spotifyId != 'spotify:liked-songs'")
    fun playlistCount(): Flow<Int>

    // --- Playlist items ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylistItems(items: List<SpotifyPlaylistItemEntity>)

    @Query("DELETE FROM spotify_playlist_items WHERE playlistId = :playlistId")
    suspend fun clearPlaylistItems(playlistId: String)

    /** Replaces one playlist's rows whole: its order is Spotify's to say. */
    @Transaction
    suspend fun replacePlaylistItems(playlistId: String, items: List<SpotifyPlaylistItemEntity>) {
        clearPlaylistItems(playlistId)
        if (items.isNotEmpty()) upsertPlaylistItems(items)
    }

    @Query(
        "SELECT t.* FROM spotify_playlist_items i " +
            "JOIN spotify_tracks t ON t.spotifyId = i.spotifyTrackId " +
            "WHERE i.playlistId = :playlistId ORDER BY i.position",
    )
    fun playlistTracks(playlistId: String): Flow<List<SpotifyTrackEntity>>

    @Query(
        "SELECT t.* FROM spotify_playlist_items i " +
            "JOIN spotify_tracks t ON t.spotifyId = i.spotifyTrackId " +
            "WHERE i.playlistId = :playlistId ORDER BY i.position",
    )
    suspend fun playlistTracksOnce(playlistId: String): List<SpotifyTrackEntity>

    // --- Collections (albums, artists, top, recent) ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCollection(items: List<SpotifyCollectionEntity>)

    @Query("DELETE FROM spotify_collections WHERE kind = :kind")
    suspend fun clearCollection(kind: String)

    @Transaction
    suspend fun replaceCollection(kind: String, items: List<SpotifyCollectionEntity>) {
        clearCollection(kind)
        if (items.isNotEmpty()) upsertCollection(items)
    }

    @Query("SELECT * FROM spotify_collections WHERE kind = :kind ORDER BY position")
    fun collection(kind: String): Flow<List<SpotifyCollectionEntity>>

    @Query("SELECT * FROM spotify_collections WHERE kind = :kind ORDER BY position")
    suspend fun collectionOnce(kind: String): List<SpotifyCollectionEntity>

    @Query(
        "UPDATE spotify_collections SET matchState = :state, catalogId = :catalogId " +
            "WHERE kind = :kind AND spotifyId = :spotifyId",
    )
    suspend fun setCollectionMatch(kind: String, spotifyId: String, state: String, catalogId: Long?)

    // --- One-shot imports ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun recordImport(record: SpotifyImportEntity)

    @Query("SELECT * FROM spotify_imports WHERE fileHash = :hash")
    suspend fun importByHash(hash: String): SpotifyImportEntity?

    @Query("SELECT * FROM spotify_imports ORDER BY importedAt DESC LIMIT 1")
    fun lastImport(): Flow<SpotifyImportEntity?>

    @Query("SELECT kind, COUNT(*) AS n FROM spotify_collections GROUP BY kind")
    fun collectionCounts(): Flow<List<SpotifyKindCount>>

    /** Disconnect-and-forget: every synced row goes. Playlists already made stay. */
    @Transaction
    suspend fun clearAll() {
        clearTracks()
        clearPlaylists()
        clearItems()
        clearCollections()
        clearImports()
    }

    @Query("DELETE FROM spotify_tracks")
    suspend fun clearTracks()

    @Query("DELETE FROM spotify_playlists")
    suspend fun clearPlaylists()

    @Query("DELETE FROM spotify_playlist_items")
    suspend fun clearItems()

    @Query("DELETE FROM spotify_collections")
    suspend fun clearCollections()

    @Query("DELETE FROM spotify_imports")
    suspend fun clearImports()
}

data class SpotifyKindCount(val kind: String, val n: Int)
