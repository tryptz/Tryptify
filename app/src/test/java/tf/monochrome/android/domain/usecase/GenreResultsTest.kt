package tf.monochrome.android.domain.usecase

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.data.api.ApiService
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreGraphData
import tf.monochrome.android.domain.model.GenreNode
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.UnifiedTrack

class GenreResultsTest {
    private val tidal = UnifiedTrack("t:1", "First", 222, artistName = "Artist",
        source = PlaybackSource.HiFiApi(1), sourceType = SourceType.API, isrc = "ABC")
    private val qobuz = tidal.copy(id = "q:1", title = "Second", isrc = null,
        source = PlaybackSource.QobuzCached(1), sourceType = SourceType.QOBUZ)
    private val deezer = tidal.copy(id = "d:1", title = "Third", isrc = null,
        source = PlaybackSource.DeezerPreview(1), sourceType = SourceType.DEEZER)

    @Test fun eachProviderCanPopulateFirstWhileBothOthersAreBlocked() = runBlocking {
        val tracks = mapOf(ApiService.TIDAL to tidal, ApiService.QOBUZ to qobuz, ApiService.DEEZER to deezer)
        for (first in tracks.keys) {
            val release = CompletableDeferred<Unit>()
            val pages = mutableListOf<List<UnifiedTrack>>()
            withTimeout(3000L) {
                genreResults { service, publish ->
                    if (service != first) release.await()
                    publish(listOf(tracks.getValue(service)))
                }.collect {
                    pages.add(it)
                    release.complete(Unit)
                }
            }
            assertEquals(listOf(tracks[first]), pages.first())
            assertEquals(listOf(1, 2, 3), pages.map { it.size })
            assertTrue(pages.all { it.first() == tracks[first] })
            assertEquals(tracks.values.toSet(), pages.last().toSet())
        }
    }

    @Test fun noDuplicateRecordingsAndNoLossOfRemixes() = runBlocking {
        val remix = qobuz.copy(id = "q:3", title = tidal.title, version = "Club remix")
        val results = genreResults { service, publish ->
            if (service == ApiService.TIDAL) {
                publish(listOf(tidal))
                publish(listOf(qobuz.copy(isrc = "abc"), deezer.copy(title = "FIRST"), remix))
            }
        }
        repeat(2) {
            assertEquals(listOf(listOf(tidal), listOf(tidal, remix)), results.toList())
        }
    }

    @Test fun stalledAndFailedServicesCannotEraseProgress() = runBlocking {
        val pages = genreResults(timeoutMs = 150L) { service, publish ->
            when (service) {
                ApiService.TIDAL -> error("offline")
                ApiService.QOBUZ -> { publish(listOf(qobuz)); awaitCancellation() }
                else -> Unit
            }
        }.toList()
        assertEquals(listOf(listOf(qobuz)), pages)
    }

    @Test fun cancellingTheOldGenreStopsEveryWorker() = runBlocking {
        val running = mutableSetOf<ApiService>()
        val started = CompletableDeferred<Unit>()
        val job = launch {
            genreResults { service, _ ->
                running.add(service)
                if (running.size == 3) started.complete(Unit)
                try { awaitCancellation() } finally { running.remove(service) }
            }.collect()
        }
        withTimeout(3000L) { started.await() }
        job.cancelAndJoin()
        assertTrue(running.isEmpty())
    }

    @Test fun aliasIsImmediateButSongAndMixSuffixesAreNotExactGenres() {
        val node = GenreNode("drum-and-bass", "Drum & Bass", aka = listOf("dnb"))
        val graph = GenreGraph(GenreGraphData(genres = listOf(node)), emptyMap())
        assertEquals(node, graph.exactGenre(" DnB "))
        assertEquals(node, graph.exactGenre("Drum and Bass"))
        assertNull(graph.exactGenre("Play new dnb"))
        assertEquals(node, graph.resolve("Play new dnb"))
    }
}
