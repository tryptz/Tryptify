package tf.tryptify.desktop.glass

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tf.monochrome.android.domain.model.LinkArea
import tf.monochrome.android.domain.model.LyricsFxPreset
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.domain.model.PlayerGlassPreset
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.tryptify.desktop.pages.Hsv
import tf.tryptify.desktop.pages.SettingsCategory
import tf.tryptify.desktop.pages.ShelfWords
import tf.tryptify.desktop.pages.ThemeNames
import tf.tryptify.desktop.pages.TintWords
import tf.tryptify.desktop.shell.DesktopSettings
import tf.tryptify.desktop.shell.FakePlayer
import tf.tryptify.desktop.shell.OnScreen
import tf.tryptify.desktop.shell.Section
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.TryptifyDesktopTheme
import tf.tryptify.desktop.shell.TryptifyShell
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import java.io.File

/** The listener's own themes of the glass and the lyrics: saved, shared as a code, taken from one, as on the phone. */
@OptIn(ExperimentalTestApi::class)
class ThemeShelfTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a save takes the place of the same name whatever its capitals, and an import never takes another's place`() {
        val list = listOf("Dawn" to 1, "Dusk" to 2)
        assertEquals(listOf("Dusk" to 2, "dawn" to 3), ThemeNames.saved(list, { it.first }, "dawn" to 3))
        assertEquals(listOf("Dawn" to 1, "Dusk" to 2, "Noon" to 4), ThemeNames.saved(list, { it.first }, "Noon" to 4))
        assertEquals("Noon", ThemeNames.free(listOf("Dawn", "Dusk"), "Noon"))
        assertEquals("Dawn (2)", ThemeNames.free(listOf("Dawn", "Dusk"), "Dawn"))
        assertEquals("Dawn (3)", ThemeNames.free(listOf("Dawn", "Dawn (2)"), "Dawn"))
        // An import's check is by the letter, as the phone's is.
        assertEquals("dawn", ThemeNames.free(listOf("Dawn"), "dawn"))
    }

    @Test
    fun `glass themes are kept as the phone keeps them, travel as its codes, and an import is added without being put on`() {
        val file = File(folder.root, "themes.properties")
        val state = ShellState(FakePlayer(), DesktopSettings(file))
        val prism = PlayerGlassSettings.PRESETS.first { it.first == "Prism" }.second
        state.changeGlass(LinkArea.PANELS, prism.withPersonalFrom(state.panelsGlass))
        state.saveGlassTheme(LinkArea.PANELS, "  Mine  ")
        state.saveGlassTheme(LinkArea.PANELS, " ")
        assertEquals(listOf("Mine"), state.glassThemes.map { it.name })
        assertTrue("player_glass_custom_presets_json" in file.readText())
        // One list for both materials, and it is there at the next start.
        assertEquals(state.glassThemes, ShellState(FakePlayer(), DesktopSettings(file)).glassThemes)

        // The same name again, in other capitals: that one, with the look as it is now.
        state.changeGlass(LinkArea.PLAYER, PlayerGlassSettings.INITIAL)
        state.saveGlassTheme(LinkArea.PLAYER, "MINE")
        assertEquals(listOf("MINE"), state.glassThemes.map { it.name })
        assertEquals(PlayerGlassSettings.INITIAL.clamped(), state.glassThemes.single().settings)

        // The phone's code, there and back.
        val code = PlayerGlassPreset.encode(PlayerGlassPreset("Shared", prism))
        assertTrue(code.startsWith("TRYPTGLASS1:"))
        val before = state.panelsGlass
        assertEquals("Shared", state.importGlassTheme("  $code\n"))
        assertEquals(before, state.panelsGlass)
        assertEquals(prism.clamped(), state.glassThemes.last().settings)
        // The same again is another of the list, never the first one's replacement.
        assertEquals("Shared (2)", state.importGlassTheme(code))
        assertEquals(listOf("MINE", "Shared", "Shared (2)"), state.glassThemes.map { it.name })

        // Not a code; and a lyric preset's code, which the glass would read as a theme with nothing set.
        assertNull(state.importGlassTheme("hello"))
        assertNull(state.importGlassTheme(LyricsFxPreset.encode(LyricsFxPreset("Words", LyricsFxSettings.DEFAULT))))
        assertEquals(3, state.glassThemes.size)

        state.deleteGlassTheme("Shared")
        assertEquals(listOf("MINE", "Shared (2)"), DesktopSettings(file).glassPresets.map { it.name })
    }

    @Test
    fun `lyric presets are kept, shared and taken the same way, under their own name and mark`() {
        val file = File(folder.root, "lyrics.properties")
        val state = ShellState(FakePlayer(), DesktopSettings(file))
        val sunburst = LyricsFxSettings.PRESETS.first { it.first == "Sunburst" }.second
        state.changeLyricsFx(sunburst.withPersonalFrom(state.lyricsFx))
        state.saveLyricsTheme("Bright")
        assertEquals(listOf("Bright"), ShellState(FakePlayer(), DesktopSettings(file)).lyricsThemes.map { it.name })
        assertTrue("lyrics_fx_custom_presets_json" in file.readText())
        assertTrue(state.lyricsThemes.single().settings.matchesPreset(sunburst))

        val code = LyricsFxPreset.encode(state.lyricsThemes.single())
        assertTrue(code.startsWith("TRYPTFX1:"))
        assertEquals("Bright (2)", state.importLyricsTheme(code))
        assertNull(state.importLyricsTheme(PlayerGlassPreset.encode(PlayerGlassPreset("Glass", PlayerGlassSettings.INITIAL))))
        assertNull(state.importLyricsTheme("{"))
        state.deleteLyricsTheme("Bright")
        assertEquals(listOf("Bright (2)"), state.lyricsThemes.map { it.name })
    }

    @Test
    fun `a colour goes to the picker's three sliders and comes back`() {
        for (argb in listOf(0xFFFF0000.toInt(), 0xFF3366CC.toInt(), 0xFF808080.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt())) {
            val (h, s, v) = Hsv.of(argb).let { Triple(it[0], it[1], it[2]) }
            val back = Hsv.argb(h, s, v)
            for (shift in listOf(16, 8, 0)) {
                assertTrue("%08X came back %08X".format(argb, back), kotlin.math.abs(((argb shr shift) and 0xFF) - ((back shr shift) and 0xFF)) <= 1)
            }
            assertEquals(0xFF, (back ushr 24) and 0xFF)
        }
        // Never the value that means "the theme's own colour".
        assertNotEquals(0, Hsv.argb(0f, 0f, 0f))
    }

    @Test
    fun `the words are the phone's studio's, and what is not here is named`() {
        val studio = sequenceOf("app", "../app").map { File(it, "src/main/java/tf/monochrome/android/ui/settings/LyricsFxStudioScreen.kt") }.first { it.isFile }.readText()
        val used = (ShelfWords.GLASS.all + ShelfWords.LYRICS.all + TintWords.all).toSet() - K.THEME_CODE_COPIED
        for (key in used + ShelfWords.LEFT_OUT + TintWords.LEFT_OUT) assertTrue("the phone's studio has no $key", "R.string.$key" in studio)
        assertEquals(emptySet<String>(), used intersect (ShelfWords.LEFT_OUT + TintWords.LEFT_OUT))
    }

    private class Board : ClipboardManager {
        var held: String? = null
        override fun getText(): AnnotatedString? = held?.let(::AnnotatedString)
        override fun setText(annotatedString: AnnotatedString) {
            held = annotatedString.text
        }
    }

    private fun page(tab: Int, board: Board, settings: DesktopSettings, block: DesktopComposeUiTest.(ShellState) -> Unit) =
        runDesktopComposeUiTest(1280, 1400) {
            settings.removeGlass = true
            val state = ShellState(FakePlayer(), settings)
            state.nav.go(Section.Settings)
            state.settingsCategory = SettingsCategory.Visuals
            state.visualsTab = tab
            // The lyrics' preview never stops moving: there the test moves the frames itself, from the start.
            if (tab == 3) mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(LocalStrings provides StringTable.load("en"), LocalClipboardManager provides board) {
                    TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
                }
            }
            if (tab == 3) mainClock.advanceTimeBy(200) else waitForIdle()
            block(state)
        }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.first().text

    private fun DesktopComposeUiTest.shows(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun DesktopComposeUiTest.press(tag: String) {
        onNodeWithTag(tag).performMouseInput { click() }
        if (mainClock.autoAdvance) waitForIdle() else mainClock.advanceTimeBy(100)
    }

    @Test
    fun `on the glass tab a theme is saved, its code goes to the clipboard, comes back as another, and is taken off the list`() {
        val board = Board()
        val settings = DesktopSettings.inMemory()
        page(0, board, settings) { state ->
            assertFalse(shows("visuals-theme-save-card"))
            press("visuals-theme-Prism")
            assertTrue(state.panelsGlass.matchesPreset(PlayerGlassSettings.PRESETS.first { it.first == "Prism" }.second))

            // Save: a card in the page, and a blank name saves nothing.
            press("visuals-theme-save")
            assertTrue(shows("visuals-theme-save-card"))
            press("visuals-theme-save-do")
            assertTrue(state.glassThemes.isEmpty() && shows("visuals-theme-save-card"))
            onNodeWithTag("visuals-theme-name").performTextInput("Mine")
            waitForIdle()
            press("visuals-theme-save-do")
            assertFalse(shows("visuals-theme-save-card"))
            assertEquals("Saved “Mine”", text("visuals-theme-said"))
            assertEquals(listOf("Mine"), settings.glassPresets.map { it.name })
            assertTrue(shows("visuals-saved-Mine"))

            // Its mark: share puts the phone's code on the clipboard and says so.
            press("visuals-manage-Mine")
            assertTrue(shows("visuals-theme-manage-card"))
            press("visuals-theme-share")
            assertTrue(board.held!!.startsWith("TRYPTGLASS1:"))
            assertEquals("The code for “Mine” is on the clipboard. Paste it anywhere to share it.", text("visuals-theme-said"))

            // Another look, then the saved one again: a press puts it on.
            press("visuals-theme-Float")
            assertFalse(state.panelsGlass.matchesPreset(state.glassThemes.single().settings))
            press("visuals-saved-Mine")
            assertTrue(state.panelsGlass.matchesPreset(state.glassThemes.single().settings))

            // Import: pasted from the clipboard, added under a name of its own, and not put on.
            press("visuals-theme-Float")
            press("visuals-theme-import")
            press("visuals-theme-paste")
            press("visuals-theme-import-do")
            assertEquals("Imported “Mine (2)”", text("visuals-theme-said"))
            assertTrue(shows("visuals-saved-Mine (2)"))
            assertTrue(state.panelsGlass.matchesPreset(PlayerGlassSettings.PRESETS.first { it.first == "Float" }.second))

            // Something that is no code says so and adds nothing.
            board.held = "not a code"
            press("visuals-theme-import")
            press("visuals-theme-paste")
            press("visuals-theme-import-do")
            assertEquals("That doesn't look like a valid theme code", text("visuals-theme-said"))
            assertEquals(2, state.glassThemes.size)

            // Delete, from its mark.
            press("visuals-manage-Mine")
            press("visuals-theme-delete")
            assertFalse(shows("visuals-saved-Mine"))
            assertEquals(listOf("Mine (2)"), settings.glassPresets.map { it.name })

            // The same list on the player's tab.
            press("visuals-tab-player")
            assertTrue(shows("visuals-saved-Mine (2)"))
        }
    }

    @Test
    fun `the glass's tint is the theme's own colour until one is picked, and a theme leaves it alone`() {
        val settings = DesktopSettings.inMemory()
        page(0, Board(), settings) { state ->
            assertEquals("Current", text("visuals-tint-state"))
            assertEquals(0, state.panelsGlass.tintColor)
            press("visuals-tint")
            assertTrue(shows("visuals-tint-card"))
            press("visuals-tint-select")
            // The phone's picker's own start: a light blue.
            val picked = state.panelsGlass.tintColor
            assertEquals(Hsv.argb(210f, 0.55f, 0.95f), picked)
            assertEquals("Custom", text("visuals-tint-state"))
            assertEquals(picked, settings.panelsGlass.tintColor)
            assertFalse(shows("visuals-tint-card"))

            // A theme is the material: the tint is the listener's and stays.
            press("visuals-theme-Opal")
            assertEquals(picked, state.panelsGlass.tintColor)

            press("visuals-tint")
            press("visuals-tint-album")
            assertEquals(0, state.panelsGlass.tintColor)
            assertEquals("Current", text("visuals-tint-state"))
        }
    }

    @Test
    fun `on the lyrics tab a preset is saved and its code is the lyrics' own`() {
        val board = Board()
        val settings = DesktopSettings.inMemory()
        page(3, board, settings) { state ->
            // The shelf is the glass tab's own, typed into there. Here the preview never stops moving and the
            // test holds the clock, which typing into a field does not return from: the name is given directly.
            press("lyrics-theme-save")
            assertTrue(shows("lyrics-theme-save-card") && shows("lyrics-theme-name"))
            press("lyrics-theme-cancel")
            assertFalse(shows("lyrics-theme-save-card"))
            state.saveLyricsTheme("Words")
            mainClock.advanceTimeBy(100)
            assertEquals(listOf("Words"), settings.lyricsPresets.map { it.name })
            assertTrue(shows("lyrics-saved-Words"))
            press("lyrics-manage-Words")
            press("lyrics-theme-share")
            assertTrue(board.held!!.startsWith("TRYPTFX1:"))
            // A glass theme's code is not a lyric preset.
            board.held = PlayerGlassPreset.encode(PlayerGlassPreset("Glass", PlayerGlassSettings.INITIAL))
            press("lyrics-theme-import")
            press("lyrics-theme-paste")
            press("lyrics-theme-import-do")
            assertEquals("That doesn't look like a valid preset code", text("lyrics-theme-said"))
            assertEquals(1, state.lyricsThemes.size)
        }
    }
}
