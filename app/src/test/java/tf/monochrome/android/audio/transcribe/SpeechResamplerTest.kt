// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A song made 16 kHz mono for the model (SpeechResampler, PcmBuffer). */
class SpeechResamplerTest {
    private fun resample(rate: Int, seconds: Double, block: Int = 1024, signal: (Int) -> Pair<Float, Float?>): FloatArray {
        val out = mutableListOf<Float>()
        val r = SpeechResampler(rate) { out += it }
        val n = (rate * seconds).roundToInt()
        val stereo = signal(0).second != null
        var f = 0
        while (f < n) {
            val frames = minOf(block, n - f)
            val left = FloatArray(frames)
            val right = if (stereo) FloatArray(frames) else null
            for (i in 0 until frames) {
                val (l, rr) = signal(f + i)
                left[i] = l
                if (right != null && rr != null) right[i] = rr
            }
            r.feed(left, right, frames)
            f += frames
        }
        r.finish()
        return out.toFloatArray()
    }

    private fun tone(rate: Int, hz: Double) = resample(rate, 0.5) { i ->
        val v = sin(2 * PI * hz * i / rate).toFloat()
        v to v
    }

    /** Away from the ends, where the filter meets silence. */
    private fun rms(x: FloatArray) = x.drop(200).dropLast(200).let { s -> sqrt(s.map { it * it }.average()).toFloat() }

    @Test
    fun `a second of song is 16000 samples, at any rate`() {
        for (rate in listOf(22_050, 44_100, 48_000, 88_200, 96_000, 192_000)) {
            assertEquals("$rate Hz", 16_000, resample(rate, 1.0) { 0f to 0f }.size)
        }
        // A song not a whole number of outputs long rounds up.
        assertEquals(16_001, resample(48_000, 1.0 + 1.0 / 48_000) { 0f to null }.size)
    }

    @Test
    fun `the channels are averaged, not added`() {
        val out = resample(48_000, 1.0) { 0.5f to -0.5f }
        assertEquals(0f, out.maxOf { abs(it) }, 1e-6f)
        val mono = resample(48_000, 1.0) { 0.5f to null }
        assertEquals(0.5f, mono[8_000], 1e-3f)
    }

    @Test
    fun `voices pass, at every rate`() {
        for (rate in listOf(44_100, 48_000, 96_000)) {
            assertEquals("$rate Hz", sqrt(0.5).toFloat(), rms(tone(rate, 1_000.0)), 0.01f)
        }
    }

    @Test
    fun `what 16 kHz cannot carry is filtered out, not folded back`() {
        // 10 kHz would fold back to 6 kHz without the filter.
        for (rate in listOf(44_100, 48_000, 96_000)) {
            val leak = rms(tone(rate, 10_000.0))
            assertTrue("10 kHz leaks at $leak from $rate Hz", leak < 0.01f)
        }
    }

    @Test
    fun `blocks of any size give the same samples`() {
        val signal = { i: Int -> sin(i * 0.01).toFloat() to null }
        val whole = resample(44_100, 0.3, block = 1 shl 20, signal = signal)
        val bits = resample(44_100, 0.3, block = 7, signal = signal)
        assertArrayEquals(whole, bits, 0f)
    }

    @Test
    fun `the buffer grows when the song runs longer than it said`() {
        val pcm = PcmBuffer(expectedSamples = 10)
        repeat(SpeechResampler.RATE * 3) { pcm.put(it.toFloat()) }
        assertEquals(SpeechResampler.RATE * 3, pcm.size)
        assertTrue(pcm.samples.isDirect)
        assertEquals(12_345f, pcm.samples.get(12_345), 0f)
        assertEquals((SpeechResampler.RATE * 3 - 1).toFloat(), pcm.samples.get(SpeechResampler.RATE * 3 - 1), 0f)
    }
}
