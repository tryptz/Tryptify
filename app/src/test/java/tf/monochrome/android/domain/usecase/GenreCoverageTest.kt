package tf.monochrome.android.domain.usecase

import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreGraphData
import tf.monochrome.android.domain.model.GenreVocabulary
import tf.monochrome.android.domain.model.requestedGenre

class GenreCoverageTest {
    private val graph by lazy {
        val json = Json { ignoreUnknownKeys = true }
        fun asset(name: String) = File("src/main/assets/genre_$name.json").readText()
        GenreGraph(
            json.decodeFromString(GenreGraphData.serializer(), asset("graph")),
            json.decodeFromString(GenreVocabulary.serializer(), asset("vocabulary")).names,
        )
    }

    @Test fun everyGenreCanOpenFromTheAskField() {
        for (node in graph.allGenres) {
            assertEquals(node.name, node.id, graph.exactGenre(node.name)?.id)
        }
        assertEquals("drum-and-bass", graph.exactGenre("dnb")?.id)
        assertEquals("psytrance", graph.exactGenre("Psytrance")?.id)
        assertNull(graph.exactGenre("Smells Like Teen Spirit"))
    }

    @Test fun highlightsOnlyTheOriginalGenreWords() {
        fun highlighted(query: String) = graph.genreHighlights(query).map { query.substring(it) }
        for (node in graph.allGenres) {
            assertEquals(node.name, listOf(node.name), highlighted("🎧 " + node.name + " tonight"))
        }
        assertEquals(listOf("LiQuId Drum & Bass"), highlighted("Play LiQuId Drum & Bass tonight"))
        assertEquals(listOf("DnB", "Hi-Tech Psytrance"), highlighted("🎶 DnB + Hi-Tech Psytrance, please"))
        assertEquals(listOf("D&B"), highlighted("play (D&B)"))
        assertTrue(highlighted("rocking out in a greenhouse").isEmpty())
        assertTrue(highlighted("Smells Like Teen Spirit").isEmpty())
    }

    @Test fun plainGenreRequestsKeepTheArtistAndTempoPathsSeparate() {
        assertEquals("psytrance", graph.requestedGenre("play some psytrance")?.id)
        assertEquals(graph.exactGenre("liquid"), graph.requestedGenre("Play liquid drum & bass tonight"))
        assertNull(graph.requestedGenre("House by an artist"))
        assertNull(graph.requestedGenre("Hardtek above 185 BPM"))
    }

    @Test fun everySpellingAndTempoProfile() {
        for (node in graph.allGenres) {
            val matcher = GenreEvidence(graph, node)
            for (name in node.queries() + node.id) {
                assertTrue(name, matcher.confirmsArtist(name))
                assertEquals("$name -> ${node.id}", 12, matcher.score(null, name, null, null))
            }
            val bpm = if (node.hasTempo) (node.bpmLow + node.bpmHigh) / 2f else 120f
            assertEquals(node.id, if (node.hasTempo) 14 else 12, matcher.score(node.id, null, bpm, null))
        }
    }

    @Test fun onlyHierarchyCanBridgeDifferentLabels() {
        val ancestry = graph.allGenres.associate { node ->
            node.id to graph.ancestors(node.id).map { it.id }.toSet()
        }
        for (target in graph.allGenres) {
            val matcher = GenreEvidence(graph, target)
            for (actual in graph.allGenres) {
                val expected = when {
                    actual == target -> 12
                    target.id in ancestry.getValue(actual.id) -> 9
                    actual.id in ancestry.getValue(target.id) -> 4
                    else -> null
                }
                if (matcher.accepts(actual.id, null) != (expected != null)) {
                    fail("Queue and shelf disagree for ${target.id} and ${actual.id}")
                }
                val got = matcher.score(actual.id, null, null, null)
                if (expected != got) fail("${target.id} received ${actual.id}: $got instead of $expected")
            }
        }
    }

    @Test fun adjacentStylesDoNotConfirmArtists() {
        for (target in graph.allGenres) {
            val matcher = GenreEvidence(graph, target)
            for ((id, _) in target.nearEdges()) {
                val actual = requireNotNull(graph[id])
                val related = target.id == id || graph.ancestors(id).any { it.id == target.id }
                assertEquals("${target.id} vs $id", related, matcher.confirmsArtist(actual.name))
            }
        }
    }

    @Test fun compoundLabelsPreserveSpecificEvidence() {
        for (node in graph.allGenres) {
            val matcher = GenreEvidence(graph, node)
            assertEquals(node.id, 12, matcher.score(null, "${node.name}; Unlisted", null, null))
            assertEquals(node.id, 12, matcher.score(null, "Unlisted / ${node.name}", null, null))
        }
        val psy = GenreEvidence(graph, requireNotNull(graph["psytrance"]))
        assertNull(psy.score("electronic", "Electronic / Techno", 145f, .8f))
        assertEquals(12, psy.score("electronic", "Electronic / Psytrance", null, null))
        assertNull(psy.score(null, "Pop/Rock", 145f, .8f))
    }
}
