package tf.tryptify.desktop

import kotlin.math.sin
import kotlin.math.PI
import java.nio.file.Files
import java.nio.ByteOrder
import java.nio.ByteBuffer
import tf.monochrome.android.ui.player.Spectrogram3DGpu
import tf.tryptify.desktop.audio.TrackLyrics
import tf.tryptify.desktop.visualizer.GlStage
import tf.tryptify.desktop.visualizer.MilkDropEngine
import tf.tryptify.desktop.visualizer.MilkDropPresets
import tf.tryptify.desktop.audio.TrackTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import tf.tryptify.desktop.pages.AppVersion
import tf.tryptify.desktop.shell.Section
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.strings.StringTable
import tf.tryptify.desktop.touch.NativeLibraries
import tf.tryptify.desktop.touch.WinTouch
import java.awt.Window
import java.io.File

/**
 * `Tryptify.exe --selftest=<file>`: the packaged app checking itself on the
 * machine it was just built on. It answers what no unit test can: does the
 * installed program start, with its own Java, find its touch library and
 * its strings, and get its hook into its own window.
 *
 * It writes a line a check and ends with `selftest: passed` or `failed`.
 */
internal object SelfTest {

    suspend fun run(window: Window, shell: ShellState, reportPath: String): Int {
        val lines = ArrayList<String>()
        var failed = false
        fun check(name: String, ok: Boolean, detail: String = "") {
            lines += "${if (ok) "ok  " else "FAIL"} $name${if (detail.isNotEmpty()) ": $detail" else ""}"
            if (!ok) failed = true
        }
        fun note(text: String) {
            lines += "     $text"
        }

        try {
            delay(1500) // the first frames
            note("version ${AppVersion.name}, java ${System.getProperty("java.version")} (${System.getProperty("java.vendor")}), ${System.getProperty("os.name")} ${System.getProperty("os.arch")}")
            check("the window is showing", window.isShowing, "${window.width}x${window.height}")
            check("the version is in the build", AppVersion.name != "dev", AppVersion.name)

            val languages = StringTable.FOLDERS.keys.map { StringTable.load(it) }
            check(
                "all eight languages load",
                languages.size == 8 && languages.all { it.has("tab_home") && it.has("desktop_shortcuts") },
                languages.joinToString(" ") { "${it.language}=${it["tab_home"]}" },
            )

            shell.nav.go(Section.Settings)
            delay(300)
            check("navigation moves", shell.nav.current == Section.Settings && shell.nav.canGoBack)
            shell.nav.back()

            playing(shell, ::check, ::note)

            // MilkDrop: its library is in the Windows build (projectM, GLEW and the bridge, beside the
            // program), and what OpenGL this machine has for it is said either way. A machine with none
            // (the build machine: no graphics card) is not a fault of the build.
            val milkdrop = NativeLibraries.loadVisualizer()
            if (NativeLibraries.isWindows) {
                check("MilkDrop's library is in the build", milkdrop.isSuccess, milkdrop.fold({ it.name }, { it.message.orEmpty() }))
            }
            var canDraw = false
            if (milkdrop.isSuccess) {
                var said = "did not answer in 15 s"
                // A stage belongs to the thread that opens it.
                val probe = Thread({
                    said = GlStage.open(64, 64).fold(
                        { stage -> stage.use { canDraw = true; "draws with ${it.description}" } },
                        { "has no OpenGL here: ${it.message}" },
                    )
                }, "tryptify-milkdrop-probe")
                probe.isDaemon = true
                probe.start()
                withContext(Dispatchers.IO) { probe.join(15_000) }
                note("MilkDrop $said")
            } else {
                note("MilkDrop is not in this build: ${milkdrop.exceptionOrNull()?.message}")
            }

            // Its presets are the phone's pack, inside the program: there, and unpacking to as many
            // files as the phone gets. Into a folder of the test's own, so a listener's is left alone.
            check("MilkDrop's presets are in the build", MilkDropPresets.inThisBuild, "")
            if (MilkDropPresets.inThisBuild) {
                val folder = Files.createTempDirectory("tryptify-presets").toFile()
                val began = System.nanoTime()
                val unpacked = withContext(Dispatchers.IO) {
                    runCatching {
                        val assets = MilkDropPresets.install(folder)
                        assets.presetDir.walkTopDown().count { it.isFile && it.extension == "milk" }
                    }
                }
                val millis = (System.nanoTime() - began) / 1_000_000
                val presetsThere = (unpacked.getOrNull() ?: 0) > 9_000
                check("MilkDrop's presets unpack", presetsThere, unpacked.fold({ "$it presets in $millis ms" }, { it.toString() }))

                // And where this machine can draw it at all, it draws: the engine as the window runs it,
                // with those presets, until a picture has light in it. A preset may open on black, so a
                // few are given the chance.
                if (canDraw && presetsThere) {
                    val engine = MilkDropEngine(sound = null, presets = { MilkDropPresets.install(folder) }, crashSentinel = File(folder, "active-preset"))
                    engine.start(320, 180)
                    var lit = 0
                    var of = 0
                    var tried = 0
                    val end = System.nanoTime() + 40_000_000_000L
                    while (System.nanoTime() < end && engine.status !is MilkDropEngine.Status.Unavailable) {
                        delay(1_500)
                        engine.picture { pixels, width, height ->
                            of = width * height
                            lit = 0
                            for (at in 0 until of) {
                                val r = pixels.get(at * 4).toInt() and 0xFF
                                val g = pixels.get(at * 4 + 1).toInt() and 0xFF
                                val b = pixels.get(at * 4 + 2).toInt() and 0xFF
                                if (maxOf(r, g, b) > 40) lit++
                            }
                        }
                        if (of > 0 && lit > of / 50) break
                        if (engine.frame > 0 && ++tried <= 6) engine.next()
                    }
                    val status = engine.status
                    check(
                        "MilkDrop draws",
                        status is MilkDropEngine.Status.Running && of > 0 && lit > of / 50,
                        "${engine.frame} pictures, $lit of $of pixels lit, on \"${engine.presetName}\", $status",
                    )
                    withContext(Dispatchers.IO) { engine.close() }
                }
                withContext(Dispatchers.IO) { folder.deleteRecursively() }
            }

            if (NativeLibraries.isWindows) {
                val status = WinTouch.status
                check("touch is on", status is WinTouch.Status.Active, status.toString())
                WinTouch.scheduleScan()
                var hooked = false
                repeat(40) {
                    if (!hooked) {
                        hooked = WinTouch.targetOf(window) != null
                        if (!hooked) delay(100)
                    }
                }
                check("the window is hooked", hooked, "hooked surfaces: ${WinTouch.hookedCount}")
                WinTouch.describe().lines().forEach(::note)
            } else {
                note("not Windows: touch is ${WinTouch.status}")
            }
        } catch (t: Throwable) {
            check("the self-test ran", false, t.toString())
        }

        runCatching { shell.files?.close() }
        lines += if (failed) "selftest: failed" else "selftest: passed"
        val text = lines.joinToString(System.lineSeparator()) + System.lineSeparator()
        print(text)
        if (reportPath.isNotBlank()) {
            withContext(Dispatchers.IO) { runCatching { File(reportPath).writeText(text) } }
        }
        return if (failed) 1 else 0
    }

