package tf.monochrome.android.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualizerTimingTest {
    private val second = 1_000_000_000L

    @Test
    fun `a fixed panel keeps the long term limit even at fractional ratios`() {
        for (hz in listOf(60, 90, 120, 144, 165, 185)) {
            for (cap in listOf(30, 45, 60, 90, 120)) {
                val timing = VisualizerTiming()
                var count = 0
                repeat(hz * 10) { tick ->
                    val now = tick * second / hz
                    if (timing.waitNanos(now, cap, vsync = true) == 0L) {
                        timing.drawn(now, cap)
                        count++
                    }
                }
                assertEquals("panel=$hz cap=$cap", minOf(hz, cap) * 10, count)
            }
        }
    }

    @Test
    fun `the lead is never deducted once per frame`() {
        for (vsync in listOf(false, true)) {
            val timing = VisualizerTiming()
            var now = 0L
            timing.drawn(now, 120)
            repeat(1200) {
                now += timing.waitNanos(now, 120, vsync)
                timing.drawn(now, 120)
            }
            assertTrue(now in (10 * second - 1_001_000L)..(10 * second))
        }
    }

    @Test
    fun `opening and resuming need a whole second of drawn frames before reporting fps`() {
        val timing = VisualizerTiming()
        for (start in listOf(0L, 60L * second, 90L * second)) {
            for (i in 0 until 60) assertEquals(0, timing.drawn(start + i * second / 60, 60))
            assertEquals(60, timing.drawn(start + second, 60))
            if (start == 0L) timing.reset()
        }
    }

    @Test
    fun `a stall or cap change drops timing debt`() {
        val timing = VisualizerTiming()
        timing.drawn(0L, 30)
        assertEquals(0L, timing.waitNanos(1L, 120, true))
        timing.drawn(1L, 120)
        val late = second / 2
        timing.drawn(late, 120)
        assertEquals(second / 120, timing.waitNanos(late, 120, false))
        assertEquals(0L, timing.waitNanos(late, 0, true))
        timing.reset()
        assertEquals(0L, timing.waitNanos(late, 120, true))
    }
}
