package tf.monochrome.android.visualizer

import org.junit.Assert.assertEquals
import org.junit.Test

class VisualizerTimingTest {
    @Test
    fun measuresEveryIntervalIncludingRatesAboveTheOldSliderMaximum() {
        for (fps in listOf(24, 60, 120, 165, 185, 240, 360, 500)) {
            val timing = VisualizerTiming()
            for (i in 0 until fps) assertEquals(0, timing.drawn(i * 1_000_000_000L / fps))
            assertEquals(fps, timing.drawn(1_000_000_000L))
        }
    }

    @Test
    fun resumeStallAndClockResetStartNewSamples() {
        val timing = VisualizerTiming()
        for (now in listOf(0L, 900_000_000L, 2_000_000_000L, 0L, 800_000_000L)) {
            assertEquals(0, timing.drawn(now))
        }
        timing.reset()
        assertEquals(0, timing.drawn(1_100_000_000L))
        assertEquals(0, timing.drawn(1_600_000_000L))
        assertEquals(2, timing.drawn(2_100_000_000L))
    }
}