    /**
     * A file of each kind played by the packaged program: its decoders and
     * the tag library are jars of their own, and the Java it carries is cut
     * down to the modules the build names, so "it compiled" says nothing
     * about whether they run here.
     */
    private suspend fun playing(shell: ShellState, check: (String, Boolean, String) -> Unit, note: (String) -> Unit) {
        val player = shell.files
        check("the player plays files", player != null, "")
        if (player == null) return
        val dir = withContext(Dispatchers.IO) { Files.createTempDirectory("tryptify-selftest").toFile() }
        try {
            val wav = File(dir, "tone.wav")
            val flac = File(dir, "tone.flac")
            val mp3 = File(dir, "tone.mp3")
            withContext(Dispatchers.IO) {
                wav.writeBytes(tone(seconds = 3))
                for (file in listOf(flac, mp3)) {
                    SelfTest::class.java.getResourceAsStream("/desktop/selftest/${file.name}")!!.use { from -> file.outputStream().use { from.copyTo(it) } }
                }
            }
            // By how far the song got, not by where it is when this gets to look: the
            // short ones are over between two looks where a frame takes half a second to draw.
            suspend fun plays(file: File): Boolean {
                player.open(listOf(file))
                repeat(200) {
                    if (player.loaded == file && player.reachedMillis >= 300) return true
                    delay(50)
                }
                return false
            }
            player.feed.acquire()
            check("a WAV plays", plays(wav), "${player.reachedMillis} ms of ${player.durationMillis} heard")
            note(if (player.audible) "through this machine's sound device" else "no sound device here: silently, at the song's pace")
            var spectra = player.feed.count
            repeat(20) {
                if (spectra == 0L) {
                    delay(50)
                    spectra = player.feed.count
                }
            }
            check("its sound reaches the 3D spectrogram", spectra > 0, "$spectra spectra")
            player.feed.release()

            // Its words, from a file beside it: the phone's lyric view, which needs the
            // window's lifecycle and Dispatchers.Main, neither of which a test's bare scene proves.
            val lrc = File(dir, "tone.lrc")
            withContext(Dispatchers.IO) { lrc.writeText("[00:00.10]Self-test\n[00:01.00]of the words\n[00:02.00]on the water\n") }
            check("the words beside a file are read", withContext(Dispatchers.IO) { TrackLyrics.read(wav) }?.lines?.size == 3, "")
            check(
                "the main dispatcher is the window's thread",
                runCatching { withContext(Dispatchers.Main) { javax.swing.SwingUtilities.isEventDispatchThread() } }.getOrDefault(false),
                "",
            )
            player.open(listOf(wav))
            shell.nav.go(Section.NowPlaying)
            // Long enough for the words to be read and drawn for some frames: a fault in them stops the window.
            delay(2000)
            check("the song has the window, with its words", shell.nav.current == Section.NowPlaying, "${player.reachedMillis} ms heard")
            check(
                "the 3D spectrogram's shader compiles",
                Spectrogram3DGpu.compiles,
                Spectrogram3DGpu.refusal.orEmpty(),
            )
            shell.nav.back()

            check("a FLAC plays", plays(flac), "${player.reachedMillis} ms of ${player.durationMillis} heard")
            var title = player.nowPlaying?.title
            repeat(40) {
                if (title != "Self-test") {
                    delay(50)
                    title = player.nowPlaying?.title
                }
            }
            check("its tags are read", title == "Self-test", title.orEmpty())
            check("its cover is read", withContext(Dispatchers.IO) { TrackTags.cover(flac) } != null, "")
            check("an MP3 plays", plays(mp3), "${player.reachedMillis} ms of ${player.durationMillis} heard")
            player.playPause()
        } finally {
            withContext(Dispatchers.IO) { dir.deleteRecursively() }
        }
    }

    /** A stereo WAV, 16 bits at 48 kHz: 440 Hz on the left, 660 on the right. */
    private fun tone(seconds: Int): ByteArray {
        val rate = 48_000
        val frames = rate * seconds
        val data = ByteBuffer.allocate(44 + frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + frames * 4).put("WAVE".toByteArray())
        data.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
        data.put("data".toByteArray()).putInt(frames * 4)
        for (i in 0 until frames) {
            data.putShort((9830 * sin(2.0 * PI * 440.0 * i / rate)).toInt().toShort())
            data.putShort((9830 * sin(2.0 * PI * 660.0 * i / rate)).toInt().toShort())
        }
        return data.array()
    }
}
