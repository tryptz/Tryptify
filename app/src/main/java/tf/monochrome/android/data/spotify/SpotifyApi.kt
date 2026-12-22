package tf.monochrome.android.data.spotify

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.parameters
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import tf.monochrome.android.data.preferences.PreferencesManager
import javax.inject.Inject
import javax.inject.Singleton

/** Spotify refused, in words the listener can act on ([SpotifyOAuth.explain]). */
class SpotifyApiException(val status: Int, message: String) : Exception(message)

/**
 * Spotify's Web API, read-only, with the listener's own token.
 *
 * Every list is read to its last page: a library sync that stops at page
 * one is a library with the rest missing and nothing saying so. A 429 waits
 * what `Retry-After` says and tries again; a 401 refreshes the access token
 * once and retries, because a sync of a big library outlives the hour an
 * access token is good for. Tokens are traded and refreshed here and stored
 * sealed by [PreferencesManager]; nothing in this file logs one.
 */
@Singleton
class SpotifyApi @Inject constructor(
    private val httpClient: HttpClient,
    private val json: Json,
    private val preferences: PreferencesManager,
) {

    // --- Tokens ---

    /** Trades the redirect's code for tokens and stores them. */
    suspend fun exchangeCode(code: String, verifier: String) {
        val clientId = preferences.spotifySession().clientId
        val response = httpClient.submitForm(
            url = SpotifyOAuth.TOKEN_URL,
            formParameters = parameters {
                append("grant_type", "authorization_code")
                append("code", code)
                append("redirect_uri", SpotifyOAuth.REDIRECT_URI)
                append("client_id", clientId)
                append("code_verifier", verifier)
            },
        )
        storeTokens(response)
    }

    /** A fresh access token from the refresh token; false when Spotify refuses. */
    suspend fun refresh(): Boolean {
        val session = preferences.spotifySession()
        val refreshToken = session.refreshToken ?: return false
        val response = httpClient.submitForm(
            url = SpotifyOAuth.TOKEN_URL,
            formParameters = parameters {
                append("grant_type", "refresh_token")
                append("refresh_token", refreshToken)
                append("client_id", session.clientId)
            },
        )
        return runCatching { storeTokens(response) }.isSuccess
    }

    private suspend fun storeTokens(response: HttpResponse) {
        val body = response.bodyAsText()
        if (response.status.value !in 200..299) {
            throw SpotifyApiException(
                response.status.value,
                SpotifyOAuth.explain(response.status.value, body),
            )
        }
        val root = json.parseToJsonElement(body) as? JsonObject
            ?: throw SpotifyApiException(response.status.value, "Spotify's sign-in answer couldn't be read.")
        val access = root.string("access_token")
            ?: throw SpotifyApiException(response.status.value, "Spotify sent no access token back.")
        val expiresIn = root["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
        preferences.setSpotifyTokens(
            accessToken = access,
            refreshToken = root.string("refresh_token"),
            // A minute early, so a request never leaves with a token that
            // dies on the way.
            accessExpiresAt = System.currentTimeMillis() + (expiresIn - 60).coerceAtLeast(60) * 1000,
        )
    }

    // --- Reads ---

    suspend fun profile(): SpotifyAccount {
        val me = getJson("/me")
        return SpotifyAccount(
            userId = me.string("id") ?: throw SpotifyApiException(200, "Spotify sent no account id."),
            displayName = me.string("display_name"),
            country = me.string("country"),
            product = me.string("product"),
            imageUrl = me.imageUrl(),
        )
    }

    /** Liked Songs, every page. */
    suspend fun savedTracks(onPage: (Int) -> Unit = {}): List<SpotifySaved<SpotifyTrackData>> =
        paged("/me/tracks", onPage) { item ->
            val track = (item["track"] as? JsonObject)?.let(::parseTrack) ?: return@paged null
            SpotifySaved(item.string("added_at"), track)
        }

    /** Saved albums, every page. */
    suspend fun savedAlbums(onPage: (Int) -> Unit = {}): List<SpotifySaved<SpotifyAlbumData>> =
        paged("/me/albums", onPage) { item ->
            val album = (item["album"] as? JsonObject)?.let(::parseAlbum) ?: return@paged null
            SpotifySaved(item.string("added_at"), album)
        }

    /** Every playlist the account follows or owns, every page. */
    suspend fun playlists(onPage: (Int) -> Unit = {}): List<SpotifyPlaylistData> =
        paged("/me/playlists", onPage) { parsePlaylist(it) }

    /**
     * A playlist's tracks in order, duplicates kept. Spotify only serves
     * these for playlists the account owns or collaborates on; a followed
     * playlist answers with metadata alone, which the caller records as
     * metadata-only rather than as an empty list.
     */
    suspend fun playlistItems(
        playlistId: String,
        onPage: (Int) -> Unit = {},
    ): List<SpotifyPlaylistItemData> {
        var position = 0
        return paged("/playlists/$playlistId/items", onPage) { item ->
            // The Feb 2026 rename: the row's track is `item` now, `track`
            // before it. Read both; the shape is otherwise the same.
            val trackObject = (item["item"] as? JsonObject) ?: (item["track"] as? JsonObject)
            val track = trackObject?.let(::parseTrack) ?: return@paged null
            SpotifyPlaylistItemData(position++, item.string("added_at"), track)
        }
    }

    /** Followed artists, cursor-paged to the end. */
    suspend fun followedArtists(onPage: (Int) -> Unit = {}): List<SpotifyArtistData> {
        val all = mutableListOf<SpotifyArtistData>()
        var after: String? = null
        while (true) {
            val path = "/me/following?type=artist&limit=$PAGE_SIZE" +
                (after?.let { "&after=$it" } ?: "")
            val root = getJson(path)
            val artists = root["artists"] as? JsonObject ?: break
            val items = artists["items"] as? JsonArray ?: break
            items.mapNotNull { (it as? JsonObject)?.let(::parseArtist) }.forEach(all::add)
            onPage(all.size)
            after = ((artists["cursors"] as? JsonObject)?.string("after"))
            if (after.isNullOrBlank() || items.isEmpty()) break
        }
        return all
    }

    /** Top tracks for one range: short_term, medium_term or long_term. */
    suspend fun topTracks(range: String): List<SpotifyTrackData> =
        paged("/me/top/tracks?time_range=$range") { parseTrack(it) }

    suspend fun topArtists(range: String): List<SpotifyArtistData> =
        paged("/me/top/artists?time_range=$range") { parseArtist(it) }

    /**
     * Recently played, newest first, with when each was played. Spotify
     * serves at most the last 50 and pages by cursor, not offset, so this
     * is one page by design.
     */
    suspend fun recentlyPlayed(): List<SpotifySaved<SpotifyTrackData>> {
        val root = getJson("/me/player/recently-played?limit=$PAGE_SIZE")
        val items = root["items"] as? JsonArray ?: return emptyList()
        return items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val track = (item["track"] as? JsonObject)?.let(::parseTrack) ?: return@mapNotNull null
            SpotifySaved(item.string("played_at"), track)
        }
    }

    // --- Paging and the one request path ---

    /**
     * Reads an offset-paged list to its last page. [path] may already carry
     * a query; the page size and offset are added here. [onPage] hears the
     * running count after each page, for the sync's progress line.
     */
    private suspend fun <T> paged(
        path: String,
        onPage: (Int) -> Unit = {},
        parse: (JsonObject) -> T?,
    ): List<T> {
        val all = mutableListOf<T>()
        var offset = 0
        while (true) {
            val separator = if ('?' in path) '&' else '?'
            val root = getJson("$path${separator}limit=$PAGE_SIZE&offset=$offset")
            val items = root["items"] as? JsonArray ?: break
            items.mapNotNull { (it as? JsonObject)?.let(parse) }.forEach(all::add)
            onPage(all.size)
            val total = root["total"]?.jsonPrimitive?.intOrNull
            offset += items.size
            if (items.isEmpty() || (total != null && offset >= total) || root.string("next") == null) break
        }
        return all
    }

    private suspend fun getJson(path: String): JsonObject {
        var refreshed = false
        while (true) {
            val session = preferences.spotifySession()
            if (session.accessToken.isNullOrBlank() ||
                System.currentTimeMillis() >= session.accessExpiresAt
            ) {
                if (!refresh()) {
                    throw SpotifyApiException(
                        401,
                        "Spotify's sign-in has expired. Disconnect Spotify in Connections and connect again.",
                    )
                }
            }
            val token = preferences.spotifySession().accessToken.orEmpty()
            val response = httpClient.get(SpotifyOAuth.API_BASE + path) {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            when (response.status.value) {
                in 200..299 -> {
                    val body = response.bodyAsText()
                    return json.parseToJsonElement(body) as? JsonObject
                        ?: throw SpotifyApiException(response.status.value, "Spotify's answer couldn't be read.")
                }
                401 -> {
                    if (refreshed || !refresh()) {
                        throw SpotifyApiException(
                            401,
                            SpotifyOAuth.explain(401, response.bodyAsText()),
                        )
                    }
                    refreshed = true
                }
                429 -> {
                    val waitSeconds = response.headers[HttpHeaders.RetryAfter]
                        ?.toLongOrNull()?.coerceIn(1, 120) ?: 5L
                    delay(waitSeconds * 1000)
                }
                else -> throw SpotifyApiException(
                    response.status.value,
                    SpotifyOAuth.explain(response.status.value, response.bodyAsText()),
                )
            }
        }
    }

    // --- Parsing. Spotify's shapes, read defensively: a field that moved
    // or vanished costs that field, not the whole sync. ---

    private fun parseTrack(track: JsonObject): SpotifyTrackData? {
        // Episodes and local files have no catalogue twin to match; a local
        // file is kept (it is in the listener's playlist) and marked.
        val type = track.string("type")
        if (type != null && type != "track") return null
        val id = track.string("id") ?: return null
        val name = track.string("name")?.takeIf { it.isNotBlank() } ?: return null
        val artists = (track["artists"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject } ?: emptyList()
        val album = track["album"] as? JsonObject
        return SpotifyTrackData(
            spotifyId = id,
            uri = track.string("uri") ?: "spotify:track:$id",
            title = name,
            artists = artists.mapNotNull { it.string("name") },
            artistIds = artists.mapNotNull { it.string("id") },
            album = album?.string("name").orEmpty(),
            albumId = album?.string("id"),
            durationMs = track["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0L,
            explicit = track["explicit"]?.jsonPrimitive?.booleanOrNull ?: false,
            isrc = (track["external_ids"] as? JsonObject)?.string("isrc"),
            imageUrl = album?.imageUrl(),
            isLocal = track["is_local"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }

    private fun parsePlaylist(playlist: JsonObject): SpotifyPlaylistData? {
        val id = playlist.string("id") ?: return null
        val owner = playlist["owner"] as? JsonObject
        // `tracks` before the Feb 2026 rename, `items` after it.
        val tracks = (playlist["items"] as? JsonObject) ?: (playlist["tracks"] as? JsonObject)
        return SpotifyPlaylistData(
            spotifyId = id,
            name = playlist.string("name")?.takeIf { it.isNotBlank() } ?: return null,
            description = playlist.string("description"),
            ownerId = owner?.string("id"),
            ownerName = owner?.string("display_name"),
            isPublic = playlist["public"]?.jsonPrimitive?.booleanOrNull,
            collaborative = playlist["collaborative"]?.jsonPrimitive?.booleanOrNull ?: false,
            snapshotId = playlist.string("snapshot_id"),
            totalTracks = tracks?.get("total")?.jsonPrimitive?.intOrNull ?: 0,
            imageUrl = playlist.imageUrl(),
        )
    }

    private fun parseAlbum(album: JsonObject): SpotifyAlbumData? {
        val id = album.string("id") ?: return null
        val artists = (album["artists"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.string("name") } ?: emptyList()
        return SpotifyAlbumData(
            spotifyId = id,
            name = album.string("name")?.takeIf { it.isNotBlank() } ?: return null,
            artists = artists,
            releaseDate = album.string("release_date"),
            totalTracks = album["total_tracks"]?.jsonPrimitive?.intOrNull,
            imageUrl = album.imageUrl(),
            upc = (album["external_ids"] as? JsonObject)?.string("upc"),
        )
    }

    private fun parseArtist(artist: JsonObject): SpotifyArtistData? {
        val id = artist.string("id") ?: return null
        val genres = (artist["genres"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
        return SpotifyArtistData(
            spotifyId = id,
            name = artist.string("name")?.takeIf { it.isNotBlank() } ?: return null,
            genres = genres,
            imageUrl = artist.imageUrl(),
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

    private fun JsonObject.imageUrl(): String? =
        ((this["images"] as? JsonArray)?.firstOrNull() as? JsonObject)?.string("url")

    private companion object {
        /** Spotify's page ceiling for these lists in Development Mode. */
        const val PAGE_SIZE = 50
    }
}
