package tf.tryptify.desktop.visualizer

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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.domain.model.VisualizerTag
import tf.monochrome.android.visualizer.InstalledProjectMAssets
import tf.monochrome.android.visualizer.PresetRotationMode
import tf.tryptify.desktop.pages.MilkDropKnobs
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
 * Settings › Player Visuals Studio › MilkDrop: the phone's MilkDrop
 * settings, under the phone's stored names.
 */
@OptIn(ExperimentalTestApi::class)
class MilkDropTabTest {

    @get:Rule val folder = TemporaryFolder()

    private fun phone(path: String): String =
        sequenceOf("app", "../app").map { File(it, "src/main/java/tf/monochrome/android/$path") }.first { it.isFile }.readText()

    @Test
    fun `the sliders are the phone's, with its lines, ranges and order, and every other line of its page is here or named as left out`() {
        val screen = phone("ui/settings/SettingsScreen.kt")
        val from = screen.indexOf("if (part == VisualizerPart.MILKDROP) {")
        val to = screen.indexOf("Integer settings slider that writes its value once", from)
        assertTrue("the phone's page was not read", from in 0 until to)
        val page = screen.substring(from, to)

        // Each slider: its range, then the line it is named by.
        val sliders = Regex("""IntSettingSlider\(.*?valueRange = (\d+)f\.\.(\d+)f.*?label = \{ stringResource\(R\.string\.(\w+), it\) \}""", RegexOption.DOT_MATCHES_ALL)
            .findAll(page).map { Triple(it.groupValues[3], it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.toList()
        assertEquals("the phone's sliders were not read", 6, sliders.size)
        assertEquals(sliders, MilkDropKnobs.knobs.map { Triple(it.label, it.range.first, it.range.last) })

        // Every line the phone's page shows is on this one, or is named as left out and why.
        val lines = Regex("""R\.(?:string|plurals)\.(\w+)""").findAll(page).map { it.groupValues[1] }.toSet()
        val here = MilkDropKnobs.stringKeys.toSet() + MilkDropKnobs.pluralKeys
        assertEquals("on the phone's page and neither here nor named as left out", emptySet<String>(), lines - here - MilkDropKnobs.LEFT_OUT)
        assertEquals("named as left out and not on the phone's page", emptySet<String>(), MilkDropKnobs.LEFT_OUT - lines)
        assertEquals("named as left out and used all the same", emptySet<String>(), MilkDropKnobs.LEFT_OUT intersect here)

        // The three ways a preset changes, in the enum's order as the phone lists them.
        assertEquals(PresetRotationMode.entries.toList(), MilkDropKnobs.modes.map { it.first })
    }

    @Test
    fun `a new install has the phone's values, and what is set is kept under the phone's names and inside its limits`() {
        val fresh = DesktopSettings.inMemory().milkdrop
        // PreferencesManager's defaults; the rate is the phone's middle tier's.
        assertEquals(MilkDropSettings(PresetRotationMode.Timer, 20, 50, 80, 32, 24, 60), fresh)

        val file = File(folder.root, "milkdrop.properties")
        val set = MilkDropSettings(PresetRotationMode.Track, 45, 70, 35, 64, 48, 120)
        DesktopSettings(file).milkdrop = set
        assertEquals(set, DesktopSettings(file).milkdrop)
        val written = file.readText()
        for (name in listOf(
            "visualizer_preset_rotation_mode=track", "visualizer_rotation_seconds=45", "visualizer_sensitivity=70",
            "visualizer_brightness=35", "visualizer_mesh_x=64", "visualizer_mesh_y=48", "visualizer_target_fps=120",
        )) assertTrue("$name is not in the file", name in written)

        // The preset last chosen and the favourites, under the phone's names too.
        DesktopSettings(file).milkdropPresetId = "preset:fractal/spiral/geiss_swirl"
        DesktopSettings(file).favoritePresets = setOf("preset:b", "preset:a")
        assertEquals("preset:fractal/spiral/geiss_swirl", DesktopSettings(file).milkdropPresetId)
        assertEquals(setOf("preset:a", "preset:b"), DesktopSettings(file).favoritePresets)
        assertTrue("visualizer_preset_id=" in file.readText() && "visualizer_favorite_presets=" in file.readText())
        DesktopSettings(file).milkdropPresetId = null
        assertEquals(null, DesktopSettings(file).milkdropPresetId)

        // Outside the limits, by a hand in the file or an older build: brought back in, never handed to projectM as it is.
        DesktopSettings(file).milkdrop = MilkDropSettings(PresetRotationMode.Off, 1, 500, -3, 2, 4000, 1000)
        assertEquals(MilkDropSettings(PresetRotationMode.Off, 5, 100, 0, 8, 128, 240), DesktopSettings(file).milkdrop)

        // Each slider sets its own value and no other's, to both ends of its range.
        for (knob in MilkDropKnobs.knobs) {
            val low = knob.set(fresh, knob.range.first)
            val high = knob.set(fresh, knob.range.last)
            assertNotEquals(knob.key, low, high)
            assertEquals(knob.key, low, low.clamped())
            assertEquals(knob.key, high, high.clamped())
            for (other in MilkDropKnobs.knobs) if (other !== knob) assertEquals("${knob.key} moves ${other.key}", other.get(fresh), other.get(high))
        }
    }

    private fun page(settings: DesktopSettings, engine: MilkDropEngine?, block: DesktopComposeUiTest.(ShellState) -> Unit) =
        runDesktopComposeUiTest(1280, 900) {
            settings.removeGlass = true
            val state = ShellState(FakePlayer(), settings, milkdrop = engine)
            state.nav.go(Section.Settings)
            state.settingsCategory = SettingsCategory.Visuals
            setContent {
                CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                    TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
                }
            }
            waitForIdle()
            onNodeWithTag("visuals-tab-milkdrop").performMouseInput { click() }
            waitForIdle()
            block(state)
        }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.first().text

    private fun DesktopComposeUiTest.shows(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the tab reads as the phone's page, and a slider, the rotation and reset reach the engine and are kept`() {
        val settings = DesktopSettings.inMemory()
        // An engine that is never started: what it is handed is what this looks at.
        val engine = MilkDropEngine(null, { throw IllegalStateException("not in this test") })
        page(settings, engine) { state ->
            assertEquals(MilkDropSettings(), engine.settings)
            assertTrue(shows("milkdrop-no-preview"))
            assertEquals("Mesh X: 32", text("milkdrop-label-mesh_x"))
            assertEquals("Mesh Y: 24", text("milkdrop-label-mesh_y"))
            assertEquals("Target FPS: 60", text("milkdrop-label-target_fps"))
            assertEquals("Every 20 s", text("milkdrop-label-rotation_seconds"))
            assertEquals("Sensitivity: 50%", text("milkdrop-label-sensitivity"))
            assertEquals("Brightness: 80%", text("milkdrop-label-brightness"))
            assertEquals("Off", text("milkdrop-status"))
            assertEquals("A new preset every so often, for as long as the visualizer is up.", text("milkdrop-rotation-note"))

            // A slider, by the keyboard: to its end, then one back.
            onNodeWithTag("milkdrop-brightness").requestFocus()
            onNodeWithTag("milkdrop-brightness").performKeyInput { pressKey(Key.MoveEnd) }
            waitForIdle()
            assertEquals("Brightness: 100%", text("milkdrop-label-brightness"))
            onNodeWithTag("milkdrop-brightness").performKeyInput { pressKey(Key.DirectionLeft) }
            waitForIdle()
            assertEquals("Brightness: 99%", text("milkdrop-label-brightness"))
            assertEquals(99, state.milkdropSettings.brightness)
            assertEquals("the engine has it", 99, engine.settings.brightness)
            assertEquals("the file has it", 99, settings.milkdrop.brightness)

            // Only the timer has an interval to set.
            onNodeWithTag("milkdrop-rotation-track").requestFocus()
            onNodeWithTag("milkdrop-rotation-track").performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(PresetRotationMode.Track, engine.settings.rotation)
            assertEquals(PresetRotationMode.Track, settings.milkdrop.rotation)
            assertFalse(shows("milkdrop-rotation_seconds"))
            assertEquals("A new preset when the track changes, and nothing in between.", text("milkdrop-rotation-note"))
            onNodeWithTag("milkdrop-rotation-off").requestFocus()
            onNodeWithTag("milkdrop-rotation-off").performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(PresetRotationMode.Off, engine.settings.rotation)
            assertFalse(shows("milkdrop-rotation_seconds"))

            // Reset: the phone's values again, everywhere.
            onNodeWithTag("milkdrop-reset").requestFocus()
            onNodeWithTag("milkdrop-reset").performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(MilkDropSettings(), state.milkdropSettings)
            assertEquals(MilkDropSettings(), engine.settings)
            assertEquals(MilkDropSettings(), settings.milkdrop)
            assertTrue(shows("milkdrop-rotation_seconds"))
        }
    }

    @Test
    fun `presets this PC flagged are counted on the tab while there are any, and forgiven by the row`() {
        val settings = DesktopSettings.inMemory()
        val flagged = FlaggedPresetStore(settings)
        val engine = MilkDropEngine(null, { throw IllegalStateException("not in this test") }, flagged = flagged)
        page(settings, engine) {
            assertFalse(shows("milkdrop-flagged"))
            flagged.add("Fractal/b.milk")
            waitForIdle()
            assertEquals(
                "1 preset is never loaded because it crashes the visualizer. 1 of them was flagged on this device; tap to give it another chance.",
                text("milkdrop-flagged-count"),
            )
            flagged.add("Dancer/a.milk")
            waitForIdle()
            assertTrue(text("milkdrop-flagged-count").startsWith("2 presets are never loaded"))
            onNodeWithTag("milkdrop-flagged").requestFocus()
            onNodeWithTag("milkdrop-flagged").performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertFalse(shows("milkdrop-flagged"))
            assertEquals(emptySet<String>(), settings.crashedPresets)
        }
        // Its two counted lines are in every language.
        for (language in StringTable.FOLDERS.keys) {
            val table = StringTable.load(language)
            for (key in MilkDropKnobs.pluralKeys) for (count in listOf(1, 2, 7)) {
                val line = table.plural(key, count)
                assertTrue("$language $key for $count: $line", "⟦" !in line && count.toString() in line)
            }
        }
    }

    @Test
    fun `the preset MilkDrop opens on is named on the tab, and its row opens the library with "none in particular" at the top`() {
        val settings = DesktopSettings.inMemory()
        val root = folder.newFolder("library")
        val swirl = VisualizerPreset("preset:fractal/geiss_swirl", "Geiss - Swirl", "presets/Fractal/Geiss - Swirl.milk", listOf(VisualizerTag("fractal", "Fractal")))
        val given = InstalledProjectMAssets(root, File(root, "presets"), File(root, "textures"), File(root, "catalog.json"), "test")
        given.catalogFile.writeText(Json.encodeToString(listOf(swirl)))
        val engine = MilkDropEngine(null, { given })
        page(settings, engine) { state ->
            assertEquals("Auto-select bundled preset", text("milkdrop-default-preset-name"))
            assertFalse(state.panelOpen)

            onNodeWithTag("milkdrop-default-preset").requestFocus()
            onNodeWithTag("milkdrop-default-preset").performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertTrue(state.panelOpen && state.presetBrowser.choosingDefault)
            // The catalogue is read for it, MilkDrop not running.
            val end = System.nanoTime() + 10_000_000_000L
            while (engine.catalog.isEmpty()) {
                assertTrue("the catalogue was not read", System.nanoTime() < end)
                Thread.sleep(10)
                waitForIdle()
            }
            waitForIdle()
            assertEquals("Default preset", text("presets-title"))
            assertTrue(shows("preset-auto"))
            assertEquals(MilkDropEngine.Status.Off, engine.status)

            // A preset: it is named on the tab, kept, and what the engine will open on.
            state.presetBrowser.query = "swirl"
            waitForIdle()
            onNodeWithTag("preset-row-${swirl.id}").performMouseInput { click() }
            waitForIdle()
            assertEquals("Geiss - Swirl", text("milkdrop-default-preset-name"))
            assertEquals(swirl.id, settings.milkdropPresetId)
            assertEquals(swirl.id, engine.startPresetId)
            // A new window names it without reading the presets.
            assertEquals(swirl.id to "Geiss - Swirl", ShellState(FakePlayer(), settings).defaultPreset)

            // Over the page, as in a window this wide, a pick closes the panel.
            assertFalse(state.panelOpen)

            // And none in particular again.
            state.openDefaultPreset()
            waitForIdle()
            onNodeWithTag("preset-auto").performMouseInput { click() }
            waitForIdle()
            assertEquals("Auto-select bundled preset", text("milkdrop-default-preset-name"))
            assertEquals(null, settings.milkdropPresetId)
            assertEquals(null, engine.startPresetId)

            // From the song's page the same panel is for what is drawn now: no such row.
            state.openPresets()
            waitForIdle()
            assertFalse(shows("preset-auto"))
            assertEquals("Visualizer presets", text("presets-title"))
        }
    }

    @Test
    fun `a window with no MilkDrop still shows its settings, without a status`() {
        page(DesktopSettings.inMemory(), null) {
            assertTrue(shows("milkdrop-brightness"))
            assertFalse(shows("milkdrop-status"))
        }
    }
}
