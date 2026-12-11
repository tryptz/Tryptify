package tf.monochrome.android.data.api

import android.util.Base64
import android.util.LruCache
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import tf.monochrome.android.data.api.model.AlbumResponse
import tf.monochrome.android.data.api.model.hasDolbyAtmos
import tf.monochrome.android.data.api.model.AlbumTrackItem
import tf.monochrome.android.data.api.model.ArtistContentResponse
import tf.monochrome.android.data.api.model.ArtistResponse
import tf.monochrome.android.data.api.model.LyricsResponse
import tf.monochrome.android.data.api.model.ManifestJson
import tf.monochrome.android.data.api.model.PlaylistResponse
import tf.monochrome.android.data.api.model.QobuzAlbumDetailEnvelope
import tf.monochrome.android.data.api.model.QobuzAlbumItem
import tf.monochrome.android.data.api.model.QobuzArtistDetail
import tf.monochrome.android.data.api.model.QobuzArtistDetailEnvelope
import tf.monochrome.android.data.api.model.QobuzArtistImages
import tf.monochrome.android.data.api.model.QobuzArtistItem
import tf.monochrome.android.data.api.model.QobuzArtistRef
import tf.monochrome.android.data.api.model.QobuzArtistTopTrack
import tf.monochrome.android.data.api.model.QobuzDownloadEnvelope
import tf.monochrome.android.data.api.model.QobuzNamedRef
import tf.monochrome.android.data.api.model.QobuzPerson
import tf.monochrome.android.data.api.model.QobuzRelease
import tf.monochrome.android.data.api.model.QobuzSearchEnvelope
import tf.monochrome.android.data.api.model.QobuzSimilarArtist
import tf.monochrome.android.data.api.model.QobuzTrackItem
import tf.monochrome.android.data.api.model.SearchResponse
import tf.monochrome.android.data.api.model.TrackInfoResponse
import tf.monochrome.android.data.api.model.TrackStreamResponse
import tf.monochrome.android.domain.model.Album
import tf.monochrome.android.domain.model.AlbumDetail
import tf.monochrome.android.domain.model.Artist
import tf.monochrome.android.domain.model.TrackStream
import tf.monochrome.android.domain.model.ArtistDetail
import tf.monochrome.android.domain.model.AudioQuality
import tf.monochrome.android.domain.model.Lyrics
import tf.monochrome.android.domain.model.LyricLine
import tf.monochrome.android.domain.model.Playlist
import tf.monochrome.android.domain.model.PlaylistCreator
import tf.monochrome.android.domain.model.ReplayGainValues
import tf.monochrome.android.domain.model.SearchResult
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.LyricWord
import tf.monochrome.android.util.RomajiConverter
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/** Minimal Qobuz match used by the TIDAL→Qobuz playback fallback. */
data class QobuzTrackMatch(
    val trackId: Long,
    val albumSlug: String?,
    val artistId: Long?,
)

/**
 * No endpoint is configured for the pool a request needs. This is a setup
 * problem, not a transient one — retrying cannot fix it, so callers that would
 * otherwise back off (notably TrackDownloader) should fail immediately instead.
 */
class NoInstancesConfiguredException : Exception("No API instances available")

