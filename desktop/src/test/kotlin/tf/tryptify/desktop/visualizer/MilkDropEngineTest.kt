package tf.tryptify.desktop.visualizer

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tf.monochrome.android.visualizer.InstalledProjectMAssets
import tf.monochrome.android.visualizer.ProjectMPresetPack
import tf.tryptify.desktop.touch.NativeLibraries
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.sin

/**
 * MilkDrop's engine: its own thread, the player's sound, a picture a frame
 * for the window, and what the window asks of it done on that thread.
 */
class MilkDropEngineTest {
    @get:Rule val folder = TemporaryFolder()

    private var engine: MilkDropEngine? = null

    @After
    fun stop() {
        engine?.close()
    }

    private val presets: File? = System.getProperty("tryptify.presets.dir")?.let(::File)?.takeIf { it.isDirectory }

    private fun canDraw(): Boolean {
        if (NativeLibraries.loadVisualizer().isFailure || presets == null) return false
        var can = false
        Thread { can = GlStage.open(16, 16).map { it.close() }.isSuccess }.apply { start(); join() }
        return can
    }

    /** A few of the phone's presets in a folder laid out as the installer leaves one. */
    private fun assets(count: Int = 4): InstalledProjectMAssets {
        val root = folder.newFolder("projectm")
        val into = File(root, "presets").apply { mkdirs() }
        val all = presets!!.walkTopDown().filter { it.extension == "milk" }.sortedBy { it.path }.toList()
        val step = all.size / count
        // Not the middle of each stretch, where the render test found a preset that starts dark.
        for (i in 0 until count) all[i * step + step / 3].let { it.copyTo(File(into, "%02d ${it.name}".format(i))) }
        return InstalledProjectMAssets(root, into, File(root, "textures").apply { mkdirs() }, File(root, "catalog.json"), "test")
    }

    /** A player that has been playing a kick drum for as long as the clock says. */
    private class Kick(private val clock: () -> Long) : MilkDropSound {
        val asked = AtomicLong(0L)
        override val soundRate = 48_000
        override val heardFrames: Long get() = clock() * soundRate / 1_000_000_000L
        override fun copyHeard(from: Long, to: Long, into: FloatArray): Int {
            val frames = minOf(to - from, into.size.toLong()).toInt().coerceAtLeast(0)
            val start = to - frames
            for (i in 0 until frames) {
                val t = (start + i).toDouble() / soundRate
                val beat = 1.0 - ((t * 2.0) % 1.0)
                into[i] = (0.7 * beat * beat * sin(2 * PI * 60.0 * t) + 0.2 * sin(2 * PI * 440.0 * t)).toFloat()
            }
            asked.addAndGet(frames.toLong())
            return frames
        }
    }

    private fun until(what: String, millis: Long = 30_000, done: () -> Boolean) {
        val end = System.nanoTime() + millis * 1_000_000
        while (!done()) {
            if (System.nanoTime() > end) throw AssertionError("waited $millis ms for: $what (${engine?.status}, frame ${engine?.frame})")
            Thread.sleep(5)
        }
    }

    private fun lit(e: MilkDropEngine): Pair<Int, Int> = e.picture { pixels, width, height ->
        var count = 0
        for (i in 0 until width * height) {
            if ((pixels.get(i * 4).toInt() and 0xFF) + (pixels.get(i * 4 + 1).toInt() and 0xFF) + (pixels.get(i * 4 + 2).toInt() and 0xFF) > 48) count++
        }
        count to width * height
    }!!

