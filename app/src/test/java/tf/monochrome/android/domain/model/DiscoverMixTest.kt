package tf.monochrome.android.domain.model

import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test
import tf.monochrome.android.domain.model.DiscoverMix.Mode
import tf.monochrome.android.domain.model.DiscoverMix.Play

class DiscoverMixTest {
    private val now = 20000L * 86400000L
    private val day = 86400000L
    private fun track(id: Int, artist: String = "Artist $id", title: String = "Track $id") = UnifiedTrack(
        id = "api_$id", title = title, durationSeconds = 180, artistName = artist,
        source = PlaybackSource.HiFiApi(id.toLong()), sourceType = SourceType.API,
    )
    private fun learn(plays: List<Play> = emptyList(), likes: List<Pair<String, String>> = emptyList()) =
        DiscoverMix.learn(plays, likes, listOf("Followed"), listOf("trance"), now, ZoneOffset.UTC)

    private fun mix(
        tracks: List<UnifiedTrack>, profile: DiscoverMix.Taste = learn(), mode: Mode = Mode.DAILY,
        hidden: Set<String> = emptySet(), replays: List<UnifiedTrack> = emptyList(), seed: Long = 100,
        trace: ((DiscoverMix.Decision) -> Unit)? = null,
    ) = DiscoverMix.select(
        listOf(DiscoveryShelf("test", "Shelf", items = tracks.map { DiscoveryItem.TrackItem(it) },
            titleLine = ShelfLine(ShelfPhrase.Name("Shelf")))),
        replays, profile, mode, hidden, seed, trace,
    ).map { it.track }

    @Test fun repeatStartsAndSavesHaveBoundedWeight() {
        val profile = learn(List(2000) { Play("New", "Song", now - it) } + Play("Old", "Song", now - 90 * day),
            List(5000) { "Saved" to "Song $it" })
        assertEquals("New", profile.artists.first())
        assertTrue(profile.affinity.values.all { it in 0.0..1.0 })
        assertTrue(profile.affinity.getValue("saved") > profile.affinity.getValue("old"))
        assertTrue(profile.affinity.getValue("followed") > 0)
    }

    @Test fun localHourWrapsAroundMidnight() {
        val profile = learn(listOf(Play("Late", "A", now - day - 3600000), Play("Noon", "B", now - day / 2)))
        assertTrue(profile.affinity.getValue("late") > profile.affinity.getValue("noon"))
    }

    @Test fun sameArtistNewSongOutranksImmediateRepeat() {
        val songs = listOf(track(1, "A"), track(2, "A"))
        assertEquals(songs.reversed(), mix(songs, learn(List(20) { Play("A", "Track 1", now) })))
    }

    @Test fun noCrossServiceRepeatsOrPlayerCollisions() {
        val songs = listOf(track(1, "Björk", "Jóga"), track(2, "Bjork", "Joga (Remastered)"),
            track(3).copy(isrc = "GB0012300001"), track(4).copy(isrc = "gb0012300001"),
            track(5), track(6).copy(source = PlaybackSource.HiFiApi(5)))
        assertEquals(3, mix(songs).size)
    }

    @Test fun skipsAndDismissalsSurviveFallback() {
        val songs = listOf(track(1), track(2))
        val skipped = SwipeDeck.trackKey(track(55, "Artist 1", "Track 1"))
        val trace = mutableListOf<DiscoverMix.Decision>()
        assertTrue(mix(songs, hidden = setOf(skipped, "api_2"), replays = songs, trace = trace::add).isEmpty())
        assertTrue(trace.all { it.rejection == "hidden" })
    }

    @Test fun freshAndReplayAreDisjoint() {
        val songs = (1..3).map { track(it) }
        val profile = learn(listOf(Play("Artist 1", "Track 1", now)), listOf("Artist 2" to "Track 2"))
        val replay = track(4)
        assertEquals(listOf(songs[2]), mix(songs, profile, Mode.EXPLORE, replays = listOf(replay)))
        assertEquals((songs.take(2) + replay).toSet(), mix(songs, profile, Mode.REPLAY, replays = listOf(replay)).toSet())
        assertSame(replay, mix(emptyList(), replays = listOf(replay)).single())
    }

    @Test fun sparseMetadataAndUnavailableSources() {
        val songs = listOf(track(1, ""), track(2, ""), track(3, title = ""),
            track(4).copy(sourceType = SourceType.RETIRED), track(5).copy(sourceType = SourceType.LIVE_RADIO))
        val trace = mutableListOf<DiscoverMix.Decision>()
        assertEquals(songs.take(2).toSet(), mix(songs, trace = trace::add).toSet())
        assertTrue(trace.all { it.score.isFinite() })
        assertTrue(mix(emptyList()).isEmpty())
    }

    @Test fun firstEightImproveArtistCoverageOverArtistOrderedFeed() {
        val tracks = List(40) { track(it, "Artist ${it / 8}") }
        val selected = mix(tracks)
        assertEquals(1, tracks.take(8).distinctBy { it.artistName }.size)
        assertEquals(5, selected.take(8).distinctBy { it.artistName }.size)
        assertTrue(selected.zipWithNext().none { (a, b) -> a.artistName == b.artistName })
        assertEquals(24, selected.size)
        assertEquals(selected, mix(tracks))
        assertNotEquals(selected, mix(tracks, seed = 101))
        assertEquals(8, mix(tracks.take(8)).size)
    }
}
