package tf.monochrome.android.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.data.opened.OpenedAudio
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.RepeatMode
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack

/** What related songs may follow, and what the queue tells of itself for it. */
class QueueNeverEndsTest {

    private fun track(id: Long) = Track(id = id, title = "Track $id")

    private fun song(id: String, source: PlaybackSource) = UnifiedTrack(
        id = id, title = id, durationSeconds = 0, artistName = "A", source = source, sourceType = SourceType.API,
    )

    private fun follows(
        repeat: RepeatMode = RepeatMode.OFF,
        alone: Boolean = false,
        cleared: Boolean = false,
        song: UnifiedTrack? = null,
        atEnd: Boolean = false,
    ) = ListContinuation.mayFollow(repeat, alone, cleared, song, atEnd)

    @Test
    fun `an ordinary song is followed, known to the registry or not`() {
        assertTrue(follows())
        assertTrue(follows(song = song("1", PlaybackSource.HiFiApi(1))))
    }

    @Test
    fun `repeat, parties, stations and opened files end as before`() {
        assertFalse(follows(repeat = RepeatMode.ONE, atEnd = true))
        assertFalse(follows(repeat = RepeatMode.ALL, atEnd = true))
        assertFalse(follows(alone = true, atEnd = true))
        assertFalse(follows(song = song("s", PlaybackSource.RadioStream("s", "http://s")), atEnd = true))
        assertFalse(follows(song = song(OpenedAudio.ID_PREFIX + "x", PlaybackSource.HiFiApi(1)), atEnd = true))
    }

    @Test
    fun `a queue the listener cleared fills again only at its end`() {
        assertFalse(follows(cleared = true))
        assertTrue(follows(cleared = true, atEnd = true))
    }

    @Test
    fun `clearing what is next marks the song playing, and a new queue forgets it`() {
        val qm = QueueManager().apply { setQueue(listOf(track(1), track(2)), 0) }
        assertNull(qm.upNextClearedAt)
        qm.clearUpcoming()
        assertSame(qm.currentTrack.value, qm.upNextClearedAt)
        // Songs added and played since: the mark is not on the one playing.
        qm.addToQueue(listOf(track(3)))
        qm.next()
        assertNotSame(qm.currentTrack.value, qm.upNextClearedAt)
        qm.setQueue(listOf(track(4)))
        assertNull(qm.upNextClearedAt)
    }

    @Test
    fun `only a queue set alone plays alone`() {
        val qm = QueueManager()
        qm.setQueue(listOf(track(1)), 0, alone = true)
        assertSame(qm.currentTrack.value, qm.playsAlone)
        qm.setQueue(listOf(track(1)), 0)
        assertNull(qm.playsAlone)
    }

    @Test
    fun `new queues are counted, songs added are not`() {
        val qm = QueueManager()
        val before = qm.queueNumber.value
        qm.setQueue(listOf(track(1)))
        // The same song again is still a new queue.
        qm.setQueue(listOf(track(1)))
        assertEquals(before + 2, qm.queueNumber.value)
        qm.addToQueue(listOf(track(2)))
        qm.next()
        assertEquals(before + 2, qm.queueNumber.value)
    }

    @Test
    fun `the last resort runs after the waits and before the move`() = runBlocking {
        val steps = mutableListOf<String>()
        QueueEndWait(limitMs = 20).await(
            list = { steps += "list"; null },
            radioBusy = MutableStateFlow(true),
            lastResort = { steps += "phone" },
        ) { steps += "move" }
        assertEquals(listOf("list", "phone", "move"), steps)
    }
}
