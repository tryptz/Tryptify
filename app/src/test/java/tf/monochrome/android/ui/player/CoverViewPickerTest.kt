package tf.monochrome.android.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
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

/**
 * The cover's views are listed by name, in one order, each one that is on
 * lit, and a tap moves nothing (the owner, 2026-12-09: "they need labels and
 * to all stay and not shuffle"). Spectrum and Wave are the cover's own view,
 * one at a time, and a tap on the lit one turns it off; 3D is its own switch,
 * alone or beside either (2026-12-10: "3d and spectrum or wave can be on at
 * the same time or each single"); Off turns them all off. The three views
 * are announced as switches and Off as a button, selected while it is lit;
 * while the row cannot be used (the analyzer off in Settings) no tap writes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CoverViewPickerTest {
    @get:Rule val compose = createComposeRule()

    private val names = listOf("Off", "Spectrum", "Wave", "3D")

    private fun left(name: String): Float =
        compose.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.left

    /** Which buttons are lit, by name, in order: a switch that is on, or Off (a button) selected. */
    private fun lit(): List<String> = names.filter { name ->
        val config = compose.onNodeWithText(name).fetchSemanticsNode().config
        if (name == "Off") {
            SemanticsProperties.Selected in config && config[SemanticsProperties.Selected]
        } else {
            config[SemanticsProperties.ToggleableState] == androidx.compose.ui.state.ToggleableState.On
        }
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
        compose.onNodeWithText("Off").assertIsSelected()
        compose.onNodeWithText("3D").assertIsOff()
        compose.onNodeWithText("Spectrum").assertIsOff()

        // The three views are switches, so a screen reader says which are
        // on. Off is a button: as a switch it read "Off, on" with nothing
        // showing, and could not be switched.
        val roles = names.map { name ->
            val config = compose.onNodeWithText(name).fetchSemanticsNode().config
            if (SemanticsProperties.Role in config) config[SemanticsProperties.Role] else null
        }
        assertEquals(listOf(Role.Button, Role.Switch, Role.Switch, Role.Switch), roles)
        // A button that is not lit says nothing of being selected.
        compose.onNodeWithText("Spectrum").performClick()
        compose.waitForIdle()
        assertFalse(SemanticsProperties.Selected in compose.onNodeWithText("Off").fetchSemanticsNode().config)
    }

    @Test
    fun `Off always sends both, each a value, lit or not`() {
        // Where the row offers no 3D (a phone that cannot draw it), a 3D
        // switch saved on by another device shows nowhere: Off is lit, and
        // must clear it all the same.
        val sent = mutableListOf<String>()
        compose.setContent {
            CoverViewPicker(
                offered = CoverVisual.offered(waveAvailable = true, spectrogramAvailable = false),
                shown = null,
                spectrogram = false,
                enabled = true,
                onPick = { sent += "view $it" },
                onSpectrogram = { sent += "3D $it" },
            )
        }
        compose.onNodeWithText("Off").assertIsSelected()
        compose.onNodeWithText("Off").performClick()
        compose.waitForIdle()
        assertEquals(listOf("view null", "3D false"), sent)
    }

    @Test
    fun `a row that cannot be used takes no tap`() {
        // The analyzer off in Settings: no view can show. A tap used to
        // save 3D on with nothing lit, and flip the cover's own view blind.
        val sent = mutableListOf<String>()
        compose.setContent {
            CoverViewPicker(
                offered = CoverVisual.offered(waveAvailable = true, spectrogramAvailable = true),
                shown = null,
                spectrogram = false,
                enabled = false,
                onPick = { sent += "view $it" },
                onSpectrogram = { sent += "3D $it" },
            )
        }
        for (name in names) {
            compose.onNodeWithText(name).assertIsNotEnabled()
            compose.onNodeWithText(name).performClick()
        }
        compose.waitForIdle()
        assertTrue(sent.toString(), sent.isEmpty())
    }
}