    @Test
    fun `it draws to the player's sound, at the size asked, and does what it is asked on its own thread`() {
        assumeTrue("MilkDrop cannot draw here", canDraw())
        val began = System.nanoTime()
        val kick = Kick { System.nanoTime() - began }
        val given = assets()
        val sentinel = File(folder.root, "active-preset")
        val e = MilkDropEngine(kick, { given }, sentinel).also { engine = it }
        assertEquals(MilkDropEngine.Status.Off, e.status)
        assertNull(e.picture { _, _, _ -> Unit })

        e.start(320, 180)
        until("the first pictures") { e.frame >= 20 }
        assertTrue("it is ${e.status}", e.status is MilkDropEngine.Status.Running)
        assertTrue((e.status as MilkDropEngine.Status.Running).drawnBy.isNotBlank())
        assertEquals(320 to 180, e.picture { _, width, height -> width to height })
        assertTrue("it never asked for the sound", kick.asked.get() > 0)
        // Something was drawn.
        until("a picture that is not dark") { lit(e).let { (drawn, of) -> drawn > of / 50 } }

        // Another size: the next pictures are that size.
        e.resize(400, 226)
        until("a picture of the new size") { e.picture { _, width, height -> width to height } == (400 to 226) }

        // Another preset, by its name.
        assertNull(e.presetName)
        e.next()
        until("the next preset") { e.presetName != null }
        assertTrue(given.presetDir.listFiles()!!.any { it.nameWithoutExtension == e.presetName })

        // Stopped: the thread is gone, the context given back, the file naming the preset removed.
        e.stop()
        assertEquals(MilkDropEngine.Status.Off, e.status)
        val at = e.frame
        Thread.sleep(100)
        assertEquals("it drew after it was stopped", at, e.frame)
        assertTrue(Thread.getAllStackTraces().keys.none { it.name == "tryptify-milkdrop" && it.isAlive })
        assertTrue("the file naming the preset outlived the engine", !sentinel.exists())
        // The last picture is kept, for a page that comes back before the next one is made.
        assertNotNull(e.picture { _, _, _ -> Unit })

        // And started again, it draws again.
        e.start(320, 180)
        until("pictures after a second start") { e.frame >= at + 10 && e.status is MilkDropEngine.Status.Running }
    }

    @Test
    fun `where there are no presets, or no library, it says why and draws nothing`() {
        val e = MilkDropEngine(null, { throw IllegalStateException("the presets are not in this build") }).also { engine = it }
        e.start(320, 180)
        until("it to say so") { e.status is MilkDropEngine.Status.Unavailable }
        assertEquals("the presets are not in this build", (e.status as MilkDropEngine.Status.Unavailable).why)
        assertEquals(0L, e.frame)
        // Asked again, it tries again: the listener may have fixed what was missing.
        e.stop()
        e.start(320, 180)
        until("it to say so again") { e.status is MilkDropEngine.Status.Unavailable }
    }

    @Test
    fun `the picture is the view's shape and no bigger than it is worth`() {
        assertEquals(1280 to 720, MilkDropEngine.pictureSize(1280, 720))
        assertEquals(1280 to 720, MilkDropEngine.pictureSize(2560, 1440))
        assertEquals(1280 to 548, MilkDropEngine.pictureSize(3440, 1474))
        assertEquals(405 to 720, MilkDropEngine.pictureSize(405, 720))
        assertEquals(720 to 1280, MilkDropEngine.pictureSize(1440, 2560))
        assertEquals(16 to 16, MilkDropEngine.pictureSize(0, 0))
    }

    @Test
    fun `the pack in the program unpacks into exactly the committed presets`() {
        assumeTrue("this build has no pack", MilkDropPresets.inThisBuild)
        assumeTrue("the committed presets are not here", presets != null)
        val installed = MilkDropPresets.install(folder.newFolder("data"))
        val expected = presets!!.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(presets).invariantSeparatorsPath }
        val unpacked = installed.presetDir.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(installed.presetDir).invariantSeparatorsPath }
        assertEquals(expected.keys, unpacked.keys)
        for ((path, file) in expected) assertTrue("$path differs", file.readBytes().contentEquals(unpacked.getValue(path).readBytes()))
        assertTrue(installed.catalogFile.isFile && installed.textureDir.isDirectory)
        // A second ask finds them there and unpacks nothing.
        val marker = File(installed.presetDir, "kept.txt").apply { writeText("x") }
        MilkDropPresets.install(installed.rootDir.parentFile)
        assertTrue("the presets were unpacked again", marker.isFile)
        assertEquals("projectm/presets.zip.xz", ProjectMPresetPack.PACK_PATH)
    }
}
