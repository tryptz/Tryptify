package tf.monochrome.android.data.charts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxyCatalogTest {
    private val a = "2077795a-d2af-4faf-a3e7-0c6be1a49800"
    private val b = "2fd91a44-6dd4-431d-9908-cbd201249271"

    @Test fun tagOrderSurvivesMissingAndUnorderedMetadata() {
        val ids = galaxyRecordingIds("""[
            {"recording_mbid":"$b","tag_count":1},
            {"recording_mbid":"$a","tag_count":4},
            {"recording_mbid":"$a","tag_count":3},
            {"recording_mbid":"bad"}
        ]""")
        assertEquals(listOf(a, b), ids)
        val entries = galaxyRecordings(ids, """{
            "$b":{"artist":{"name":"Echo"},"recording":{"name":"B"}},
            "$a":{"artist":{"name":"Sky","artists":[{"artist_mbid":"$b","area":"Rome"}]},
                "recording":{"name":"A"},"release":{"caa_release_mbid":"$a","caa_id":42}}
        }""")
        assertEquals(listOf("A", "B"), entries.map { it.title })
        assertEquals(listOf(1, 2), entries.map { it.rank })
        assertEquals("Rome", entries.first().artistArea)
        assertEquals(b, entries.first().artistMbid)
        assertTrue(entries.first().artworkUrl!!.contains(a))
        assertTrue(entries.all { it.listenCount == 0L })
        assertTrue(galaxyRecordings(ids, """{"$a":{"artist":null}}""").isEmpty())
    }

    @Test fun fallbackUsesWholeGenreWordsAndLongPlaylistIds() {
        val list = """{"data":[{"id":9,"title":"Popcorn","nb_tracks":9},
            {"id":11536987784,"title":"Pop 2026","nb_tracks":50}]}"""
        assertEquals(11536987784L, galaxyPlaylistId("pop", list))
        assertNull(galaxyPlaylistId("gabber", list))
        val tracks = galaxyPlaylistTracks("""{"data":[
            {"artist":{"name":"A"},"title":"B","preview":"ignore"},
            {"artist":{"name":"a"},"title":"B"},
            {"artist":{"name":"C"},"title":""}]}""")
        assertEquals(1, tracks.size)
        assertNull(tracks.first().artworkUrl)
    }

    @Test fun anOutageUsesTheOtherServiceAndSkipsRepeatedTimeouts() = runBlocking {
        var asked = 0
        val found = findGalaxyTracks(listOf("makina", "mákina"), { asked++; error("offline") },
            { listOf(ChartEntry(1, "A", "B")) })
        assertEquals(1, asked)
        assertEquals("Deezer", found?.source)
        assertNull(findGalaxyTracks(listOf("test"), { error("offline") }, { error("offline") }))
        assertTrue(findGalaxyTracks(listOf("test"), { emptyList() }, { emptyList() })!!.entries.isEmpty())
    }

    @Test fun sparseAliasesKeepTheStrongerResult() = runBlocking {
        val found = findGalaxyTracks(listOf("first", "second"),
            { tag -> List(if (tag == "first") 1 else 12) { ChartEntry(it + 1, "A$it", "B") } },
            { throw AssertionError("unnecessary fallback") })
        assertEquals(12, found?.entries?.size)
        assertEquals("ListenBrainz", found?.source)
    }

    @Test(expected = CancellationException::class)
    fun cancellationDoesNotStartFallback() {
        runBlocking {
            findGalaxyTracks(listOf("techno"), { throw CancellationException() }, { error("unexpected fallback") })
        }
    }
}
