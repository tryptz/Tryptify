package tf.monochrome.android.domain.model

import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import tf.monochrome.android.audio.tempo.TrackSound

class AskRankingTest {
    private fun song(i: Int, title: String, artist: String) = UnifiedTrack(
        id = "api_$i", title = title, durationSeconds = 170, artistName = artist,
        source = PlaybackSource.HiFiApi(i.toLong()), sourceType = SourceType.API,
    )

    @Test fun aliasesAreExactAndIdsAreScoped() {
        assertTrue(ArtistIdentity.same("X-Que", "Xquè?"))
        assertTrue(ArtistIdentity.same("JAY-Z", "Jay Z"))
        assertTrue(ArtistIdentity.credits("Snoop Doggy Dogg feat. Warren G", "Snoop Dogg"))
        assertFalse(ArtistIdentity.same("Air", "Air Supply"))
        val t = song(1, "Once", "X-Que").copy(artistId = 42)
        assertNotEquals(ArtistIdentity.providerKey(t), ArtistIdentity.providerKey(t.copy(sourceType = SourceType.LOCAL)))
        val seen = RecordingSet()
        assertTrue(seen.add(t))
        assertFalse(seen.add(song(2, "Once", "Xquè?")))
    }

    @Test fun sequenceUsesHistoryWithoutOverridingSkips() {
        val history = DiscoverMix.learn(listOf(DiscoverMix.Play("A", "1", 0), DiscoverMix.Play("B", "2", 95000),
            DiscoverMix.Play("C", "3", 97000)), emptyList(), emptyList(), emptyList(), 98000)
        assertEquals(setOf("a" to "b"), history.transitions.keys)
        val seed = song(1, "Seed", "A")
        val b = song(2, "Next", "B")
        val c = song(3, "Other", "C")
        val request = MusicRequest.parse("Seed by A")
        val taste = DiscoverMix.Taste(transitions = mapOf(("a" to "b") to .99))
        assertEquals(listOf(seed, b, c), request.sequence(seed, listOf(c, b), taste, emptySet()))
        assertEquals(listOf(seed, c), request.sequence(seed, listOf(c, b), taste, setOf(b.id)))
    }

    @Test fun measuredTempoAndSoundChangeTheOrder() {
        val seed = song(1, "Seed", "A")
        val near = song(2, "Near", "B")
        val far = song(3, "Far (150 BPM)", "C")
        fun sound(i: Int, bpm: Float) = TrackSound(bpm, .8f, .7f, FloatArray(32) { if (it == i) 1f else 0f })
        val index = mapOf(seed.id to sound(3, 151f), near.id to sound(3, 150f), far.id to sound(1, 120f))
        val range = MusicRequest.parse("Hard trance between 140 and 155 BPM").copy(sounds = index)
        assertTrue(range.accepts(near))
        assertFalse(range.accepts(far))
        assertFalse(range.accepts(song(4, "Unknown", "D")))
        val r = MusicRequest.parse("Seed by A").copy(sounds = index)
        assertEquals(listOf(seed, near, far), r.sequence(seed, listOf(far, near), DiscoverMix.Taste(), emptySet()))
    }

    @Test fun explicitKickBeatsDailyVariation() {
        val tracks = listOf(song(1, "Build", "A"), song(2, "Speech", "B"), song(3, "Drop", "C"))
        val sounds = tracks.zip(listOf(.16f, .15f, .43f)).associate { (t, kick) ->
            t.id to TrackSound(150f, kick, .65f, FloatArray(32) { if (it == 0) 1f else 0f })
        }
        val r = MusicRequest.parse("Hardstyle with aggressive kicks").copy(sounds = sounds)
        assertTrue(r.filters.kick)
        val rows = DiscoveryShelf("ask", r.title, items = tracks.map { DiscoveryItem.TrackItem(it) })
        for (day in 1L..30L) {
            val picks = DiscoverMix.select(listOf(rows), emptyList(), DiscoverMix.Taste(), DiscoverMix.Mode.DAILY,
                emptySet(), day, request = r)
            assertEquals(tracks.last(), picks.first().track)
        }
    }

