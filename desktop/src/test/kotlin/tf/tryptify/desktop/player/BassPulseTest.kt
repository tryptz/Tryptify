package tf.tryptify.desktop.player

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.audio.eq.LinkBandAnalysis
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.ui.player.LocalLyricsBass
import tf.monochrome.android.ui.player.LocalLyricsFx
import tf.monochrome.android.ui.player.LyricsBass
import tf.monochrome.android.ui.player.rememberBassPulse

/**
 * The lyrics' beat on Windows: the phone's beat engine, on the bass the
 * file player hears.
 */
@OptIn(ExperimentalTestApi::class)
class BassPulseTest {

    private class Heard(var db: Float = LinkBandAnalysis.SILENT_DB) : LyricsBass {
        var asked = 0
        var band: Pair<Float, Float>? = null
        override fun bandDb(loHz: Float, hiHz: Float): Float {
            asked++
            band = loHz to hiHz
            return db
        }
    }

    @Test
    fun `a kick over the song's own level moves the pulse, and it falls back after`() = runDesktopComposeUiTest(200, 200) {
        val heard = Heard()
        lateinit var pulse: State<Float>
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLyricsBass provides heard, LocalLyricsFx provides LyricsFxSettings.DEFAULT) {
                pulse = rememberBassPulse()
            }
        }
        fun frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }

        // Silence: nothing moves.
        frames(30)
        assertTrue("it never listened", heard.asked > 10)
        assertEquals("the kick and the bass's fundamentals", 40f to 110f, heard.band)
        assertEquals(0f, pulse.value, 0.001f)

        // The song's own level, held: the first sound shows, then it sinks into the floor.
        heard.db = -30f
        frames(4 * 60)
        val resting = pulse.value
        assertTrue("a held level still reads $resting", resting < 0.2f)

        // A kick, 12 dB over it for a tenth of a second.
        heard.db = -18f
        var top = 0f
        repeat(6) {
            mainClock.advanceTimeByFrame()
            top = maxOf(top, pulse.value)
        }
        heard.db = -30f
        repeat(12) {
            mainClock.advanceTimeByFrame()
            top = maxOf(top, pulse.value)
        }
        assertTrue("the kick moved it to $top from $resting", top > resting + 0.4f)

        // And back down, within the release and the spring's ring.
        frames(90)
        assertTrue("a second and a half on it is still ${pulse.value}", pulse.value < resting + 0.15f)

        // A pause is silence, and the pulse rests at nothing.
        heard.db = LinkBandAnalysis.SILENT_DB
        frames(120)
        assertEquals(0f, pulse.value, 0.02f)
    }

    @Test
    fun `with nothing to hear the words are still`() = runDesktopComposeUiTest(200, 200) {
        lateinit var pulse: State<Float>
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLyricsFx provides LyricsFxSettings.DEFAULT) { pulse = rememberBassPulse() }
        }
        repeat(30) { mainClock.advanceTimeByFrame() }
        assertEquals(0f, pulse.value, 0f)
    }
}
