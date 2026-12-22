package tf.monochrome.android.data.spotify

/** What the Spotify sync reads and keeps, in the app's own shapes. */

/** The connected Spotify account, as `/me` tells it. */
data class SpotifyAccount(
    val userId: String,
    val displayName: String? = null,
    val country: String? = null,
    /** "premium", "free", … — what Spotify says the account is. */
    val product: String? = null,
    val imageUrl: String? = null,
)

/** What PreferencesManager holds for Spotify, read once. */
data class SpotifySession(
    val clientId: String,
    val accessToken: String?,
    val refreshToken: String?,
    val accessExpiresAt: Long,
) {
    val isConnected: Boolean get() = !refreshToken.isNullOrBlank()
}

/** One Spotify track, with everything the library sync keeps of it. */
data class SpotifyTrackData(
    val spotifyId: String,
    val uri: String,
    val title: String,
    val artists: List<String>,
    val artistIds: List<String>,
    val album: String,
    val albumId: String?,
    val durationMs: Long,
    val explicit: Boolean,
    val isrc: String?,
    val imageUrl: String?,
    val isLocal: Boolean = false,
) {
    val artistLine: String get() = artists.joinToString(", ")
}

data class SpotifyPlaylistData(
    val spotifyId: String,
    val name: String,
    val description: String?,
    val ownerId: String?,
    val ownerName: String?,
    val isPublic: Boolean?,
    val collaborative: Boolean,
    val snapshotId: String?,
    val totalTracks: Int,
    val imageUrl: String?,
)

data class SpotifyAlbumData(
    val spotifyId: String,
    val name: String,
    val artists: List<String>,
    val releaseDate: String?,
    val totalTracks: Int?,
    val imageUrl: String?,
    val upc: String?,
)

data class SpotifyArtistData(
    val spotifyId: String,
    val name: String,
    val genres: List<String>,
    val imageUrl: String?,
)

/** A saved thing and when the listener saved it (Spotify's `added_at`). */
data class SpotifySaved<T>(val addedAt: String?, val item: T)

/** A playlist row: which track, where in the list, when it was added. */
data class SpotifyPlaylistItemData(
    val position: Int,
    val addedAt: String?,
    val track: SpotifyTrackData,
)
