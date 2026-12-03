// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import tf.monochrome.android.audio.resample.SincKernel

/**
 * A song as speech models take sound: one channel at 16 kHz, from the
 * decoder's blocks at whatever rate the file has (44.1, 48, 96 kHz…).
 *
 * The two channels are averaged, then resampled through [SincKernel], the
 * player's own windowed sinc: its cutoff comes down with the ratio, to
 * 7.36 kHz here, so nothing above what 16 kHz can carry folds back into the
 * voice as noise. The filter is as long as it needs to be at each rate
 * ([halfWidthFor]), so its transition band stays about 2.5 kHz wide whether
 * the file is at 44.1 or 192 kHz. Every output sample sits exactly on its
 * input time: no delay to undo, and word times read straight off it.
 *
 * Fed in blocks of any size; [finish] flushes the tail. Pure, so it is held
 * by JVM tests (SpeechResamplerTest).
 */
class SpeechResampler(private val fromRate: Int, private val out: Sink) {

    fun interface Sink {
        fun put(sample: Float)
    }

    private val kernel = SincKernel.design(ratio = fromRate.toDouble() / RATE, halfWidth = halfWidthFor(fromRate), phases = PHASES)
    private val half = kernel.halfWidth
    private val ring: FloatArray
    private val mask: Long
    private val taps = FloatArray(2 * half)

    /** Input frames given, and given plus the silence [finish] pads with. */
    private var fed = 0L
    private var filled = 0L
    private var produced = 0L

    init {
        require(fromRate > 0)
        // The window back from the newest frame: two half-widths and the
        // frames between two outputs, rounded up to a power of two.
        var size = 1
        while (size < 2 * half + fromRate / RATE + 4) size = size shl 1
        ring = FloatArray(size)
        mask = (size - 1).toLong()
    }

    /** One block from the decoder: [left] alone for mono. */
    fun feed(left: FloatArray, right: FloatArray?, frames: Int) {
        for (f in 0 until frames) {
            ring[(filled and mask).toInt()] = if (right == null) left[f] else (left[f] + right[f]) * 0.5f
            filled++
            fed++
            drain(Long.MAX_VALUE)
        }
    }

    /** The last samples, against silence after the end: as many in all as the song's length at 16 kHz. */
    fun finish() {
        val total = (fed * RATE + fromRate - 1) / fromRate
        while (produced < total) {
            ring[(filled and mask).toInt()] = 0f
            filled++
            drain(total)
        }
    }

    /** Every output whose taps have all arrived, up to [limit]. */
    private fun drain(limit: Long) {
        while (produced < limit) {
            val position = produced * fromRate
            val index = position / RATE
            if (index + half > filled - 1) return
            blendTaps((position % RATE).toDouble() / RATE)
            var acc = 0f
            var at = index - half + 1
            for (k in taps.indices) {
                if (at >= 0) acc += ring[(at and mask).toInt()] * taps[k]
                at++
            }
            out.put(acc)
            produced++
        }
    }

    /** The kernel's row for [frac], between its two nearest phases (as the player's resampler blends them). */
    private fun blendTaps(frac: Double) {
        val phase = frac * kernel.phases
        val p = phase.toInt().coerceIn(0, kernel.phases - 1)
        val blend = (phase - p).toFloat()
        val a = kernel.taps[p]
        val b = kernel.taps[p + 1]
        for (k in taps.indices) taps[k] = a[k] + (b[k] - a[k]) * blend
    }

    companion object {
        /** What speech models hear at. */
        const val RATE = 16_000
        private const val PHASES = 256

        /** Taps either side: 16 at 16 kHz and below, and as many more as the rate is higher. */
        internal fun halfWidthFor(fromRate: Int): Int = maxOf(16, ceil(16.0 * fromRate / RATE).toInt())
    }
}

/**
 * The resampled song, in native memory: a direct buffer, so half an hour of
 * it (115 MB) is not held on the app's heap, and whisper.cpp reads it where
 * it lies. Grows by doubling when the song runs longer than it said.
 */
class PcmBuffer(expectedSamples: Int) : SpeechResampler.Sink {
    var samples: FloatBuffer = allocate(maxOf(expectedSamples, SpeechResampler.RATE))
        private set

    val size: Int get() = samples.position()

    override fun put(sample: Float) {
        if (!samples.hasRemaining()) {
            val bigger = allocate(samples.capacity() * 2)
            samples.flip()
            bigger.put(samples)
            samples = bigger
        }
        samples.put(sample)
    }

    private companion object {
        fun allocate(count: Int): FloatBuffer =
            ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    }
}
