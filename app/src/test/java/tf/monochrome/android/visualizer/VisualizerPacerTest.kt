package tf.monochrome.android.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualizerPacerTest {

    /** Frames drawn in four seconds, a second, when each takes [frameNanos] on a [hz] screen. */
    private fun perSecond(hz: Float, frameNanos: Long): Int {
        val pacer = VisualizerPacer()
        var now = 1L
        var frames = 0
        while (now < 4_000_000_000L) {
            now += pacer.waitNanos(now, hz) + frameNanos
            frames++
        }
        return frames / 4
    }

    @Test
    fun `a fast preset draws what the screen shows and no more`() {
        // 3.3 ms a frame, the 300 a second seen on the phone.
        for (hz in listOf(60f, 120f, 165f)) {
            assertEquals(hz.toDouble(), perSecond(hz, 3_300_000L).toDouble(), 1.0)
        }
    }

    @Test
    fun `a heavy preset is never made to wait`() {
        assertEquals(25, perSecond(60f, 40_000_000L))
        assertTrue(perSecond(165f, 7_000_000L) >= 142)
    }

    @Test
    fun `vsync on, or a screen not known, waits for nothing`() {
        val pacer = VisualizerPacer()
        repeat(5) { assertEquals(0L, pacer.waitNanos(it.toLong(), 0f)) }
    }

    @Test
    fun `after a stall it starts afresh instead of catching up`() {
        val pacer = VisualizerPacer()
        pacer.waitNanos(1L, 60f)
        val back = 2_000_000_000L
        assertEquals(0L, pacer.waitNanos(back, 60f))
        assertTrue(pacer.waitNanos(back + 1, 60f) > 16_000_000L)
    }
}
