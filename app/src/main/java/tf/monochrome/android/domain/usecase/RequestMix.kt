package tf.monochrome.android.domain.usecase

import kotlinx.coroutines.*
import tf.monochrome.android.data.api.HifiPayload
import tf.monochrome.android.domain.model.*

/** One catalogue snapshot per request. Resolve the recording before spending
 * any requests on neighbours. No free-form prompt goes to a model server. */
internal suspend fun DiscoveryCatalog.requestMix(
    request: MusicRequest,
    taste: DiscoverMix.Taste,
    blocked: Set<String>,
    onMatch: suspend (UnifiedTrack) -> Unit,
): List<UnifiedTrack> {
    fun Track.creditedTo(name: String) = MusicRequest.sameCredit(displayArtist, name) ||
        artists.any { MusicRequest.sameCredit(it.name, name) }
    fun Track.available() = isUnavailable != true && id > 0 && title.isNotBlank()
    fun convert(rows: List<Track>): List<UnifiedTrack> {
        registerArtists(rows.flatMap { it.artists }.map { it.id })
        return rows.map(::unified)
    }
    suspend fun find(q: String) = search(q, want = setOf(HifiPayload.Kind.TRACKS)).getOrThrow().tracks.filter { it.available() }
    if (request.album) {
        val matches = search(request.query, want = setOf(HifiPayload.Kind.ALBUMS)).getOrThrow().albums
        val album = request.albumMatch(matches) ?: return emptyList()
        val rows = albumTracks(album)?.filter { it.available() } ?: error("Album unavailable")
        val songs = convert(rows.map { it.copy(album = it.album ?: album) })
        return request.albumOrder(songs.zip(rows.map { it.popularity }), taste, blocked)
    }
    var results = find(request.query)
    var match = request.match(convert(results))
    if (match == null && request.artist != null) {
        // A misspelled title can produce zero hits. Try one bounded credit lookup.
        results = withTimeoutOrNull(1600L) {
            search(request.artist, want = setOf(HifiPayload.Kind.TRACKS)).getOrNull()?.tracks
                ?.filter { it.available() && it.creditedTo(request.artist) }
        }.orEmpty()
        match = request.match(convert(results))
    }
    val seed = match ?: return emptyList()
    if (request.discovery && !request.more && !request.gems &&
        (SwipeDeck.trackKey(seed) in taste.saved || SwipeDeck.trackKey(seed) in taste.last)) return emptyList()
    currentCoroutineContext().ensureActive()
    if (!request.gems && !request.more) {
        if (seed.id in blocked || SwipeDeck.trackKey(seed) in blocked) return emptyList()
        onMatch(seed)
        if (request.count == 1) return listOf(seed)
    }
    val source = results.first { unified(it).id == seed.id }
    val credit = request.artist ?: seed.artistName
    val artistId = source.artists.firstOrNull { MusicRequest.sameCredit(it.name, credit) }?.id
        ?: source.artist?.id ?: seed.artistId
    val same = results.filter { it.creditedTo(credit) }
    val (detail, related) = coroutineScope {
        val radio = async {
            if (request.gems || request.filters.onlyArtist != null) emptyList() else withTimeoutOrNull(1800L) {
                radio(source.id).filter { it.available() }
            }.orEmpty()
        }
        val artist = artistId?.takeIf { it > 0 }?.let { id ->
            withTimeoutOrNull(2000L) { artist(id).getOrNull() }
        }
        artist to radio.await()
    }
    val own = detail?.topTracks.orEmpty().filter { it.available() && it.creditedTo(credit) }
    if (request.gems) {
        val songs = own + same
        return request.albumOrder(convert(songs).zip(songs.map { it.popularity }), taste, blocked)
    }
    // An artist-only request never needs to fan out to neighbours.
    if (request.filters.onlyArtist != null) {
        return request.sequence(seed, convert(own + same), taste, blocked)
    }
    if (related.isNotEmpty()) {
        val firstPass = request.sequence(seed, convert(related + own + same), taste, blocked)
        if (firstPass.size >= request.count) return firstPass
    }
    val adjacent = coroutineScope {
        detail?.similarArtists.orEmpty().distinctBy { it.id }.take(3).map { neighbour ->
            async {
                withTimeoutOrNull(1800L) {
                    artist(neighbour.id).getOrNull()?.topTracks.orEmpty()
                        .filter { it.available() && it.creditedTo(neighbour.name) }.take(10)
                }.orEmpty()
            }
        }.awaitAll().flatten()
    }
    val fallback = if (own.isEmpty() && adjacent.isEmpty() && same.size < 3 && related.isEmpty()) {
        withTimeoutOrNull(1500L) {
            search(credit, want = setOf(HifiPayload.Kind.TRACKS)).getOrNull()?.tracks.orEmpty()
                .filter { it.available() && it.creditedTo(credit) }
        }.orEmpty()
    } else emptyList()
    return request.sequence(seed, convert(related + adjacent + own + same + fallback), taste, blocked)
}
