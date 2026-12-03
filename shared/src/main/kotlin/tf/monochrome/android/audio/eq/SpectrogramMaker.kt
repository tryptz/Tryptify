package tf.monochrome.android.audio.eq

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

// The 3D spectrogram's analysis: sound in, spectra out. It was part of the
// phone's analyzer (SpectrumAnalyzerTap), which still runs it, from here; the
// Windows build runs it too, so both draw a landscape from the same numbers.

/** The analyzer's FFT: radix-2, in place, with its tables made once a size. */
object SpectrumFft {
    fun hannWindow(n: Int): FloatArray {
        val w = FloatArray(n)
        for (i in 0 until n) {
            w[i] = (0.5 * (1.0 - cos(2.0 * PI * i / (n - 1)))).toFloat()
        }
        return w
    }

    /** cos(-2pi*k/n) for k in 0 until n/2. */
    fun twiddleCos(n: Int): FloatArray {
        val t = FloatArray(n / 2)
        for (k in 0 until n / 2) {
            t[k] = cos(-2.0 * PI * k / n).toFloat()
        }
        return t
    }

    /** sin(-2pi*k/n) for k in 0 until n/2. */
    fun twiddleSin(n: Int): FloatArray {
        val t = FloatArray(n / 2)
        for (k in 0 until n / 2) {
            t[k] = sin(-2.0 * PI * k / n).toFloat()
        }
        return t
    }

    /** In place. [real] and [imag] are a power of two long; the tables are for that length. */
    fun fft(real: FloatArray, imag: FloatArray, tCos: FloatArray, tSin: FloatArray) {
        val n = real.size
        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var tmp = real[i]; real[i] = real[j]; real[j] = tmp
                tmp = imag[i]; imag[i] = imag[j]; imag[j] = tmp
            }
        }
        var size = 2
        while (size <= n) {
            val half = size shr 1
            val tableStep = n / size
            var k = 0
            while (k < n) {
                var tIdx = 0
                for (m in 0 until half) {
                    val cosA = tCos[tIdx]
                    val sinA = tSin[tIdx]
                    val iEven = k + m
                    val iOdd = k + m + half
                    val tre = real[iOdd] * cosA - imag[iOdd] * sinA
                    val tim = real[iOdd] * sinA + imag[iOdd] * cosA
                    real[iOdd] = real[iEven] - tre
                    imag[iOdd] = imag[iEven] - tim
                    real[iEven] += tre
                    imag[iEven] += tim
                    tIdx += tableStep
                }
                k += size
            }
            size = size shl 1
        }
    }
}

/** The sizes and the pace of the 3D spectrogram's analysis. */
object SpectrogramRules {
    /** Bands in a spectrum, low to high, log-spaced. */
    const val OUTPUT_BINS = 256

    const val MIN_OVERLAP = 0.5f
    const val MAX_OVERLAP = 0.99f
    const val DEFAULT_OVERLAP = 0.96f

    /** The longest FFT there is; the ring holds twice it. */
    const val FFT_SIZE_MAX = 16384

    const val MIN_FREQ = 20f
    const val MAX_FREQ = 20000f
    const val PINK_SLOPE_DB_PER_OCT = 4.0f

    /**
     * The 3D spectrogram's FFT size: about 46 ms of sound at any rate
     * (2048 samples at 44.1 and 48 kHz). The display's own (4K to 16K,
     * the listener's choice) hears a fifth of a second at once, which is
     * fine pitch for one line and a landscape that answers late: a drum
     * hit is spread over the whole window, before and after it. A short
     * window is fatter in pitch, which the landscape's bars want anyway.
     */
    fun fftSize(sampleRate: Int, base: Int = DEFAULT_FFT): Int {
        val size = fftBase(base) * when {
            sampleRate <= 64_000 -> 1
            sampleRate <= 128_000 -> 2
            else -> 4
        }
        // The ring holds twice this: a window, and what arrived since it.
        return size.coerceAtMost(FFT_SIZE_MAX)
    }

    /**
     * The 3D spectrogram's FFT sizes, as the listener picks them: samples
     * at 44.1 and 48 kHz (twice that at 88.2 and 96, four times above).
     * A short one answers at once with fat notes; a long one is fine in
     * pitch and answers as late as it is long. 256 and 512 are the
     * owner's asking (2026-11-26): 6 and 12 ms of sound, a bin 172 and
     * 86 Hz wide, so the bass is one slope and every hit is a sharp wall.
     */
    val FFT_SIZES = intArrayOf(256, 512, 1024, 2048, 4096, 8192, 16384)
    const val DEFAULT_FFT = 4096

