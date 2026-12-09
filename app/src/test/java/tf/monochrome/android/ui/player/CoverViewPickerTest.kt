package tf.monochrome.android.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The cover's views are listed by name, in one order, the one on screen lit,
 * and picking one moves nothing (the owner, 2026-12-09: "they need labels and
 * to all stay and not shuffle").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CoverViewPickerTest {
    @get:Rule val compose = createComposeRule()

    private val names = listOf("Off", "Spectrum", "Wave", "3D")

    private fun left(name: String): Float =
        compose.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.left

    @Test
    fun `every view is there by name, and a pick lights it without moving any`() {
        var shown by mutableStateOf<CoverVisual?>(CoverVisual.SPECTRUM)
        compose.setContent {
            CoverViewPicker(
                offered = CoverVisual.offered(waveAvailable = true, spectrogramAvailable = true),
                shown = shown,
                enabled = true,
                onPick = { shown = it },
            )
        }
        val before = names.map(::left)
        assertEquals("in this order, left to right", before.sorted(), before)
        compose.onNodeWithText("Spectrum").assertIsSelected()

        for ((name, view) in listOf("Wave" to CoverVisual.WAVE_CANDY, "3D" to CoverVisual.SPECTROGRAM_3D, "Off" to null, "Spectrum" to CoverVisual.SPECTRUM)) {
            compose.onNodeWithText(name).performClick()
            compose.waitForIdle()
            assertEquals(view, shown)
            compose.onNodeWithText(name).assertIsSelected()
            names.filter { it != name }.forEach { compose.onNodeWithText(it).assertIsNotSelected() }
            assertEquals("a pick moved the views", before, names.map(::left))
        }
        // Each is a radio button of one group, so a screen reader says which is on.
        val roles = names.map { name ->
            val config = compose.onNodeWithText(name).fetchSemanticsNode().config
            if (SemanticsProperties.Role in config) config[SemanticsProperties.Role] else null
        }
        assertEquals(List(4) { androidx.compose.ui.semantics.Role.RadioButton }, roles)
    }
}
