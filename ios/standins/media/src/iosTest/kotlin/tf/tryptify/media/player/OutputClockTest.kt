package tf.tryptify.media.player

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OutputClockTest {
    private var nowUs = 5_000_000L
    private var head = 0L
    private var latency = 0L
    private val advances = ArrayList<Long>()
    private val clock = OutputClock(48_000, { head }, { latency }, { nowUs }, { advances += it })

    /** The hardware takes [block] frames at a time, as many as time has allowed. */
    private fun run(ms: Int, block: Int, startedUs: Long) {
        repeat(ms) {
            nowUs += 1000
            head = (nowUs - startedUs) * 48_000 / 1_000_000 / block * block
            clock.positionUs(WRITTEN)
        }
    }

    @Test
    fun aStaircaseBecomesASlope() {
        val started = nowUs
        clock.start()
        run(600, 1024, started)
        var last = clock.positionUs(WRITTEN)
        repeat(100) {
            run(10, 1024, started)
            val at = clock.positionUs(WRITTEN)
            assertTrue(at - last in 8_500..11_500, "moved ${at - last} us in 10 ms")
            last = at
        }
        assertTrue(abs(last - (nowUs - started)) < 25_000)
    }

    @Test
    fun latencyIsTakenOffAndTheStartIsToldOnce() {
        latency = 150_000
        val started = nowUs
        clock.start()
        run(120, 512, started)
        assertEquals(0, clock.positionUs(WRITTEN))
        assertTrue(advances.isEmpty())
        run(300, 512, started)
        assertEquals(1, advances.size)
    }

    @Test
    fun theLastSoundIsHeardOutAfterTheHeadStops() {
        latency = 100_000
        val started = nowUs
        clock.start()
        run(500, 480, started)
        val written = head + 480
        clock.endOfStream(written)
        head = written
        nowUs += 50_000
        assertTrue(clock.positionUs(written) < written * 1_000_000 / 48_000)
        nowUs += 200_000
        assertEquals(written * 1_000_000 / 48_000, clock.positionUs(written))
    }

    @Test
    fun aPauseHoldsTheEnd() {
        val started = nowUs
        clock.start()
        run(100, 480, started)
        clock.endOfStream(head + 48_000)
        nowUs += 10_000
        clock.pause()
        val held = clock.positionUs(head + 48_000)
        nowUs += 5_000_000
        assertEquals(held, clock.positionUs(head + 48_000))
    }

    private companion object {
        const val WRITTEN = 48_000L * 3600
    }
}
