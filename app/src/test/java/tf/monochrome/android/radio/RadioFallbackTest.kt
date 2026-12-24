package tf.monochrome.android.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.Artist
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack
import kotlin.random.Random

/** Radio must always have something to play next, the most related it can find. */
class RadioFallbackTest {

    private fun track(id: Long, artist: String = "Artist $id") =
        Track(id = id, title = "Track $id", artist = Artist(id = id, name = artist))

    private fun phone(n: Int, artist: String = "Artist $n", genre: String? = null) = UnifiedTrack(
        id = "local_$n",
        title = "Track $n",
        durationSeconds = 100,
        artistName = artist,
        genre = genre,
        source = PlaybackSource.LocalFile(
            filePath = "/m/$n.flac",
            codec = tf.monochrome.android.domain.model.AudioCodec.FLAC,
            sampleRate = 44_100,
            bitDepth = 16,
        ),
        sourceType = SourceType.LOCAL,
    )

    @Test
    fun `songs not heard yet come before any repeat`() {
        val ranked = (1L..5L).map { track(it) }
        val picks = RadioFallback.freshOrRepeats(ranked, seen = { it.id <= 3 }, recent = emptySet(), count = 12)
        assertEquals(listOf(4L, 5L), picks.map { it.id })
    }

    @Test
    fun `with everything heard, the ones played longest ago come back`() {
        val ranked = (1L..5L).map { track(it) }
        val recent = setOf(track(4).tasteKey(), track(5).tasteKey())
        val picks = RadioFallback.freshOrRepeats(ranked, seen = { true }, recent = recent, count = 12)
        assertEquals(listOf(1L, 2L, 3L), picks.map { it.id })
    }

    @Test
    fun `a short queue still leaves something to repeat`() {
        val queue = (1L..10L).map { track(it) }
        val recent = RadioFallback.recent(queue).map { it.tasteKey() }.toSet()
        val picks = RadioFallback.freshOrRepeats(queue, seen = { true }, recent = recent, count = 12)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), picks.map { it.id })
        assertEquals(RadioFallback.KEEP_APART, RadioFallback.recent((1L..500L).map { track(it) }).size)
        assertTrue(RadioFallback.recent(emptyList()).isEmpty())
    }

    @Test
    fun `the same recording is picked once`() {
        val ranked = listOf(track(1), track(1), track(2, "Artist 1").copy(title = "Track 1"))
        assertEquals(1, RadioFallback.freshOrRepeats(ranked, { false }, emptySet(), 12).size)
    }

    @Test
    fun `other seeds are the latest played, one per artist, and none still to come`() {
        val queue = listOf(track(1, "A"), track(2, "B"), track(3, "b"), track(4, "C"), track(5, "D"))
        val seeds = RadioFallback.otherSeeds(queue, index = 3, current = queue[3], count = 3)
        assertEquals(listOf(3L, 1L), seeds.map { it.id })
    }

    @Test
    fun `phone songs go by artist, then genre, then any`() {
        val songs = listOf(phone(1, "Other"), phone(2, "Else", "Techno"), phone(3, "seed artist"))
        val picks = RadioFallback.phonePicks(track(9, "Seed Artist"), "techno", songs, emptySet(), 12, Random(1))
        assertEquals(listOf("local_3", "local_2", "local_1"), picks.map { it.id })
    }

    @Test
    fun `a small phone library repeats rather than stops`() {
        val songs = listOf(phone(1), phone(2))
        val recent = songs.map { it.toLegacyTrack().tasteKey() }.toSet()
        // Both heard lately: the one not playing comes back.
        assertEquals(
            listOf("local_2"),
            RadioFallback.phonePicks(songs[0].toLegacyTrack(), null, songs, recent, 12).map { it.id },
        )
        // One song on the whole phone: that one.
        assertEquals(1, RadioFallback.phonePicks(songs[0].toLegacyTrack(), null, songs.take(1), recent, 12).size)
        assertTrue(RadioFallback.phonePicks(track(1), null, emptyList(), emptySet(), 12).isEmpty())
    }
}
