package tf.tryptify.desktop.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.domain.model.VisualizerTag
import tf.monochrome.android.visualizer.VisualizerPresetIndex
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import tf.tryptify.desktop.visualizer.MilkDropEngine
import java.io.File

/** MilkDrop's preset browser: the phone's library, drawers and search, in the panel beside the page. */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class PresetBrowserTest {

    private fun preset(id: String, name: String, vararg folders: String) = VisualizerPreset(
        id = "preset:$id",
        displayName = name,
        filePath = "presets/" + folders.joinToString("/") + "/$name.milk",
        tags = folders.map { VisualizerTag(it.lowercase(), it) },
    )

    // Two categories, three groups, three authors and one preset nobody signed.
    private val swirl = preset("swirl", "Geiss - Swirl", "Fractal", "Spiral")
    private val tide = preset("tide", "Geiss + Rovastar - Tide", "Fractal", "Spiral")
    private val mesh = preset("mesh", "Flexi - Mesh", "Fractal", "Web")
    private val dawn = preset("dawn", "Rovastar - Dawn", "Reaction", "Aurora")
    private val plain = preset("plain", "plain one", "Reaction", "Aurora")
    private val library = listOf(swirl, tide, mesh, dawn, plain)

    private class Seen {
        var selected: String? by mutableStateOf(null)
        var favorites: Set<String> by mutableStateOf(emptySet())
        var flagged: Set<String> by mutableStateOf(emptySet())
        val picked = ArrayList<String>()
        var settings = 0
        var closed = 0
    }

    private fun panel(block: DesktopComposeUiTest.(PresetBrowserState, Seen) -> Unit) = runDesktopComposeUiTest(440, 900) {
        val browser = PresetBrowserState()
        val seen = Seen()
        val index = VisualizerPresetIndex.build(library)
        setContent {
            CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                TryptifyDesktopTheme("monochrome") {
                    OnScreen {
                        Box(Modifier.fillMaxSize()) {
                            PresetBrowserPanel(
                                browser = browser,
                                index = index,
                                selectedId = seen.selected,
                                favorites = seen.favorites,
                                flagged = seen.flagged,
                                onPick = { seen.picked += it.id; seen.selected = it.id },
                                onToggleFavorite = { id -> seen.favorites = if (id in seen.favorites) seen.favorites - id else seen.favorites + id },
                                onSettings = { seen.settings++ },
                                onClose = { seen.closed++ },
                            )
                        }
                    }
                }
            }
        }
        waitForIdle()
        block(browser, seen)
    }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.first().text

    private fun DesktopComposeUiTest.shows(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The key, down and up, as a keyboard sends it. */
    private fun DesktopComposeUiTest.escape(state: ShellState) {
        state.input.onPreviewKeyEvent(androidx.compose.ui.input.key.KeyEvent(Key.Escape, androidx.compose.ui.input.key.KeyEventType.KeyDown))
        state.input.onPreviewKeyEvent(androidx.compose.ui.input.key.KeyEvent(Key.Escape, androidx.compose.ui.input.key.KeyEventType.KeyUp))
        waitForIdle()
    }

    private fun DesktopComposeUiTest.press(tag: String) {
        onNodeWithTag(tag).performMouseInput { click() }
        waitForIdle()
    }

    @Test
    fun `back leaves one thing at a time, the search first, and at the top there is nothing left to leave`() {
        val b = PresetBrowserState()
        assertFalse(b.back())
        val index = VisualizerPresetIndex.build(library)
        val fractal = index.categories.first { it.id == "fractal" }
        val spiral = index.subcategoriesOf("fractal").first { it.id == "spiral" }
        b.scope = PresetBrowserState.Scope.Sub(fractal, spiral)
        b.query = "tide"
        assertTrue(b.back())
        assertEquals("", b.query)
        assertEquals(PresetBrowserState.Scope.Sub(fractal, spiral), b.scope)
        assertTrue(b.back())
        assertEquals(PresetBrowserState.Scope.Category(fractal), b.scope)
        assertTrue(b.back())
        assertEquals(PresetBrowserState.Scope.Roots, b.scope)
        assertFalse(b.back())
        b.scope = PresetBrowserState.Scope.Favorites
        b.axis = PresetBrowserState.Axis.Author
        assertTrue(b.back())
        assertEquals(PresetBrowserState.Scope.Roots, b.scope)
        b.reset()
        assertEquals(PresetBrowserState.Axis.Category, b.axis)
    }

    @Test
    fun `the library opens in its drawers, a category then its groups then their presets, and a pick is a pick`() = panel { browser, seen ->
        assertEquals("Visualizer presets", text("presets-title"))
        assertEquals("5 presets · 2 categories · 3 authors · 0 favourites", text("presets-detail"))
        assertFalse(shows("presets-back"))
        // Nothing is on screen yet: no "Current".
        assertFalse(shows("preset-current"))
        assertTrue(shows("preset-facet-favourites") && shows("preset-facet-fractal") && shows("preset-facet-reaction"))

        press("preset-facet-fractal")
        assertEquals("Fractal", text("presets-title"))
        assertEquals("3 presets in 2 groups", text("presets-detail"))
        assertTrue(shows("presets-back"))
        // A category lists its groups, never presets.
        assertTrue(shows("preset-facet-spiral") && shows("preset-facet-web"))
        assertFalse(shows("preset-row-preset:swirl"))

        press("preset-facet-spiral")
        assertEquals("Spiral", text("presets-title"))
        assertEquals("Fractal · 2 presets", text("presets-detail"))
        assertTrue(shows("preset-row-preset:swirl") && shows("preset-row-preset:tide"))
        assertFalse(shows("preset-row-preset:mesh"))

        press("preset-row-preset:tide")
        assertEquals(listOf("preset:tide"), seen.picked)

        // Back is a level at a time.
        press("presets-back")
        assertEquals("Fractal", text("presets-title"))
        press("presets-back")
        assertEquals("Visualizer presets", text("presets-title"))

        // What is on screen is at the top now, and opens its own group.
        assertEquals("Tide", text("preset-current-title"))
        press("preset-current")
        assertEquals(PresetBrowserState.Scope.Sub::class, browser.scope::class)
        assertEquals("Spiral", text("presets-title"))

        press("presets-settings")
        press("panel-close")
        assertEquals(1, seen.settings)
        assertEquals(1, seen.closed)
    }

    @Test
    fun `by author, a preset two people signed is under both, and the heart keeps one`() = panel { browser, seen ->
        press("presets-axis-author")
        assertEquals(PresetBrowserState.Axis.Author, browser.axis)
        assertFalse(shows("preset-facet-fractal"))
        assertTrue(shows("preset-facet-geiss") && shows("preset-facet-rovastar") && shows("preset-facet-flexi"))

        press("preset-facet-rovastar")
        assertEquals("Rovastar", text("presets-title"))
        assertEquals("2 presets", text("presets-detail"))
        assertTrue(shows("preset-row-preset:tide") && shows("preset-row-preset:dawn"))

        // The heart is its own button: the preset is kept, and not picked.
        press("preset-heart-preset:dawn")
        assertEquals(setOf("preset:dawn"), seen.favorites)
        assertTrue(seen.picked.isEmpty())

        press("presets-back")
        assertEquals("5 presets · 2 categories · 3 authors · 1 favourite", text("presets-detail"))
        press("preset-facet-favourites")
        assertEquals("Favourites", text("presets-title"))
        assertEquals("1 preset", text("presets-detail"))
        assertTrue(shows("preset-row-preset:dawn"))
        press("preset-heart-preset:dawn")
        assertEquals("No favourites yet. Tap the heart on any preset to keep it here.", text("presets-empty"))
    }

    @Test
    fun `the search looks at every name wherever the browser stands, and says so when nothing matches`() = panel { browser, _ ->
        press("preset-facet-reaction")
        onNodeWithTag("presets-search").performTextInput("GEISS")
        waitForIdle()
        assertEquals("Search", text("presets-title"))
        assertEquals("2 of 5", text("presets-detail"))
        // Both are in another category than the one that was open.
        assertTrue(shows("preset-row-preset:swirl") && shows("preset-row-preset:tide"))
        assertFalse(shows("preset-facet-aurora"))

        browser.query = "zzz"
        waitForIdle()
        assertEquals("No presets match “zzz”. Search looks at names across all 5.", text("presets-empty"))

        // Back clears the search and is where it was.
        press("presets-back")
        assertEquals("", browser.query)
        assertEquals("Reaction", text("presets-title"))
        assertTrue(shows("preset-facet-aurora"))
    }

    @Test
    fun `a preset that crashes this PC is shown as that and cannot be picked`() = panel { browser, seen ->
        seen.flagged = setOf("preset:swirl")
        browser.query = "swirl"
        waitForIdle()
        press("preset-row-preset:swirl")
        assertTrue("a flagged preset was picked", seen.picked.isEmpty())
        browser.query = "mesh"
        waitForIdle()
        press("preset-row-preset:mesh")
        assertEquals(listOf("preset:mesh"), seen.picked)
    }

    @Test
    fun `every line of the phone's browser is here or named as left out, in every language`() {
        val sheet = sequenceOf("app", "../app").map { File(it, "src/main/java/tf/monochrome/android/ui/player/VisualizerPresetSheet.kt") }.first { it.isFile }.readText()
        val plain = Regex("""R\.string\.(\w+)""").findAll(sheet).map { it.groupValues[1] }.toSet()
        val counted = Regex("""R\.plurals\.(\w+)""").findAll(sheet).map { it.groupValues[1] }.toSet()
        assertTrue("the phone's sheet was not read", plain.size >= 15 && counted.size >= 5)
        assertEquals(emptySet<String>(), plain - PresetBrowserStrings.stringKeys.toSet() - PresetBrowserStrings.LEFT_OUT)
        assertEquals(counted, PresetBrowserStrings.pluralKeys.toSet())
        assertEquals("named as left out and not on the phone", emptySet<String>(), PresetBrowserStrings.LEFT_OUT - plain)
        for (language in StringTable.FOLDERS.keys) {
            val table = StringTable.load(language)
            for (key in PresetBrowserStrings.pluralKeys) for (count in listOf(1, 3)) {
                val line = table.plural(key, count)
                assertTrue("$language $key for $count: $line", "⟦" !in line && count.toString() in line)
            }
        }
    }

    @Test
    fun `in the window the browser takes the panel beside the page, Escape backs out of it a step at a time, and the queue button gives the queue back`() =
        runDesktopComposeUiTest(1280, 720) {
            val settings = DesktopSettings.inMemory().apply { removeGlass = true }
            // An engine that is never started: its library is empty, and the panel is what this looks at.
            val engine = MilkDropEngine(null, { throw IllegalStateException("not in this test") })
            val state = ShellState(FakePlayer(), settings, milkdrop = engine)
            setContent {
                CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                    TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
                }
            }
            waitForIdle()
            assertFalse(shows("side-panel"))
            state.openPresets()
            waitForIdle()
            assertTrue(shows("side-panel") && shows("preset-browser"))
            assertEquals("0 presets · 0 categories · 0 authors · 0 favourites", text("presets-detail"))

            // Escape: the search, then the browser.
            state.presetBrowser.query = "x"
            waitForIdle()
            escape(state)
            assertEquals("", state.presetBrowser.query)
            assertTrue(state.panelOpen)
            escape(state)
            assertFalse(state.panelOpen)
            assertEquals(PanelView.Queue, state.panelView)

            // The queue button, with the presets open: the queue, not shut.
            state.openPresets()
            waitForIdle()
            state.toggleQueue()
            waitForIdle()
            assertTrue(state.panelOpen)
            assertFalse(shows("preset-browser"))
            assertTrue(shows("panel-title"))
            state.toggleQueue()
            waitForIdle()
            assertFalse(state.panelOpen)

            // A favourite is kept, and the browser's gear is MilkDrop's settings.
            state.toggleFavoritePreset("preset:a")
            assertEquals(setOf("preset:a"), settings.favoritePresets)
            state.toggleFavoritePreset("preset:a")
            assertEquals(emptySet<String>(), settings.favoritePresets)
            state.openPresets()
            waitForIdle()
            onNodeWithTag("presets-settings").performMouseInput { click() }
            waitForIdle()
            assertEquals(Section.Settings, state.nav.current)
            assertEquals(4, state.visualsTab)
            assertFalse(state.panelOpen)
            // And what the engine is told to open on is what was kept.
            assertNull(engine.startPresetId)
            settings.milkdropPresetId = "preset:kept"
            assertEquals("preset:kept", ShellState(FakePlayer(), settings, milkdrop = engine).let { engine.startPresetId })
        }
}
