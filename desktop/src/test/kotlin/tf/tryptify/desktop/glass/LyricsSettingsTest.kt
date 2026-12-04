package tf.tryptify.desktop.glass

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.LinkArea
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.tryptify.desktop.pages.LyricsChoice
import tf.tryptify.desktop.pages.LyricsKnob
import tf.tryptify.desktop.pages.LyricsKnobs
import tf.tryptify.desktop.pages.LyricsSwitch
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

/**
 * Settings › Player Visuals Studio › Lyrics: the phone's lyric controls, on
 * the phone's stored settings.
 */
@OptIn(ExperimentalTestApi::class)
class LyricsSettingsTest {

    private val default = LyricsFxSettings.DEFAULT

    /** Everything switched on that shows more controls, so each has its turn. */
    private val everything = default.copy(godRays = true, godRayFade = true, fxaa = true, godRaySource = LyricsFxSettings.GOD_RAYS_BACKLIGHT)

    @Test
    fun `every slider moves its own field, inside the limits the phone's own clamp keeps`() {
        val knobs = LyricsKnobs.controls.filterIsInstance<LyricsKnob>()
        assertEquals("a control listed twice", LyricsKnobs.controls.size, LyricsKnobs.controls.map { it.key }.distinct().size)
        for (knob in knobs) {
            val low = knob.set(everything, knob.range.start)
            val high = knob.set(everything, knob.range.endInclusive)
            assertNotEquals("${knob.key} changes nothing", low, high)
            // The track's ends are the ends the phone's clamp keeps: nothing a slider can set is cut back.
            assertEquals("${knob.key}: the low end is outside what the look allows", low, low.clamped())
            assertEquals("${knob.key}: the high end is outside what the look allows", high, high.clamped())
            assertEquals(knob.range.start, knob.get(low), 0.0001f)
            assertEquals(knob.range.endInclusive, knob.get(high), 0.0001f)
            // It moves its own field and no other slider's reading.
            for (other in knobs) {
                if (other === knob || setOf(knob.key, other.key) == setOf("curvatureDeg", "curvatureSideDeg")) continue
                assertEquals("${knob.key} moves ${other.key}", other.get(everything), other.get(high), 0f)
            }
        }
    }

    @Test
    fun `the two angles of the curve are told apart as on the phone`() {
        val by = LyricsKnobs.controls.filterIsInstance<LyricsKnob>().associateBy { it.key }
        // One angle saved: the sides follow it.
        val one = by.getValue("curvatureDeg").set(default, 30f)
        assertEquals(30f, one.curvatureDeg, 0f)
        assertEquals(default.effectiveCurvatureSideDeg, by.getValue("curvatureSideDeg").get(one), 0f)
        // The sides set, the first moved after: the sides stay where they were drawn.
        val sides = by.getValue("curvatureSideDeg").set(one, 10f)
        val moved = by.getValue("curvatureDeg").set(sides, 50f)
        assertEquals(10f, by.getValue("curvatureSideDeg").get(moved), 0f)
        assertEquals(50f, moved.curvatureDeg, 0f)
    }

    @Test
    fun `the readings are the phone's`() {
        val strings = StringTable.load("en")
        val by = LyricsKnobs.controls.filterIsInstance<LyricsKnob>().associateBy { it.key }
        fun reads(key: String, of: LyricsFxSettings = default) = by.getValue(key).show(of, strings)
        assertEquals("23 sp", reads("fontSizeSp"))
        assertEquals("-0.20 sp", reads("letterSpacingSp"))
        assertEquals("3", reads("maxWrapLines"))
        assertEquals("1 (no wrap)", reads("maxWrapLines", default.copy(maxWrapLines = 1)))
        assertEquals("0% (off)", reads("softFocus"))
        assertEquals("12°", reads("rotationDegrees"))
        assertEquals("0° (off)", reads("rotationDegrees", default.copy(rotationDegrees = 0f)))
        assertEquals("1.00x", reads("waveSpeed"))
        assertEquals("0.22 rad/letter", reads("wavePhaseStep"))
        assertEquals("0.0° (off)", reads("curvatureDeg"))
        assertEquals("+8%", reads("pumpAmount"))
        assertEquals("+44 dp", reads("glowRadiusDp"))
        assertEquals("9 taps/px", reads("glassSampleRings"))
        assertEquals("135°", reads("glassLightAngleDeg"))
        assertEquals("0.950", reads("godRayDecay"))
        assertEquals("+0°/s", reads("godRaySpinDps"))
        assertEquals("24 samples", reads("godRayQuality"))
    }