    /** [size] as one of [FFT_SIZES]: the nearest, by the octave. */
    fun fftBase(size: Int): Int {
        var best = FFT_SIZES[0]
        for (candidate in FFT_SIZES) {
            if (abs(ln(size.coerceAtLeast(1).toFloat() / candidate)) < abs(ln(size.coerceAtLeast(1).toFloat() / best))) {
                best = candidate
            }
        }
        return best
    }

    /** Samples from one spectrum to the next: what [overlap] leaves of a window of [fftSize]. */
    fun hop(fftSize: Int, overlap: Float): Int =
        (fftSize * (1f - overlap.coerceIn(MIN_OVERLAP, MAX_OVERLAP))).toInt().coerceAtLeast(MIN_HOP)

    /**
     * The most spectra one pass makes: about 24,000 samples of FFT a pass
     * whatever the size, so a long FFT costs no more than a short one. Past
     * it the hop is stretched.
     */
    fun spectraPerPass(fftSize: Int): Int = (24_576 / fftSize.coerceAtLeast(1)).coerceIn(1, 12)

    private const val MIN_HOP = 16
}

/**
 * Makes the 3D spectrogram's spectra from a ring of mono sound: one for
 * every hop that arrived since the last pass, oldest first, each ending
 * where its hop does, into [feed].
 *
 * Not thread-safe: one thread makes the spectra (the analyzer's own), and
 * the picture reads them from the feed.
 */
class SpectrogramMaker(val feed: SpectrogramFeed) {
    var fftSize = 0
        private set
    private var window = FloatArray(0)
    private var real = FloatArray(0)
    private var imag = FloatArray(0)
    private var tCos = FloatArray(0)
    private var tSin = FloatArray(0)
    private var bands: SpectrogramBands? = null

    // Where the ring stood at the last pass, the samples since that no
    // spectrum ends on yet, and the feed's clock (the sample its newest
    // spectrum ends at).
    private var seen = -1
    private var owed = 0
    private var clock = 0L

    /** For sound at [sampleRate] and the listener's FFT size [base]. Starts the feed again. */
    fun configure(sampleRate: Int, base: Int) {
        fftSize = SpectrogramRules.fftSize(sampleRate, base)
        window = SpectrumFft.hannWindow(fftSize)
        real = FloatArray(fftSize)
        imag = FloatArray(fftSize)
        tCos = SpectrumFft.twiddleCos(fftSize)
        tSin = SpectrumFft.twiddleSin(fftSize)
        bands = SpectrogramBands(
            fftSize, sampleRate, SpectrogramRules.OUTPUT_BINS,
            SpectrogramRules.MIN_FREQ, SpectrogramRules.MAX_FREQ, SpectrogramRules.PINK_SLOPE_DB_PER_OCT,
        )
        seen = -1
        owed = 0
        clock = 0L
        feed.restart(sampleRate)
    }

    /** Nobody is looking: what arrives meanwhile is not owed a spectrum. */
    fun forget() {
        seen = -1
        owed = 0
    }

    /**
     * A pass over [ring], whose newest sample is just before [writeIdx]:
     * a spectrum for every hop since the last pass. How many it made.
     */
    fun pass(ring: FloatArray, writeIdx: Int, overlap: Float): Int {
        val bands = bands ?: return 0
        val ringLen = ring.size
        val arrived = if (seen < 0) 0 else (writeIdx - seen + ringLen) % ringLen
        seen = writeIdx
        owed = minOf(owed + arrived, ringLen - fftSize - 1)
        var hop = SpectrogramRules.hop(fftSize, overlap)
        var due = owed / hop
        val most = SpectrogramRules.spectraPerPass(fftSize)
        if (due > most) {
            due = most
            hop = owed / due
        }
        for (i in 1..due) {
            val back = owed - i * hop
            var start = (writeIdx - back - fftSize) % ringLen
            if (start < 0) start += ringLen
            for (j in 0 until fftSize) {
                real[j] = ring[(start + j) % ringLen] * window[j]
                imag[j] = 0f
            }
            SpectrumFft.fft(real, imag, tCos, tSin)
            bands.levels(real, imag, feed.slot())
            clock += hop
            feed.publish(clock)
        }
        owed -= due * hop
        return due
    }

    /** The newest sound through the same FFT, into [out]: one spectrum, not for the feed. */
    fun newest(ring: FloatArray, writeIdx: Int, out: FloatArray) {
        val bands = bands ?: return
        val ringLen = ring.size
        var start = writeIdx - fftSize
        if (start < 0) start += ringLen
        for (i in 0 until fftSize) {
            real[i] = ring[(start + i) % ringLen] * window[i]
            imag[i] = 0f
        }
        SpectrumFft.fft(real, imag, tCos, tSin)
        bands.levels(real, imag, out)
    }
}
