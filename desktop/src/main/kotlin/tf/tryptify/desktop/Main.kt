package tf.tryptify.desktop

import java.io.File
import java.awt.FileDialog
import tf.tryptify.desktop.visualizer.FlaggedPresetStore
import tf.tryptify.desktop.visualizer.MilkDropEngine
import tf.tryptify.desktop.visualizer.MilkDropPresets
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.audio.AudioSources
import tf.tryptify.desktop.audio.FilePlayer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import tf.tryptify.desktop.shell.DeskRect
import tf.tryptify.desktop.shell.DesktopSettings
import tf.tryptify.desktop.shell.SavedPlacement
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.TryptifyDesktopTheme
import tf.tryptify.desktop.shell.TryptifyShell
import tf.tryptify.desktop.shell.WindowPlacementRules
import tf.tryptify.desktop.shell.windowIcon
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import tf.tryptify.desktop.touch.WinTouch
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    // `--selftest=<file>`: start as usual, try the touch layer on the real
    // window, write what happened to the file, and leave with 0 or 1. The
    // build machine runs the packaged app this way.
    val selfTest = args.firstOrNull { it.startsWith("--selftest") }
    val settings = if (selfTest != null) DesktopSettings.inMemory() else DesktopSettings.default()
    val strings = StringTable.forLocale()

    // Fingers and pens as touch, not as Windows' made-up mouse. Does nothing
    // anywhere else, and says why when it cannot (Settings > Touch and input).
    WinTouch.start()

    val start = WindowPlacementRules.start(settings.windowPlacement, usableScreens())

    // Files named on the command line ("Open with") play; otherwise the last
    // session's queue comes back, loaded and waiting.
    val player = FilePlayer(settings.volume, onVolumeChanged = { settings.volume = it })
    val given = args.filterNot { it.startsWith("--") }.map(::File).filter { it.exists() }
    if (given.isNotEmpty()) {
        player.open(given)
    } else if (selfTest == null) {
        val last = settings.openFiles.map(::File).filter { it.isFile }
        if (last.isNotEmpty()) player.open(last, play = false, at = settings.openFileIndex)
    }

    // MilkDrop: projectM, fed by the player. Made whether or not this PC can draw it:
    // asked to start, it says itself what is missing (the song's page shows it).
    val milkdrop = MilkDropEngine(
        sound = player,
        presets = { MilkDropPresets.install() },
        crashSentinel = File(MilkDropPresets.dataDir(), "projectm/active-preset"),
        flagged = FlaggedPresetStore(settings),
    )

    application {
        val shell = remember {
            ShellState(player = player, settings = settings, milkdrop = milkdrop)
        }
        val windowState = rememberWindowState(
            placement = if (start.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = start.bounds?.let { WindowPosition(it.x.dp, it.y.dp) } ?: WindowPosition(Alignment.Center),
            size = DpSize(start.width.dp, start.height.dp),
        )
        // What full screen goes back to.
        var before by remember { mutableStateOf(WindowPlacement.Floating) }
        LaunchedEffect(shell.fullScreen) {
            if (shell.fullScreen) {
                if (windowState.placement != WindowPlacement.Fullscreen) before = windowState.placement
                windowState.placement = WindowPlacement.Fullscreen
            } else if (windowState.placement == WindowPlacement.Fullscreen) {
                windowState.placement = before
            }
        }
        val icon = remember { windowIcon() }

        fun remember() {
            // The size the window has when it is not maximised is the one to come back to.
            if (selfTest != null || windowState.placement == WindowPlacement.Fullscreen) return
            val maximized = windowState.placement == WindowPlacement.Maximized
            val old = settings.windowPlacement
            val bounds = if (maximized && old != null) {
                old.bounds
            } else {
                DeskRect(
                    windowState.position.x.value.toInt(),
                    windowState.position.y.value.toInt(),
                    windowState.size.width.value.toInt(),
                    windowState.size.height.value.toInt(),
                )
            }
            settings.windowPlacement = SavedPlacement(bounds, maximized)
        }

        Window(
            onCloseRequest = {
                remember()
                if (selfTest == null) {
                    settings.openFiles = player.queue.take(KEPT_FILES).map { it.file.path }
                    settings.openFileIndex = player.index
                }
                milkdrop.close()
                player.close()
                exitApplication()
            },
            state = windowState,
            title = "Tryptify",
            icon = icon,
            // Keys reach the shell even when nothing in the window has the focus.
            onPreviewKeyEvent = shell.input::onPreviewKeyEvent,
        ) {
            DisposableEffect(window) {
                val (minW, minH) = WindowPlacementRules.minimum(usableScreens())
                window.minimumSize = Dimension(minW, minH)
                val listener = object : WindowAdapter() {
                    // A key let go while another program has the keyboard never reports its release.
                    override fun windowDeactivated(e: WindowEvent) = shell.input.releaseAll()
                }
                window.addWindowListener(listener)
                // Windows' own file dialog, on this window.
                shell.pickFiles = {
                    val dialog = FileDialog(window, strings[K.OPEN_FILES], FileDialog.LOAD)
                    dialog.isMultipleMode = true
                    // On Windows a pattern for a name is the dialog's filter.
                    dialog.file = AudioSources.extensions.joinToString(";") { "*.$it" }
                    settings.openFolder?.let { dialog.directory = it }
                    dialog.isVisible = true
                    dialog.files.toList().also { picked -> picked.firstOrNull()?.parent?.let { settings.openFolder = it } }
                }
                onDispose { window.removeWindowListener(listener) }
            }
            if (selfTest != null) {
                LaunchedEffect(Unit) {
                    val code = SelfTest.run(window, shell, selfTest.substringAfter('=', ""))
                    exitProcess(code)
                }
            }
            CompositionLocalProvider(LocalStrings provides strings) {
                TryptifyDesktopTheme(shell.themeKey) {
                    TryptifyShell(shell)
                }
            }
        }
    }
}

/** How many of the queue's files are remembered for the next start. */
private const val KEPT_FILES = 2_000

/** Each monitor's area without the taskbar, the main monitor first, in AWT's units (which are dp). */
private fun usableScreens(): List<DeskRect> = runCatching {
    val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val main = environment.defaultScreenDevice
    val toolkit = Toolkit.getDefaultToolkit()
    environment.screenDevices.sortedBy { if (it == main) 0 else 1 }.map { device ->
        val config = device.defaultConfiguration
        val bounds = config.bounds
        val insets = toolkit.getScreenInsets(config)
        DeskRect(
            bounds.x + insets.left,
            bounds.y + insets.top,
            bounds.width - insets.left - insets.right,
            bounds.height - insets.top - insets.bottom,
        )
    }
}.getOrDefault(emptyList())