    @Test
    fun `a switch and a choice each set their own field`() {
        for (control in LyricsKnobs.controls) {
            when (control) {
                is LyricsSwitch -> {
                    val on = control.set(everything, true)
                    val off = control.set(everything, false)
                    assertTrue(control.key, control.get(on))
                    assertFalse(control.key, control.get(off))
                    assertEquals(on, on.clamped())
                    assertEquals(off, off.clamped())
                }
                is LyricsChoice -> {
                    assertTrue("${control.key} offers one thing", control.options.size >= 2)
                    for (i in control.options.indices) {
                        val chosen = control.set(everything, i)
                        assertEquals(control.key, i, control.get(chosen))
                        assertEquals(chosen, chosen.clamped())
                    }
                }
                is LyricsKnob -> Unit
            }
        }
    }

    @Test
    fun `what tunes something switched off is hidden, as on the phone`() {
        val by = LyricsKnobs.controls.associateBy { it.key }
        fun shown(key: String, of: LyricsFxSettings) = by.getValue(key).shownFor(of)
        val off = default.copy(godRays = false)
        assertTrue(shown("godRays", off))
        for (key in listOf("godRayFade", "godRayFadeMs", "godRayHold", "godRaySource", "godRayExposure", "godRayQuality", "glassRayCatch")) {
            assertFalse("$key shows with the rays off", shown(key, off))
        }
        val on = default.copy(godRays = true, godRayFade = true)
        assertTrue(shown("godRayFadeMs", on))
        assertFalse(shown("godRayFadeMs", on.copy(godRayFade = false)))
        // Every lyric shining leaves no single word to follow.
        assertTrue(shown("godRaysFollowWord", on))
        assertFalse(shown("godRaysFollowWord", on.copy(godRaysAllLyrics = true)))
        // The sun's size is the backlight's alone.
        assertFalse(shown("godRaySunSize", on.copy(godRaySource = LyricsFxSettings.GOD_RAYS_LETTERS)))
        assertTrue(shown("godRaySunSize", on.copy(godRaySource = LyricsFxSettings.GOD_RAYS_BACKLIGHT)))
        assertFalse(shown("fxaaStrength", default.copy(fxaa = false)))
        assertTrue(shown("fxaaStrength", default.copy(fxaa = true)))
    }

    private fun phone(name: String): String =
        sequenceOf("app", "../app").map { File(it, "src/main/java/tf/monochrome/android/ui/settings/$name") }.first { it.isFile }.readText()

    @Test
    fun `the controls are the phone's, in the phone's order`() {
        // The phone's Lyrics tab, read as text, with the god rays' controls where the tab calls for them.
        val studio = phone("LyricsFxStudioScreen.kt")
        val from = studio.indexOf("StudioSection(stringResource(R.string.fx_typography))")
        val call = studio.indexOf("GodRaysControls(fx = fx", from)
        val to = studio.indexOf("CrtEffectSetting(viewModel", call)
        assertTrue("the phone's page was not read", from in 0 until call && call < to)
        val rays = phone("LyricsGodRaysControls.kt").substringBefore("private fun FxChoice")
        val tab = studio.substring(from, call) + rays + studio.substring(call, to)

        fun named(what: String) = Regex("""$what\(\s*(?:label = )?stringResource\(R\.string\.(\w+)\)""").findAll(tab).map { it.groupValues[1] }.toList()

        val sliders = named("FxSlider")
        assertTrue("the phone's sliders were not read: ${sliders.size}", sliders.size >= 45)
        assertEquals(
            sliders.filterNot { it in LyricsKnobs.LEFT_OUT_SLIDERS },
            LyricsKnobs.controls.filterIsInstance<LyricsKnob>().map { it.label },
        )
        assertTrue("a slider named as left out is not on the phone", sliders.containsAll(LyricsKnobs.LEFT_OUT_SLIDERS))

        val switches = named("FxToggle")
        assertEquals(
            switches.filterNot { it in LyricsKnobs.LEFT_OUT_SWITCHES },
            LyricsKnobs.controls.filterIsInstance<LyricsSwitch>().map { it.label },
        )
        assertTrue("a switch named as left out is not on the phone", switches.containsAll(LyricsKnobs.LEFT_OUT_SWITCHES))

        // The god rays' choices, and the two the tab writes out as chips.
        assertEquals(
            listOf("fx_line_align", "fx_curve_target") + named("FxChoice"),
            LyricsKnobs.controls.filterIsInstance<LyricsChoice>().map { it.label },
        )
        for (label in listOf("fx_line_align", "fx_curve_target")) assertTrue(label, "R.string.$label" in tab)

        // The sections, less the two a PC has nothing for: the font and the Bluetooth sync note.
        val sections = named("StudioSection")
        assertEquals(sections.filterNot { it == "fx_font" || it == "fx_playback_sync" }, LyricsKnobs.sections.map { it.first })
    }

