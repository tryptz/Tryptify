package tf.tryptify.desktop.glass

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.LinkArea
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.tryptify.desktop.pages.GlassKnobs
import tf.tryptify.desktop.pages.SettingsCategory
import tf.tryptify.desktop.shell.DesktopSettings
import tf.tryptify.desktop.shell.FakePlayer
import tf.tryptify.desktop.shell.OnScreen
import tf.tryptify.desktop.shell.Section
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.TryptifyDesktopTheme
import tf.tryptify.desktop.shell.TryptifyShell
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import java.io.File
import java.nio.file.Files

/**
 * Settings › Player Visuals Studio: the phone's glass settings, changed
 * here and kept as the phone keeps them.
 */
@OptIn(ExperimentalTestApi::class)
class VisualsPageTest {

    private fun page(
        settings: DesktopSettings = DesktopSettings.inMemory(),
        width: Int = 1280,
        block: DesktopComposeUiTest.(ShellState) -> Unit,
    ) = runDesktopComposeUiTest(width, 900) {
        // Plain surfaces: what is asked here is what the page does, not how it is lit.
        settings.removeGlass = true
        val state = ShellState(FakePlayer(), settings)
        state.nav.go(Section.Settings)
        state.settingsCategory = SettingsCategory.Visuals
        setContent {
            CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
            }
        }
        waitForIdle()
        block(state)
    }

    private fun preset(name: String) = PlayerGlassSettings.PRESETS.first { it.first == name }.second

    @Test
    fun `a new install has the owner's glass`() {
        val settings = DesktopSettings.inMemory()
        assertEquals(DesktopSettings.FIRST_PANELS_GLASS, settings.panelsGlass)
        assertEquals(DesktopSettings.FIRST_PLAYER_GLASS, settings.playerGlass)
        assertFalse(settings.removeGlass)
    }

    @Test
    fun `every slider of the page moves a field of the glass, inside the phone's own limits`() {
        val knobs = GlassKnobs.sections.flatMap { it.second }
        assertEquals("a slider listed twice", knobs.size, knobs.map { it.key }.distinct().size)
        for (knob in knobs) {
            val low = knob.set(PlayerGlassSettings.INITIAL, knob.range.start)
            val high = knob.set(PlayerGlassSettings.INITIAL, knob.range.endInclusive)
            assertNotEquals("${knob.key} changes nothing", low, high)
            // The page's range is the one the phone's own clamp keeps: nothing a slider can set is cut back.
            assertEquals("${knob.key}: the low end is outside what the glass allows", low, low.clamped())
            assertEquals("${knob.key}: the high end is outside what the glass allows", high, high.clamped())
            assertEquals(knob.range.start, knob.get(low), 0.0001f)
            assertEquals(knob.range.endInclusive, knob.get(high), 0.0001f)
        }
    }

    @Test
    fun `a theme is one click, and it is the frame's glass at once`() = page { state ->
        assertTrue(state.panelsGlass.matchesPreset(DesktopSettings.FIRST_PANELS_GLASS))
        onNodeWithTag("visuals-theme-Prism").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertTrue(state.panelsGlass.matchesPreset(preset("Prism")))
        // The player's glass is another material and was not touched.
        assertTrue(state.playerGlass.matchesPreset(DesktopSettings.FIRST_PLAYER_GLASS))
    }

    @Test
    fun `the Player tab changes the player's glass and shows it`() = page(width = 1920) { state ->
        assertFalse(state.panelOpen)
        onNodeWithTag("visuals-tab-player").performMouseInput { click() }
        waitForIdle()
        // The player's glass is on the panel beside the page.
        assertTrue(state.panelOpen)
        onNodeWithTag("visuals-theme-Ice").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertTrue(state.playerGlass.matchesPreset(preset("Ice")))
        assertTrue(state.panelsGlass.matchesPreset(DesktopSettings.FIRST_PANELS_GLASS))
    }

    @Test
    fun `on a window with no room beside the page the Player tab leaves the page uncovered`() = page { state ->
        onNodeWithTag("visuals-tab-player").performMouseInput { click() }
        waitForIdle()
        assertFalse("the panel is over the sliders it is set with", state.panelOpen)
        onNodeWithTag("visuals-theme-Ice").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertTrue(state.playerGlass.matchesPreset(preset("Ice")))
    }

    @Test
    fun `a slider follows the keyboard and the value beside it says so`() = page { state ->
        val before = state.panelsGlass.bodyOpacity
        onNodeWithTag("knob-bodyOpacity").performScrollTo().requestFocus()
        onNodeWithTag("knob-bodyOpacity").performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        assertTrue("the arrow did not move it", state.panelsGlass.bodyOpacity > before)
        onNodeWithTag("knob-bodyOpacity").performKeyInput { pressKey(Key.MoveEnd) }
        waitForIdle()
        assertEquals(1f, state.panelsGlass.bodyOpacity, 0.0001f)
        onNodeWithTag("knob-bodyOpacity").performKeyInput { pressKey(Key.MoveHome) }
        waitForIdle()
        assertEquals(0f, state.panelsGlass.bodyOpacity, 0.0001f)
    }

    @Test
    fun `the sample rings are whole numbers`() = page { state ->
        onNodeWithTag("knob-sampleRings").performScrollTo().requestFocus()
        onNodeWithTag("knob-sampleRings").performKeyInput { pressKey(Key.MoveHome) }
        waitForIdle()
        assertEquals(1, state.panelsGlass.sampleRings)
        onNodeWithTag("knob-sampleRings").performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        assertEquals(2, state.panelsGlass.sampleRings)
    }

    @Test
    fun `reset is a new install's look again`() = page { state ->
        onNodeWithTag("visuals-theme-Mercury").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertFalse(state.panelsGlass.matchesPreset(DesktopSettings.FIRST_PANELS_GLASS))
        onNodeWithTag("visuals-reset").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertEquals(DesktopSettings.FIRST_PANELS_GLASS, state.panelsGlass)
    }

    @Test
    fun `the switches are the phone's two`() = page { state ->
        // The page was opened with the glass removed.
        onNodeWithTag("visuals-remove").assertIsOn().performMouseInput { click() }
        waitForIdle()
        assertFalse(state.removeGlass)
        onNodeWithTag("visuals-remove").assertIsOff().performMouseInput { click() }
        waitForIdle()
        assertTrue(state.removeGlass)
    }

    @Test
    fun `what is chosen is there the next time the app starts, as the phone writes it`() {
        val dir = Files.createTempDirectory("tryptify-glass").toFile()
        try {
            val file = File(dir, "desktop.properties")
            page(DesktopSettings(file)) { state ->
                onNodeWithTag("visuals-theme-Opal").performScrollTo().performMouseInput { click() }
                waitForIdle()
                onNodeWithTag("knob-hazeBlurDp").performScrollTo().requestFocus()
                onNodeWithTag("knob-hazeBlurDp").performKeyInput { pressKey(Key.MoveEnd) }
                waitForIdle()
                assertEquals(80f, state.panelsGlass.hazeBlurDp, 0.0001f)
            }
            val again = DesktopSettings(file)
            assertEquals(80f, again.panelsGlass.hazeBlurDp, 0.0001f)
            assertTrue(again.panelsGlass.copy(hazeBlurDp = preset("Opal").hazeBlurDp).matchesPreset(preset("Opal")))
            assertEquals(DesktopSettings.FIRST_PLAYER_GLASS, again.playerGlass)
            // Under the phone's key, as the phone's JSON.
            val text = file.readText()
            assertTrue(text, "mini_player_glass_json" in text && "hazeBlurDp" in text)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a glass file that is broken or out of range is not taken as it is`() {
        val dir = Files.createTempDirectory("tryptify-glass").toFile()
        try {
            val file = File(dir, "desktop.properties")
            file.writeText("mini_player_glass_json=not json\nplayer_glass_json={\"bodyOpacity\":9,\"hazeBlurDp\":-4}\n")
            val settings = DesktopSettings(file)
            assertEquals(DesktopSettings.FIRST_PANELS_GLASS, settings.panelsGlass)
            assertEquals(1f, settings.playerGlass.bodyOpacity, 0.0001f)
            assertEquals(0f, settings.playerGlass.hazeBlurDp, 0.0001f)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `the state's two glasses are told apart`() {
        val state = ShellState(FakePlayer())
        state.changeGlass(LinkArea.PLAYER, preset("Clear"))
        assertTrue(state.glassOf(LinkArea.PLAYER).matchesPreset(preset("Clear")))
        assertTrue(state.glassOf(LinkArea.PANELS).matchesPreset(DesktopSettings.FIRST_PANELS_GLASS))
    }
}
