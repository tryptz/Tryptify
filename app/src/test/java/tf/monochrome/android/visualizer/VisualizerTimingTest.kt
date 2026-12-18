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

    @Test
    fun `a slow preset consumes the newest vsync once without a catch-up burst`() {
        val pulses = DisplayPulses()
        assertEquals(DisplayPulses.NONE, pulses.take())
        pulses.offer(0L)
        assertEquals(0L, pulses.take())
        for (tick in 1..8) pulses.offer(tick * second / 165)
        assertEquals(8 * second / 165, pulses.take())
        pulses.offer(8 * second / 165)
        pulses.offer(7 * second / 165)
        assertEquals(DisplayPulses.NONE, pulses.take())
    }

    @Test
    fun `pause or disabling vsync discards a pending frame`() {
        val pulses = DisplayPulses()
        pulses.offer(10L)
        pulses.clear()
        assertEquals(DisplayPulses.NONE, pulses.take())
        pulses.offer(12L)
        assertEquals(12L, pulses.take())
    }

    @Test
    fun `extra wakeups never draw twice per display tick or defeat a lower cap`() {
        for (hz in listOf(60, 90, 120, 144, 165, 185)) {
            for (cap in listOf(0, 30, 60, 90, 120)) {
                val pulses = DisplayPulses()
                val timing = VisualizerTiming()
                var draws = 0
                repeat(hz * 5) { tick ->
                    pulses.offer(tick * second / hz)
                    repeat(4) {
                        val frame = pulses.take()
                        if (frame != DisplayPulses.NONE && timing.waitNanos(frame, cap, true) == 0L) {
                            timing.drawn(frame, cap)
                            draws++
                        }
                    }
                }
                assertEquals(5 * if (cap == 0) hz else minOf(cap, hz), draws)
            }
        }
    }

    @Test
    fun textureProducerWaitsForConsumptionAfterTwoSwaps() {
        val delivery = TextureDelivery()
        delivery.acquired()
        delivery.submitted(0)
        assertEquals(0L, delivery.waitNanos(1))
        delivery.submitted(2)
        assertTrue(delivery.waitNanos(3) > 0L)
        delivery.acquired()
        assertEquals(0L, delivery.waitNanos(4))
        delivery.submitted(5)
        assertTrue(delivery.waitNanos(6) > 0L)
        delivery.reset()
        assertEquals(0L, delivery.waitNanos(7))
    }

    @Test
    fun missingTextureCallbackCannotStallTheWorker() {
        val delivery = TextureDelivery()
        delivery.submitted(0)
        delivery.submitted(10)
        assertEquals(1L, delivery.waitNanos(32_000_009))
        assertEquals(0L, delivery.waitNanos(32_000_010))
        delivery.submitted(32_000_011)
        assertEquals(0L, delivery.waitNanos(32_000_012))
    }
}
