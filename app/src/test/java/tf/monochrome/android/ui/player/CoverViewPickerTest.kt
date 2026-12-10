package tf.monochrome.android.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tf.monochrome.android.data.preferences.CoverViews
import tf.monochrome.android.data.preferences.PreferencesManager

/**
 * The cover's views are listed by name, in one order, each one that is on
 * lit, and a tap moves nothing (the owner, 2026-12-09: "they need labels and
 * to all stay and not shuffle"). Spectrum and Wave are the cover's own view,
 * one at a time, and a tap on the lit one turns it off; 3D is its own switch,
 * alone or beside either (2026-12-10: "3d and spectrum or wave can be on at
 * the same time or each single"); Off turns them all off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CoverViewPickerTest {
    @get:Rule val compose = createComposeRule()

    private val names = listOf("Off", "Spectrum", "Wave", "3D")

    private fun left(name: String): Float =
        compose.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.left

    /** Which buttons are lit, by name, in order. */
    private fun lit(): List<String> = names.filter { name ->
        val config = compose.onNodeWithText(name).fetchSemanticsNode().config
        config[SemanticsProperties.ToggleableState] == androidx.compose.ui.state.ToggleableState.On
    }

    @Test
    fun `Spectrum or Wave and 3D are switches of their own, and nothing moves`() {
        var shown by mutableStateOf<CoverVisual?>(CoverVisual.SPECTRUM)
        var spectrogram by mutableStateOf(false)
        compose.setContent {
            CoverViewPicker(
                offered = CoverVisual.offered(waveAvailable = true, spectrogramAvailable = true),
                shown = shown,
                spectrogram = spectrogram,
                enabled = true,
                onPick = { shown = it },
                onSpectrogram = { spectrogram = it },
            )
        }
        val before = names.map(::left)
        assertEquals("in this order, left to right", before.sorted(), before)
        assertEquals(listOf("Spectrum"), lit())

        fun tap(name: String, then: List<String>) {
            compose.onNodeWithText(name).performClick()
            compose.waitForIdle()
            assertEquals("after $name", then, lit())
            assertEquals("a tap moved the views", before, names.map(::left))
        }
        tap("3D", listOf("Spectrum", "3D"))        // both at once
        tap("Wave", listOf("Wave", "3D"))          // Wave takes Spectrum's place; 3D stays
        tap("Wave", listOf("3D"))                  // the lit one, off again: 3D alone
        tap("3D", listOf("Off"))                   // nothing on: Off is lit
        tap("Spectrum", listOf("Spectrum"))        // Spectrum alone
        tap("3D", listOf("Spectrum", "3D"))
        tap("Off", listOf("Off"))                  // Off turns both off
        assertEquals(null, shown)
        assertFalse(spectrogram)
        compose.onNodeWithText("Off").assertIsOn()
        compose.onNodeWithText("3D").assertIsOff()

        // Each is announced as a switch, so a screen reader says which are on.
        val roles = names.map { name ->
            val config = compose.onNodeWithText(name).fetchSemanticsNode().config
            if (SemanticsProperties.Role in config) config[SemanticsProperties.Role] else null
        }
        assertEquals(List(4) { Role.Switch }, roles)
    }

    @Test
    fun `a 3D view saved by an older build becomes the 3D switch on, the cover's own view off`() {
        assertEquals(CoverViews(view = "SPECTRUM", coverOn = false, spectrogramOn = true), PreferencesManager.splitCoverViews("SPECTROGRAM_3D", spectrumShown = true))
        assertEquals(CoverViews(view = "SPECTRUM", coverOn = false, spectrogramOn = false), PreferencesManager.splitCoverViews("SPECTROGRAM_3D", spectrumShown = false))
        assertEquals(CoverViews(view = "WAVE_CANDY", coverOn = true, spectrogramOn = false), PreferencesManager.splitCoverViews("WAVE_CANDY", spectrumShown = true))
        assertEquals(CoverViews(view = null, coverOn = true, spectrogramOn = false), PreferencesManager.splitCoverViews(null, spectrumShown = true))
        // And the cover never shows 3D as its own view.
        assertEquals(CoverVisual.SPECTRUM, CoverVisual.SPECTROGRAM_3D.onCover())
        assertEquals(CoverVisual.WAVE_CANDY, CoverVisual.WAVE_CANDY.onCover())
        assertTrue(CoverVisual.entries.all { it.onCover() != CoverVisual.SPECTROGRAM_3D })
    }
}