    /** Real genre graph and ranking functions with small deterministic catalogue responses.
     * Fixture years, version tags, popularity, flags and durations are test inputs. */
    @Test fun fiftyRequests() {
        val graph = GenreGraph(Json { ignoreUnknownKeys = true }.decodeFromString(
            GenreGraphData.serializer(), File("src/main/assets/genre_graph.json").readText()), emptyMap())
        val lines = File("src/test/resources/ask-cases.txt").readLines()
        assertEquals(50, lines.size)
        val errors = mutableListOf<String>()
        var context: MusicRequest? = null
        var offered = emptySet<String>()
        lines.forEachIndexed { i, line ->
            val n = i + 1
            val (prompt, target, fixtures) = line.split('|')
            val r = MusicRequest.parse(prompt, context.takeIf { n in 42..45 })
            val intent = r.route(graph)
            val route = when {
                r.filters.unavailable && r.query.isEmpty() -> "unsupported"
                r.album -> "album"
                intent.genre != null -> listOfNotNull(intent.genre.id, intent.second?.id).joinToString("+")
                else -> intent.mood?.label ?: "song"
            }
            val pool = fixtures.split(';').filter { it.isNotBlank() }.mapIndexed { j, item ->
                val cols = item.split(':')
                song(n * 100 + j, cols[1], cols[0]).copy(
                    releaseYear = cols.getOrNull(2)?.toInt(),
                    explicit = cols[1] == "Explicit test",
                    durationSeconds = if (cols[1] == "Long track") 180 else 170,
                    version = if (n == 39 && j < 3) "Instrumental" else null,
                )
            }
            val history = DiscoverMix.Taste(saved = pool.filter { it.title == "Heard" }.map { SwipeDeck.trackKey(it) }.toSet())
            val blocked = if (r.more) offered else emptySet()
            val results = when (route) {
                "unsupported" -> emptyList()
                "album" -> {
                    val album = Album(25, if (n == 9) "Discovery" else "Greatest Hits", Artist(1, pool.first().artistName))
                    if (r.albumMatch(listOf(album)) == null) emptyList()
                    else r.albumOrder(pool.mapIndexed { j, t -> t to j }, history, blocked)
                }
                "song" -> r.match(pool.asReversed())?.let { r.sequence(it, pool, history, blocked) }.orEmpty()
                else -> {
                    val rows = DiscoveryShelf("ask", r.title, items = pool.filter(r::accepts).map { DiscoveryItem.TrackItem(it) })
                    val ranked = DiscoverMix.select(listOf(rows), emptyList(), history,
                        if (r.discovery) DiscoverMix.Mode.EXPLORE else DiscoverMix.Mode.DAILY,
                        blocked, 17L, request = r).map { it.track }
                    r.byTempo(ranked, intent.genre).take(r.count)
                }
            }
            if (n == 41) {
                context = r
                offered = results.map { SwipeDeck.trackKey(it) }.toSet()
            }
            val pass = when (n) {
                in 1..6 -> results.firstOrNull() == pool.first()
                7 -> results == pool.take(1)
                8 -> results.size == 5 && results.all { it.artistName == "Rihanna" }
                9 -> results == pool
                10 -> r.gems && results == pool.take(3)
                26, 29, 30, 35 -> results.toSet() == pool.take(2).toSet()
                27, 28, 31, 33, 34, 39 -> results.toSet() == pool.take(3).toSet()
                32 -> r.germanArtists && r.pace == 1 && results == pool
                36 -> r.count == 3 && results.size == 3
                37 -> r.filters.energy == 1 && results.size == 3
                41 -> r.count == 4 && results.size == 4
                42 -> r.more && results.toSet() == pool.take(4).toSet()
                43 -> r.excludeRemix && results.toSet() == pool.take(4).toSet()
                44 -> results.size == 2
                45 -> !r.refinement && results.size == 3
                in 46..50 -> results.isEmpty()
                else -> results.isNotEmpty()
            }
            if (route != target || !pass) errors.add("#" + n + " " + route + " " + r)
            println("ASK|" + n + "|" + route + "|" + results.joinToString(" · ") { it.artistName + " — " + it.title })
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }
}
