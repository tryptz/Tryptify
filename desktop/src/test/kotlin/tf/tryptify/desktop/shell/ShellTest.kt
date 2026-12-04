package tf.tryptify.desktop.shell

import androidx.compose.ui.unit.sp
import tf.monochrome.android.ui.navigation.MIN_TAB_LABEL_SP
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.tryptify.desktop.pages.SettingsCategory
import tf.tryptify.desktop.pages.desktopThemes
import tf.tryptify.desktop.player.NowPlaying
import tf.tryptify.desktop.player.PlayerController
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable

/**
 * The whole shell, in a scene of a window's size: what a 16:9 window, half
 * a screen and a phone-wide window each get, and that the mouse, the
 * keyboard and a finger all reach everything in each.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class ShellTest {

    /**
     * The shell in a window of this size. [glass] false is "Remove liquid
     * glass": the same frame and the same controls as plain surfaces. These
     * tests are about where things are and what they do, and with no GPU a
     * frame of the glass takes a tenth of a second: with it on everywhere
     * this class ran ten minutes instead of one. The glass itself is
     * `GlassOnSkiaTest`, `GlassIdleTest` and the pictures; the tests here
     * that are about the frame's panes ask for it.
     */
    private fun shell(
        width: Int,
        height: Int,
        player: PlayerController = FakePlayer(),
        settings: DesktopSettings = DesktopSettings.inMemory(),
        language: String = "en",
        glass: Boolean = false,
        block: DesktopComposeUiTest.(ShellState) -> Unit,
    ) = runDesktopComposeUiTest(width, height) {
        if (!glass) settings.removeGlass = true
        val state = ShellState(player, settings)
        setContent {
            CompositionLocalProvider(LocalStrings provides StringTable.load(language)) {
                TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
            }
        }
        waitForIdle()
        block(state)
    }

    /** A key as the window hands it over: nothing in the window need have the focus. */
    private fun DesktopComposeUiTest.key(
        state: ShellState,
        key: Key,
        ctrl: Boolean = false,
        shift: Boolean = false,
        alt: Boolean = false,
    ): Boolean {
        val taken = state.input.onPreviewKeyEvent(
            KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl, isAltPressed = alt, isShiftPressed = shift),
        )
        state.input.onPreviewKeyEvent(
            KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl, isAltPressed = alt, isShiftPressed = shift),
        )
        waitForIdle()
        return taken
    }

    private fun DesktopComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun DesktopComposeUiTest.title(): String =
        onNodeWithTag("page-title").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.first().text

    /** The time at the left of the seek bar, in seconds. */
    private fun DesktopComposeUiTest.shownSeconds(): Int {
        val text = onNodeWithTag("bar-position").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.first().text
        val (m, s) = text.split(':').map { it.toInt() }
        return m * 60 + s
    }

    // The three arrangements.

    @Test
    fun `1280 by 720 is the wide arrangement`() = shell(1280, 720, glass = true) {
        onNodeWithTag("side-navigation").assertExists()
        onNodeWithTag("bottom-tabs").assertDoesNotExist()
        onNodeWithTag("top-settings").assertDoesNotExist()
        // Every section but the song's own page, which is reached from the bar.
        for (section in Section.entries) {
            if (section == Section.NowPlaying) onNodeWithTag("nav-${section.name}").assertDoesNotExist()
            else onNodeWithTag("nav-${section.name}").assertExists()
        }
        onNodeWithTag("bar-song").assertExists()
        for (tag in listOf("bar-previous", "bar-play", "bar-next", "bar-seek", "bar-queue", "bar-mute", "bar-volume", "bar-fullscreen")) {
            onNodeWithTag(tag).assertExists()
        }
        // Navigation down the left edge, the player across the foot: panes
        // of glass, each a gap clear of the window's edge and of each other.
        val gap = ChromeGap.value
        val bar = bounds("player-bar")
        assertEquals(gap, bar.left, 0.5f)
        assertEquals(1280f - gap, bar.right, 0.5f)
        assertEquals(720f - gap, bar.bottom, 0.5f)
        assertEquals(88f, bar.height, 0.5f)
        assertEquals(Rect(gap, gap, ShellLayout.SIDEBAR_WIDTH_DP.toFloat(), bar.top - gap), bounds("side-navigation"))
        // Its name beside its mark.
        onNodeWithText("Tryptify").assertExists()
    }

    @Test
    fun `the transport is in the middle of the window, whatever the song is called`() {
        val titles = listOf(
            "Hi",
            "A Very Long Song Title That Goes On And On And On, Part Two (Live at the Royal Albert Hall, 2011 Remaster)",
        )
        for (width in listOf(1280, 1920, 960)) {
            for (title in titles) {
                shell(width, 720, player = FakePlayer(NowPlaying(title, title, 200_000))) {
                    val play = bounds("bar-play")
                    assertEquals("play is off centre at $width for \"$title\"", width / 2f, play.center.x, 1f)
                    val seek = bounds("bar-seek")
                    assertEquals("the seek bar is off centre at $width", width / 2f, seek.center.x, 12f)
                    // And the right-hand controls are still all on screen.
                    assertTrue(bounds("bar-fullscreen").right <= width)
                    assertTrue(bounds("bar-volume").left > seek.right)
                }
            }
        }
    }

    @Test
    fun `half a full HD screen is a rail and the full player`() = shell(960, 1040) {
        assertEquals(ShellLayout.RAIL_WIDTH_DP - ChromeGap.value, bounds("side-navigation").width, 0.5f)
        onNodeWithText("Tryptify").assertDoesNotExist()
        onNodeWithTag("bar-seek").assertExists()
        onNodeWithTag("bottom-tabs").assertDoesNotExist()
    }

    @Test
    fun `a phone-wide window is the phone's layout`() = shell(480, 800, glass = true) {
        onNodeWithTag("side-navigation").assertDoesNotExist()
        onNodeWithTag("bottom-tabs").assertExists()
        onNodeWithTag("top-settings").assertExists()
        // The mini player: play and next, no seek bar, no volume.
        onNodeWithTag("bar-play").assertExists()
        onNodeWithTag("bar-next").assertExists()
        for (tag in listOf("bar-seek", "bar-volume", "bar-previous", "bar-queue")) onNodeWithTag(tag).assertDoesNotExist()
        val tabs = bounds("bottom-tabs")
        val bar = bounds("player-bar")
        // The phone's two bars, floating: the mini player over the tabs.
        val gap = ChromeGap.value
        assertEquals(800f - gap, tabs.bottom, 0.5f)
        assertEquals(tabs.top - gap, bar.bottom, 0.5f)
        assertEquals(480f - 2 * gap, tabs.width, 0.5f)
        // The tabs are the phone's five; Settings is in the top bar.
        onNodeWithTag("nav-Settings").assertDoesNotExist()
        for (section in Section.entries.filter { it.primary }) onNodeWithTag("nav-${section.name}").assertExists()
    }

    @Test
    fun `a phone-wide window's player is the phone's mini player`() {
        for (glass in listOf(true, false)) {
            shell(480, 800, glass = glass) { state ->
                val bar = bounds("player-bar")
                // The phone's bar: 66 dp, play and next at its right end.
                assertEquals(66f, bar.height, 0.5f)
                assertTrue(bounds("bar-next").right <= bar.right && bounds("bar-play").right <= bounds("bar-next").left + 0.5f)
                onNodeWithText("To the Moon and Back").assertExists()
                // A swipe along it is the phone's: to the left, the next song; to the right, the last.
                onNodeWithTag("player-bar").performTouchInput { swipeLeft() }
                waitForIdle()
                onNodeWithTag("player-bar").performTouchInput { swipeRight() }
                waitForIdle()
                assertEquals("glass $glass", listOf("next", "previous"), (state.player as FakePlayer).calls)
            }
        }
    }

    @Test
    fun `a song's cover address is its file again, a Windows path too`() {
        for (path in listOf("/music/a b/song.flac", "C:\\Music\\Ab-Cd\\01 - song.flac")) {
            val file = java.io.File(path)
            val track = NowPlaying("Song", "Artist", 1_000).asTrack(file)
            val address = track.coverUrl!!
            // Kept as it is by the shared models, not taken for a catalogue's picture.
            assertFalse(address, address.contains("tidal"))
            assertEquals(file.absoluteFile, tf.tryptify.desktop.player.coverFile(address))
        }
        assertEquals(null, NowPlaying("Song", "Artist", 1_000).asTrack(null).coverUrl)
    }

    @Test
    fun `a phone-wide window has the phone's glass tab bar`() = shell(480, 800, glass = true) { state ->
        val gap = ChromeGap.value
        val home = bounds("nav-Home")
        val library = bounds("nav-Library")
        val search = bounds("nav-Search")
        // The pill: Home to Library, side by side, of one height. Search is
        // the round button beside it, at the window's edge.
        for (tag in listOf("nav-Discover", "nav-Radio", "nav-Library")) {
            assertEquals(home.top, bounds(tag).top, 0.5f)
            assertEquals(home.width, bounds(tag).width, 0.5f)
        }
        assertEquals(TabsHeight.value, home.height, 0.5f)
        assertEquals(TabsHeight.value, search.width, 0.5f)
        assertEquals(TabsHeight.value, search.height, 0.5f)
        assertEquals(480f - gap, search.right, 0.5f)
        assertEquals(search.left - gap, library.right, 0.5f)
        assertEquals(gap, home.left, 0.5f)

        fun lit(): List<String> = Section.entries.filter { it.primary }.filter {
            onNodeWithTag("nav-${it.name}").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true
        }.map { it.name }
        assertEquals(listOf("Home"), lit())
        onNodeWithTag("nav-Library").performTouchInput { click() }
        waitForIdle()
        assertEquals(Section.Library, state.nav.current)
        assertEquals(listOf("Library"), lit())
        onNodeWithTag("nav-Search").performMouseInput { click() }
        waitForIdle()
        assertEquals(Section.Search, state.nav.current)
        assertEquals(listOf("Search"), lit())
        // Settings is in no tab: none is lit.
        onNodeWithTag("top-settings").performMouseInput { click() }
        waitForIdle()
        assertEquals(emptyList<String>(), lit())
    }

    @Test
    fun `without its glass the tab bar is flat, with Search in it`() = shell(480, 800) {
        // "Remove liquid glass": the phone's flat bar, five slots of one width.
        val tabs = bounds("bottom-tabs")
        val search = bounds("nav-Search")
        assertEquals(tabs.right, search.right + 8f, 0.5f)
        // Of one width to the pixel: the row's width is not always five whole pixels' worth.
        for (section in Section.entries.filter { it.primary }) {
            assertEquals(search.width, bounds("nav-${section.name}").width, 1f)
        }
    }

    @Test
    fun `a low window still shows every section and Settings`() {
        // 911x472: a 1366x768 laptop at 150 %, maximised.
        for ((w, h) in listOf(911 to 472, 1280 to 480, 1600 to 400)) {
            shell(w, h) {
                val nav = bounds("side-navigation")
                val bar = bounds("player-bar")
                assertEquals(bar.top - ChromeGap.value, nav.bottom, 0.5f)
                val settings = bounds("nav-Settings")
                assertTrue("Settings is cut off at $w x $h: $settings in $nav", settings.bottom <= nav.bottom && settings.height >= 40f)
                // Above it, the sections: all there, or scrolled to.
                for (section in Section.entries.filter { it.primary }) onNodeWithTag("nav-${section.name}").assertExists()
                assertTrue(bounds("nav-Home").bottom <= settings.top)
            }
        }
    }

    @Test
    fun `nothing is ever outside the window`() {
        val sizes = listOf(420 to 560, 480 to 800, 720 to 720, 911 to 472, 960 to 720, 1120 to 630, 1280 to 720, 1366 to 768, 1920 to 1080, 2560 to 1440, 3440 to 1440)
        for ((w, h) in sizes) {
            for (section in listOf(Section.Home, Section.Search, Section.Settings)) {
                shell(w, h) { state ->
                    state.nav.go(section)
                    waitForIdle()
                    val window = Rect(0f, 0f, w.toFloat(), h.toFloat())
                    for (tag in listOf("player-bar", "page-title", "bar-play", "nav-back", "nav-forward")) {
                        val b = bounds(tag)
                        assertTrue("$tag is outside a $w x $h window on $section: $b", window.contains(b.topLeft) && b.right <= w && b.bottom <= h)
                        assertTrue("$tag has no size at $w x $h", b.width > 0f && b.height > 0f)
                    }
                    // The page gets real room between the top bar and the player.
                    val page = bounds("player-bar").top - bounds("page-title").bottom
                    assertTrue("only $page of page at $w x $h", page >= 250f)
                }
            }
        }
    }

    @Test
    fun `the wide arrangement keeps a page of text to a readable width, centred`() = shell(2560, 1440) { state ->
        val card = bounds("not-ported")
        assertTrue("a line of text ${card.width} wide", card.width <= 900f)
        val pageLeft = ShellLayout.SIDEBAR_WIDTH_DP.toFloat()
        val pageCentre = (pageLeft + 2560f) / 2f
        assertEquals(pageCentre, card.center.x, 2f)
        // Settings uses the width instead: its list and its grid.
        state.nav.go(Section.Settings)
        waitForIdle()
        val first = bounds("theme-${desktopThemes.first().first}")
        val columns = desktopThemes.map { bounds("theme-${it.first}") }.count { it.top == first.top }
        assertTrue("only $columns themes across a 2560 window", columns >= 6)
    }

    // The mouse.

    @Test
    fun `a click on a section goes there, and Back and Forward walk the way`() = shell(1280, 720) { state ->
        assertEquals("Home", title())
        onNodeWithTag("nav-back").assertIsNotEnabled()
        onNodeWithTag("nav-forward").assertIsNotEnabled()
        onNodeWithTag("nav-Library").performMouseInput { click() }
        waitForIdle()
        assertEquals("Library", title())
        onNodeWithTag("nav-Settings").performMouseInput { click() }
        waitForIdle()
        assertEquals("Settings", title())
        onNodeWithTag("nav-back").assertIsEnabled().performMouseInput { click() }
        waitForIdle()
        assertEquals("Library", title())
        onNodeWithTag("nav-forward").assertIsEnabled().performMouseInput { click() }
        waitForIdle()
        assertEquals("Settings", title())
        assertEquals(Section.Settings, state.nav.current)
    }

    @Test
    fun `a section needs one click, not two`() = shell(1280, 720) { state ->
        // Rows of songs select on the first click and play on the second; a
        // section is not a row of songs.
        onNodeWithTag("nav-Radio").performMouseInput { click() }
        waitForIdle()
        assertEquals(Section.Radio, state.nav.current)
    }

    @Test
    fun `the player's buttons ask the player`() {
        val player = FakePlayer()
        shell(1280, 720, player = player) {
            onNodeWithTag("bar-play").performMouseInput { click() }
            onNodeWithTag("bar-next").performMouseInput { click() }
            onNodeWithTag("bar-previous").performMouseInput { click() }
            onNodeWithTag("bar-mute").performMouseInput { click() }
            waitForIdle()
            assertEquals(listOf("playPause", "next", "previous", "toggleMute"), player.calls)
        }
    }

    @Test
    fun `with nothing playing the transport is switched off and says so`() = shell(1280, 720, player = FakePlayer(song = null)) {
        for (tag in listOf("bar-play", "bar-next", "bar-previous")) onNodeWithTag(tag).assertIsNotEnabled()
        onNodeWithText("Not playing").assertExists()
        // The volume is still the listener's to set.
        onNodeWithTag("bar-mute").assertIsEnabled()
    }

    @Test
    fun `the seek bar jumps once, when the hand lets go`() {
        val player = FakePlayer(NowPlaying("Song", "Artist", 200_000), position = 0)
        shell(1280, 720, player = player) {
            val width = bounds("bar-seek").width
            fun at(fraction: Float) = Offset(8f + (width - 16f) * fraction, 16f)
            assertEquals(0, shownSeconds())
            onNodeWithTag("bar-seek").performMouseInput {
                moveTo(at(0.25f))
                press(MouseButton.Primary)
                moveTo(at(0.5f))
            }
            waitForIdle()
            // Dragging: the time under the hand is shown, the song has not moved.
            assertEquals(100f, shownSeconds().toFloat(), 1f)
            assertTrue("it seeked while the hand was still on the bar: ${player.calls}", player.calls.isEmpty())
            onNodeWithTag("bar-seek").performMouseInput {
                moveTo(at(0.75f))
                release(MouseButton.Primary)
            }
            waitForIdle()
            // One seek, to where the hand let go: to the pixel, which on a narrow bar is more than a hundredth.
            assertEquals(1, player.calls.size)
            val seek = Regex("seekTo\\((.*)\\)").matchEntire(player.calls.single())!!.groupValues[1].toFloat()
            assertEquals(0.75f, seek, 0.01f + 1.5f / (width - 16f))
            assertEquals(150f, shownSeconds().toFloat(), 2f)
        }
    }

    @Test
    fun `the wheel over the volume turns it, a notch a step`() {
        val player = FakePlayer()
        shell(1280, 720, player = player) {
            onNodeWithTag("bar-volume").performMouseInput {
                moveTo(center)
                scroll(-1f)
            }
            waitForIdle()
            assertEquals(0.55f, player.volume, 0.0001f)
            onNodeWithTag("bar-volume").performMouseInput {
                scroll(1f)
                scroll(1f)
            }
            waitForIdle()
            assertEquals(0.45f, player.volume, 0.0001f)
        }
    }

    @Test
    fun `the volume follows a drag at once`() {
        val player = FakePlayer()
        shell(1280, 720, player = player) {
            val width = bounds("bar-volume").width
            onNodeWithTag("bar-volume").performMouseInput {
                moveTo(Offset(8f + (width - 16f) * 0.9f, 16f))
                press(MouseButton.Primary)
            }
            waitForIdle()
            assertEquals(0.9f, player.volume, 0.02f)
            onNodeWithTag("bar-volume").performMouseInput { release(MouseButton.Primary) }
        }
    }

    // The keyboard.

    @Test
    fun `Ctrl and a number is a section`() = shell(1280, 720) { state ->
        assertTrue(key(state, Key.Four, ctrl = true))
        assertEquals("Library", title())
        key(state, Key.Two, ctrl = true)
        assertEquals("Discover", title())
        key(state, Key.Three, ctrl = true)
        assertEquals("Radio", title())
        key(state, Key.One, ctrl = true)
        assertEquals("Home", title())
        key(state, Key.Comma, ctrl = true)
        assertEquals("Settings", title())
        key(state, Key.DirectionLeft, alt = true)
        assertEquals("Home", title())
        key(state, Key.DirectionRight, alt = true)
        assertEquals("Settings", title())
    }

    @Test
    fun `the player's keys ask the player`() {
        val player = FakePlayer()
        shell(1280, 720, player = player) { state ->
            key(state, Key.Spacebar)
            key(state, Key.DirectionRight, ctrl = true)
            key(state, Key.DirectionLeft, ctrl = true)
            key(state, Key.DirectionRight, shift = true)
            key(state, Key.DirectionLeft, shift = true)
            key(state, Key.M, ctrl = true)
            assertEquals(listOf("playPause", "next", "previous", "seekBy(5000)", "seekBy(-5000)", "toggleMute"), player.calls)
            key(state, Key.DirectionUp, ctrl = true)
            assertEquals(0.55f, player.volume, 0.0001f)
            key(state, Key.DirectionDown, ctrl = true)
            key(state, Key.DirectionDown, ctrl = true)
            assertEquals(0.45f, player.volume, 0.0001f)
        }
    }

    @Test
    fun `Ctrl F goes to Search and puts the caret in the field`() {
        val player = FakePlayer()
        shell(1280, 720, player = player) { state ->
            key(state, Key.F, ctrl = true)
            assertEquals("Search", title())
            onNodeWithTag("search-field").assertIsFocused()
            assertTrue(state.input.typing)
            // Typing a song's name does not pause the song.
            onNodeWithTag("search-field").performTextInput("moon")
            onNodeWithTag("search-field").performKeyInput { pressKey(Key.Spacebar) }
            waitForIdle()
            assertTrue("typing reached the player: ${player.calls}", player.calls.isEmpty())
            // Escape hands the keyboard back, and then Space is play and pause.
            assertTrue(key(state, Key.Escape))
            assertFalse(state.input.typing)
            key(state, Key.Spacebar)
            assertEquals(listOf("playPause"), player.calls)
        }
    }

    @Test
    fun `the slash and Ctrl K search too, from anywhere`() = shell(1280, 720) { state ->
        state.nav.go(Section.Settings)
        waitForIdle()
        key(state, Key.Slash)
        assertEquals("Search", title())
        onNodeWithTag("search-field").assertIsFocused()
        key(state, Key.Escape)
        state.nav.go(Section.Home)
        waitForIdle()
        key(state, Key.K, ctrl = true)
        assertEquals("Search", title())
        onNodeWithTag("search-field").assertIsFocused()
        // Asked for again while already there, it takes the keyboard again.
        key(state, Key.Escape)
        key(state, Key.F, ctrl = true)
        onNodeWithTag("search-field").assertIsFocused()
    }

    @Test
    fun `F1 shows the shortcuts, and every command is listed with a key`() = shell(1280, 720) { state ->
        key(state, Key.F1)
        assertEquals("Settings", title())
        assertEquals(SettingsCategory.Shortcuts, state.settingsCategory)
        for (command in Command.entries) onNodeWithTag("shortcut-${command.name}").assertExists()
        onNodeWithText("Ctrl+→").assertExists()
        onNodeWithText("Space").assertExists()
    }

    @Test
    fun `F11 and Alt Enter go full screen and Escape comes back`() = shell(1280, 720) { state ->
        key(state, Key.F11)
        assertTrue(state.fullScreen)
        assertTrue(key(state, Key.Escape))
        assertFalse(state.fullScreen)
        key(state, Key.Enter, alt = true)
        assertTrue(state.fullScreen)
        key(state, Key.F11)
        assertFalse(state.fullScreen)
        // With nothing to back out of, Escape is not the shell's.
        assertFalse(key(state, Key.Escape))
        onNodeWithTag("bar-fullscreen").performMouseInput { click() }
        waitForIdle()
        assertTrue(state.fullScreen)
    }

    @Test
    fun `Tab walks the controls and shows where it is`() = shell(1280, 720) { state ->
        onNodeWithTag("nav-Home").performMouseInput { click() }
        waitForIdle()
        assertFalse(state.input.keyboardFocus)
        onNodeWithTag("nav-Home").performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertTrue(state.input.keyboardFocus)
        onNodeWithTag("nav-Discover").assertIsFocused()
        // Enter goes there; the song does not pause.
        onNodeWithTag("nav-Discover").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("Discover", title())
        onNodeWithTag("nav-Discover").performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        onNodeWithTag("nav-Radio").assertIsFocused()
        onNodeWithTag("nav-Radio").performKeyInput { pressKey(Key.Spacebar) }
        waitForIdle()
        assertEquals("Radio", title())
        assertTrue((state.player as FakePlayer).calls.isEmpty())
    }

    // The panel.

    @Test
    fun `the queue button opens the panel beside the page where there is room`() = shell(1920, 1080) { state ->
        onNodeWithTag("side-panel").assertDoesNotExist()
        val before = bounds("page-title").right
        onNodeWithTag("bar-queue").performMouseInput { click() }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        assertTrue(state.panelOpen)
        val panel = bounds("side-panel")
        assertEquals(1920f - ChromeGap.value, panel.right, 0.5f)
        assertEquals(360f - ChromeGap.value, panel.width, 0.5f)
        // The page gave up that width; nothing is under the panel.
        assertEquals(before - 360f, bounds("page-title").right, 1f)
        onNodeWithTag("panel-title").assertTextEquals("To the Moon and Back")
        onNodeWithTag("panel-close").performMouseInput { click() }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        assertFalse(state.panelOpen)
        onNodeWithTag("side-panel").assertDoesNotExist()
    }

    @Test
    fun `where there is no room the panel covers the page, and Escape closes it`() = shell(1280, 720) { state ->
        val before = bounds("page-title").right
        onNodeWithTag("bar-queue").performMouseInput { click() }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        val panel = bounds("side-panel")
        assertEquals(1280f - ChromeGap.value, panel.right, 0.5f)
        assertEquals(before, bounds("page-title").right, 0.5f)
        assertTrue(key(state, Key.Escape))
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        onNodeWithTag("side-panel").assertDoesNotExist()
        // Open again, then a click beside it closes it.
        state.panelOpen = true
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        onNodeWithTag("panel-scrim").performMouseInput { click(Offset(400f, 300f)) }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        assertFalse(state.panelOpen)
    }

    // Settings.

    @Test
    fun `choosing a theme changes it and remembers it`() {
        val settings = DesktopSettings.inMemory()
        shell(1280, 720, settings = settings) { state ->
            state.nav.go(Section.Settings)
            waitForIdle()
            for ((key, _) in desktopThemes) onNodeWithTag("theme-$key").assertExists()
            assertEquals(DEFAULT_THEME, state.themeKey)
            onNodeWithTag("theme-ocean").performMouseInput { click() }
            waitForIdle()
            assertEquals("ocean", state.themeKey)
            assertEquals("ocean", settings.theme)
            // A finger chooses one as well.
            onNodeWithTag("theme-nord").performTouchInput { click() }
            waitForIdle()
            assertEquals("nord", settings.theme)
        }
    }

    @Test
    fun `Settings' pages are a click apart`() = shell(1280, 720) { state ->
        state.nav.go(Section.Settings)
        waitForIdle()
        onNodeWithTag("settings-Input").performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("touch-pad").assertExists()
        onNodeWithTag("touch-status").assertExists()
        onNodeWithTag("settings-About").performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("version-line").assertExists()
        onNodeWithTag("settings-Shortcuts").performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("shortcut-PlayPause").assertExists()
    }

    // The search bar: the phone's own, shared.

    @Test
    fun `the search bar is a pane as wide as the column under it, and the page starts below it`() {
        for ((w, h) in listOf(1280 to 720, 960 to 720, 480 to 800)) {
            shell(w, h) { state ->
                state.nav.go(Section.Search)
                waitForIdle()
                val field = bounds("search-field")
                // The card's name is on what it holds, 24 inside its edge.
                val card = bounds("not-ported").inflate(24f)
                // Before the field: the pane's margin (12), the magnifier (20) and its gap (10). After it: the margin.
                assertEquals("the pane's left edge at $w: field $field, card $card", card.left, field.left - 42f, 1.5f)
                assertEquals("the pane's right edge at $w: field $field, card $card", card.right, field.right + 12f, 1.5f)
                assertTrue("the page starts under the bar at $w: field $field, card $card", card.top >= field.bottom)
                assertTrue("and close under it at $w: field $field, card $card", card.top - field.bottom < 40f)
                // Under the frame's header, not behind it.
                assertTrue("the bar is under the header at $w", field.top >= bounds("page-title").bottom)
            }
        }
    }

    @Test
    fun `the page is under the search bar from its first frames, not sliding out from behind it`() = shell(1280, 720) { state ->
        // From a page with no such card: the page being left is still drawn while this one fades in.
        state.nav.go(Section.Settings)
        waitForIdle()
        mainClock.autoAdvance = false
        state.nav.go(Section.Search)
        repeat(4) { mainClock.advanceTimeByFrame() }
        val field = bounds("search-field")
        val card = bounds("not-ported").inflate(24f)
        assertTrue("the first row is behind the bar: field $field, card $card", card.top >= field.bottom)
    }

    @Test
    fun `the field and its button are the size of a finger, and the button clears`() = shell(480, 800) { state ->
        state.nav.go(Section.Search)
        waitForIdle()
        val resting = bounds("search-field")
        assertTrue("the field is a strip of ${resting.height} px", resting.height >= 40f)
        onNodeWithContentDescription("Clear").assertDoesNotExist()
        // A finger on the glass above the words takes the caret there.
        onNodeWithTag("search-field").performTouchInput { click(Offset(width / 2f, 3f)) }
        waitForIdle()
        onNodeWithTag("search-field").assertIsFocused()
        onNodeWithTag("search-field").performTextInput("moon")
        waitForIdle()
        val clear = onNodeWithContentDescription("Clear").fetchSemanticsNode()
        assertTrue("the clear button is ${clear.size}", clear.size.width >= 40 && clear.size.height >= 40)
        // The field is as tall as the row its button makes: no dead strip above or below it.
        assertEquals(clear.size.height.toFloat(), bounds("search-field").height, 0.5f)
        val small = onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { it.size.width < 40 || it.size.height < 40 }
        assertTrue("too small for a finger while typing: ${small.map { it.size }}", small.isEmpty())
        onNodeWithContentDescription("Clear").performTouchInput { click() }
        waitForIdle()
        assertEquals("", onNodeWithTag("search-field").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        onNodeWithContentDescription("Clear").assertDoesNotExist()
    }

    // A finger.

    @Test
    fun `everything a finger can press is big enough to press`() {
        // Windows' own guidance for touch: 40 by 40 at least.
        val sizes = listOf(480 to 800, 960 to 720, 1280 to 720)
        for ((w, h) in sizes) {
            for (section in Section.entries) {
                shell(w, h) { state ->
                    state.nav.go(section)
                    waitForIdle()
                    val small = onAllNodes(hasClickAction()).fetchSemanticsNodes().filter {
                        it.size.width < 40 || it.size.height < 40
                    }.map {
                        "${it.config.getOrNull(SemanticsProperties.TestTag) ?: it.config.getOrNull(SemanticsProperties.ContentDescription)} ${it.size}"
                    }
                    assertTrue("too small for a finger at $w x $h on $section: $small", small.isEmpty())
                }
            }
        }
    }

    @Test
    fun `a tap on a tab goes there`() = shell(480, 800) { state ->
        onNodeWithTag("nav-Library").performTouchInput { click() }
        waitForIdle()
        assertEquals(Section.Library, state.nav.current)
        onNodeWithTag("top-settings").performTouchInput { click() }
        waitForIdle()
        assertEquals(Section.Settings, state.nav.current)
        onNodeWithTag("bar-play").performTouchInput { click() }
        waitForIdle()
        assertEquals(listOf("playPause"), (state.player as FakePlayer).calls)
    }

    // Eight languages.

    @Test
    fun `no name in the navigation is cut short, in any language`() {
        val hasText = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        val cut = ArrayList<String>()
        for (language in StringTable.FOLDERS.keys) {
            for ((w, h, region) in listOf(
                Triple(1280, 720, "side-navigation"),
                Triple(960, 720, "side-navigation"),
                Triple(480, 800, "bottom-tabs"),
                Triple(420, 800, "bottom-tabs"),
            )) {
                shell(w, h, language = language) {
                    val texts = onAllNodes(hasText and hasAnyAncestor(hasTestTag(region)), useUnmergedTree = true)
                    for (node in texts.fetchSemanticsNodes()) {
                        val results = ArrayList<TextLayoutResult>()
                        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
                        val result = results.firstOrNull() ?: continue
                        // Too wide for its one line at its own size (cut with an
                        // ellipsis, or clipped). A name in the navigation then
                        // shrinks to fit (TextAutoSize, clipped: an ellipsis never
                        // overflows, so a label ending in one never shrank), and the
                        // semantics lay it out at its full size, never the size
                        // drawn; so it is cut only if it is still too wide at the
                        // smallest a label may shrink to.
                        if (!result.multiParagraph.didExceedMaxLines && !result.didOverflowWidth) continue
                        val input = result.layoutInput
                        val smallest = TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection)
                            .measure(input.text, input.style.copy(fontSize = MIN_TAB_LABEL_SP.sp), maxLines = 1, softWrap = false)
                        if (smallest.size.width > node.size.width) {
                            cut += "$language ${w}x$h: ${node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text}"
                        }
                    }
                }
            }
        }
        assertTrue("cut short: $cut", cut.isEmpty())
    }

    @Test
    fun `every language draws at every arrangement`() {
        for (language in StringTable.FOLDERS.keys) {
            for ((w, h) in listOf(1280 to 720, 960 to 720, 480 to 800)) {
                for (section in listOf(Section.Home, Section.Settings)) {
                    shell(w, h, language = language) { state ->
                        state.nav.go(section)
                        waitForIdle()
                        assertEquals(StringTable.load(language)[section.labelKey], title())
                    }
                }
            }
        }
    }
}
