package tf.monochrome.android.domain.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import tf.monochrome.android.data.api.HifiPayload
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreNode
import tf.monochrome.android.domain.model.MusicRequest
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack

/**
 * Keep the chart first. A cold tag service or an unresolved head row must not
 * consume the entire Ask deadline. Spend at most one extra tracks-only search
 * for a single genre. Both paths use the caller's same filters and final rank.
 * Never substitute a neighbouring genre or relax artist-country constraints.
 */
internal suspend fun askGenreBackup(
    chart: suspend () -> Unit,
    hasChartPicks: () -> Boolean,
    search: suspend () -> List<UnifiedTrack>,
    graceMs: Long = 1200L,
): List<UnifiedTrack> = coroutineScope {
    val primary = async {
        try {
            chart()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The active catalogue can work independently of a chart provider.
        }
    }
    withTimeoutOrNull(graceMs) { primary.await() }
    if (hasChartPicks()) return@coroutineScope emptyList()
    val backup = async {
        try {
            withTimeoutOrNull(4500L) { search() }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A failed search must not cancel a healthy chart still resolving.
            primary.await()
            if (!hasChartPicks()) throw e
            emptyList()
        }
    }
    select {
        primary.onAwait {
            if (hasChartPicks()) {
                backup.cancel()
                emptyList()
            } else backup.await()
        }
        backup.onAwait { rows ->
            if (rows.isNotEmpty() && !hasChartPicks()) primary.cancelAndJoin()
            if (hasChartPicks()) emptyList() else rows
        }
    }
}

/** A lexical result is labelled as such, never as a chart or a tempo reading.
 * Only whole names in a title or version count. A bare genre name, matching
 * artist, compilation title, or a long continuous DJ set is insufficient. */
internal fun genreSearchMatches(node: GenreNode, hits: List<Track>): List<Track> {
    val names = node.queries().map(GenreGraph::fold).filter { it.length >= 3 }.distinct()
    return hits.filter { track ->
        val title = GenreGraph.fold(track.title)
        val version = GenreGraph.fold(track.version.orEmpty())
        track.id > 0 && track.isUnavailable != true && track.duration in 1..1200 &&
            track.type.equals("track", true) && track.displayArtist.isNotBlank() &&
            title.isNotBlank() && title !in names && names.any { name ->
                " $name " in " $title " || " $name " in " $version "
            }
    }
}

internal suspend fun DiscoveryCatalog.askGenreSearch(
    graph: GenreGraph, node: GenreNode, request: MusicRequest,
): List<UnifiedTrack> {
    val page = search(node.name, want = setOf(HifiPayload.Kind.TRACKS)).getOrThrow()
    val rows = genreSearchMatches(node, page.tracks)
    registerArtists(rows.flatMap { it.artists }.map { it.id })
    val evidence = GenreEvidence(graph, node)
    return rows.map(::unified).filter { track ->
        evidence.accepts(track.genreId, track.genre) && request.accepts(track)
    }
}
