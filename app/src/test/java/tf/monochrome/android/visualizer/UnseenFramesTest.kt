package tf.monochrome.android.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnseenFramesTest {
    private val ms = 1_000_000L

    /** Two seconds of drawing, [drawMs] a frame, with a screen that takes one every [screenMs], or never. */
    private fun run(drawMs: Long, screenMs: Long?): Pair<Int, Int> {
        val frames = UnseenFrames()
        var now = 0L
        var nextShow = screenMs ?: Long.MAX_VALUE / ms
        var drawn = 0
        var shown = 0
        var fresh = false
        fun until(time: Long) {
            while (nextShow * ms <= time) {
                if (fresh) { frames.shown(nextShow * ms); shown++; fresh = false }
                nextShow += screenMs!!
            }
        }
        while (now < 2_000 * ms) {
            var hold = frames.holdNanos(now)
            while (hold > 0) {
                val wake = minOf(now + hold, nextShow * ms)
                until(wake)
                now = wake
                hold = frames.holdNanos(now)
            }
            val started = now
            now += drawMs * ms
            until(now)
            frames.submitted(started, now)
            fresh = true
            drawn++
        }
        return drawn to shown
    }

    @Test
    fun `a busy screen is not drawn for more than it shows`() {
        val (drawn, shown) = run(drawMs = 5, screenMs = 29)
        assertTrue("$drawn drawn, $shown shown", drawn - shown <= 1)
        assertTrue("every chance is used: $shown", shown >= 67)
    }

    @Test
    fun `a screen that keeps up still gets a frame every time`() {
        val (drawn, shown) = run(drawMs = 3, screenMs = 6)
        assertTrue("$drawn drawn, $shown shown", drawn - shown <= 1 && shown >= 330)
    }

    @Test
    fun `a screen that says nothing does not freeze it`() {
        assertTrue(run(drawMs = 5, screenMs = null).first >= 36)
    }

    @Test
    fun `the first frame waits for nothing, and its age is told once`() {
        val frames = UnseenFrames()
        assertEquals(0L, frames.holdNanos(5))
        frames.submitted(0, 4 * ms)
        frames.shown(10 * ms)
        frames.shown(20 * ms)
        assertEquals("10ms, at most 10ms", frames.age())
        assertEquals("none", frames.age())
    }
}
