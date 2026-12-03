package tf.tryptify.desktop.glass

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.Spectrogram3DSettings
import tf.tryptify.desktop.pages.SettingsCategory
import tf.tryptify.desktop.pages.SpectrogramKnobs
import tf.tryptify.desktop.shell.DesktopSettings
import tf.tryptify.desktop.shell.FakePlayer
import tf.tryptify.desktop.shell.Section
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.TryptifyDesktopTheme
import tf.tryptify.desktop.shell.TryptifyShell
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Settings › Player Visuals Studio › 3D spectrogram: the phone's sliders,
 * on the phone's stored settings.
 */
@OptIn(ExperimentalTestApi::class)
class SpectrogramSettingsTest {

    private val default = Spectrogram3DSettings.DEFAULT

    @Test
    fun `every slider moves its own field, and nothing it can set is cut back`() {
        val knobs = SpectrogramKnobs.knobs
        assertEquals("a slider listed twice", knobs.size, knobs.map { it.key }.distinct().size)
        for (knob in knobs) {
            val low = knob.at(default, 0f)
            val high = knob.at(default, 1f)
            assertNotEquals("${knob.key} changes nothing", low, high)
            // The track's ends are ends the phone's own clamp keeps: the value a slider sets is not cut back.
            // (The clamp may move another value with it: the lowest pitch pushes the highest up to keep two octaves between them.)
            assertEquals("${knob.key}: the low end is outside the limits", 0f, knob.position(low.clamped()), 0.0005f)
            assertEquals("${knob.key}: the high end is outside the limits", 1f, knob.position(high.clamped()), 0.0005f)
            // Where a value stands and the value there are each other's inverse.
            for (place in floatArrayOf(0.1f, 0.37f, 0.5f, 0.82f)) {
                val back = knob.position(knob.at(default, place))
                val tolerance = if (knob.places > 1) 0.5f / (knob.places - 1) + 0.0005f else 0.0005f
                assertTrue("${knob.key}: asked for $place, stands at $back", abs(back - place) <= tolerance)
            }
            // It moves its own field and no other slider's.
            for (other in knobs) {
                if (other === knob) continue
                assertEquals("${knob.key} moves ${other.key}", other.position(default), other.position(high), 0f)
            }
        }
    }

    @Test
    fun `the lowest pitch pushes the highest up, as on the phone`() {
        val by = SpectrogramKnobs.knobs.associateBy { it.key }
        val pushed = by.getValue("minHz").at(default, 1f).clamped()
        assertEquals(Spectrogram3DSettings.MAX_LOW_HZ, pushed.minHz, 0.5f)
        assertTrue("the highest is ${pushed.maxHz}", pushed.maxHz >= pushed.minHz * Spectrogram3DSettings.MIN_RANGE_RATIO - 0.5f)
    }

    @Test
    fun `the tracks have the phone's scales`() {
        val by = SpectrogramKnobs.knobs.associateBy { it.key }
        // Speed by the ratio: the middle of the track is the geometric middle of 0.1 s and 20 s.
        val middle = by.getValue("secondsAcross").at(default, 0.5f).secondsAcross
        assertEquals(sqrt(Spectrogram3DSettings.MIN_SECONDS * Spectrogram3DSettings.MAX_SECONDS), middle, 0.01f)
        // Pitch by the octave.
        val low = by.getValue("minHz").at(default, 0.5f).minHz
        assertEquals(sqrt(Spectrogram3DSettings.MIN_HZ * Spectrogram3DSettings.MAX_LOW_HZ), low, 0.5f)
        // The FFT sizes and the qualities, each a place of its own.
        val fft = by.getValue("fftSize")
        val sizes = Spectrogram3DSettings.FFT_SIZES
        assertEquals(sizes.toList(), sizes.indices.map { fft.at(default, it / (sizes.size - 1f)).fftSize })
        val quality = by.getValue("quality")
        assertEquals(listOf(1, 2, 3, 4), (0..3).map { quality.at(default, it / 3f).quality })
        val strings = StringTable.load("en")
        assertEquals(listOf("Low", "Medium", "High", "Ultra"), (0..3).map { quality.show(quality.at(default, it / 3f), strings) })
        assertEquals("4096", fft.show(default, strings))
        assertEquals("4.0 s", by.getValue("secondsAcross").show(default, strings))
        assertEquals("5.0 kHz", by.getValue("maxHz").show(default, strings))
        assertEquals("30 Hz", by.getValue("minHz").show(default, strings))
    }

