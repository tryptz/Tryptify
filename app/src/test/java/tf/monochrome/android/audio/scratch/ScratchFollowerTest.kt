package tf.monochrome.android.audio.scratch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The record under the finger: the place follows the finger, the sound is the
 * tape at the speed it moves, backwards too, and a held record is silent.
 */
class ScratchFollowerTest {
    private val rate = 48_000

    /** A tape of a [hz] sine, [seconds] long. */
    private class Sine(val hz: Double, val rate: Int, seconds: Int) : ScratchSource {
        override val oldest = 0L
        override val newest = (seconds * rate).toLong() - 1
        override fun read(frame: Double, out: FloatArray): Boolean {
            if (frame < oldest || frame > newest) return false
            val v = sin(2 * PI * hz * frame / rate).toFloat()
            out[0] = v; out[1] = v
            return true
        }
    }

    private fun rms(a: FloatArray, from: Int = 0): Double {
        var s = 0.0
        var n = 0
        for (i in from until a.size step 2) { s += a[i] * a[i]; n++ }
        return sqrt(s / n)
    }

    /** Zero crossings a second in the left channel. */
    private fun crossingsPerSecond(a: FloatArray, from: Int): Double {
        var c = 0
        var i = from + 2
        while (i < a.size) {
            if ((a[i - 2] < 0f) != (a[i] < 0f)) c++
            i += 2
        }
        return c / ((a.size - from) / 2.0 / rate)
    }

    @Test
    fun `held still, the record is silent`() {
        val tape = Sine(440.0, rate, 4)
        val f = ScratchFollower(1.0, rate)
        f.start(rate * 2.0)
        val out = FloatArray(rate / 2 * 2)
        f.render(rate * 2.0, rate / 2, tape, out)
        assertTrue("rms ${rms(out)}", rms(out) < 1e-3)
        assertEquals(rate * 2.0, f.position, 1e-9)
    }

    @Test
    fun `moved at the record's own speed it plays the song, and backwards plays it backwards`() {
        for (direction in listOf(1, -1)) {
            val tape = Sine(440.0, rate, 8)
            val f = ScratchFollower(1.0, rate)
            val start = rate * 4.0
            f.start(start)
            val block = 128
            val out = FloatArray(block * 2)
            val all = FloatArray(rate * 2)
            var target = start
            for (b in 0 until rate / block) {
                target += direction * block
                f.render(target, block, tape, out)
                System.arraycopy(out, 0, all, b * block * 2, block * 2)
            }
            // After the first tenth of a second it moves at the finger's speed.
            assertEquals(direction.toDouble(), f.speed, 0.05)
            val settled = rate / 10 * 2
            assertEquals(880.0, crossingsPerSecond(all, settled), 20.0)
            assertEquals(1.0 / sqrt(2.0), rms(all, settled), 0.05)
        }
    }

    @Test
    fun `twice as fast is an octave up, and the place keeps up with the finger`() {
        val tape = Sine(440.0, rate, 8)
        val f = ScratchFollower(1.0, rate)
        f.start(rate * 1.0)
        val block = 128
        val out = FloatArray(block * 2)
        val all = FloatArray((rate / block) * block * 2)
        var target = rate * 1.0
        for (b in 0 until rate / block) {
            target += 2 * block
            f.render(target, block, tape, out)
            System.arraycopy(out, 0, all, b * block * 2, block * 2)
        }
        assertEquals(1760.0, crossingsPerSecond(all, rate / 5 * 2), 40.0)
        assertTrue("lag ${target - f.position}", abs(target - f.position) < 0.03 * rate)
    }

    @Test
    fun `it stays on the tape, and lets go to silence`() {
        val tape = Sine(440.0, rate, 2)
        val f = ScratchFollower(1.0, rate)
        f.start(rate * 1.0)
        val out = FloatArray(256 * 2)
        repeat(200) { f.render(1e9, 256, tape, out) }
        assertTrue(f.position <= tape.newest - 3.0)
        repeat(400) { f.render(-1e9, 256, tape, out) }
        assertTrue(f.position >= tape.oldest + 2.0)
        // Moving, then faded out: the block ends at nothing.
        var target = rate * 1.0
        repeat(40) { target += 256; f.render(target, 256, tape, out) }
        f.render(target + 256, 256, tape, out, fadeOut = true)
        assertEquals(0f, out[out.size - 2], 1e-6f)
        assertEquals(0f, out[out.size - 1], 1e-6f)
    }

    @Test
    fun `a tape at another rate plays at its own pitch`() {
        // A 44.1 kHz tape through a 48 kHz output: a step of 44.1/48 tape frames a frame.
        val tapeRate = 44_100
        val tape = Sine(441.0, tapeRate, 8)
        val step = tapeRate.toDouble() / rate
        val f = ScratchFollower(step, rate)
        f.start(tapeRate * 3.0)
        val block = 128
        val out = FloatArray(block * 2)
        val all = FloatArray((rate / block) * block * 2)
        var target = tapeRate * 3.0
        for (b in 0 until rate / block) {
            target += step * block
            f.render(target, block, tape, out)
            System.arraycopy(out, 0, all, b * block * 2, block * 2)
        }
        assertEquals(882.0, crossingsPerSecond(all, rate / 5 * 2), 20.0)
    }
}
