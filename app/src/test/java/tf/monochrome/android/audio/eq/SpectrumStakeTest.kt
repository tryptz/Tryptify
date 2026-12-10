package tf.monochrome.android.audio.eq

import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.performance.DeviceTier
import tf.monochrome.android.performance.PerformanceProfile

/**
 * The analyzer's two kinds of stake. [SpectrumAnalyzerTap.acquire] is for a
 * reader of the display's spectrum; [SpectrumAnalyzerTap.acquireSpectrogram]
 * is the 3D spectrogram's, which draws from its own spectra. With that view
 * alone on the player the display's analysis ran on every pass for nobody:
 * while only its kind of stake is held, no display spectrum is made.
 */
class SpectrumStakeTest {
    private val tap = SpectrumAnalyzerTap(PerformanceProfile.forTier(DeviceTier.HIGH))

    /** Waits for [what] for up to [ms]; the analyzer's loop turns on a thread of its own. */
    private fun within(ms: Long, what: () -> Boolean): Boolean {
        val until = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < until) {
            if (what()) return true
            Thread.sleep(5)
        }
        return what()
    }

    @Test
    fun `the 3D spectrogram's stake alone makes no display spectrum, and a reader's does`() {
        tap.acquireSpectrogram()
        try {
            // A quarter of a second is some fifteen passes of the loop.
            Thread.sleep(250)
            assertTrue("a display spectrum was made for nobody", tap.spectrumBins.value.all { it == 0f })

            // A reader comes (Spectrum on the cover, beside 3D): now it is made.
            tap.acquire()
            assertTrue("no display spectrum for its reader", within(3000) { tap.spectrumBins.value.any { it != 0f } })

            // It leaves, 3D stays: cleared, and none made again.
            tap.release()
            assertTrue(within(3000) { tap.spectrumBins.value.all { it == 0f } })
            val cleared = tap.spectrumBins.value
            Thread.sleep(250)
            assertSame("a display spectrum was made after its reader left", cleared, tap.spectrumBins.value)
        } finally {
            tap.releaseSpectrogram()
        }
    }

    @Test
    fun `a reader's stake alone works as it always did`() {
        tap.acquire()
        try {
            assertTrue(within(3000) { tap.spectrumBins.value.any { it != 0f } })
        } finally {
            tap.release()
        }
    }
}
