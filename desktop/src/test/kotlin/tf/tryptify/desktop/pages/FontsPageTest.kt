package tf.tryptify.desktop.pages

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.data.fonts.CapitalsOnly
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
 * Settings › Fonts on Windows: the window's own fonts, and Google Fonts to
 * search, download and use. Every request is answered by [FontFixtures].
 */
@OptIn(ExperimentalTestApi::class)
class FontsPageTest {

    private fun page(
        fixtures: FontFixtures = FontFixtures(),
        dir: File = Files.createTempDirectory("fonts-page").toFile(),
        block: DesktopComposeUiTest.(ShellState, File) -> Unit,
    ) {
        try {
            runDesktopComposeUiTest(1280, 720) {
                val settings = DesktopSettings(File(dir, "desktop.properties"))
                settings.removeGlass = true
                val state = ShellState(FakePlayer(), settings, fontFetch = fixtures::fetch)
                state.nav.go(Section.Settings)
                state.settingsCategory = SettingsCategory.Fonts
                setContent {
                    CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                        TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
                    }
                }
                waitForIdle()
                block(state, dir)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun DesktopComposeUiTest.waitFor(tag: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun DesktopComposeUiTest.scrollTo(tag: String) {
        onNodeWithTag("gf-list").performScrollToNode(hasTestTag(tag))
    }

    @Test
    fun `a new install is in Orbitron, and the catalogue is listed under the window's own fonts`() = page { state, _ ->
        assertEquals(DesktopSettings.FONT_ORBITRON, state.fontKey)
        onNodeWithTag("font-in-use-orbitron").assertExists()
        onNodeWithTag("use-inter").assertExists()
        waitFor("gf-row-roboto")
        // The most used first.
        onNodeWithTag("gf-download-roboto").assertExists()
    }

    @Test
    fun `Inter is used at a tap, and kept`() = page { state, dir ->
        onNodeWithTag("use-inter").performClick()
        waitForIdle()
        assertEquals(DesktopSettings.FONT_INTER, state.fontKey)
        onNodeWithTag("font-in-use-inter").assertExists()
        assertEquals(DesktopSettings.FONT_INTER, DesktopSettings(File(dir, "desktop.properties")).font)
    }

    @Test
    fun `a search and a category narrow the list`() = page { _, _ ->
        waitFor("gf-row-roboto")
        onNodeWithTag("gf-search").performTextInput("lob")
        waitFor("gf-row-lobster")
        assertTrue(onAllNodes(hasTestTag("gf-row-roboto")).fetchSemanticsNodes().isEmpty())
        onNodeWithTag("gf-search").performTextInput("zzz")
        waitForIdle()
        assertTrue(onAllNodes(hasText("No family matches")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `a category alone lists its families`() = page { _, _ ->
        waitFor("gf-row-roboto")
        onNodeWithTag("gf-cat-monospace").performClick()
        waitFor("gf-row-fira-code")
        assertTrue(onAllNodes(hasTestTag("gf-row-roboto")).fetchSemanticsNodes().isEmpty())
        onNodeWithTag("gf-cat-all").performClick()
        waitFor("gf-row-roboto")
    }

    @Test
    fun `a family is downloaded, used, and the window opens in it next time`() = page { state, dir ->
        waitFor("gf-row-roboto")
        scrollTo("gf-row-bebas-neue")
        onNodeWithTag("gf-download-bebas-neue").performClick()
        waitFor("gf-use-bebas-neue")
        val folder = File(dir, "fonts/bebas-neue")
        assertTrue(File(folder, "400.ttf").isFile && File(folder, "700.ttf").isFile)
        scrollTo("gf-row-bebas-neue")
        onNodeWithTag("gf-use-bebas-neue").performClick()
        waitForIdle()
        assertEquals("google:bebas-neue", state.fontKey)
        assertEquals("bebas-neue", state.googleFont?.id)
        waitFor("gf-in-use-bebas-neue")
        onNodeWithTag("use-orbitron").assertExists()
        // The next window: in that family from its first frame.
        val next = ShellState(FakePlayer(), DesktopSettings(File(dir, "desktop.properties")))
        assertEquals("bebas-neue", next.googleFont?.id)
    }

    @Test
    fun `a capitals-only family is kept with its small letters as capitals`() = page { _, dir ->
        waitFor("gf-row-roboto")
        scrollTo("gf-row-caps-display")
        onNodeWithTag("gf-download-caps-display").performClick()
        waitFor("gf-use-caps-display")
        val map = CapitalsOnly.readCmap(File(dir, "fonts/caps-display/400.ttf").readBytes())!!
        assertEquals(map['A'.code], map['a'.code])
        assertTrue(onAllNodes(hasText("Capitals only", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `a family that is not in use can be deleted`() = page { state, dir ->
        waitFor("gf-row-roboto")
        onNodeWithTag("gf-download-roboto").performClick()
        waitFor("gf-delete-roboto")
        onNodeWithTag("gf-delete-roboto").performClick()
        waitFor("gf-download-roboto")
        assertFalse(File(dir, "fonts/roboto").exists())
        assertNull(state.googleFonts.downloadedOf("roboto"))
    }

    @Test
    fun `a download that fails says so, and can be tried again`() {
        val fixtures = FontFixtures(failing = setOf("roboto"))
        page(fixtures) { _, dir ->
            waitFor("gf-row-roboto")
            onNodeWithTag("gf-download-roboto").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Couldn", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            assertFalse(File(dir, "fonts/roboto").exists())
            assertTrue(File(dir, "fonts").list().orEmpty().isEmpty())
            onNodeWithTag("gf-download-roboto").assertExists()
        }
    }

    @Test
    fun `without the network the page says so, and tries again on request`() {
        val fixtures = FontFixtures(online = false)
        page(fixtures) { _, _ ->
            waitFor("gf-retry-catalog")
            fixtures.online = true
            onNodeWithTag("gf-retry-catalog").performClick()
            waitFor("gf-row-roboto")
        }
    }

    @Test
    fun `a family chosen that is no longer here leaves the window in Orbitron`() {
        val dir = Files.createTempDirectory("fonts-page").toFile()
        DesktopSettings(File(dir, "desktop.properties")).font = "google:gone"
        page(dir = dir) { state, _ ->
            assertNull(state.googleFont)
            onNodeWithTag("font-in-use-orbitron").assertExists()
            assertNotNull(state.googleFonts)
        }
    }
}
