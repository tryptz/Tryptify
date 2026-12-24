package tf.monochrome.android.domain.usecase

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.data.charts.normalizeForMatch
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreGraphData
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.UnifiedTrack

/**
 * Every genre has artists of its own, so none depends on a public service
 * answering: MusicBrainz allows one request a second, and a page of six shelves
 * asked it for eighteen.
 */
class GenreOwnArtistsTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val graph by lazy {
        GenreGraph(json.decodeFromString(GenreGraphData.serializer(), File("src/main/assets/genre_graph.json").readText()), emptyMap())
    }
    private val artists by lazy {
        json.decodeFromString<Map<String, List<String>>>(File("src/main/assets/genre_artists.json").readText())
    }

    private fun track(artist: String, genre: String?) = UnifiedTrack(
        "q:$artist", "Song", 200, artistName = artist, genre = genre,
        source = PlaybackSource.QobuzCached(1), sourceType = SourceType.QOBUZ,
    )

    @Test fun everyGenreHasAtLeastTwo() {
        assertEquals(graph.allGenres.map { it.id }.toSet(), artists.keys)
        for ((id, names) in artists) {
            assertTrue(id, names.map(::normalizeForMatch).filter { it.isNotEmpty() }.distinct().size >= 2)
        }
    }

    @Test fun aChosenArtistCountsUnderAnyLabelAfterTheOnesThatAgree() {
        val node = graph["psytrance"]!!
        val evidence = GenreEvidence(graph, node, listOf("Astrix"))
        assertTrue(evidence.accepts(track("Astrix", "Rock")))
        assertTrue(evidence.score(track("Astrix", "Rock"), null, null)!! < evidence.score(track("Astrix", null), null, null)!!)
        assertNull(evidence.score(track("Nirvana", "Rock"), null, null))
        // Nobody chosen, nothing new let in.
        assertNull(GenreEvidence(graph, node).score(track("Astrix", "Rock"), null, null))
    }

    private suspend fun pick(lookup: suspend () -> String?, more: suspend (String) -> List<String> = { listOf(it) }) =
        ownOrMore(own = { listOf("own") }, lookup = lookup, more = more, isEmpty = { it.isEmpty() }, lookupMs = 80, moreMs = 80)

    @Test fun aServiceThatFailsHangsOrFindsNothingLeavesTheGenreItsOwnSongs() = runBlocking {
        withTimeout(5_000) {
            assertEquals(listOf("own"), pick({ null }))
            assertEquals(listOf("own"), pick({ error("503") }))
            assertEquals(listOf("own"), pick({ awaitCancellation() }))
            assertEquals(listOf("own"), pick({ "chart" }, { emptyList() }))
            assertEquals(listOf("own"), pick({ "chart" }, { awaitCancellation() }))
            assertEquals(listOf("own"), pick({ "chart" }, { error("offline") }))
        }
    }

    @Test fun anAnswerInTimeIsUsedAndTheSpareLookupStops() = runBlocking {
        val stopped = CompletableDeferred<Unit>()
        val result = withTimeout(5_000) {
            ownOrMore(
                own = { try { awaitCancellation() } finally { stopped.complete(Unit) } },
                lookup = { kotlinx.coroutines.delay(20); "chart" },
                more = { listOf(it) }, isEmpty = { it.isEmpty() }, lookupMs = 2_000, moreMs = 2_000,
            )
        }
        assertEquals(listOf("chart"), result)
        stopped.await()
    }
}
