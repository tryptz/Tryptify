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
    fun convert(rows: List<Track>): List<UnifiedTrack> {
        registerArtists(rows.flatMap { it.artists }.map { it.id })
        return rows.map(::unified)
    }
    suspend fun find(q: String) = search(q, want = setOf(HifiPayload.Kind.TRACKS)).getOrThrow().tracks
    if (request.album) {
        val matches = search(request.query, want = setOf(HifiPayload.Kind.ALBUMS)).getOrThrow().albums
        val album = request.albumMatch(matches) ?: return emptyList()
        val rows = albumTracks(album) ?: error("Album unavailable")
        val songs = convert(rows.map { it.copy(album = it.album ?: album) })
        return request.albumOrder(songs.zip(rows.map { it.popularity }), taste, blocked)
    }
    val results = find(request.query)
    val seed = request.match(convert(results)) ?: return emptyList()
    currentCoroutineContext().ensureActive()
    onMatch(seed)
    if (request.count == 1) return listOf(seed)
    val artistId = results.firstOrNull { unified(it).id == seed.id }?.let { it.artists.firstOrNull()?.id ?: it.artist?.id } ?: seed.artistId
    val same = results.filter { matchesArtistName(it.displayArtist, seed.artistName) }
    val detail = artistId?.takeIf { it > 0 }?.let { id ->
        withTimeoutOrNull(2000L) { artist(id).getOrNull() }
    }
    if (request.gems) {
        val songs = (detail?.topTracks.orEmpty() + same).filter { matchesArtistName(it.displayArtist, seed.artistName) }
        return request.albumOrder(convert(songs).zip(songs.map { it.popularity }), taste, blocked)
    }
    val adjacent = coroutineScope {
        detail?.similarArtists.orEmpty().distinctBy { it.id }.take(3).map { neighbour ->
            async {
                withTimeoutOrNull(1800L) {
                    artist(neighbour.id).getOrNull()?.topTracks.orEmpty()
                        .filter { matchesArtistName(it.displayArtist, neighbour.name) }.take(6)
                }.orEmpty()
            }
        }.awaitAll().flatten()
    }
    val own = detail?.topTracks.orEmpty().filter { matchesArtistName(it.displayArtist, seed.artistName) }
    val fallback = if (own.isEmpty() && adjacent.isEmpty() && same.size < 3) {
        withTimeoutOrNull(1500L) {
            search(seed.artistName, want = setOf(HifiPayload.Kind.TRACKS)).getOrNull()?.tracks.orEmpty()
                .filter { matchesArtistName(it.displayArtist, seed.artistName) }
        }.orEmpty()
    } else emptyList()
    return request.sequence(seed, convert(adjacent + own + same + fallback), taste, blocked)
}
