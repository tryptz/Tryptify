package tf.monochrome.android.audio.eq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

/**
 * The 3D spectrogram's analysis, which the phone's analyzer and the Windows
 * build both run: sound in a ring, spectra in the feed.
 */
class SpectrogramMakerTest {

    private val rate = 48_000
    private val ring = FloatArray(SpectrogramRules.FFT_SIZE_MAX * 2)
    private var write = 0

    private fun push(samples: Int, signal: (Int) -> Float) {
        for (i in 0 until samples) {
            ring[write] = signal(pushed++)
            write = (write + 1) % ring.size
        }
    }

    private var pushed = 0

    private fun tone(hz: Float, level: Float = 0.5f): (Int) -> Float = { n -> level * sin(2.0 * PI * hz * n / rate).toFloat() }

    /** The band a frequency falls in: the analyzer's bands are log-spaced from 20 Hz to 20 kHz. */
    private fun bandOf(hz: Float): Int {
        val lo = log10(SpectrogramRules.MIN_FREQ)
        val hi = log10(SpectrogramRules.MAX_FREQ)
        return ((log10(hz) - lo) / (hi - lo) * (SpectrogramRules.OUTPUT_BINS - 1)).toInt()
    }

    @Test
    fun `the FFT of a sine is one line`() {
        val n = 1024
        val real = FloatArray(n) { sin(2.0 * PI * 64 * it / n).toFloat() }
        val imag = FloatArray(n)
        SpectrumFft.fft(real, imag, SpectrumFft.twiddleCos(n), SpectrumFft.twiddleSin(n))
        val power = FloatArray(n / 2) { real[it] * real[it] + imag[it] * imag[it] }
        assertEquals(64, power.indices.maxByOrNull { power[it] })
        // Everything else is rounding.
        assertTrue(power.filterIndexed { i, _ -> i != 64 }.max() < power[64] * 1e-6f)
    }

    @Test
    fun `a spectrum for every hop that arrived, and none for sound that did not`() {
        val feed = SpectrogramFeed()
        val maker = SpectrogramMaker(feed)
        maker.configure(rate, SpectrogramRules.DEFAULT_FFT)
        assertEquals(4096, maker.fftSize)
        push(8192, tone(1000f))
        // The first pass only notes where the ring stands.
        assertEquals(0, maker.pass(ring, write, SpectrogramRules.DEFAULT_OVERLAP))
        val hop = SpectrogramRules.hop(maker.fftSize, SpectrogramRules.DEFAULT_OVERLAP)
        push(hop * 5, tone(1000f))
        assertEquals(5, maker.pass(ring, write, SpectrogramRules.DEFAULT_OVERLAP))
        assertEquals(5L, feed.count)
        // Each ends a hop after the one before.
        for (i in 1 until 5) assertEquals(hop.toLong(), feed.endSample(i.toLong()) - feed.endSample(i - 1L))
        // Nothing arrived: nothing is made.
        assertEquals(0, maker.pass(ring, write, SpectrogramRules.DEFAULT_OVERLAP))
        assertEquals(5L, feed.count)
    }

    @Test
    fun `a tone is a peak at its own band and silence is the floor`() {
        val feed = SpectrogramFeed()
        val maker = SpectrogramMaker(feed)
        maker.configure(rate, SpectrogramRules.DEFAULT_FFT)
        push(8192, tone(1000f))
        maker.pass(ring, write, 0.9f)
        push(4096, tone(1000f))
        assertTrue(maker.pass(ring, write, 0.9f) > 0)
        val spectrum = feed.spectrum(feed.count - 1)
        val peak = spectrum.indices.maxByOrNull { spectrum[it] }!!
        assertTrue("the peak is at band $peak, 1 kHz is band ${bandOf(1000f)}", abs(peak - bandOf(1000f)) <= 2)
        assertTrue("1 kHz at half scale reads ${spectrum[peak]} dB", spectrum[peak] in -20f..0f)
        // Far from the tone there is next to nothing.
        assertTrue(spectrum[bandOf(100f)] < spectrum[peak] - 50f)
        assertTrue(spectrum[bandOf(10_000f)] < spectrum[peak] - 50f)

        // Silence.
        push(8192) { 0f }
        maker.pass(ring, write, 0.9f)
        val quiet = feed.spectrum(feed.count - 1)
        // The floor, with the tilt every band carries (a few dB a band, up or down).
        assertTrue(quiet.all { it < -90f })
    }

    @Test
    fun `a long gap is caught up in a few stretched hops, not a burst`() {
        val feed = SpectrogramFeed()
        val maker = SpectrogramMaker(feed)
        maker.configure(rate, 1024)
        push(4096, tone(440f))
        maker.pass(ring, write, SpectrogramRules.DEFAULT_OVERLAP)
        // Half a second with no pass: thousands of hops at this size.
        push(24_000, tone(440f))
        val made = maker.pass(ring, write, SpectrogramRules.DEFAULT_OVERLAP)
        assertEquals(SpectrogramRules.spectraPerPass(1024), made)
        // And the clock still covers all the sound that arrived.
        val covered = feed.endSample(feed.count - 1)
        assertTrue("the feed's clock stands at $covered of 24000", covered in 23_000..24_000)
    }

    @Test
    fun `the newest sound alone, for whoever reads one spectrum a frame`() {
        val feed = SpectrogramFeed()
        val maker = SpectrogramMaker(feed)
        maker.configure(rate, SpectrogramRules.DEFAULT_FFT)
        push(8192, tone(5000f))
        val out = FloatArray(SpectrogramRules.OUTPUT_BINS)
        maker.newest(ring, write, out)
        val peak = out.indices.maxByOrNull { out[it] }!!
        assertTrue(abs(peak - bandOf(5000f)) <= 2)
        // It is not the feed's.
        assertEquals(0L, feed.count)
    }

    @Test
    fun `a higher sample rate hears the same length of sound`() {
        assertEquals(4096, SpectrogramRules.fftSize(44_100, 4096))
        assertEquals(8192, SpectrogramRules.fftSize(96_000, 4096))
        assertEquals(16384, SpectrogramRules.fftSize(192_000, 4096))
        // Never past what the ring holds twice over.
        assertEquals(SpectrogramRules.FFT_SIZE_MAX, SpectrogramRules.fftSize(192_000, 16384))
        // An odd size is the nearest the listener can pick.
        assertEquals(2048, SpectrogramRules.fftBase(2000))
    }
}