    @Test
    fun `the themes are the phone's and a theme leaves what is the listener's own`() {
        val state = ShellState(FakePlayer(), DesktopSettings.inMemory())
        assertTrue(state.lyricsFx.matchesPreset(LyricsFxSettings.DEFAULT))
        state.changeLyricsFx(state.lyricsFx.copy(godRayQuality = 4, glassSampleRings = 3))
        val sunburst = LyricsFxSettings.PRESETS.first { it.first == "Sunburst" }.second
        state.changeLyricsFx(sunburst.withPersonalFrom(state.lyricsFx))
        assertTrue(state.lyricsFx.matchesPreset(sunburst))
        assertTrue(state.lyricsFx.godRays)
        assertEquals(4, state.lyricsFx.godRayQuality)
        assertEquals(3, state.lyricsFx.glassSampleRings)
    }

    private fun page(settings: DesktopSettings = DesktopSettings.inMemory(), block: DesktopComposeUiTest.(ShellState) -> Unit) =
        runDesktopComposeUiTest(1280, 900) {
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
            // The preview never stops moving: from here the test moves the frames.
            mainClock.autoAdvance = false
            onNodeWithTag("visuals-tab-lyrics").performMouseInput { click() }
            mainClock.advanceTimeBy(100)
            block(state)
        }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.first().text

    private fun DesktopComposeUiTest.shows(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the tab shows the lyric view, and a slider, a theme and reset change the look and are kept`() {
        val settings = DesktopSettings.inMemory()
        page(settings) { state ->
            onNodeWithTag("lyrics-preview").assertExists()
            assertEquals("23 sp", text("lyric-value-fontSizeSp"))

            // By the keyboard, which needs no scrolling: performScrollTo does not
            // return while the test holds the frame clock.
            onNodeWithTag("lyric-knob-fontSizeSp").requestFocus()
            onNodeWithTag("lyric-knob-fontSizeSp").performKeyInput { pressKey(Key.MoveEnd) }
            mainClock.advanceTimeBy(50)
            assertEquals(64f, state.lyricsFx.fontSizeSp, 0.001f)
            assertEquals("64 sp", text("lyric-value-fontSizeSp"))
            assertEquals("the file has it", 64f, settings.lyricsFx.fontSizeSp, 0.001f)

            // A stepped one: an arrow is one line.
            onNodeWithTag("lyric-knob-maxWrapLines").requestFocus()
            onNodeWithTag("lyric-knob-maxWrapLines").performKeyInput { pressKey(Key.DirectionLeft) }
            mainClock.advanceTimeBy(50)
            assertEquals(2, state.lyricsFx.maxWrapLines)

            // The god rays' controls are not there until the rays are on.
            assertFalse(shows("lyric-knob-godRayExposure"))
            onNodeWithTag("lyrics-theme-Sunburst").requestFocus()
            onNodeWithTag("lyrics-theme-Sunburst").performKeyInput { pressKey(Key.Enter) }
            mainClock.advanceTimeBy(50)
            assertTrue(state.lyricsFx.godRays)
            assertTrue(shows("lyric-knob-godRayExposure"))
            assertTrue(settings.lyricsFx.godRays)

            // One of several.
            onNodeWithTag("lyric-choice-lineAlign-1").requestFocus()
            onNodeWithTag("lyric-choice-lineAlign-1").performKeyInput { pressKey(Key.Enter) }
            mainClock.advanceTimeBy(50)
            assertEquals(LyricsFxSettings.ALIGN_START, state.lyricsFx.lineAlign)

            // The letters made of the player's glass: its optics, the opacity the listener's own.
            val opacity = state.lyricsFx.glassBodyOpacity
            onNodeWithTag("lyrics-match-glass").requestFocus()
            onNodeWithTag("lyrics-match-glass").performKeyInput { pressKey(Key.Enter) }
            mainClock.advanceTimeBy(50)
            assertEquals(state.lyricsFx.withGlassOpticsFrom(state.glassOf(LinkArea.PLAYER)), state.lyricsFx)
            assertEquals(opacity, state.lyricsFx.glassBodyOpacity, 0f)

            // Reset is the look as shipped.
            onNodeWithTag("lyrics-reset").requestFocus()
            onNodeWithTag("lyrics-reset").performKeyInput { pressKey(Key.Enter) }
            mainClock.advanceTimeBy(50)
            assertTrue(state.lyricsFx.matchesPreset(LyricsFxSettings.DEFAULT))
            assertFalse(shows("lyric-knob-godRayExposure"))
            assertTrue(settings.lyricsFx.matchesPreset(LyricsFxSettings.DEFAULT))
        }
    }
}
