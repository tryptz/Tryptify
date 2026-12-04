package tf.tryptify.desktop.shell

import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import org.junit.Assume.assumeTrue
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.domain.model.VisualizerTag
import tf.monochrome.android.visualizer.InstalledProjectMAssets
import tf.tryptify.desktop.touch.NativeLibraries
import tf.tryptify.desktop.visualizer.GlStage
import tf.tryptify.desktop.visualizer.MilkDropEngine
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tf.monochrome.android.ui.player.AlbumColors
import tf.tryptify.desktop.audio.AudioOutput
import tf.tryptify.desktop.audio.FilePlayer
import tf.tryptify.desktop.audio.SilentOutput
import tf.tryptify.desktop.player.CoverColors
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Playing the listener's files, as the window shows it: opening them, the
 * list, the bar, the song's own page with the 3D spectrogram. No sound
 * device: the song runs on a clock the test moves ([SilentOutput]).
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class PlayingFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private val clock = AtomicLong(0L)
    private var player: FilePlayer? = null

    @After
    fun close() {
        player?.close()
    }

    private fun fixture(name: String, into: String = name): File {
        val out = File(folder.root, into)
        javaClass.getResourceAsStream("/audio/$name")!!.use { input -> out.outputStream().use { input.copyTo(it) } }
        return out
    }

    private fun shell(
        width: Int = 1280,
        height: Int = 720,
        output: AudioOutput = SilentOutput { clock.get() },
        milkdrop: MilkDropEngine? = null,
        block: DesktopComposeUiTest.(ShellState, FilePlayer) -> Unit,
    ) = runDesktopComposeUiTest(width, height) {
        val settings = DesktopSettings.inMemory().apply { removeGlass = true }
        val files = FilePlayer(outputs = { rate -> output.also { it.open(rate) } }).also { player = it }
        val state = ShellState(files, settings, milkdrop = milkdrop)
        setContent {
            CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
            }
        }
        waitForIdle()
        block(state, files)
    }

    private fun DesktopComposeUiTest.key(state: ShellState, key: Key, ctrl: Boolean = false) {
        state.input.onPreviewKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl))
        state.input.onPreviewKeyEvent(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl))
        waitForIdle()
    }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.first().text

    private fun DesktopComposeUiTest.shows(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The song's clock, moved a little at a time until [done]: the player sees a command when the device takes its next block. */
    private fun DesktopComposeUiTest.run(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            if (System.nanoTime() > end) throw AssertionError("waited 10 s for: $what")
            clock.addAndGet(2_000_000L)
            Thread.sleep(2)
            waitForIdle()
        }
    }

    @Test
    fun `Ctrl+O asks for files and plays them, and the bar and the list name them by their tags`() = shell { state, files ->
        val song = fixture("song.flac")
        val other = fixture("chirp.flac")
        var asked = 0
        state.pickFiles = {
            asked++
            listOf(song, other)
        }
        // Nothing yet: the page says how to start.
        state.nav.go(Section.Library)
        waitForIdle()
        assertTrue(shows("files-hint"))
        assertFalse(shows("track-1"))

        key(state, Key.O, ctrl = true)
        assertEquals(1, asked)
        run("the tags to be read") { files.queue.firstOrNull()?.title == "Sheet of Water" }
        assertTrue(files.playing)
        assertEquals("Sheet of Water", files.nowPlaying?.title)
        assertEquals("The Testers", files.nowPlaying?.artist)
        assertFalse(shows("files-hint"))
        assertTrue(shows("track-1"))
        assertTrue(shows("track-2"))
        // The bar shows its cover, and the place moves with the song.
        run("the cover") { shows("bar-cover") }
        clock.addAndGet(2_000_000_000L)
        run("two seconds in") { abs(files.positionMillis - 2_000L) < 400L }
        // No sound device in a test, and the window says so instead of playing to nobody without a word.
        // Waited for: the player says it from its own thread, and the window hears it at its next frame.
        try {
            run("the window to say there is no sound device") { shows("no-sound-device") }
        } catch (e: AssertionError) {
            throw AssertionError(
                "${e.message}: audible=${files.audible} index=${files.index} queue=${files.queue.size} playing=${files.playing} " +
                    "at=${files.positionMillis} page=${state.nav.current} hint=${shows("files-hint")} row=${shows("track-1")} " +
                    "unplayable=${files.unplayable?.title}",
            )
        }
    }

    @Test
    fun `a click selects a row and a double click plays it, and a finger's tap plays at once`() = shell { state, files ->
        files.open(listOf(fixture("song.flac"), fixture("chirp.flac"), fixture("chirp.mp3")), play = false)
        state.nav.go(Section.Library)
        waitForIdle()
        run("the first to load") { files.durationMillis > 0 }
        assertEquals(0, files.index)

        onNodeWithTag("track-2").performMouseInput { click() }
        waitForIdle()
        assertEquals("one click does not play", 0, files.index)
        assertFalse(files.playing)

        onNodeWithTag("track-2").performMouseInput {
            // Long after that click: these two are a double click of their own.
            advanceEventTime(2_000)
            doubleClick()
        }
        waitForIdle()
        assertEquals(1, files.index)
        assertTrue(files.playing)

        onNodeWithTag("track-3").performTouchInput { click() }
        waitForIdle()
        assertEquals(2, files.index)
        run("the MP3 to load") { files.durationMillis in 2_000L..2_100L }
    }

    // A row's menu: the phone's overlay, at the pointer.

    @Test
    fun `the right button opens a row's menu in the window's glass, at the pointer, and choosing from it plays`() = shell { state, files ->
        files.open(listOf(fixture("song.flac"), fixture("chirp.flac"), fixture("chirp.mp3")), play = false)
        state.nav.go(Section.Library)
        waitForIdle()
        run("the first to load") { files.durationMillis > 0 }

        val row = onNodeWithTag("track-2").fetchSemanticsNode().boundsInRoot
        onNodeWithTag("track-2").performMouseInput { rightClick(Offset(40f, 10f)) }
        waitForIdle()
        assertTrue("the overlay is not showing a menu", state.overlayBack.open)
        val menu = onNodeWithTag("glass-menu").fetchSemanticsNode().boundsInRoot
        // The pane's corner is at the pointer; the menu's rows start inside its margins.
        assertTrue("the menu is not at the pointer: row $row, menu $menu", menu.left - (row.left + 40f) in 0f..40f && menu.top - (row.top + 10f) in 0f..40f)
        val item = onNodeWithTag("glass-menu-item-0").fetchSemanticsNode()
        assertTrue("a menu row is ${item.size}, too small for a finger", item.size.height >= 40 && item.size.width >= 40)
        assertEquals("nothing played yet", 0, files.index)
        assertFalse(files.playing)

        onNodeWithTag("glass-menu-item-0").performMouseInput { click() }
        waitForIdle()
        assertEquals(1, files.index)
        assertTrue(files.playing)
        assertFalse("the menu stayed open", state.overlayBack.open)
    }

    @Test
    fun `Escape closes the menu before anything else, a press beside it closes it too, and the keyboard chooses`() = shell(1280, 720) { state, files ->
        files.open(listOf(fixture("song.flac"), fixture("chirp.flac")), play = false)
        state.nav.go(Section.Library)
        waitForIdle()
        run("the first to load") { files.durationMillis > 0 }
        state.panelOpen = true
        waitForIdle()
        // The panel covers the page here, and its queue lists the same songs
        // under the same names: its rows are the second of each.
        onAllNodesWithTag("track-2")[1].performMouseInput { rightClick() }
        waitForIdle()
        assertTrue("no menu over the panel's row", state.overlayBack.open)
        key(state, Key.Escape)
        assertFalse("Escape left the menu open", state.overlayBack.open)
        assertTrue("Escape closed the panel with the menu", state.panelOpen)
        key(state, Key.Escape)
        assertFalse("the second Escape is the panel's", state.panelOpen)
        fun track(number: Int) = onNodeWithTag("track-$number")

        // A press on the window beside the menu closes it and does nothing else.
        track(2).performMouseInput { rightClick() }
        waitForIdle()
        assertTrue(state.overlayBack.open)
        track(1).performMouseInput { click() }
        waitForIdle()
        assertFalse("a press beside the menu left it open", state.overlayBack.open)
        assertEquals(0, files.index)
        assertFalse(files.playing)

        // The Menu key opens it on the row, and Enter takes its first row.
        track(2).requestFocus()
        track(2).performKeyInput { pressKey(Key.Menu) }
        waitForIdle()
        assertTrue(state.overlayBack.open)
        onNodeWithTag("glass-menu-item-0").assertIsFocused()
        onNodeWithTag("glass-menu-item-0").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertFalse(state.overlayBack.open)
        assertEquals(1, files.index)
        // The keyboard is back on the row it left.
        track(2).assertIsFocused()
    }

    @Test
    fun `a menu opened at the window's edge stays inside the window`() = shell(480, 800) { state, files ->
        files.open(List(3) { fixture("chirp.flac", "song-$it.flac") }, play = false)
        state.nav.go(Section.Library)
        waitForIdle()
        run("the first to load") { files.durationMillis > 0 }
        val row = onNodeWithTag("track-1").fetchSemanticsNode()
        onNodeWithTag("track-1").performMouseInput { rightClick(Offset(row.size.width - 4f, 6f)) }
        waitForIdle()
        val menu = onNodeWithTag("glass-menu").fetchSemanticsNode().boundsInRoot
        assertTrue("the menu runs off the window: $menu", menu.left >= 0f && menu.right <= 480f && menu.top >= 0f && menu.bottom <= 800f)
    }

    @Test
    fun `the song in the bar opens its page, with the water under it, and the same key leaves`() = shell(960, 540) { state, files ->
        files.open(listOf(fixture("song.flac")))
        run("the tags") { files.nowPlaying?.title == "Sheet of Water" }
        // The water never stops moving, so the test moves the frames itself from here.
        mainClock.autoAdvance = false
        onNodeWithTag("bar-song").performMouseInput { click() }
        mainClock.advanceTimeBy(200)
        assertEquals(Section.NowPlaying, state.nav.current)
        assertEquals("Now playing", text("page-title"))
        assertEquals("Sheet of Water", text("stage-title"))
        assertTrue(shows("stage-spectrogram"))
        // The water runs the width of the window, under the navigation and the bar.
        val water = onNodeWithTag("stage-spectrogram").fetchSemanticsNode().boundsInRoot
        assertEquals(0f, water.left, 0.5f)
        assertEquals(960f, water.right, 0.5f)
        assertEquals(540f, water.bottom, 0.5f)
        // And the song stands clear of the frame.
        val title = onNodeWithTag("stage-title", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val nav = onNodeWithTag("side-navigation").fetchSemanticsNode().boundsInRoot
        assertTrue("the title starts at ${title.left}, the navigation ends at ${nav.right}", title.left > nav.right)

        // While it is looked at, the player makes spectra for it.
        val end = System.nanoTime() + 10_000_000_000L
        while (files.feed.count == 0L) {
            assertTrue("no spectra in 10 s", System.nanoTime() < end)
            clock.addAndGet(5_000_000L)
            Thread.sleep(2)
        }

        state.run(Command.NowPlaying)
        mainClock.advanceTimeBy(200)
        assertEquals(Section.Home, state.nav.current)
        assertFalse(shows("stage-spectrogram"))
    }

    @Test
    fun `a song with words shows them on its page, and one without shows none`() = shell(960, 540) { state, files ->
        val song = fixture("song.flac")
        File(folder.root, "song.lrc").writeText(words)
        files.open(listOf(song, fixture("chirp.flac")), play = false)
        mainClock.autoAdvance = false
        state.nav.go(Section.NowPlaying)
        val end = System.nanoTime() + 20_000_000_000L
        while (!shows("stage-lyrics")) {
            assertTrue("no words in 20 s", System.nanoTime() < end)
            mainClock.advanceTimeBy(50)
            Thread.sleep(5)
        }
        // The words stand beside the song, clear of the frame.
        val lyrics = onNodeWithTag("stage-lyrics").fetchSemanticsNode().boundsInRoot
        val title = onNodeWithTag("stage-title", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("the words start at ${lyrics.left}, the title at ${title.left}", lyrics.left > title.left)
        assertTrue("the words run to ${lyrics.right} of 960", lyrics.right <= 960f)

        // The next song has none: no "no lyrics" notice over the water, nothing.
        files.playAt(1, play = false)
        val gone = System.nanoTime() + 20_000_000_000L
        while (shows("stage-lyrics") || text("stage-title") != "chirp") {
            assertTrue("the words stayed 20 s", System.nanoTime() < gone)
            mainClock.advanceTimeBy(50)
            Thread.sleep(5)
        }
        assertTrue(shows("stage-spectrogram"))
    }

    @Test
    fun `the song's page offers MilkDrop beside the water, keeps the choice, and says why where it cannot draw`() {
        // An engine in a build with no presets: what the page says is the engine's own word.
        val engine = MilkDropEngine(null, { throw IllegalStateException("the presets are not in this build") })
        try {
            shell(960, 540, milkdrop = engine) { state, files ->
                files.open(listOf(fixture("song.flac")), play = false)
                mainClock.autoAdvance = false
                state.nav.go(Section.NowPlaying)
                mainClock.advanceTimeBy(200)
                assertEquals(StageView.Water, state.stageView)
                assertTrue(shows("stage-spectrogram"))
                assertTrue(shows("stage-view-water") && shows("stage-view-milkdrop"))
                assertFalse(shows("stage-milkdrop"))

                onNodeWithTag("stage-view-milkdrop").requestFocus()
                onNodeWithTag("stage-view-milkdrop").performKeyInput { pressKey(Key.Enter) }
                val end = System.nanoTime() + 20_000_000_000L
                while (!shows("stage-milkdrop-status") || engine.status !is MilkDropEngine.Status.Unavailable) {
                    assertTrue("MilkDrop said nothing in 20 s: ${engine.status}", System.nanoTime() < end)
                    mainClock.advanceTimeBy(50)
                    Thread.sleep(5)
                }
                mainClock.advanceTimeBy(50)
                assertEquals(StageView.MilkDrop, state.stageView)
                assertEquals(StageView.MilkDrop, state.settings.stageView)
                assertTrue(shows("stage-milkdrop"))
                assertFalse("the water is still drawn under MilkDrop", shows("stage-spectrogram"))
                assertEquals("MilkDrop cannot draw on this PC: the presets are not in this build", text("stage-milkdrop-status"))
                // Nothing to step through while nothing draws.
                assertFalse(shows("stage-milkdrop-next"))

                // And back to the water.
                onNodeWithTag("stage-view-water").requestFocus()
                onNodeWithTag("stage-view-water").performKeyInput { pressKey(Key.Enter) }
                mainClock.advanceTimeBy(100)
                assertTrue(shows("stage-spectrogram"))
                assertFalse(shows("stage-milkdrop"))
                assertEquals(StageView.Water, state.settings.stageView)
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun `a window with no MilkDrop offers none`() = shell(960, 540) { state, files ->
        files.open(listOf(fixture("song.flac")), play = false)
        mainClock.autoAdvance = false
        state.nav.go(Section.NowPlaying)
        mainClock.advanceTimeBy(200)
        assertTrue(shows("stage-spectrogram"))
        assertFalse(shows("stage-view-milkdrop"))
    }

    @Test
    fun `Ctrl+P is the way to the song's page and back`() = shell { state, _ ->
        key(state, Key.P, ctrl = true)
        assertEquals(Section.NowPlaying, state.nav.current)
        key(state, Key.P, ctrl = true)
        assertEquals(Section.Home, state.nav.current)
    }

    @Test
    fun `with nothing open the song's page says how to start, and its button asks for files`() = shell { state, files ->
        var asked = 0
        state.pickFiles = {
            asked++
            emptyList()
        }
        state.nav.go(Section.NowPlaying)
        mainClock.advanceTimeBy(400)
        waitForIdle()
        assertTrue(shows("files-hint"))
        assertFalse(shows("stage-spectrogram"))
        onNodeWithTag("open-files").performMouseInput { click() }
        waitForIdle()
        assertEquals(1, asked)
        // The dialog was closed without a choice: nothing changes.
        assertEquals(-1, files.index)
    }

    @Test
    fun `a file that cannot be played is named, and the one after it plays`() = shell { state, files ->
        val broken = File(folder.root, "1 broken.flac").apply { writeText("not a flac") }
        val good = fixture("chirp.flac", into = "2 good.flac")
        state.nav.go(Section.Library)
        files.open(listOf(broken, good))
        run("the second to be loaded") { files.index == 1 && files.durationMillis == 1_500L }
        assertEquals("1 broken.flac could not be played.", text("file-unplayable"))
        // Picking a song is a fresh start: the notice goes.
        onNodeWithTag("track-2").performMouseInput { doubleClick() }
        waitForIdle()
        assertFalse(shows("file-unplayable"))
    }

    @Test
    fun `the panel beside the page shows the cover and what comes next`() = shell(1920, 1080) { state, files ->
        files.open(listOf(fixture("song.flac"), fixture("chirp.flac"), fixture("chirp.mp3")))
        state.panelOpen = true
        waitForIdle()
        run("the cover in the panel") { shows("panel-cover") }
        assertEquals("Sheet of Water", text("panel-title"))
        assertTrue(shows("panel-queue"))
        // The two that follow, by their place in the queue.
        assertTrue(shows("track-2"))
        assertTrue(shows("track-3"))
        assertFalse(shows("track-1"))
        // A window this size takes this machine over half a second a frame
        // to draw: a double click timed by the wall clock was two clicks
        // here. It is timed by the pointer's own clock (ActionSurface).
        onNodeWithTag("track-3").performMouseInput { doubleClick() }
        waitForIdle()
        assertEquals(2, files.index)
        // The last song: nothing comes next.
        assertFalse(shows("panel-queue"))
    }

    @Test
    fun `files dragged in from Explorer are files, and dragged text is not`() {
        val a = File(folder.root, "a.flac")
        val dragged = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
            override fun getTransferData(flavor: DataFlavor): Any = listOf(a, "not a file")
        }
        assertEquals(listOf(a), DroppedFiles.of(dragged))
        assertTrue(DroppedFiles.holdsFiles(dragged))
        val text = StringSelection("https://example.com/a.flac")
        assertFalse(DroppedFiles.holdsFiles(text))
        assertEquals(emptyList<File>(), DroppedFiles.of(text))
    }

    @Test
    fun `dropped files join the queue, and the first plays when nothing was`() = shell { state, files ->
        state.addFiles(listOf(fixture("chirp.flac")))
        run("the dropped file to play") { files.index == 0 && files.playing && files.durationMillis == 1_500L }
        state.addFiles(listOf(fixture("chirp.mp3"), fixture("chirp.flac")))
        assertEquals(listOf("chirp.flac", "chirp.mp3"), files.queue.map { it.file.name })
        assertEquals(0, files.index)
    }

    @Test
    fun `a cover's two colours are what most of it is and its most vivid one`() {
        // Grey, with a red corner a tenth of it.
        val pixels = IntArray(48 * 48) { i -> if (i % 48 < 15 && i / 48 < 15) 0xFFE02020.toInt() else 0xFF707478.toInt() }
        val colors: AlbumColors = CoverColors.of(pixels)
        assertEquals(Color(0xFF707478), colors.dominant)
        assertEquals(Color(0xFFE02020), colors.vibrant)
        // Nothing vivid in it: the one colour, twice.
        val grey = CoverColors.of(IntArray(100) { 0xFF404040.toInt() })
        assertEquals(grey.dominant, grey.vibrant)
        // The test song's cover: a deep blue with a warm sun.
        val bytes = tf.tryptify.desktop.audio.TrackTags.cover(fixture("song.flac"))
        assertNotNull(bytes)
        val cover = CoverColors.of(Image.makeFromEncoded(bytes!!))
        assertTrue("dominant ${cover.dominant}", cover.dominant.blue > cover.dominant.red * 2)
        assertTrue("vibrant ${cover.vibrant}", cover.vibrant.red > cover.vibrant.blue * 2)
    }

    private val words = """
        [ar:The Testers]
        [00:00.30]A sheet of water under glass
        [00:01.50]The song is drawn as it is heard
        [00:02.90]And every word is light on it
        [00:04.40]Until the last one fades
    """.trimIndent()

    @Test
    fun `the song's page with its words, drawn while it plays`() {
        val song = fixture("song.flac")
        File(folder.root, "song.lrc").writeText(words)
        val out = SilentOutput { clock.get() }
        val files = FilePlayer(outputs = { rate -> out.also { it.open(rate) } }).also { player = it }
        val state = ShellState(files, DesktopSettings.inMemory().apply { removeGlass = true })
        state.nav.go(Section.NowPlaying)
        files.open(listOf(song))
        state.changeSpectrogram(state.spectrogram.copy(secondsAcross = 2f), keep = false)
        val scene = ImageComposeScene(1280, 720, Density(1f), coroutineContext = SceneThread()) {
            CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
            }
        }
        try {
            var image: Image? = null
            val started = System.nanoTime()
            // Two seconds of the song: the second line is being sung.
            for (frame in 0 until 60) {
                clock.addAndGet(33_333_333L)
                val want = minOf(out.played + 3_200L - FilePlayer.BLOCK, 32_000L * 6 - 1)
                val end = System.nanoTime() + 2_000_000_000L
                while (out.written < want && System.nanoTime() < end) Thread.sleep(1)
                if (frame == 57) state.chooseRemoveGlass(false)
                image = scene.render(frame * 33_333_333L)
            }
            println("the page with its words: ${(System.nanoTime() - started) / 60_000_000} ms a frame")
            val file = ShellPictures.save(image!!, "1280x720-now-playing-lyrics")
            assertTrue(file.length() > 20_000)
            assertTrue("the song was ${files.positionMillis} ms in", files.positionMillis in 1_500L..2_400L)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `the song's page with MilkDrop behind it, drawn while it plays`() {
        val presets = System.getProperty("tryptify.presets.dir")?.let(::File)?.takeIf { it.isDirectory }
        var can = false
        if (NativeLibraries.loadVisualizer().isSuccess) Thread { can = GlStage.open(16, 16).map { it.close() }.isSuccess }.apply { start(); join() }
        assumeTrue("MilkDrop cannot draw here", can && presets != null)

        // A few of the phone's presets, laid out as the installer leaves them.
        val root = folder.newFolder("projectm")
        val into = File(root, "presets").apply { mkdirs() }
        val all = presets!!.walkTopDown().filter { it.extension == "milk" }.sortedBy { it.path }.toList()
        // In their own folders, with a catalogue of them as the installer writes one: the browser's library.
        val listed = (0 until 3).map { i ->
            val from = all[i * (all.size / 3) + all.size / 9]
            val place = from.relativeTo(presets).invariantSeparatorsPath
            from.copyTo(File(into, place))
            VisualizerPreset(
                id = "preset:" + place.removeSuffix(".milk").lowercase(),
                displayName = from.nameWithoutExtension,
                filePath = "presets/$place",
                tags = place.split('/').dropLast(1).map { VisualizerTag(it.lowercase(), it) },
            )
        }
        val given = InstalledProjectMAssets(root, into, File(root, "textures").apply { mkdirs() }, File(root, "catalog.json"), "test")
        given.catalogFile.writeText(Json.encodeToString(listed))

        val song = fixture("song.flac")
        // The song's own time here, not a made-up clock: MilkDrop runs on a thread of its own and hears as it draws.
        val began = System.nanoTime()
        val out = SilentOutput { System.nanoTime() - began }
        val files = FilePlayer(outputs = { rate -> out.also { it.open(rate) } }).also { player = it }
        val engine = MilkDropEngine(files, { given })
        val settings = DesktopSettings.inMemory().apply { removeGlass = true }
        val state = ShellState(files, settings, milkdrop = engine)
        state.chooseStageView(StageView.MilkDrop)
        state.nav.go(Section.NowPlaying)
        files.open(listOf(song))
        val scene = ImageComposeScene(1280, 720, Density(1f), coroutineContext = SceneThread()) {
            CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
            }
        }
        try {
            var image: Image = scene.render(0)
            val start = System.nanoTime()
            // Until MilkDrop has drawn for a while: its pictures come from its own thread, as fast as it makes them.
            // How far the song got while it drew. Asked along the way, not at the end: on a machine that
            // draws MilkDrop in software (the build machine: ninety pictures took longer than the song's
            // six seconds there, in the run for c0f57820) the song is over by then and back at its start.
            var heard = 0L
            while (engine.frame < 90) {
                assertTrue("MilkDrop drew ${engine.frame} pictures in 40 s: ${engine.status}", System.nanoTime() - start < 40_000_000_000L)
                image = scene.render(System.nanoTime() - start)
                heard = maxOf(heard, files.positionMillis)
                Thread.sleep(10)
            }
            assertTrue("it is ${engine.status}", engine.status is MilkDropEngine.Status.Running)
            assertTrue("it heard nothing of the song: $heard ms in at most", heard > 200L)
            // The glass for the last frames only, as for the water.
            state.chooseRemoveGlass(false)
            repeat(3) { image = scene.render(System.nanoTime() - start) }
            val file = ShellPictures.save(image, "1280x720-now-playing-milkdrop")
            assertTrue(file.length() > 20_000)
            // The page is MilkDrop's picture, not a black ground: the middle of the window is lit.
            val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
            var lit = 0
            for (y in 200 until 520 step 4) for (x in 400 until 1200 step 4) {
                val c = bitmap.getColor(x, y)
                if (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF) > 40) lit++
            }
            assertTrue("the page is dark: $lit of 16000 points lit", lit > 800)

            // The presets, beside it: the library in the panel, and what is on screen named at its top.
            assertEquals(listed, engine.catalog)
            state.openPresets()
            repeat(12) {
                image = scene.render(System.nanoTime() - start)
                Thread.sleep(10)
            }
            assertTrue(state.panelOpen && state.panelView == PanelView.Presets)
            assertTrue("what is on screen is not in the catalogue: ${engine.presetName}", engine.preset in listed)
            assertTrue(ShellPictures.save(image, "1280x720-now-playing-presets").length() > 20_000)
        } finally {
            scene.close()
            engine.close()
        }
        // Off the page, it stops: nothing draws for a window that does not show it.
        assertEquals(MilkDropEngine.Status.Off, engine.status)
    }

    @Test
    fun `the song's page, drawn while it plays`() {
        val song = fixture("song.flac")
        val out = SilentOutput { clock.get() }
        val files = FilePlayer(outputs = { rate -> out.also { it.open(rate) } }).also { player = it }
        val settings = DesktopSettings.inMemory().apply { removeGlass = true }
        val state = ShellState(files, settings)
        state.nav.go(Section.NowPlaying)
        files.open(listOf(song))
        // Two seconds across the window: the picture is full after two seconds of the song.
        state.changeSpectrogram(state.spectrogram.copy(secondsAcross = 2f), keep = false)
        val scene = ImageComposeScene(1280, 720, Density(1f), coroutineContext = SceneThread()) {
            CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                TryptifyDesktopTheme(state.themeKey) { OnScreen { TryptifyShell(state) } }
            }
        }
        try {
            var image: Image? = null
            // Two and a half seconds of the song, a thirtieth at a time: the clock, the player catching up, the frame.
            for (frame in 0 until 75) {
                clock.addAndGet(33_333_333L)
                val want = minOf(out.played + 3_200L - FilePlayer.BLOCK, 32_000L * 6 - 1)
                val end = System.nanoTime() + 2_000_000_000L
                while (out.written < want && System.nanoTime() < end) Thread.sleep(1)
                // The glass for the last frames only: without a GPU it is slow, and this is about the water.
                if (frame == 72) state.chooseRemoveGlass(false)
                image = scene.render(frame * 33_333_333L)
            }
            val file = ShellPictures.save(image!!, "1280x720-now-playing")
            assertTrue(file.length() > 20_000)
            assertTrue("spectra were made: ${files.feed.count}", files.feed.count > 100)
            assertTrue("the song was ${files.positionMillis} ms in", files.positionMillis in 2_000L..2_900L)
        } finally {
            scene.close()
        }
    }
}
