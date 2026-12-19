package tf.monochrome.android.domain.usecase

import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import tf.monochrome.android.domain.model.*

class AskGenreTest {
    private val graph by lazy {
        GenreGraph(Json { ignoreUnknownKeys = true }.decodeFromString(GenreGraphData.serializer(),
            File("src/main/assets/genre_graph.json").readText()), emptyMap())
    }
    private fun track(i: Long, title: String) = Track(i, title, duration = 210, artist = Artist(i, "Producer $i"))

    @Test fun fastHardtekIsNotHardtekk() {
        val r = MusicRequest.parse("fast hardtek")
        val genre = requireNotNull(r.route(graph).genre)
        assertEquals("hardtek", genre.id)
        assertEquals(1, r.pace)
        assertEquals("hardtekk", MusicRequest.parse("fast hardtekk").route(graph).genre?.id)
        val hits = listOf(
            track(1, "TRILLIUM HARDTEKK"), track(2, "Hardtek Sound System"), track(3, "Hardtek Folklore"),
            track(4, "Hardtek Mix").copy(duration = 4198), track(5, "Hardtek"),
            track(6, "Hardtek Ride").copy(isUnavailable = true), track(7, "Hardtek (Slowed)"),
            track(8, "Pulse").copy(version = "Hardtek Remix 191 BPM"),
            track(9, "Other").copy(artist = Artist(3, "Hardtek")),
        )
        val songs = genreSearchMatches(genre, hits).map { it.toUnifiedTrack() }
        assertEquals(listOf("api_8", "api_2", "api_3"), r.byTempo(songs, genre).map { it.id })
        val strict = MusicRequest.parse("Hardtek above 185 BPM")
        assertEquals(listOf("api_8"), songs.filter(strict::accepts).map { it.id })
        assertTrue(songs.none { MusicRequest.parse("Hardtek above 200 BPM").accepts(it) })
    }

    @Test fun warmChartDoesNotSearch() = runBlocking {
        var ready = false
        val result = askGenreBackup({ ready = true }, { ready }, { error("No search needed") })
        assertTrue(result.isEmpty())
    }

    @Test fun emptyChartUsesOneSearch() = runBlocking {
        var calls = 0
        val song = track(3, "Hardtek Folklore").toUnifiedTrack()
        val result = askGenreBackup({}, { false }, { calls++; listOf(song) })
        assertEquals(listOf(song), result)
        assertEquals(1, calls)
    }

    @Test fun stuckChartCannotBlockUsableResults() = runBlocking {
        var stopped = false
        val song = track(3, "Hardtek Folklore").toUnifiedTrack()
        val result = withTimeout(2000L) {
            askGenreBackup({ try { awaitCancellation() } finally { stopped = true } },
                { false }, { listOf(song) }, graceMs = 20L)
        }
        assertTrue(stopped)
        assertEquals(listOf(song), result)
    }

    @Test fun failedSearchDoesNotEraseLateChart() = runBlocking {
        var ready = false
        val searching = CompletableDeferred<Unit>()
        val result = withTimeout(2000L) {
            askGenreBackup({ searching.await(); ready = true }, { ready },
                { searching.complete(Unit); error("offline") }, graceMs = 10L)
        }
        assertTrue(ready && result.isEmpty())
    }
}
