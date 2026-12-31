package tf.tryptify.media.player

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class PlaylistTimelineTest {
    private fun entry(name: String) = PlaylistEntry(name, MediaItem.Builder().setMediaId(name).build())
    private val four = PlaylistTimeline(listOf("a", "b", "c", "d").map(::entry), listOf(2, 0, 3, 1))
    private fun names(t: PlaylistTimeline) = t.entries.joinToString("") { it.uid as String }
    private fun shuffled(t: PlaylistTimeline) = t.order.joinToString("") { t.entries[it].uid as String }

    @Test
    fun nextAndPrevious() {
        assertEquals(1, four.getNextWindowIndex(0, Player.REPEAT_MODE_OFF, false))
        assertEquals(C.INDEX_UNSET, four.getNextWindowIndex(3, Player.REPEAT_MODE_OFF, false))
        assertEquals(0, four.getNextWindowIndex(3, Player.REPEAT_MODE_ALL, false))
        assertEquals(3, four.getNextWindowIndex(3, Player.REPEAT_MODE_ONE, false))
        assertEquals(3, four.getPreviousWindowIndex(0, Player.REPEAT_MODE_ALL, false))
        assertEquals(3, four.getNextWindowIndex(0, Player.REPEAT_MODE_OFF, true))
        assertEquals(C.INDEX_UNSET, four.getNextWindowIndex(1, Player.REPEAT_MODE_OFF, true))
        assertEquals(2, four.getNextWindowIndex(1, Player.REPEAT_MODE_ALL, true))
    }

    @Test
    fun theShuffledOrderFollowsTheSongs() {
        assertEquals("cadb", shuffled(four))
        assertEquals("ad", names(four.removed(1, 3)))
        assertEquals("ad", shuffled(four.removed(1, 3)))
        val moved = four.moved(0, 2, 2)
        assertEquals("cdab", names(moved))
        assertEquals("cadb", shuffled(moved))
        val more = four.inserted(1, listOf(entry("x"), entry("y")))
        assertEquals("axybcd", names(more))
        assertEquals(listOf(0, 1, 2, 3, 4, 5), more.order.sorted())
        assertEquals("cadb", shuffled(more).filter { it !in "xy" })
    }

    @Test
    fun aLearntLengthIsAChange() {
        assertEquals(four, PlaylistTimeline(four.entries, four.order))
        assertNotEquals(four, four.replaced(0, four.entries[0].copy(durationUs = 5)))
    }
}