    @Test
    fun `the sliders are the phone's, in the phone's order`() {
        // The phone's own page, read as text: each slider there names its title and its description.
        val phone = sequenceOf("app", "../app").map { File(it, "src/main/java/tf/monochrome/android/ui/settings/Spectrogram3DSettingsSection.kt") }
            .first { it.isFile }.readText()
        val there = Regex("""SpectroSlider\(\s*stringResource\(R\.string\.(\w+)\), stringResource\(R\.string\.(\w+)\)""")
            .findAll(phone).map { it.groupValues[1] to it.groupValues[2] }.toList()
        assertTrue("the phone's page was not read: ${there.size} sliders", there.size >= 18)
        // The one a PC has nothing for yet: there are no lyrics to light the water.
        val expected = there.filterNot { it.first == "spectrogram3d_lyric_light" }
        assertEquals(expected, SpectrogramKnobs.knobs.map { it.label to it.description })
    }

    private fun page(settings: DesktopSettings = DesktopSettings.inMemory(), block: DesktopComposeUiTest.(ShellState) -> Unit) =
        runDesktopComposeUiTest(1280, 900) {
            settings.removeGlass = true
            val state = ShellState(FakePlayer(), settings)
            state.nav.go(Section.Settings)
            state.settingsCategory = SettingsCategory.Visuals
            setContent {
                CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                    TryptifyDesktopTheme(state.themeKey) { TryptifyShell(state) }
                }
            }
            waitForIdle()
            // The preview never stops moving: from here the test moves the frames.
            mainClock.autoAdvance = false
            onNodeWithTag("visuals-tab-spectrogram").performMouseInput { click() }
            mainClock.advanceTimeBy(100)
            block(state)
        }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.first().text

    @Test
    fun `the tab shows the view, of a demo while nothing plays, and a slider changes it and is kept`() {
        val settings = DesktopSettings.inMemory()
        page(settings) { state ->
            onNodeWithTag("spectrogram-preview").assertExists()
            assertEquals("Demo signal: play something to see your music", text("spectrogram-preview-source"))
            assertEquals("18°", text("spectro-value-angleDeg"))

            // By the keyboard, which needs no scrolling: performScrollTo does not
            // return while the test holds the frame clock.
            onNodeWithTag("spectro-angleDeg").requestFocus()
            onNodeWithTag("spectro-angleDeg").performKeyInput { pressKey(Key.MoveEnd) }
            mainClock.advanceTimeBy(50)
            assertEquals(Spectrogram3DSettings.MAX_ANGLE_DEG, state.spectrogram.angleDeg, 0.001f)
            assertEquals("60°", text("spectro-value-angleDeg"))
            assertEquals("the file has it", Spectrogram3DSettings.MAX_ANGLE_DEG, settings.spectrogram3d.angleDeg, 0.001f)

            // A stepped one: an arrow is one size.
            onNodeWithTag("spectro-fftSize").requestFocus()
            onNodeWithTag("spectro-fftSize").performKeyInput { pressKey(Key.DirectionRight) }
            mainClock.advanceTimeBy(50)
            assertEquals(8192, state.spectrogram.fftSize)
            onNodeWithTag("spectro-quality").requestFocus()
            onNodeWithTag("spectro-quality").performKeyInput { pressKey(Key.MoveHome) }
            mainClock.advanceTimeBy(50)
            assertEquals(1, state.spectrogram.quality)

            // Reset is the look as shipped; the quality is the listener's own and stays.
            onNodeWithTag("spectro-reset").requestFocus()
            onNodeWithTag("spectro-reset").performKeyInput { pressKey(Key.Enter) }
            mainClock.advanceTimeBy(50)
            assertEquals(Spectrogram3DSettings.DEFAULT.copy(quality = 1), state.spectrogram)
            assertEquals(Spectrogram3DSettings.DEFAULT.copy(quality = 1), settings.spectrogram3d)
        }
    }
}