@Singleton
class HiFiApiClient @Inject constructor(
    private val instanceManager: InstanceManager,
    private val httpClient: HttpClient,
    private val json: Json,
    private val preferences: tf.monochrome.android.data.preferences.PreferencesManager,
    private val qobuzIdRegistry: QobuzIdRegistry,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) {
    private val cache = LruCache<String, CacheEntry>(200)

    // Every TIDAL search goes through this, and nothing else does.
    private val searchGate = SearchGate()

    companion object {
        // Hard ceiling per Qobuz sub-request so a slow or unreachable Qobuz
        // instance can't stall the search UI behind coroutineScope's
        // wait-for-all-children semantics.
        private const val QOBUZ_REQUEST_TIMEOUT_MS = 6_000L

        /** A share link waited for until its preview is made: the server's 45 s and some. */
        private const val SHARE_WAIT_TIMEOUT_MS = 50_000L

        /**
         * What /api/share/link is asked: the release, the song on it, where
         * the song's preview starts ([startSec], a song only) and whether to
         * [wait] for the preview.
         */
        internal fun shareLinkQuery(source: String, album: String, track: Long?, startSec: Int?, wait: Boolean): String =
            "source=$source&album=${java.net.URLEncoder.encode(album, "UTF-8")}" + (track?.let { "&track=$it" } ?: "") +
                (startSec?.takeIf { track != null && it >= 0 }?.let { "&t=$it" } ?: "") +
                (if (wait) "&wait=1" else "")

        // TrypT HiFi checks the Atmos manifest (one HiFi API round trip plus
        // the manifest fetch) before answering; give it longer than a search.
        private const val TIDAL_ATMOS_TIMEOUT_MS = 10_000L

        // A download can wait for the server to start the Atmos build
        // (manifest, tags, MPD); nobody is waiting on it to start playing.
        private const val TIDAL_ATMOS_DOWNLOAD_TIMEOUT_MS = 90_000L

        // Playlist pages: as many tracks per request as the server allows,
        // and how many of the remaining pages are fetched at once.
        private const val PLAYLIST_PAGE_LIMIT = 500
        private const val PLAYLIST_PAGE_CONCURRENCY = 4

        private val ALL_KINDS: Set<HifiPayload.Kind> = HifiPayload.Kind.entries.toSet()
    }

    private data class CacheEntry(
        val data: Any,
        val timestamp: Long = System.currentTimeMillis()
    ) {
        fun isValid(ttlMs: Long = 30 * 60 * 1000L): Boolean {
            return System.currentTimeMillis() - timestamp < ttlMs
        }
    }

    // [search]: the request is a TIDAL search, which the server's account has
    // a daily allowance of. A 429 or a failure is then not tried again here:
    // the second try used to double what a struggling server was sent.
    private suspend fun fetchWithRetry(
        path: String,
        instanceType: InstanceType = InstanceType.API,
        minVersion: String? = null,
        search: Boolean = false,
    ): String {
        val instances = instanceManager.getInstances(instanceType)
            .let { list ->
                if (minVersion != null) {
                    list.filter { instance ->
                        instance.version == null ||
                            (instance.version.toDoubleOrNull() ?: 0.0) >= (minVersion.toDoubleOrNull() ?: 0.0)
                    }.ifEmpty { list }
                } else list
            }

        if (instances.isEmpty()) throw NoInstancesConfiguredException()

        var lastError: Throwable? = null
        val maxAttempts = if (search) instances.size else instances.size * 2
        var instanceIndex = Random.nextInt(instances.size)

        repeat(maxAttempts) {
            val instance = instances[instanceIndex % instances.size]
            val url = instance.url.trimEnd('/') + path

            try {
                val response = httpClient.get(url)
                when {
                    response.status.value == 429 -> {
                        // Searching pauses for the wait the server names (SearchGate).
                        if (search) throw searchGate.refused(response.headers["Retry-After"]?.trim()?.toLongOrNull())
                        instanceIndex++
                        delay(500)
                    }
                    response.status.value in 500..599 -> {
                        instanceIndex++
                    }
                    response.status.value == 401 -> {
                        // A TrypT HiFi behind a password: say so, rather than
                        // "all instances failed". The server Tryptify Stream added has
                        // no password to type: its pass was refused, and a new
                        // one was asked for already (NetworkModule).
                        val hifiPro = preferences.hifiProServer.first()?.equals(instance.url.trimEnd('/'), ignoreCase = true) == true
                        lastError = Exception(
                            if (hifiPro) context.getString(tf.monochrome.android.R.string.hifi_pro_err_refused)
                            else "The server asks for a password (Settings › Connections › Add API, with its address and password)",
                        )
                        instanceIndex++
                    }
                    response.status.isSuccess() -> {
                        val body = response.bodyAsText()
                        // Reject HTML payloads — most often the user has Dev
                        // Mode pointed at a SPA (e.g. trypt-hifi root) that
                        // serves index.html for any unknown path. Surfacing
                        // the raw HTML to a JSON parser produces a confusing
                        // 'Unexpected JSON token at offset 0' error in the
                        // detail screens; treat it as an instance failure
                        // and fall through to the next one. Sniff only the
                        // first non-whitespace char so we don't allocate a
                        // copy of large bodies just to check.
                        val sniff = body.asSequence().take(64)
                            .dropWhile { it.isWhitespace() }
                            .firstOrNull()
                        if (sniff == '<') {
                            lastError = Exception(
                                "Instance returned HTML instead of JSON " +
                                    "(check the API address under Settings → Connections)"
                            )
                            instanceIndex++
                        } else {
                            return body
                        }
                    }
                    else -> {
                        lastError = Exception("HTTP ${response.status.value}")
                        instanceIndex++
                    }
                }
            } catch (e: SearchGate.Refused) {
                throw e
            } catch (e: Exception) {
                lastError = e
                instanceIndex++
                delay(200)
            }
        }

        throw lastError ?: Exception("All instances failed for $path")
    }

    // A TIDAL search: one request per question, a few at a time, none while
    // the server refuses them (SearchGate).
    private suspend fun fetchSearch(path: String): String =
        searchGate.run(path) { fetchWithRetry(path, search = true) }

    // --- Search ---

    // The public catalogue calls from here on run on Dispatchers.Default, each a
    // thin wrapper over the private fetch that does the work, as getPlaylist
    // does. Their answers are parsed and mapped as they arrive, a page of them
    // can be a megabyte of JSON, and the screens call them from view models,
    // which run on the main thread.

    // Page size used for initial search + each loadMore call. Backends that
    // don't honour &offset=&limit= will respond with the same first-page
    // payload; the ViewModel detects "end" when fewer than `limit` items come
    // back, so an unsupported page just stops paging early.
    private fun pagedQuery(key: String, query: String, offset: Int, limit: Int): String =
        "/search/?$key=${query.encodeUrl()}&offset=$offset&limit=$limit"

    suspend fun searchTracks(query: String, offset: Int = 0, limit: Int = 50): List<Track> =
        withContext(Dispatchers.Default) { fetchSearchTracks(query, offset, limit) }

    private suspend fun fetchSearchTracks(query: String, offset: Int, limit: Int): List<Track> {
        val cacheKey = "search_tracks_${query}_${offset}_${limit}"
        cache.get(cacheKey)?.let { entry ->
            if (entry.isValid()) {
                @Suppress("UNCHECKED_CAST")
                return entry.data as List<Track>
            }
        }

        val body = fetchSearch(pagedQuery("s", query, offset, limit))
        val response = parseSearchResponse(body, HifiPayload.Kind.TRACKS)
        val tracks = response.items.map { it.toTrack() }
        cache.put(cacheKey, CacheEntry(tracks))
        return tracks
    }

    suspend fun searchAlbums(query: String, offset: Int = 0, limit: Int = 50): List<Album> =
        withContext(Dispatchers.Default) { fetchSearchAlbums(query, offset, limit) }

    private suspend fun fetchSearchAlbums(query: String, offset: Int, limit: Int): List<Album> {
        val cacheKey = "search_albums_${query}_${offset}_${limit}"
        cache.get(cacheKey)?.let { entry ->
            if (entry.isValid()) {
                @Suppress("UNCHECKED_CAST")
                return entry.data as List<Album>
            }
        }

        val body = fetchSearch(pagedQuery("al", query, offset, limit))
        val response = parseSearchResponse(body, HifiPayload.Kind.ALBUMS)
        val albums = response.items.map { it.toAlbum() }
        cache.put(cacheKey, CacheEntry(albums))
        return albums
    }

    suspend fun searchArtists(query: String, offset: Int = 0, limit: Int = 50): List<Artist> =
        withContext(Dispatchers.Default) { fetchSearchArtists(query, offset, limit) }

    private suspend fun fetchSearchArtists(query: String, offset: Int, limit: Int): List<Artist> {
        val cacheKey = "search_artists_${query}_${offset}_${limit}"
        cache.get(cacheKey)?.let { entry ->
            if (entry.isValid()) {
                @Suppress("UNCHECKED_CAST")
                return entry.data as List<Artist>
            }
        }

        val body = fetchSearch(pagedQuery("a", query, offset, limit))
        val response = parseSearchResponse(body, HifiPayload.Kind.ARTISTS)
        val artists = response.items.map { it.toArtist() }
        cache.put(cacheKey, CacheEntry(artists))
        return artists
    }

    suspend fun searchPlaylists(query: String, offset: Int = 0, limit: Int = 50): List<Playlist> =
        withContext(Dispatchers.Default) { fetchSearchPlaylists(query, offset, limit) }

    private suspend fun fetchSearchPlaylists(query: String, offset: Int, limit: Int): List<Playlist> {
        val cacheKey = "search_playlists_${query}_${offset}_${limit}"
        cache.get(cacheKey)?.let { entry ->
            if (entry.isValid()) {
                @Suppress("UNCHECKED_CAST")
                return entry.data as List<Playlist>
            }
        }

        val body = fetchSearch(pagedQuery("p", query, offset, limit))
        val response = parseSearchResponse(body, HifiPayload.Kind.PLAYLISTS)
        val playlists = response.items.map { it.toPlaylist() }
        cache.put(cacheKey, CacheEntry(playlists))
        return playlists
    }

    /**
     * A TIDAL search. Each kind of result is a request of its own, and each
     * one counts against the server account's daily allowance, so a caller
     * that uses only the tracks asks for only the tracks ([kinds]): Discover
     * resolving a chart asked for all four per row and kept one.
     *
     * Asked for several kinds, one that fails comes back empty and the rest
     * are still shown. Asked for one, its failure is thrown: the caller then
     * knows the server did not answer, and does not take a refused search for
     * "TIDAL has no such record" (Discover keeps that answer for a week).
     */
    suspend fun search(
        query: String,
        offset: Int = 0,
        limit: Int = 50,
        kinds: Set<HifiPayload.Kind> = ALL_KINDS,
    ): SearchResult {
        suspend fun <T> wanted(kind: HifiPayload.Kind, fetch: suspend () -> List<T>): List<T> = when {
            kind !in kinds -> emptyList()
            kinds.size == 1 -> fetch()
            else -> runCatching { fetch() }.getOrDefault(emptyList())
        }
        return SearchResult(
            tracks = wanted(HifiPayload.Kind.TRACKS) { searchTracks(query, offset, limit) },
            albums = wanted(HifiPayload.Kind.ALBUMS) { searchAlbums(query, offset, limit) },
            artists = wanted(HifiPayload.Kind.ARTISTS) { searchArtists(query, offset, limit) },
            playlists = wanted(HifiPayload.Kind.PLAYLISTS) { searchPlaylists(query, offset, limit) },
        )
    }

    // Qobuz catalog search — hits the user-configured trypt-hifi instance at
    // GET /api/get-music?q=<query>&offset=<n>. Response envelope shape is
    // { success, data: { albums?: { items: [...] }, tracks?: ..., artists?:
    // ... } }. Whichever section the user's tab targeted is populated; the
    // others are absent. We accept all three so a single parser works.
    //
    // Returns an empty SearchResult when the instance isn't set, the request
    // times out, or the response can't be parsed, so the TIDAL search flow
    // is never blocked by Qobuz state.
    suspend fun searchQobuz(query: String, offset: Int = 0): SearchResult =
        withContext(Dispatchers.Default) { fetchQobuzSearch(query, offset) }

    private suspend fun fetchQobuzSearch(query: String, offset: Int): SearchResult {
        val instance = instanceManager.qobuzInstanceOrNull() ?: return SearchResult()
        val base = instance.url.trimEnd('/')

        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/get-music?q=${query.encodeUrl()}&offset=$offset")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<QobuzSearchEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return SearchResult()

        if (!envelope.success || envelope.data == null) return SearchResult()
        val data = envelope.data

        // Record (qobuz_id -> alphanumeric slug) so the detail VM can look the
        // slug back up at navigation time. Numeric artist ids are also tagged
        // as Qobuz so ArtistDetailViewModel can route appropriately. Tracks
        // also carry an album object — register those slugs too so navigation
        // from a track row resolves correctly.
        data.albums?.items?.forEach { registerAlbumWithRegistry(it) }
        data.tracks?.items?.forEach { item ->
            item.id?.let { qobuzIdRegistry.registerTrack(it) }
            item.album?.let { album -> registerAlbumWithRegistry(album) }
        }
        data.artists?.items?.forEach { item -> item.id?.let { qobuzIdRegistry.registerArtist(it) } }

        return SearchResult(
            tracks = data.tracks?.items?.map { it.toDomainTrack() } ?: emptyList(),
            albums = data.albums?.items?.map { it.toDomainAlbum() } ?: emptyList(),
            artists = data.artists?.items?.map { it.toDomainArtist() } ?: emptyList(),
            playlists = emptyList(),
        )
    }

    // Apple Music catalog search via the TrypT HiFi instance's /api/apple/* layer.
    // The endpoint normalizes Apple responses into the same Qobuz-shaped envelope,
    // so parsing + mapping are identical to searchQobuz. Fails soft (empty result)
    // on any error so it never blocks the other catalogs.
    suspend fun searchApple(query: String, offset: Int = 0): SearchResult =
        withContext(Dispatchers.Default) { fetchAppleSearch(query, offset) }

    private suspend fun fetchAppleSearch(query: String, offset: Int): SearchResult {
        val instance = instanceManager.appleInstanceOrNull() ?: return SearchResult()
        val base = instance.url.trimEnd('/')

        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/apple/get-music?q=${query.encodeUrl()}&offset=$offset")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<QobuzSearchEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return SearchResult()

        if (!envelope.success || envelope.data == null) return SearchResult()
        val data = envelope.data

        // Tag every id as Apple so download, playback AND the detail screens
        // route to /api/apple/*. Album/artist ids are numeric here (qobuz_id is
        // populated with the Apple id), and they must NOT be registered as
        // Qobuz — the two catalogs share no id namespace, so a Qobuz lookup on
        // an Apple id fails.
        data.tracks?.items?.forEach { item -> item.id?.let { qobuzIdRegistry.registerAppleTrack(it) } }
        data.albums?.items?.forEach { item ->
            (item.qobuzId ?: item.id?.hashCode()?.toLong())
                ?.let { qobuzIdRegistry.registerAppleAlbum(it) }
        }
        data.artists?.items?.forEach { item -> item.id?.let { qobuzIdRegistry.registerAppleArtist(it) } }

        // Apple TRACK payloads carry no album or artist id — album.id is "",
        // album.qobuz_id is "0", performer.id/artist.id are 0. Only the albums
        // and artists sections of the same response have real ids. Without
        // stitching them together, tapping an album or artist from a track row
        // navigates with id 0 and falls through to TIDAL ("No API instances
        // available"). Match on normalized name, which is reliable here because
        // both sides came from the same query.
        val albumIdByTitle = data.albums?.items.orEmpty()
            .mapNotNull { item ->
                val id = item.qobuzId ?: item.id?.toLongOrNull() ?: return@mapNotNull null
                normalizeForMatch(item.title).takeIf { it.isNotBlank() }?.let { it to id }
            }.toMap()
        val artistIdByName = data.artists?.items.orEmpty()
            .mapNotNull { item ->
                val id = item.id ?: return@mapNotNull null
                normalizeForMatch(item.name).takeIf { it.isNotBlank() }?.let { it to id }
            }.toMap()

        val tracks = data.tracks?.items.orEmpty().map { item ->
            val t = item.toDomainTrack()
            // appleId is the SEPARATE Apple identity: routing reads it directly
            // off the track, so it survives every conversion (UnifiedTrack round
            // trips, queue persistence) that the registry lookup could not.
            val album = t.album?.let { a ->
                if (a.id != 0L) a
                else albumIdByTitle[normalizeForMatch(a.title)]
                    ?.also { qobuzIdRegistry.registerAppleAlbum(it) }
                    ?.let { a.copy(id = it) }
                    ?: a
            }
            val artist = t.artist?.let { ar ->
                if (ar.id != 0L) ar
                else artistIdByName[normalizeForMatch(ar.name)]
                    ?.also { qobuzIdRegistry.registerAppleArtist(it) }
                    ?.let { ar.copy(id = it) }
                    ?: ar
            }
            t.copy(appleId = t.id, album = album, artist = artist)
        }

        return SearchResult(
            tracks = tracks,
            albums = data.albums?.items?.map { it.toDomainAlbum() } ?: emptyList(),
            artists = data.artists?.items?.map { it.toDomainArtist() } ?: emptyList(),
            playlists = emptyList(),
        )
    }

    /**
     * Apple album detail — GET /api/apple/get-album?album_id=<numeric-id>.
     *
     * The instance normalizes Apple into the same envelope the Qobuz endpoint
     * returns, so decoding and mapping are identical to [getQobuzAlbum]. The
     * only real differences: the id is numeric (Apple has no alphanumeric slug)
     * and every id in the response is registered as Apple, not Qobuz.
     */
    suspend fun getAppleAlbum(albumId: Long): AlbumDetail? =
        withContext(Dispatchers.Default) { fetchAppleAlbum(albumId) }

    private suspend fun fetchAppleAlbum(albumId: Long): AlbumDetail? {
        val instance = instanceManager.appleInstanceOrNull() ?: return null
        val base = instance.url.trimEnd('/')

        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/apple/get-album?album_id=$albumId")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<QobuzAlbumDetailEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return null

        if (!envelope.success || envelope.data == null) return null
        val albumItem = envelope.data
        qobuzIdRegistry.registerAppleAlbum(albumId)
        val album = albumItem.toDomainAlbum()
        val tracks = albumItem.tracks?.items?.map { item ->
            item.id?.let { qobuzIdRegistry.registerAppleTrack(it) }
            item.toDomainTrack(fallbackAlbum = album)
                .let { t -> t.copy(appleId = t.id) }
        } ?: emptyList()
        return AlbumDetail(album = album, tracks = tracks)
    }

    /**
     * Apple artist detail — GET /api/apple/get-artist?artist_id=<numeric-id>.
     * Same envelope as [getQobuzArtist]; ids registered as Apple throughout so
     * clicking a top track or a release stays inside the Apple flow.
     */
    suspend fun getAppleArtist(artistId: Long): ArtistDetail? =
        withContext(Dispatchers.Default) { fetchAppleArtist(artistId) }

    private suspend fun fetchAppleArtist(artistId: Long): ArtistDetail? {
        val instance = instanceManager.appleInstanceOrNull() ?: return null
        val base = instance.url.trimEnd('/')

        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/apple/get-artist?artist_id=$artistId")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<QobuzArtistDetailEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return null

        if (!envelope.success || envelope.data?.artist == null) return null
        val raw = envelope.data.artist
        qobuzIdRegistry.registerAppleArtist(artistId)

        raw.topTracks.forEach { topTrack ->
            topTrack.id?.let { qobuzIdRegistry.registerAppleTrack(it) }
            (topTrack.album?.qobuzId ?: topTrack.album?.id?.hashCode()?.toLong())
                ?.let { qobuzIdRegistry.registerAppleAlbum(it) }
        }

        val artist = Artist(
            id = raw.id ?: artistId,
            name = raw.name?.display ?: "",
            picture = raw.images?.portraitUrl(),
        )
        val topTracks = raw.topTracks.mapNotNull { it.toDomainTrack() }
            .map { t -> t.copy(appleId = t.id) }
        val similar = raw.similarArtists?.items?.mapNotNull { it.toDomainArtist() } ?: emptyList()
        similar.forEach { qobuzIdRegistry.registerAppleArtist(it.id) }

        val albums = mutableListOf<tf.monochrome.android.domain.model.Album>()
        val eps = mutableListOf<tf.monochrome.android.domain.model.Album>()
        val singles = mutableListOf<tf.monochrome.android.domain.model.Album>()
        raw.releases.forEach { group ->
            group.items.forEach { item ->
                (item.qobuzId ?: item.id?.hashCode()?.toLong())
                    ?.let { qobuzIdRegistry.registerAppleAlbum(it) }
                val album = item.toDomainAlbum()
                when (group.type) {
                    "epSingle" -> if ((item.tracksCount ?: 0) <= 1) singles.add(album) else eps.add(album)
                    "album", "live", "compilation" -> albums.add(album)
                    else -> { /* download / awardedRelease / next — skip */ }
                }
            }
        }

        return ArtistDetail(
            artist = artist,
            topTracks = topTracks,
            albums = albums,
            eps = eps,
            singles = singles,
            unreleasedTracks = emptyList(),
            similarArtists = similar,
        )
    }

    // --- Deezer (trypt-hifi /api/deezer/*) ------------------------------------
    //
    // The instance normalizes the public Deezer API into the Qobuz envelopes, so
    // decoding and mapping reuse the Qobuz types. What differs is identity:
    // Deezer ids are plain numbers in the same range as Qobuz and TIDAL ids, so
    // every id is registered as Deezer (never as Qobuz) and every track carries
    // its id again as [Track.deezerId], which routing trusts first. Served by
    // whichever added API answers /api/deezer/*; every call fails soft so it
    // never blocks another catalog.

    private suspend fun deezerBaseOrNull(): String? =
        instanceManager.deezerInstanceOrNull()?.url?.trimEnd('/')

    // --- Share links (trypt-hifi /api/share/link) -------------------------------

    /**
     * A tryptify.com/listen link for an album, or a song on it ([track]),
     * signed by a TrypT-hifi this phone has added: the one serving [source]
     * first, then any other. Signed, the link's page shows the cover and
     * Discord plays a preview; TrypT-hifi also puts the song's ISRC in it.
     * Null when none answers (a HiFi API that is not TrypT-hifi has no such
     * route): the caller then makes the link itself, which still plays.
     *
     * [wait]: the server answers only once the link's preview can be played
     * (or after 45 seconds), and this waits that long. For an album, whose
     * preview takes longer to make than Discord waits for it: pasted before
     * it was ready, the link showed nothing, and Discord remembers that for
     * half an hour. A TrypT-hifi from before `wait` answers at once.
     */
    suspend fun shareLink(source: String, album: String, track: Long?, startSec: Int? = null, wait: Boolean = false): String? {
        val first = when (source) {
            "qobuz" -> instanceManager.qobuzInstanceOrNull()
            "deezer" -> instanceManager.deezerInstanceOrNull()
            "apple" -> instanceManager.appleInstanceOrNull()
            else -> instanceManager.tidalInstanceOrNull()
        }
        val bases = listOfNotNull(
            first, instanceManager.qobuzInstanceOrNull(), instanceManager.deezerInstanceOrNull(),
            instanceManager.appleInstanceOrNull(), instanceManager.tidalInstanceOrNull(),
        ).map { it.url.trimEnd('/') }.distinct()
        // t: where the preview starts, for a song shared while it plays. A
        // TrypT-hifi from before it ignores the parameter.
        val query = shareLinkQuery(source, album, track, startSec, wait)
        val patience = if (wait) SHARE_WAIT_TIMEOUT_MS else QOBUZ_REQUEST_TIMEOUT_MS
        for (base in bases) {
            val url = withTimeoutOrNull(patience) {
                runCatching {
                    val res = httpClient.get("$base/api/share/link?$query") {
                        // The engine's 30 s read timeout would end a waited-for
                        // link before the server's 45 s are up.
                        if (wait) timeout {
                            socketTimeoutMillis = patience
                            requestTimeoutMillis = patience
                        }
                    }
                    if (!res.status.isSuccess()) return@runCatching null
                    val body = json.parseToJsonElement(res.bodyAsText()) as? JsonObject
                    ((body?.get("data") as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull
                }.getOrNull()
            }
            if (url != null && url.startsWith("https://")) return url
        }
        return null
    }

    /**
     * Map a Deezer track item: Deezer identity, and the quality its catalogue
     * flags claim — /api/deezer/download serves the full file in that tier.
     */
    private fun QobuzTrackItem.toDeezerTrack(
        fallbackAlbum: tf.monochrome.android.domain.model.Album? = null,
    ): Track {
        val trackId = id ?: 0L
        registerDeezerTrackItem(this)
        return toDomainTrack(fallbackAlbum).copy(
            deezerId = trackId,
            audioQuality = DeezerQuality.badgeFor(hires, maximumBitDepth),
        )
    }

    private fun registerDeezerTrackItem(item: QobuzTrackItem) {
        val trackId = item.id ?: return
        qobuzIdRegistry.registerDeezerTrack(trackId)
        item.album?.qobuzId?.let { qobuzIdRegistry.registerDeezerAlbum(it) }
        item.performer?.id?.let { qobuzIdRegistry.registerDeezerArtist(it) }
        item.album?.artist?.id?.let { qobuzIdRegistry.registerDeezerArtist(it) }
    }

    private fun registerDeezerAlbumItem(item: QobuzAlbumItem) {
        (item.qobuzId ?: item.id?.toLongOrNull())?.let { qobuzIdRegistry.registerDeezerAlbum(it) }
        item.artist?.id?.let { qobuzIdRegistry.registerDeezerArtist(it) }
        item.artists.forEach { ref -> ref.id?.let { qobuzIdRegistry.registerDeezerArtist(it) } }
    }

    /** Deezer catalog search — GET /api/deezer/get-music?q=<query>&offset=<n>. */
    suspend fun searchDeezer(query: String, offset: Int = 0): SearchResult =
        withContext(Dispatchers.Default) { fetchDeezerSearch(query, offset) }

    private suspend fun fetchDeezerSearch(query: String, offset: Int): SearchResult {
        val base = deezerBaseOrNull() ?: return SearchResult()
        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/deezer/get-music?q=${query.encodeUrl()}&offset=$offset")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<QobuzSearchEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return SearchResult()

        if (!envelope.success || envelope.data == null) return SearchResult()
        val data = envelope.data

        data.albums?.items?.forEach { registerDeezerAlbumItem(it) }
        data.artists?.items?.forEach { item -> item.id?.let { qobuzIdRegistry.registerDeezerArtist(it) } }

        return SearchResult(
            tracks = data.tracks?.items?.map { it.toDeezerTrack() } ?: emptyList(),
            albums = data.albums?.items?.map { it.toDomainAlbum() } ?: emptyList(),
            artists = data.artists?.items?.map { it.toDomainArtist() } ?: emptyList(),
            playlists = emptyList(),
        )
    }

    /** Deezer album detail — GET /api/deezer/get-album?album_id=<n>. */
    suspend fun getDeezerAlbum(albumId: Long): AlbumDetail? =
        withContext(Dispatchers.Default) { fetchDeezerAlbum(albumId) }

    private suspend fun fetchDeezerAlbum(albumId: Long): AlbumDetail? {
        val base = deezerBaseOrNull() ?: return null
        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/deezer/get-album?album_id=$albumId")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<QobuzAlbumDetailEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return null

        if (!envelope.success || envelope.data == null) return null
        val albumItem = envelope.data
        qobuzIdRegistry.registerDeezerAlbum(albumId)
        registerDeezerAlbumItem(albumItem)
        val album = albumItem.toDomainAlbum()
        val tracks = albumItem.tracks?.items?.map { it.toDeezerTrack(fallbackAlbum = album) } ?: emptyList()
        return AlbumDetail(album = album, tracks = tracks)
    }

    /**
     * Deezer artist detail — GET /api/deezer/get-artist?artist_id=<n>.
     *
     * The instance fetches the whole discography up front and buckets it by
     * record type, so there is no paging to do here.
     */
    suspend fun getDeezerArtist(artistId: Long): ArtistDetail? =
        withContext(Dispatchers.Default) { fetchDeezerArtist(artistId) }

    private suspend fun fetchDeezerArtist(artistId: Long): ArtistDetail? {
        val base = deezerBaseOrNull() ?: return null
        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/deezer/get-artist?artist_id=$artistId")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<tf.monochrome.android.data.api.model.DeezerArtistEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return null

        val raw = envelope.data?.artist
        if (!envelope.success || raw == null) return null
        qobuzIdRegistry.registerDeezerArtist(artistId)

        val releases = raw.releases.mapValues { (_, bucket) ->
            bucket.items.onEach { registerDeezerAlbumItem(it) }
        }
        // No portrait in this payload; the release artist is the full artist
        // record, pictures included, so borrow it from there.
        val picture = releases.values.asSequence().flatten()
            .firstNotNullOfOrNull { it.artist?.image?.let { img -> img.extralarge ?: img.large ?: img.medium } }

        val singles = mutableListOf<Album>()
        val eps = mutableListOf<Album>()
        releases["epSingle"].orEmpty().forEach { item ->
            if ((item.tracksCount ?: 0) <= 1) singles.add(item.toDomainAlbum()) else eps.add(item.toDomainAlbum())
        }
        val albums = listOf("album", "live", "compilation")
            .flatMap { releases[it].orEmpty() }
            .map { it.toDomainAlbum() }

        return ArtistDetail(
            artist = Artist(
                id = raw.id?.toLongOrNull() ?: artistId,
                name = raw.name?.display ?: "",
                picture = picture,
            ),
            topTracks = raw.topTracks.map { it.toDeezerTrack() },
            albums = albums,
            eps = eps,
            singles = singles,
            unreleasedTracks = emptyList(),
            similarArtists = emptyList(),
        )
    }

    /**
     * Full-length file URL for a Deezer track — GET
     * /api/deezer/download?track_id=<id>&quality=<code>, the Deezer twin of
     * Qobuz's /api/download-music. Same quality codes, same envelope
     * (`{ success, data: { url } }`), so it is read
     * with the same parsers. See [DeezerQuality] for what each code serves.
     *
     * The url is a signed link straight onto Deezer's CDN, and the file there
     * is Blowfish-striped: whoever writes it to disk runs it through
     * DeezerStripeDecryptor first.
     *
     * Hi-Res asks for Deezer's hi-res FLAC; the server falls back to CD FLAC
     * for a track without a hi-res master, and names the format it served on
     * the link (`format=FLAC_24` or `FLAC`).
     *
     * Null when no instance serves Deezer or the instance refuses the track —
     * it answers 403 "not available for download with current ARL cookie"
     * when its Deezer account can't serve it. A refused request is tried
     * again a tier down, MP3 320 then MP3 128 ([DeezerQuality.ladder]), the
     * way Hi-Res falls back on Qobuz; a server from before format names
     * refuses `MP3_320` and so serves High Quality as MP3 128.
     */
    suspend fun getDeezerDownloadUrl(deezerId: Long, quality: AudioQuality): String? {
        val base = deezerBaseOrNull() ?: return null
        return DeezerQuality.ladder(DeezerQuality.tierFor(quality))
            .firstNotNullOfOrNull { resolveDeezerDownloadUrl(base, deezerId, it) }
    }

    private suspend fun resolveDeezerDownloadUrl(base: String, deezerId: Long, tier: DeezerQuality.Tier): String? =
        withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/deezer/download?track_id=$deezerId&quality=${tier.code}")
                if (!res.status.isSuccess()) return@runCatching null
                val body = res.bodyAsText()
                extractQobuzFileUrlFromEnvelope(body, base) ?: extractQobuzFileUrl(body, base)
            }.getOrNull()
        }

    /**
     * Playable URL of a Deezer track's 30-second preview — a signed /api/file
     * link on the instance. Fetched fresh every time: Deezer's preview URLs
     * carry a short-lived token.
     */
    suspend fun getDeezerPreviewUrl(deezerId: Long): String? {
        val base = deezerBaseOrNull() ?: return null
        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/deezer/preview?track_id=$deezerId")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<tf.monochrome.android.data.api.model.DeezerPreviewEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return null
        val raw = envelope.data?.url?.takeIf { envelope.success && it.isNotBlank() } ?: return null
        return absoluteUrl(raw, base)
    }

    /** Lowercase, strip bracketed suffixes and punctuation, collapse whitespace. */
    private fun normalizeForMatch(raw: String): String =
        raw.lowercase()
            .replace(Regex("\\((?:feat|ft|with)\\.?[^)]*\\)"), " ")
            .replace(Regex("\\[[^]]*]"), " ")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    /**
     * Qobuz album detail — GET /api/get-album?album_id=<alphanumeric-slug>.
     * The response is the standard {success, data: …} envelope; data has all
     * the QobuzAlbumItem fields plus a `tracks: { items: [...] }` block with
     * the album's full track list. Returns null when the Qobuz instance
     * isn't configured, the request fails, or the body can't be parsed.
     */
    suspend fun getQobuzAlbum(albumSlug: String): AlbumDetail? =
        withContext(Dispatchers.Default) { fetchQobuzAlbum(albumSlug) }

    private suspend fun fetchQobuzAlbum(albumSlug: String): AlbumDetail? {
        val instance = instanceManager.qobuzInstanceOrNull() ?: return null
        if (albumSlug.isBlank()) return null
        val base = instance.url.trimEnd('/')

        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get(
                    "$base/api/get-album?album_id=${albumSlug.encodeUrl()}"
                )
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<QobuzAlbumDetailEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return null

        if (!envelope.success || envelope.data == null) return null
        val albumItem = envelope.data
        registerAlbumWithRegistry(albumItem)
        val album = albumItem.toDomainAlbum()
        val tracks = albumItem.tracks?.items?.map { item ->
            // Tag every track id as Qobuz so PlayerViewModel.resolveAndPlay
            // routes it through the QobuzCached path rather than the TIDAL
            // streaming fallback.
            item.id?.let { qobuzIdRegistry.registerTrack(it) }
            // Detail responses don't repeat the album object inside each track
            // — provide it explicitly so playback / display has full context.
            item.toDomainTrack(fallbackAlbum = album)
        } ?: emptyList()
        return AlbumDetail(album = album, tracks = tracks)
    }

    /**
     * Qobuz artist detail — GET /api/get-artist?artist_id=<numeric-id>.
     *
     * Response shape is materially different from search/album:
     *   {success, data: {artist: {id, name:{display}, biography, images:
     *     {portrait:{hash, format}}, top_tracks:[…], similar_artists:
     *     {has_more, items:[…]}}}}
     *
     * Album lists per artist aren't part of this payload — the SPA likely
     * loads them via a separate call. Until that contract is known, the
     * mapped ArtistDetail leaves albums/eps/singles empty and populates
     * topTracks + similarArtists.
     */
    suspend fun getQobuzArtist(artistId: Long): ArtistDetail? =
        withContext(Dispatchers.Default) { fetchQobuzArtist(artistId) }

    private suspend fun fetchQobuzArtist(artistId: Long): ArtistDetail? {
        val instance = instanceManager.qobuzInstanceOrNull() ?: return null
        val base = instance.url.trimEnd('/')

        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/get-artist?artist_id=$artistId")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<QobuzArtistDetailEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return null

        if (!envelope.success || envelope.data?.artist == null) return null
        val raw = envelope.data.artist

        // Register top_track album slugs so clicking through to an album
        // from the artist screen still resolves via QobuzIdRegistry.
        // Also tag each top_track id as Qobuz so playback routes through
        // QobuzCached instead of falling through to TIDAL streaming.
        raw.topTracks.forEach { topTrack ->
            topTrack.id?.let { qobuzIdRegistry.registerTrack(it) }
            topTrack.album?.let { album -> registerAlbumWithRegistry(album) }
        }

        val artist = Artist(
            id = raw.id ?: artistId,
            name = raw.name?.display ?: "",
            picture = raw.images?.portraitUrl(),
        )
        val topTracks = raw.topTracks.mapNotNull { it.toDomainTrack() }
        val similar = raw.similarArtists?.items?.mapNotNull { it.toDomainArtist() } ?: emptyList()

        // Map the artist's full discography (the `releases` groups) into
        // Albums / EPs / Singles so every release — and therefore every track —
        // is reachable from the artist screen. Each release item is a
        // QobuzAlbumItem; register its slug so AlbumDetail can resolve it.
        val albums = mutableListOf<tf.monochrome.android.domain.model.Album>()
        val eps = mutableListOf<tf.monochrome.android.domain.model.Album>()
        val singles = mutableListOf<tf.monochrome.android.domain.model.Album>()
        raw.releases.forEach { group ->
            group.items.forEach { item ->
                registerReleaseWithRegistry(item)
                val album = item.toDomainAlbum()
                when (group.type) {
                    "epSingle" -> if ((item.tracksCount ?: 0) <= 1) singles.add(album) else eps.add(album)
                    "album", "live", "compilation" -> albums.add(album)
                    else -> { /* download / awardedRelease / next — skip */ }
                }
            }
        }

        return ArtistDetail(
            artist = artist,
            topTracks = topTracks,
            albums = albums,
            eps = eps,
            singles = singles,
            unreleasedTracks = emptyList(),
            similarArtists = similar,
        )
    }

    /**
     * Fetch a TIDAL track's ISRC from the metadata pool (InstanceType.API,
     * separate from STREAMING) — so it's usually obtainable even when the
     * track's *stream* can't be resolved, which is exactly when the Qobuz
     * fallback needs it.
     */
    suspend fun getTidalIsrc(trackId: Long): String? = runCatching {
        val infoBody = fetchWithRetry("/info/?id=$trackId")
        decodeData<TrackInfoResponse>(infoBody).isrc?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * The song TIDAL has under [trackId] — title, artists, length — or null when
     * it has none or can't be asked. The playlist repair compares this with what
     * a row says it is: a Qobuz or Deezer id that lost its catalogue plays as
     * whatever TIDAL recording has the same number.
     */
    suspend fun getTidalTrack(trackId: Long): Track? = runCatching {
        val infoBody = fetchWithRetry("/info/?id=$trackId")
        val info = decodeData<TrackInfoResponse>(infoBody)
        info.takeIf { it.title.isNotBlank() }?.let {
            Track(
                id = trackId,
                title = it.title,
                duration = it.duration,
                artist = it.artist?.toDomain(),
                artists = it.artists.map { a -> a.toDomain() },
                album = it.album?.toDomain(),
            )
        }
    }.getOrNull()

    /**
     * Resolve the Qobuz match for an ISRC. Qobuz indexes tracks by ISRC, so
     * /api/get-music?q=<isrc> returns the exact recording — far more reliable
     * than a title/artist match. Also carries the Qobuz album slug and artist
     * id so the playback fallback can bridge "Go to album/artist". Returns null
     * when Qobuz isn't configured or doesn't carry that ISRC.
     */
    suspend fun findQobuzTrackByIsrc(isrc: String): QobuzTrackMatch? =
        withContext(Dispatchers.Default) { fetchQobuzTrackByIsrc(isrc) }

    private suspend fun fetchQobuzTrackByIsrc(isrc: String): QobuzTrackMatch? {
        if (isrc.isBlank()) return null
        val instance = instanceManager.qobuzInstanceOrNull() ?: return null
        val base = instance.url.trimEnd('/')
        val envelope = withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/get-music?q=${isrc.encodeUrl()}")
                if (!res.status.isSuccess()) return@runCatching null
                json.decodeFromString<QobuzSearchEnvelope>(res.bodyAsText())
            }.getOrNull()
        } ?: return null
        val items = envelope.data?.tracks?.items ?: return null
        val match = items.firstOrNull { it.isrc?.equals(isrc, ignoreCase = true) == true } ?: return null
        val id = match.id ?: return null
        qobuzIdRegistry.registerTrack(id)
        match.album?.let { registerAlbumWithRegistry(it) }
        return QobuzTrackMatch(
            trackId = id,
            albumSlug = match.album?.id,
            artistId = match.performer?.id,
        )
    }

    // Side-channel registry update for any QobuzAlbumItem we decode. Album.id
    // produced by toDomainAlbum is qobuz_id when available and slug.hashCode()
    // otherwise — register that exact value so AlbumDetailViewModel's
    // registry lookup always resolves regardless of which path produced the id.
    private fun registerAlbumWithRegistry(item: QobuzAlbumItem) {
        val albumId = item.qobuzId ?: item.id?.hashCode()?.toLong()
        val slug = item.id
        if (albumId != null && !slug.isNullOrBlank()) {
            qobuzIdRegistry.registerAlbum(albumId, slug)
        }
    }

    // Same registry side-channel for artist-page release items.
    private fun registerReleaseWithRegistry(item: QobuzRelease) {
        val albumId = item.qobuzId ?: item.id?.hashCode()?.toLong()
        val slug = item.id
        if (albumId != null && !slug.isNullOrBlank()) {
            qobuzIdRegistry.registerAlbum(albumId, slug)
        }
    }

    // --- Album ---

    suspend fun getAlbum(albumId: Long): AlbumDetail =
        withContext(Dispatchers.Default) { fetchAlbum(albumId) }

    private suspend fun fetchAlbum(albumId: Long): AlbumDetail {
        val cacheKey = "album_$albumId"
        cache.get(cacheKey)?.let { entry ->
            if (entry.isValid()) return entry.data as AlbumDetail
        }

        val body = fetchWithRetry("/album/?id=$albumId")
        val response = decodeData<AlbumResponse>(body)

        val album = Album(
            id = response.id,
            title = response.title,
            artist = response.artist?.toDomain(),
            artists = response.artists.map { it.toDomain() },
            numberOfTracks = response.numberOfTracks,
            releaseDate = response.releaseDate,
            cover = response.cover,
            explicit = response.explicit,
            type = response.type,
            duration = response.duration,
            isDolbyAtmos = hasDolbyAtmos(response.audioModes, response.mediaMetadata) == true,
        )

        val trackItems = response.tracks?.items ?: response.items ?: emptyList()
        var tracks = trackItems.map { it.toTrack(album) }

        // Handle pagination for large albums
        val total = response.tracks?.totalNumberOfItems ?: response.numberOfTracks ?: tracks.size
        if (tracks.size < total) {
            val remaining = mutableListOf<Track>()
            var offset = tracks.size
            while (offset < total) {
                val pageBody = fetchWithRetry("/album/?id=$albumId&offset=$offset&limit=100")
                val pageResponse = decodeData<AlbumResponse>(pageBody)
                val pageItems = pageResponse.tracks?.items ?: pageResponse.items ?: emptyList()
                remaining.addAll(pageItems.map { it.toTrack(album) })
                offset += pageItems.size
                if (pageItems.isEmpty()) break
            }
            tracks = tracks + remaining
        }

        val detail = AlbumDetail(album = album, tracks = tracks)
        cache.put(cacheKey, CacheEntry(detail))
        return detail
    }

    // --- Artist ---

    suspend fun getArtist(artistId: Long): ArtistDetail =
        withContext(Dispatchers.Default) { fetchArtist(artistId) }

    private suspend fun fetchArtist(artistId: Long): ArtistDetail {
        val cacheKey = "artist_$artistId"
        cache.get(cacheKey)?.let { entry ->
            if (entry.isValid()) return entry.data as ArtistDetail
        }

        // Fetch artist info
        val infoBody = fetchWithRetry("/artist/?id=$artistId")
        val artistResponse = decodeEntity<ArtistResponse>(infoBody, "artist")
        val artist = Artist(
            id = artistResponse.id,
            name = artistResponse.name,
            picture = artistResponse.picture,
            artistTypes = artistResponse.artistTypes
        )

        // Fetch artist content (albums, tracks)
        val contentBody = fetchWithRetry("/artist/?f=$artistId&skip_tracks=true")
        val contentResponse = decodeData<ArtistContentResponse>(contentBody)

        val allAlbums = (contentResponse.albums?.items ?: contentResponse.items?.map { item ->
            tf.monochrome.android.data.api.model.ApiAlbum(
                id = item.id,
                title = item.title,
                artist = item.artist,
                artists = item.artists,
                numberOfTracks = item.numberOfTracks,
                releaseDate = item.releaseDate,
                cover = item.cover,
                explicit = item.explicit,
                type = item.type
            )
        } ?: emptyList()).map { it.toDomain() }

        val albums = allAlbums.filter { it.type?.equals("ALBUM", ignoreCase = true) != false }
        val eps = allAlbums.filter { it.type?.equals("EP", ignoreCase = true) == true }
        val singles = allAlbums.filter { it.type?.equals("SINGLE", ignoreCase = true) == true }

        // hifi-api sends the top tracks as `tracks`, a bare list; older
        // servers sent `topTracks: {items}`.
        val topTracks = (contentResponse.topTracks?.items ?: contentResponse.tracks)
            ?.map { it.toDomain() } ?: emptyList()

        // Try fetching similar artists
        val similarArtists = try {
            val similarBody = fetchWithRetry("/artist/similar/?id=$artistId", minVersion = "2.3")
            HifiPayload.search(json, similarBody, HifiPayload.Kind.ARTISTS).items.map { it.toArtist() }
        } catch (_: Exception) {
            emptyList()
        }

        // Fetch unreleased/community tracks (ArtistGrid)
        val unreleasedTracks = try {
            val unreleasedBody = fetchWithRetry("/artist/unreleased/?id=$artistId", minVersion = "2.5")
            val items = decodeData<SearchResponse>(unreleasedBody)
            items.items.map { it.toTrack() }
        } catch (_: Exception) {
            emptyList()
        }

        val detail = ArtistDetail(
            artist = artist,
            topTracks = topTracks,
            albums = albums,
            eps = eps,
            singles = singles,
            unreleasedTracks = unreleasedTracks,
            similarArtists = similarArtists
        )
        cache.put(cacheKey, CacheEntry(detail))
        return detail
    }

    // --- Playlist ---

    /**
     * Off the caller's thread: playlist pages of up to 500 tracks are decoded
     * and merged here, and the playlist screen calls this from its view
     * model, which runs on the main thread.
     */
    suspend fun getPlaylist(playlistId: String): Playlist =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { fetchPlaylist(playlistId) }

    private suspend fun fetchPlaylist(playlistId: String): Playlist {
        // The largest page a HiFi API server answers (TrypT HiFi fetches it
        // from TIDAL as parallel pages of 100). A server that caps lower just
        // sends fewer, and the page size below follows what it sent.
        val body = fetchWithRetry("/playlist/?id=$playlistId&limit=$PLAYLIST_PAGE_LIMIT")
        val response = decodeEntity<PlaylistResponse>(body, "playlist")

        val firstPage = response.items ?: response.tracks ?: emptyList()
        var tracks = firstPage.playlistTracks()

        // The rest of the pages at once, a few at a time, rather than one
        // round trip after another: a 1,000-track playlist used to be ten
        // requests in a row through the server and TIDAL.
        // Items are tracks and videos together, so the pages run over both.
        val total = response.numberOfTracks?.plus(response.numberOfVideos ?: 0) ?: firstPage.size
        val pageSize = firstPage.size
        if (pageSize in 1 until total) {
            val gate = kotlinx.coroutines.sync.Semaphore(PLAYLIST_PAGE_CONCURRENCY)
            val pages = kotlinx.coroutines.coroutineScope {
                (pageSize until total step pageSize).map { offset ->
                    async {
                        gate.withPermit {
                            val pageBody = fetchWithRetry("/playlist/?id=$playlistId&offset=$offset&limit=$pageSize")
                            val pageResponse = decodeEntity<PlaylistResponse>(pageBody, "playlist")
                            (pageResponse.items ?: pageResponse.tracks ?: emptyList()).playlistTracks()
                        }
                    }
                }.awaitAll()
            }
            tracks = tracks + pages.flatten()
        }

        return Playlist(
            uuid = response.uuid,
            title = response.title,
            description = response.description,
            numberOfTracks = response.numberOfTracks,
            duration = response.duration,
            cover = response.cover ?: response.squareImage ?: response.image,
            creator = response.creator?.let { PlaylistCreator(it.id, it.name) },
            tracks = tracks
        )
    }

    // --- Streaming ---

    /**
     * [expectAtmos]: TIDAL listed a Dolby Atmos mix for the track when it was
     * queued (downloads only; it outlives [knownAtmos], which a restart
     * empties).
     */
    suspend fun getTrackStream(
        trackId: Long,
        quality: AudioQuality,
        forDownload: Boolean = false,
        expectAtmos: Boolean = false,
    ): TrackStream {
        // A Deezer id means nothing to Qobuz or TIDAL — both would answer with
        // whatever recording happens to have that number. Deezer picks are
        // served by /api/deezer/download (getDeezerDownloadUrl) and never get
        // here; a bare Deezer id arriving at this point has no stream.
        if (qobuzIdRegistry.isDeezerTrack(trackId) && !qobuzIdRegistry.isQobuzTrack(trackId)) {
            throw IllegalStateException(
                "Track $trackId is a Deezer track; refusing to resolve it against Qobuz or TIDAL"
            )
        }

        // Each catalogue downloads from its own server and nowhere else: a
        // Qobuz id from the Qobuz server, any other id (a TIDAL one) from the
        // TIDAL server. Never the other one — a TIDAL id on Qobuz names some
        // other recording, which would be saved under this track's tags.
        if (forDownload) {
            // With TIDAL's download quality on Dolby Atmos, a TIDAL track with
            // an Atmos mix downloads that mix: the E-AC-3 JOC .m4a, untouched.
            // A track TIDAL lists as stereo only downloads its stereo tier.
            val listedAtmos = expectAtmos || knownAtmos[trackId] == true
            val atmosOn = preferences.tidalDownloadAtmos.first()
            if (!qobuzIdRegistry.isQobuzTrack(trackId)) {
                // Said either way, so a debug log shows why a download is stereo.
                android.util.Log.i(
                    "HiFiApiClient",
                    "TIDAL Atmos $trackId (download): " + when {
                        !atmosOn -> "not asked, TIDAL's download quality is not Dolby Atmos"
                        !listedAtmos && knownAtmos[trackId] == false -> "not asked, TIDAL lists the track as stereo only"
                        else -> "asking the TIDAL server (listed as Atmos: $listedAtmos)"
                    },
                )
            }
            if (!qobuzIdRegistry.isQobuzTrack(trackId) &&
                (listedAtmos || knownAtmos[trackId] == null) &&
                atmosOn
            ) {
                when (val atmos = tidalAtmos(trackId, TIDAL_ATMOS_DOWNLOAD_TIMEOUT_MS)) {
                    is AtmosAnswer.File -> return TrackStream(
                        track = Track(id = trackId, title = "", duration = 0),
                        streamUrl = atmos.url,
                        isDash = false,
                        replayGain = ReplayGainValues(),
                        isDolbyAtmos = true,
                    )
                    // TIDAL has an Atmos mix and Atmos was asked for: saving the
                    // stereo FLAC in its place is not what was asked. The
                    // download fails and says why; a stereo download quality
                    // is how to get the FLAC. No answer at all is not that
                    // verdict: an IOException, which the queue tries again.
                    is AtmosAnswer.Unavailable -> if (listedAtmos) {
                        if (atmos.noAnswer) throw java.io.IOException("Dolby Atmos: ${atmos.reason}")
                        throw IllegalStateException("Dolby Atmos unavailable: ${atmos.reason}")
                    }
                }
            }
            val url = if (qobuzIdRegistry.isQobuzTrack(trackId)) {
                // Not wrapped in runCatching: an IOException (no answer at
                // all) has to reach TrackDownloader as itself, which retries
                // it, and a cancellation has to stay a cancellation. Only a
                // server that answered without a link is a verdict.
                resolveQobuzDownloadUrl(trackId, quality)
                    ?: throw IllegalStateException("Qobuz could not serve track $trackId")
            } else {
                resolveTidalDownloadUrl(trackId, quality)
            }
            return TrackStream(
                track = Track(id = trackId, title = "", duration = 0),
                streamUrl = url,
                isDash = false,
                replayGain = ReplayGainValues()
            )
        }

        // Qobuz ids are not TIDAL ids. Querying /track/ with one either 404s or
        // returns a different recording entirely, which then gets written to
        // disk under this track's tags. Fail loudly instead; callers already
        // handle a failed stream lookup, and the Apple branch of TrackDownloader
        // refuses cross-catalog substitution for exactly this reason.
        if (qobuzIdRegistry.isQobuzTrack(trackId)) {
            throw IllegalStateException(
                "Track $trackId is a Qobuz track; refusing to resolve it against TIDAL"
            )
        }

        // TIDAL Dolby Atmos: the HiFi API's /track/ only serves stereo, so
        // when the user prefers Atmos ask the TrypT HiFi instance for the
        // track's full E-AC-3 JOC mix (bed + objects, untouched). The Atmos
        // renderer then renders it to binaural or the speaker layout. Falls
        // through to the stereo stream when the track has no Atmos mix or the
        // instance isn't set / can't serve it.
        // A track TIDAL already listed without an Atmos mix goes straight to
        // stereo instead of costing a round trip to ask.
        if (!forDownload && knownAtmos[trackId] != false && preferences.tidalAtmosPreferred.first()) {
            (tidalAtmos(trackId, TIDAL_ATMOS_TIMEOUT_MS) as? AtmosAnswer.File)?.let { atmos ->
                android.util.Log.i("HiFiApiClient", "TIDAL Atmos $trackId (playback): playing the Atmos mix")
                return TrackStream(
                    track = Track(id = trackId, title = "", duration = 0),
                    streamUrl = atmos.url,
                    isDash = false,
                    replayGain = ReplayGainValues()
                )
            }
        }

        val body = fetchWithRetry(
            "/track/?id=$trackId&quality=${quality.apiValue}",
            instanceType = InstanceType.STREAMING
        )
        val streamResponse = decodeData<TrackStreamResponse>(body)

        val streamUrl = extractStreamUrlFromManifest(streamResponse.manifest)
        val isDash = streamUrl?.let(::isDashManifest) == true

        if (streamUrl == null) {
            // Fallback to lower quality
            if (quality == AudioQuality.HI_RES) {
                return getTrackStream(trackId, AudioQuality.LOSSLESS, forDownload)
            }
            throw Exception("Could not extract stream URL for track $trackId")
        }

        // Get track info for metadata
        val trackInfo = try {
            val infoBody = fetchWithRetry("/info/?id=$trackId")
            decodeData<TrackInfoResponse>(infoBody)
        } catch (_: Exception) {
            null
        }

        val track = Track(
            id = trackId,
            title = trackInfo?.title ?: "",
            duration = trackInfo?.duration ?: 0,
            artist = trackInfo?.artist?.toDomain(),
            artists = trackInfo?.artists?.map { it.toDomain() } ?: emptyList(),
            album = trackInfo?.album?.toDomain(),
            audioQuality = trackInfo?.audioQuality,
            explicit = trackInfo?.explicit ?: false,
            trackNumber = trackInfo?.trackNumber,
            volumeNumber = trackInfo?.volumeNumber
        )

        return TrackStream(
            track = track,
            streamUrl = streamUrl,
            isDash = isDash,
            replayGain = ReplayGainValues(
                trackReplayGain = streamResponse.trackReplayGain,
                trackPeakAmplitude = streamResponse.trackPeakAmplitude,
                albumReplayGain = streamResponse.albumReplayGain,
                albumPeakAmplitude = streamResponse.albumPeakAmplitude
            )
        )
    }

    /** What the TIDAL server said when asked for a track's Dolby Atmos file. */
    private sealed interface AtmosAnswer {
        data class File(val url: String) : AtmosAnswer
        /**
         * [noAnswer]: the server never answered (the call failed or timed
         * out), which says nothing about the track. A download tries again
         * rather than failing for good.
         */
        data class Unavailable(val reason: String, val noAnswer: Boolean = false) : AtmosAnswer
    }

    /**
     * The TIDAL server's link to TIDAL track [trackId]'s Dolby Atmos file
     * (GET /api/tidal/download-music?atmos=true), or why there is none: no
     * TIDAL server is set, it is a plain HiFi API server without that route,
     * the track has no Atmos mix, the server did not answer within
     * [timeoutMs], or the call failed. Asked of the TIDAL server, never the
     * Qobuz one: Atmos is TIDAL's stream, served by whoever serves TIDAL. The
     * link is Range-capable once assembled and streams progressively before.
     * Every refusal is logged, so a debug log says why a track played or
     * downloaded in stereo.
     */
    private suspend fun tidalAtmos(trackId: Long, timeoutMs: Long): AtmosAnswer {
        val answer = tidalAtmosAnswer(trackId, timeoutMs)
        if (answer is AtmosAnswer.Unavailable) {
            android.util.Log.w("HiFiApiClient", "TIDAL Atmos $trackId: ${answer.reason}")
        }
        return answer
    }

    private suspend fun tidalAtmosAnswer(trackId: Long, timeoutMs: Long): AtmosAnswer {
        val instance = instanceManager.tidalInstanceOrNull()
            ?: return AtmosAnswer.Unavailable("no TIDAL server is set")
        val base = instance.url.trimEnd('/')
        return withTimeoutOrNull(timeoutMs) {
            try {
                val res = httpClient.get("$base/api/tidal/download-music?track_id=$trackId&atmos=true") {
                    // The engine's 30 s read timeout would otherwise end the
                    // wait long before [timeoutMs]: a download allows 90 s for
                    // the server to start the Atmos build and answer.
                    timeout {
                        socketTimeoutMillis = timeoutMs
                        requestTimeoutMillis = timeoutMs
                    }
                }
                val data = runCatching { json.parseToJsonElement(res.bodyAsText()) as? JsonObject }.getOrNull()
                if (!res.status.isSuccess()) {
                    // TrypT HiFi says why in {success: false, error}.
                    val error = (data?.get("error") as? JsonPrimitive)?.contentOrNull
                    return@withTimeoutOrNull AtmosAnswer.Unavailable(
                        error ?: if (res.status.value == 404) {
                            // A plain HiFi API server has no such route, so no
                            // track on it downloads in Atmos: say that, rather
                            // than a bare status every Atmos track repeats.
                            "this TIDAL server has no Atmos downloads (HTTP 404); " +
                                "a stereo download quality gets the FLAC"
                        } else {
                            "the TIDAL server answered HTTP ${res.status.value}"
                        }
                    )
                }
                val payload = data?.get("data") as? JsonObject
                    ?: return@withTimeoutOrNull AtmosAnswer.Unavailable("the TIDAL server sent no Atmos details")
                // Only accept a stream the instance confirms carries JOC objects.
                val stream = payload["stream"] as? JsonObject
                val joc = (stream?.get("extensionType") as? JsonPrimitive)?.contentOrNull
                if (joc != null && !joc.equals("JOC", ignoreCase = true)) {
                    return@withTimeoutOrNull AtmosAnswer.Unavailable("the stream is E-AC-3 $joc, not Dolby Atmos (JOC)")
                }
                (payload["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?.let { AtmosAnswer.File(absoluteUrl(it, base)) }
                    ?: AtmosAnswer.Unavailable("the TIDAL server sent no link")
            } catch (e: kotlinx.coroutines.CancellationException) {
                // The timeout below, or the caller cancelling: never swallowed.
                throw e
            } catch (e: java.io.IOException) {
                AtmosAnswer.Unavailable(e.message ?: e.javaClass.simpleName, noAnswer = true)
            } catch (e: Exception) {
                AtmosAnswer.Unavailable(e.message ?: e.javaClass.simpleName)
            }
        } ?: AtmosAnswer.Unavailable("the TIDAL server did not answer within ${timeoutMs / 1000} s", noAnswer = true)
    }

    // --- Recommendations ---

    suspend fun getRecommendations(trackId: Long): List<Track> =
        withContext(Dispatchers.Default) { fetchRecommendations(trackId) }

    private suspend fun fetchRecommendations(trackId: Long): List<Track> {
        // TIDAL's /recommendations is keyed by TIDAL id; a Deezer id would seed
        // the radio from some other song entirely.
        if (qobuzIdRegistry.isDeezerTrack(trackId) && !qobuzIdRegistry.isQobuzTrack(trackId)) return emptyList()
        val body = fetchWithRetry("/recommendations/?id=$trackId", minVersion = "2.4")
        // TIDAL lists each recommendation as {track: {...}, sources}.
        return HifiPayload.tracks(json, body).map { apiTrack ->
            // Recommendations may return incomplete metadata, so fetch full info
            if (apiTrack.title.isBlank() && apiTrack.id != 0L) {
                try {
                    val infoBody = fetchWithRetry("/info/?id=${apiTrack.id}")
                    val info = decodeData<TrackInfoResponse>(infoBody)
                    Track(
                        id = apiTrack.id,
                        title = info.title,
                        duration = info.duration,
                        artist = info.artist?.toDomain(),
                        artists = info.artists.map { it.toDomain() },
                        album = info.album?.toDomain(),
                        audioQuality = info.audioQuality,
                        explicit = info.explicit,
                        trackNumber = info.trackNumber,
                        volumeNumber = info.volumeNumber
                    )
                } catch (_: Exception) {
                    apiTrack.toDomain()
                }
            } else {
                apiTrack.toDomain()
            }
        }
    }

    // --- Lyrics ---

    suspend fun getLyrics(trackId: Long, convertToRomaji: Boolean = false): Lyrics? =
        withContext(Dispatchers.Default) { fetchLyrics(trackId, convertToRomaji) }

    private suspend fun fetchLyrics(trackId: Long, convertToRomaji: Boolean): Lyrics? {
        // The /lyrics endpoint is keyed by TIDAL track id. Qobuz ids live in a
        // separate namespace, so querying TIDAL with one either 404s or — worse
        // — returns a *different* track's synced lyrics: right-looking text that
        // is never in sync. Skip TIDAL for known Qobuz ids; callers fall back to
        // the metadata-based LRCLib lookup instead.
        if (qobuzIdRegistry.isQobuzTrack(trackId) || qobuzIdRegistry.isDeezerTrack(trackId)) return null
        return try {
            val body = fetchWithRetry("/lyrics/?id=$trackId")
            // hifi-api sends {version, lyrics: {lyrics, subtitles, ...}}.
            val response = decodeEntity<LyricsResponse>(body, "lyrics")
            parseLyrics(response, convertToRomaji)
        } catch (_: Exception) {
            null
        }
    }

    // --- Helper Methods ---

    fun extractStreamUrlFromManifest(manifest: String?): String? {
        if (manifest == null) return null

        // Try base64 decode
        val decoded = try {
            String(Base64.decode(manifest, Base64.DEFAULT))
        } catch (_: Exception) {
            manifest
        }

        // Check if DASH XML
        if (decoded.contains("<MPD")) {
            return decoded // Return raw MPD for ExoPlayer DashMediaSource
        }

        // Try JSON parse
        try {
            val manifestJson = json.decodeFromString<ManifestJson>(decoded)
            if (manifestJson.urls.isNotEmpty()) {
                return manifestJson.urls.sortedByQuality().first()
            }
        } catch (_: Exception) {
            // Not JSON
        }

        // Try as plain URL
        val urlRegex = Regex("https?://[\\w\\-.~:/?#\\[\\]@!$&'()*+,;=%]+")
        urlRegex.find(decoded)?.let { return it.value }

        return null
    }

    private fun List<String>.sortedByQuality(): List<String> {
        val keywords = listOf("flac", "lossless", "hi-res", "high")
        return sortedBy { url ->
            val lower = url.lowercase()
            keywords.indexOfFirst { lower.contains(it) }.let { if (it >= 0) it else 999 }
        }
    }

    // Some API responses wrap data in { data: ... }. Read off the parsed tree
    // rather than printed back to text and parsed a second time; see
    // HifiPayload.decodeData.
    private inline fun <reified T> decodeData(body: String): T =
        HifiPayload.decodeData(json, json.serializersModule.serializer<T>(), body)

    private inline fun <reified T> decodeEntity(body: String, key: String): T =
        HifiPayload.decodeEntity(json, json.serializersModule.serializer<T>(), body, key)

    // Track search is one flat page; artist, album and playlist search are
    // TIDAL top-hits answers, a page per type. See HifiPayload.
    private fun parseSearchResponse(body: String, kind: HifiPayload.Kind): SearchResponse =
        HifiPayload.search(json, body, kind)

    private fun parseLyrics(response: LyricsResponse, convertToRomaji: Boolean): Lyrics? {
        val subtitles = response.subtitles ?: return response.lyrics?.let { raw ->
            val text = if (convertToRomaji) RomajiConverter.convert(raw) else raw
            Lyrics(lines = text.split("\n").map { line -> LyricLine(0, line) }, isSynced = false)
        }

        // Parse LRC-style subtitles (including enhanced word-level [mm:ss.ms]<mm:ss.ms>word)
        val lines = mutableListOf<LyricLine>()
        val lrcLineRegex = Regex("\\[(\\d+):(\\d+\\.\\d+)](.*)")
        val lrcWordRegex = Regex("<(\\d+):(\\d+\\.\\d+)>([^<]*)")

        subtitles.split("\n").forEach { rawLine ->
            lrcLineRegex.find(rawLine)?.let { lineMatch ->
                val minutes = lineMatch.groupValues[1].toLongOrNull() ?: 0
                val seconds = lineMatch.groupValues[2].toDoubleOrNull() ?: 0.0
                val lineTimeMs = (minutes * 60 * 1000) + (seconds * 1000).toLong()
                val lineContent = lineMatch.groupValues[3]

                // Extract word-level sync if present. In enhanced LRC each
                // `<mm:ss.cs>` tag marks where ITS word starts, so word_i spans
                // [t_i, t_{i+1}). The previous logic used the prior tag as the
                // start, which shifted every word one slot early (and gave the
                // first word a zero-width span) — i.e. karaoke was always out of
                // sync. Pair each tag with the next tag's time as its end.
                val rawWords = lrcWordRegex.findAll(lineContent).map { wordMatch ->
                    val wMinutes = wordMatch.groupValues[1].toLongOrNull() ?: 0
                    val wSeconds = wordMatch.groupValues[2].toDoubleOrNull() ?: 0.0
                    val wordTimeMs = (wMinutes * 60 * 1000) + (wSeconds * 1000).toLong()
                    var wordText = wordMatch.groupValues[3].trim()
                    if (convertToRomaji) wordText = RomajiConverter.convert(wordText)
                    wordTimeMs to wordText
                }.filter { it.second.isNotBlank() }.toList()

                val words = rawWords.mapIndexed { i, (startMs, wordText) ->
                    val endMs = rawWords.getOrNull(i + 1)?.first ?: (startMs + 2000)
                    LyricWord(startMs = startMs, endMs = endMs, text = wordText)
                }

                var finalText = if (words.isEmpty()) lineContent.trim() else words.joinToString(" ") { it.text }
                if (convertToRomaji && words.isEmpty()) finalText = RomajiConverter.convert(finalText)

                if (finalText.isNotBlank()) {
                    lines.add(LyricLine(timeMs = lineTimeMs, text = finalText, words = words))
                }
            }
        }

        return if (lines.isNotEmpty()) {
            Lyrics(lines = lines, isSynced = true)
        } else {
            val raw = subtitles.split("\n")
            Lyrics(
                lines = raw.map { LyricLine(0, if (convertToRomaji) RomajiConverter.convert(it) else it) },
                isSynced = false
            )
        }
    }

    private fun String.encodeUrl(): String {
        return java.net.URLEncoder.encode(this, "UTF-8")
    }

    // --- Qobuz (trypt-hifi) download resolution -----------------------------
    //
    // The trypt-hifi frontend at https://<host>/ ships a SPA, but the same
    // origin also exposes a JSON API under /api/. The download flow seen in
    // the frontend's network trace is:
    //
    //   1. GET /api/download-music?track_id=<id>&quality=<qobuz_code>
    //        → small JSON envelope with a stream URL (per-request HMAC-signed)
    //   2. GET that returned URL  → audio bytes (FLAC for quality 6/7/27,
    //                                MP3 for 5)
    //
    // Step 2 is just a regular byte download, which TrackDownloader already
    // handles. So all we need to do is resolve step 1 and return the URL.

    // Public entry point for callers (TrackDownloader via getTrackStream, the
    // streaming cache manager, etc.) that need to resolve a Qobuz file URL
    // without the TIDAL fallthrough getTrackStream(forDownload=true) does.
    suspend fun getQobuzDownloadUrl(trackId: Long, quality: AudioQuality): String? =
        resolveQobuzDownloadUrl(trackId, quality)

    private suspend fun resolveQobuzDownloadUrl(trackId: Long, quality: AudioQuality): String? {
        val instance = instanceManager.qobuzInstanceOrNull() ?: return null
        val base = instance.url.trimEnd('/')
        val code = quality.qobuzCode()
        val response = httpClient.get("$base/api/download-music?track_id=$trackId&quality=$code")
        if (!response.status.isSuccess()) return null
        val body = response.bodyAsText()
        val resolved = extractQobuzFileUrlFromEnvelope(body, base)
            ?: extractQobuzFileUrl(body, base)
        return resolved
            // Hi-Res isn't always available on Qobuz — fall back to lossless
            // exactly like the TIDAL path does, instead of failing the
            // download.
            ?: if (quality == AudioQuality.HI_RES) {
                resolveQobuzDownloadUrl(trackId, AudioQuality.LOSSLESS)
            } else null
    }

    /**
     * A TIDAL track as one whole file to download, from the TIDAL server only.
     *
     * A TrypT HiFi server answers GET /api/tidal/download-music (the same
     * quality codes as Qobuz's route) with a link to a single file, and
     * assembles it server-side when TIDAL delivers the track as DASH segments
     * — which, logged in with an account's own credentials, it does for every
     * quality. A plain HiFi API server has no such route (404), so its /track/
     * manifest is used instead: fine when it names one file, but a DASH
     * manifest is not a file, and is reported rather than passed on as a URL.
     */
    private suspend fun resolveTidalDownloadUrl(trackId: Long, quality: AudioQuality): String {
        val instance = instanceManager.tidalInstanceOrNull() ?: throw NoInstancesConfiguredException()
        val base = instance.url.trimEnd('/')
        val res = httpClient.get("$base/api/tidal/download-music?track_id=$trackId&quality=${quality.qobuzCode()}")
        val body = res.bodyAsText()
        if (res.status.isSuccess()) {
            extractQobuzFileUrlFromEnvelope(body, base)?.let { return it }
        }
        if (res.status.value != 404) {
            throw Exception("TIDAL could not serve track $trackId: ${envelopeError(body) ?: "HTTP ${res.status.value}"}")
        }
        return tidalManifestFileUrl(trackId, quality)
    }

    /** The one file a HiFi API /track/ manifest names, for [resolveTidalDownloadUrl]. */
    private suspend fun tidalManifestFileUrl(trackId: Long, quality: AudioQuality): String {
        val body = fetchWithRetry("/track/?id=$trackId&quality=${quality.apiValue}", instanceType = InstanceType.STREAMING)
        val manifest = decodeData<TrackStreamResponse>(body).manifest
        val url = extractStreamUrlFromManifest(manifest)
        return when {
            url == null && quality == AudioQuality.HI_RES -> tidalManifestFileUrl(trackId, AudioQuality.LOSSLESS)
            url == null -> throw Exception("TIDAL sent no stream for track $trackId")
            // TIDAL sends its hi-res tier as DASH segments, which only a TrypT
            // HiFi server can join into a file. Its CD tier is one FLAC, so a
            // hi-res download falls back to that, as it does with no stream.
            // A link to an .mpd is the same thing at one remove: saved, it is
            // the manifest's XML under an audio name.
            isDashManifest(url) && quality == AudioQuality.HI_RES ->
                tidalManifestFileUrl(trackId, AudioQuality.LOSSLESS)
            isDashManifest(url) -> throw Exception(
                "TIDAL sent track $trackId as DASH segments; only a TrypT HiFi server can download those as a file"
            )
            else -> url
        }
    }

    /** The `error` a TrypT HiFi {success:false, error} body carries, if it is a string. */
    private fun envelopeError(body: String): String? = runCatching {
        (json.parseToJsonElement(body) as? JsonObject)?.get("error")?.jsonPrimitive?.contentOrNull
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun extractQobuzFileUrlFromEnvelope(body: String, base: String): String? {
        val parsed = runCatching { json.decodeFromString<QobuzDownloadEnvelope>(body) }.getOrNull()
            ?: return null
        if (!parsed.success && parsed.data == null && parsed.url == null
            && parsed.fileUrl == null && parsed.streamUrl == null && parsed.downloadUrl == null) {
            return null
        }
        val candidate = parsed.url
            ?: parsed.fileUrl
            ?: parsed.streamUrl
            ?: parsed.downloadUrl
            ?: parsed.data?.url
            ?: parsed.data?.fileUrl
            ?: parsed.data?.streamUrl
            ?: parsed.data?.downloadUrl
        return candidate?.let { absoluteUrl(it, base) }
    }

    // Qobuz exposes four quality codes; map our 4-tier AudioQuality onto them.
    // Reference: 5 = MP3 320kbps, 6 = FLAC 16/44.1, 7 = FLAC 24/96, 27 = FLAC
    // hi-res. Quality 27 was the one observed in the captured request.
    private fun AudioQuality.qobuzCode(): Int = when (this) {
        AudioQuality.LOW, AudioQuality.HIGH -> 5
        AudioQuality.LOSSLESS -> 6
        AudioQuality.HI_RES -> 27
    }

    // Defensive parser — the response body is short JSON but the field name
    // hasn't been verified, so we try a handful of common shapes (top-level
    // url, file_url, stream_url, download_url, nested data.url) and finally
    // fall back to a regex scan for any /api/file? URL hosted on the same
    // instance. Returns null if no candidate is found.
    private fun extractQobuzFileUrl(body: String, base: String): String? {
        val parsed = runCatching { json.parseToJsonElement(body) }.getOrNull()
        val direct = (parsed as? JsonObject)?.let { obj ->
            obj["url"]?.jsonPrimitive?.contentOrNull
                ?: obj["file_url"]?.jsonPrimitive?.contentOrNull
                ?: obj["stream_url"]?.jsonPrimitive?.contentOrNull
                ?: obj["download_url"]?.jsonPrimitive?.contentOrNull
                ?: (obj["data"] as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull
        } ?: (parsed as? JsonPrimitive)?.contentOrNull
        if (!direct.isNullOrBlank()) return absoluteUrl(direct, base)

        // Regex fallback — match either the full URL or the relative path
        // and resolve against the instance base. Trace showed the frontend's
        // file URL begins with "file?uid=...&eid=...&hmac=...", so we accept
        // both /api/file?... and bare file?... shapes.
        val urlMatch = Regex("https?://[^\"\\s]*?/api/file\\?[^\"\\s]+").find(body)?.value
        if (urlMatch != null) return urlMatch
        val pathMatch = Regex("/?(?:api/)?file\\?[^\"\\s]+").find(body)?.value
        return pathMatch?.let { absoluteUrl(it, base) }
    }

    private fun absoluteUrl(value: String, base: String): String {
        return when {
            value.startsWith("http://") || value.startsWith("https://") -> value
            value.startsWith("/api/") -> base + value
            value.startsWith("/") -> "$base/api${value}".replace("/api/api/", "/api/")
            else -> "$base/api/$value"
        }
    }

    // Resolve the playable URL for an Apple track: hit /api/apple/download-music,
    // which returns the wrapper-resolved manifest, and read delivery.streamUrl —
    // the cloud-cached decrypted file (Range-capable). Atmos-flagged tracks request
    // the atmos variant. Returns null when Apple isn't configured / not yet cached.
    suspend fun getAppleStreamUrl(appleId: Long, quality: AudioQuality, atmos: Boolean): String? {
        // Apple picks its own format ladder (see PreferencesManager.appleQuality),
        // independent of the Qobuz/TIDAL tier. Atmos is a separate master rather
        // than a higher tier, so it is a toggle layered on top. `atmos` from the
        // caller (a THX-flagged release) forces it on for that track.
        //
        // The atmos -> stereo fallback is the WRAPPER's job, not ours: it sees
        // the downloader's exit code and can start the stereo job the moment the
        // atmos one comes up empty. Doing it here would mean polling out a full
        // 210s timeout before even discovering there is no Atmos master.
        val stereoCode = preferences.appleQuality.first().code
        val wantAtmos = atmos || preferences.appleAtmosPreferred.first()
        val q = if (wantAtmos) "atmos" else stereoCode
        val fallback = if (wantAtmos) stereoCode else null

        // Tailnet-direct: when a home wrapper/agent URL is set, decrypt + stream
        // straight from the PC over Tailscale — no cloud. Trigger the decrypt, then
        // poll the agent's /files endpoint until it serves (short polls, so it's
        // robust to HTTP client timeouts while the decrypt runs, up to ~3.5 min).
        val agentUrl = preferences.appleWrapperUrl.first()?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }
        if (agentUrl != null) {
            val secret = preferences.appleWrapperSecret.first().orEmpty()
            val fileUrl = "$agentUrl/files/$appleId.m4a"
            val fallbackField = fallback?.let { ""","fallback":"$it"""" } ?: ""
            val kicked = runCatching {
                httpClient.post("$agentUrl/decrypt") {
                    header("X-Agent-Secret", secret)
                    contentType(ContentType.Application.Json)
                    setBody("""{"adamId":"$appleId","quality":"$q"$fallbackField}""")
                }.status.value
            }
            android.util.Log.i(
                "HiFiApiClient",
                "Apple $appleId (q=$q${fallback?.let { " fallback=$it" } ?: ""}): POST /decrypt -> " +
                    "${kicked.getOrNull() ?: "unreachable: ${kicked.exceptionOrNull()?.message}"}",
            )
            val deadline = System.currentTimeMillis() + 210_000L
            var polls = 0
            while (System.currentTimeMillis() < deadline) {
                val ready = runCatching {
                    val code = httpClient.get(fileUrl) { header("Range", "bytes=0-0") }.status.value
                    code == 200 || code == 206
                }.getOrDefault(false)
                if (ready) {
                    android.util.Log.i("HiFiApiClient", "Apple $appleId: wrapper served after ${polls * 2.5}s")
                    return fileUrl
                }
                polls++
                delay(2500)
            }
            // Deliberately no fallback: an Apple track comes from the wrapper or
            // not at all. Substituting Qobuz/TIDAL here would silently hand back
            // a different master than the one that was picked.
            android.util.Log.w("HiFiApiClient", "Apple $appleId: wrapper never served the file (gave up after 210s)")
            return null
        }

        // No wrapper configured. An Apple track is only ever served by the
        // wrapper — never by Qobuz or TIDAL — so the cloud endpoint is the sole
        // alternative, and it is itself wrapper-backed (/api/apple/* proxies a
        // wrapper deployment). If neither exists the track is simply not
        // obtainable; callers must fail rather than substitute another catalog.
        android.util.Log.i(
            "HiFiApiClient",
            "Apple $appleId: no agent/wrapper URL set - falling back to the cloud wrapper endpoint",
        )
        val instance = instanceManager.appleInstanceOrNull() ?: return null
        val base = instance.url.trimEnd('/')
        return withTimeoutOrNull(QOBUZ_REQUEST_TIMEOUT_MS) {
            runCatching {
                val res = httpClient.get("$base/api/apple/download-music?track_id=$appleId&quality=$q")
                if (!res.status.isSuccess()) return@runCatching null
                val env = json.decodeFromString<tf.monochrome.android.data.api.model.AppleDownloadEnvelope>(res.bodyAsText())
                env.data?.manifest?.delivery?.streamUrl?.takeIf { it.isNotBlank() }?.let { absoluteUrl(it, base) }
            }.getOrNull()
        }
    }

}

// --- Qobuz item → domain mappers (file-private extensions) -----------------

private fun QobuzRelease.toDomainAlbum(): tf.monochrome.android.domain.model.Album {
    val cover = image?.large ?: image?.small ?: image?.thumbnail
    val typeLabel = if ((tracksCount ?: 0) <= 4) "EP" else "ALBUM"
    return tf.monochrome.android.domain.model.Album(
        id = qobuzId ?: id?.hashCode()?.toLong() ?: 0L,
        title = listOfNotNull(title.takeIf { it.isNotBlank() }, version?.takeIf { it.isNotBlank() })
            .joinToString(" — "),
        numberOfTracks = tracksCount,
        cover = cover,
        explicit = parentalWarning,
        type = typeLabel,
        duration = duration,
        version = version,
        isThxSpatialAudio = tf.monochrome.android.domain.model.isThxSpatialAudio(title, version),
    )
}

private fun QobuzAlbumItem.toDomainAlbum(): tf.monochrome.android.domain.model.Album {
    val resolvedArtist = artist?.toDomainArtistRef()
    val resolvedArtists = artists.map { it.toDomainArtistRef() }
    val cover = image?.large ?: image?.small ?: image?.thumbnail
    val explicit = parentalWarning
    val typeLabel = if ((tracksCount ?: 0) <= 4) "EP" else "ALBUM"
    return tf.monochrome.android.domain.model.Album(
        id = qobuzId ?: id?.hashCode()?.toLong() ?: 0L,
        title = listOfNotNull(title.takeIf { it.isNotBlank() }, version?.takeIf { it.isNotBlank() })
            .joinToString(" — "),
        artist = resolvedArtist,
        artists = resolvedArtists,
        numberOfTracks = tracksCount,
        releaseDate = releaseDateOriginal,
        cover = cover,
        explicit = explicit,
        type = typeLabel,
        duration = duration,
        version = version,
        isThxSpatialAudio = tf.monochrome.android.domain.model.isThxSpatialAudio(title, version),
        // Qobuz has always sent this; the mapper just never read it. The slug
        // is the catalogue's own taxonomy key and the more stable of the two.
        genre = genre?.name,
        genreSlug = genre?.slug,
    )
}

private fun QobuzTrackItem.toDomainTrack(
    fallbackAlbum: tf.monochrome.android.domain.model.Album? = null,
): tf.monochrome.android.domain.model.Track {
    val resolvedAlbum = album?.toDomainAlbum() ?: fallbackAlbum
    // performer is the track-level primary artist ({id, name}). Fall back to
    // the album's main artist when missing (the response always populates one
    // or the other).
    val resolvedArtist = performer?.toDomainArtist()
        ?: album?.artist?.toDomainArtistRef()
        ?: fallbackAlbum?.artist
    // Qobuz track payloads carry only a single `performer`; the structured
    // multi-artist credits (main + featured, each with an id) live on the album.
    // Merge the primary performer with the album's *performing* artists so a
    // track credited to several artists can wire each name to its own profile.
    // Composer/producer-only credits are dropped (not artist-page material).
    val creditedArtists = (listOfNotNull(resolvedArtist) +
        (album?.artists?.filter { it.isPerformingCredit() }?.map { it.toDomainArtistRef() } ?: emptyList()))
        .filter { it.id != 0L }
        .distinctBy { it.id }
    return tf.monochrome.android.domain.model.Track(
        id = id ?: 0L,
        title = listOfNotNull(title.takeIf { it.isNotBlank() }, version?.takeIf { it.isNotBlank() })
            .joinToString(" — "),
        duration = duration ?: 0,
        artist = resolvedArtist,
        artists = creditedArtists.ifEmpty { listOfNotNull(resolvedArtist) },
        album = resolvedAlbum,
        audioQuality = if (hires) "HI_RES_LOSSLESS" else if ((maximumBitDepth ?: 0) >= 16) "LOSSLESS" else null,
        explicit = parentalWarning,
        trackNumber = trackNumber,
        volumeNumber = mediaNumber,
        channelCount = maximumChannelCount,
        version = version,
        isThxSpatialAudio = tf.monochrome.android.domain.model.isThxSpatialAudio(
            title = title, version = version,
            albumTitle = album?.title, albumVersion = album?.version,
        ) || (fallbackAlbum?.isThxSpatialAudio == true),
    )
}

private fun QobuzPerson.toDomainArtist(): tf.monochrome.android.domain.model.Artist =
    tf.monochrome.android.domain.model.Artist(
        id = id ?: 0L,
        name = name,
        picture = null,
    )

private fun QobuzArtistItem.toDomainArtist(): tf.monochrome.android.domain.model.Artist =
    tf.monochrome.android.domain.model.Artist(
        id = id ?: 0L,
        name = name,
        picture = image?.large ?: image?.small ?: picture,
    )

private fun QobuzArtistRef.toDomainArtistRef(): tf.monochrome.android.domain.model.Artist =
    tf.monochrome.android.domain.model.Artist(
        id = id ?: 0L,
        name = name,
        picture = image?.large ?: image?.small ?: picture,
    )

/**
 * Whether this album credit is a performing artist (main or featured) — the kind
 * worth a clickable artist link — versus a composer/producer/writer-only credit.
 * Credits with no declared role are treated as performers (the common case for
 * the album's primary artists). Role strings are matched leniently because Qobuz
 * uses varying separators/casing (e.g. "main-artist", "MainArtist", "Featured Artist").
 */
private fun QobuzArtistRef.isPerformingCredit(): Boolean {
    if (roles.isEmpty()) return true
    return roles.any { role ->
        val key = role.lowercase().filter { it.isLetter() }
        key.contains("mainartist") || key.contains("featuredartist") ||
            key.contains("performer") || key == "artist"
    }
}

// Qobuz hashes artist images in the response; the actual URL is a templated
// CDN path. "large" is a reasonable default for the artist detail screen.
private fun QobuzArtistImages.portraitUrl(size: String = "large"): String? {
    val p = portrait ?: return null
    val hash = p.hash ?: return null
    val format = p.format ?: "jpg"
    return "https://static.qobuz.com/images/artists/covers/$size/$hash.$format"
}

private fun QobuzSimilarArtist.toDomainArtist(): tf.monochrome.android.domain.model.Artist? {
    val artistId = id ?: return null
    return tf.monochrome.android.domain.model.Artist(
        id = artistId,
        name = name?.display ?: "",
        picture = images?.portraitUrl(size = "medium"),
    )
}

private fun QobuzNamedRef.toDomainArtist(): tf.monochrome.android.domain.model.Artist =
    tf.monochrome.android.domain.model.Artist(
        id = id ?: 0L,
        name = name?.display ?: "",
    )

// Top-tracks on the artist endpoint use a different shape than QobuzTrackItem
// (rights/physical_support/audio_info wrappers, nested name objects). Map
// directly so the artist screen surfaces playable rows.
private fun QobuzArtistTopTrack.toDomainTrack(): tf.monochrome.android.domain.model.Track? {
    val trackId = id ?: return null
    val resolvedAlbum = album?.toDomainAlbum()
    val resolvedArtist = artist?.toDomainArtist() ?: album?.artist?.toDomainArtistRef()
    val audioQuality = when {
        rights?.hiresStreamable == true -> "HI_RES_LOSSLESS"
        (audioInfo?.maximumBitDepth ?: 0) >= 16 -> "LOSSLESS"
        else -> null
    }
    return tf.monochrome.android.domain.model.Track(
        id = trackId,
        title = listOfNotNull(title.takeIf { it.isNotBlank() }, version?.takeIf { it.isNotBlank() })
            .joinToString(" — "),
        duration = duration ?: 0,
        artist = resolvedArtist,
        artists = listOfNotNull(resolvedArtist),
        album = resolvedAlbum,
        audioQuality = audioQuality,
        explicit = parentalWarning,
        trackNumber = physicalSupport?.trackNumber,
        volumeNumber = physicalSupport?.mediaNumber,
        channelCount = audioInfo?.maximumChannelCount,
        version = version,
        isThxSpatialAudio = tf.monochrome.android.domain.model.isThxSpatialAudio(
            title = title, version = version,
            albumTitle = album?.title, albumVersion = album?.version,
        ),
    )
}

// --- Extension functions for API model → Domain model conversion ---

private fun tf.monochrome.android.data.api.model.ApiArtist.toDomain() = Artist(
    id = id,
    name = name,
    picture = picture,
    artistTypes = artistTypes
)

private fun tf.monochrome.android.data.api.model.ApiAlbum.toDomain() = Album(
    id = id,
    title = title,
    artist = artist?.toDomain(),
    artists = artists.map { it.toDomain() },
    numberOfTracks = numberOfTracks,
    releaseDate = releaseDate,
    cover = cover,
    explicit = explicit,
    type = type,
    duration = duration,
    isDolbyAtmos = hasDolbyAtmos(audioModes, mediaMetadata) == true,
)

/**
 * TIDAL track id -> whether TIDAL lists a Dolby Atmos mix for it, for the most
 * recently seen [KNOWN_TRACKS_MAX] tracks with their audio modes. Lets
 * getTrackStream skip the Atmos request for a track TIDAL has already said has
 * none. Track ids only: album ids live in another namespace.
 *
 * Bounded because it filled for the life of the process, an entry for every
 * track any page listed. A forgotten track reads as unknown, which only means
 * the server is asked, as it is for every track after a restart.
 */
private val knownAtmos: MutableMap<Long, Boolean> = boundedLru<Long, Boolean>(KNOWN_TRACKS_MAX)

/** How many tracks [knownAtmos] remembers. */
private const val KNOWN_TRACKS_MAX = 5_000

/** A map keeping the [max] entries most recently written or read, safe to share between threads. */
private fun <K, V> boundedLru(max: Int): MutableMap<K, V> = java.util.Collections.synchronizedMap(
    object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > max
    },
)

/** Records [atmos] for TIDAL track [id] when TIDAL said either way; true only for an Atmos mix. */
private fun noteAtmos(id: Long, atmos: Boolean?): Boolean {
    if (atmos != null && id != 0L) knownAtmos[id] = atmos
    return atmos == true
}

private fun tf.monochrome.android.data.api.model.ApiTrack.toDomain() = Track(
    id = id,
    title = title,
    duration = duration,
    artist = artist?.toDomain(),
    artists = artists.map { it.toDomain() },
    album = album?.toDomain(),
    audioQuality = audioQuality,
    explicit = explicit,
    trackNumber = trackNumber,
    volumeNumber = volumeNumber,
    popularity = popularity,
    type = type ?: "track",
    isUnavailable = unavailable,
    streamStartDate = streamStartDate,
    isDolbyAtmos = noteAtmos(id, hasDolbyAtmos(audioModes, mediaMetadata)),
)

private fun tf.monochrome.android.data.api.model.SearchItem.toTrack() = Track(
    id = id,
    title = title,
    duration = duration,
    artist = artist?.toDomain(),
    artists = artists.map { it.toDomain() },
    album = album?.toDomain(),
    audioQuality = audioQuality,
    explicit = explicit,
    trackNumber = trackNumber,
    volumeNumber = volumeNumber,
    popularity = popularity,
    type = type ?: "track",
    streamStartDate = streamStartDate,
    isDolbyAtmos = noteAtmos(id, hasDolbyAtmos(audioModes, mediaMetadata)),
)

private fun tf.monochrome.android.data.api.model.SearchItem.toAlbum() = Album(
    id = id,
    title = title.ifBlank { name ?: "" },
    artist = artist?.toDomain(),
    artists = artists.map { it.toDomain() },
    numberOfTracks = numberOfTracks,
    releaseDate = releaseDate,
    cover = cover ?: picture,
    explicit = explicit,
    type = type,
    isDolbyAtmos = hasDolbyAtmos(audioModes, mediaMetadata) == true,
)

private fun tf.monochrome.android.data.api.model.SearchItem.toArtist() = Artist(
    id = id,
    name = name ?: title,
    picture = picture,
    artistTypes = artistTypes
)

private fun tf.monochrome.android.data.api.model.SearchItem.toPlaylist() = Playlist(
    uuid = uuid ?: id.toString(),
    title = title.ifBlank { name ?: "" },
    description = description,
    numberOfTracks = numberOfTracks,
    cover = cover ?: squareImage ?: image,
    creator = creator?.let { PlaylistCreator(it.id, it.name) }
)

private fun tf.monochrome.android.data.api.model.AlbumTrackItem.toTrack(album: Album) = Track(
    id = item?.id ?: id,
    title = item?.title ?: title,
    duration = item?.duration ?: duration,
    artist = (item?.artist ?: artist)?.toDomain(),
    artists = (item?.artists ?: artists).map { it.toDomain() },
    album = album,
    audioQuality = item?.audioQuality ?: audioQuality,
    explicit = item?.explicit ?: explicit,
    trackNumber = item?.trackNumber ?: trackNumber,
    volumeNumber = item?.volumeNumber ?: volumeNumber,
    popularity = item?.popularity ?: popularity,
    isDolbyAtmos = noteAtmos(
        item?.id ?: id,
        hasDolbyAtmos(item?.audioModes ?: audioModes, item?.mediaMetadata ?: mediaMetadata),
    ),
)

/** A playlist page's tracks. TIDAL playlists can hold music videos, which the app cannot play. */
private fun List<tf.monochrome.android.data.api.model.PlaylistTrackItem>.playlistTracks(): List<Track> =
    filterNot { it.type.equals("video", ignoreCase = true) }.mapNotNull { it.toDomain() }

private fun tf.monochrome.android.data.api.model.PlaylistTrackItem.toDomain(): Track? {
    if (item != null) return item.toDomain()
    val trackId = id ?: return null
    return Track(
        id = trackId,
        title = title ?: "",
        duration = duration ?: 0,
        artist = artist?.toDomain(),
        artists = artists?.map { it.toDomain() } ?: emptyList(),
        album = album?.toDomain(),
        trackNumber = trackNumber,
        audioQuality = audioQuality,
        explicit = explicit ?: false,
        isDolbyAtmos = noteAtmos(trackId, hasDolbyAtmos(audioModes, mediaMetadata)),
    )
}

/**
 * Whether a manifest's stream is DASH rather than one file: the MPD XML itself,
 * or a link to it. A link is judged by its path, so a signed one
 * (`…/manifest.mpd?token=…`) counts too. Playback hands DASH to the DASH
 * source; a download cannot save it as a file.
 */
internal fun isDashManifest(stream: String): Boolean =
    stream.contains("<MPD") ||
        stream.substringBefore('#').substringBefore('?').endsWith(".mpd", ignoreCase = true)
