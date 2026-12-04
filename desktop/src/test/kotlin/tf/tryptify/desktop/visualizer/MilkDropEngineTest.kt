package tf.tryptify.desktop.visualizer

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.visualizer.PresetRotationMode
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

        // It opened on a preset of the pack and says which; another, when asked, is another.
        val first = e.presetName
        assertTrue("it opened on $first", given.presetDir.listFiles()!!.any { it.nameWithoutExtension == first })
        e.next()
        until("the next preset") { e.presetName != first }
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
    fun `the settings are taken up while it runs, the rate, the timer and a preset a song`() {
        assumeTrue("MilkDrop cannot draw here", canDraw())
        val given = assets(count = 6)
        val note = File(folder.root, "active-preset")
        val e = MilkDropEngine(null, { given }, note).also { engine = it }
        // Nothing changes the preset, and thirty pictures a second. The timer's length is set from the
        // start: projectM gives a preset its time when it begins, so a new length is the next preset's.
        e.settings = MilkDropSettings(rotation = PresetRotationMode.Off, targetFps = 30, rotationSeconds = 5)
        e.start(160, 90)
        until("the first pictures") { e.frame >= 5 && e.presetName != null }

        // The rate is a cap: two seconds are sixty pictures, and never the hundred and twenty of the default.
        val from = e.frame
        Thread.sleep(2_000)
        val drawn = e.frame - from
        assertTrue("$drawn pictures in two seconds at 30 a second", drawn in 20..68)

        // Off: a song that begins changes nothing, and neither does time.
        val first = e.presetName
        e.songChanged()
        Thread.sleep(1_500)
        assertEquals(first, e.presetName)

        // Each track: a song that begins is another preset, and the name follows.
        e.settings = e.settings.copy(rotation = PresetRotationMode.Track)
        Thread.sleep(200)
        e.songChanged()
        until("the preset of the new song") { e.presetName != first }
        val second = e.presetName
        Thread.sleep(1_500)
        assertEquals("it changed with no new song", second, e.presetName)

        // The timer, at its shortest: projectM changes it by itself, and the name on the page is the new one's.
        e.settings = e.settings.copy(rotation = PresetRotationMode.Timer)
        until("the timer's next preset", millis = 20_000) { e.presetName != second }
        assertTrue(given.presetDir.listFiles()!!.any { it.nameWithoutExtension == e.presetName })

        // Outside the limits is brought inside before projectM hears of it.
        e.settings = MilkDropSettings(rotationSeconds = 1, sensitivity = 400, brightness = -5, meshX = 1, meshY = 9000, targetFps = 5)
        assertEquals(MilkDropSettings(rotationSeconds = 5, sensitivity = 100, brightness = 0, meshX = 8, meshY = 128, targetFps = 30), e.settings)
        val at = e.frame
        until("pictures with the new mesh") { e.frame >= at + 10 }
        assertTrue("it is ${e.status}", e.status is MilkDropEngine.Status.Running)
    }

    @Test
    fun `a preset picked from the catalogue is the one drawn, it is what the engine opens on next time, and the window is told`() {
        assumeTrue("MilkDrop cannot draw here", canDraw())
        val given = assets(count = 5)
        // The catalogue as the installer writes it: an id, a name and the place under the root for each.
        val listed = given.presetDir.listFiles()!!.sortedBy { it.name }.mapIndexed { i, file ->
            VisualizerPreset(id = "preset:$i", displayName = file.nameWithoutExtension, filePath = "presets/${file.name}")
        }
        given.catalogFile.writeText(Json.encodeToString(listed))
        val note = File(folder.root, "active-preset")
        val chosen = java.util.concurrent.CopyOnWriteArrayList<String>()
        val e = MilkDropEngine(null, { given }, note).also { engine = it }
        e.onChosen = { chosen += it.id }
        e.settings = MilkDropSettings(rotation = PresetRotationMode.Off)
        e.start(160, 90)
        until("the catalogue and a first preset") { e.catalog.size == 5 && e.preset != null }
        assertEquals(listed, e.catalog)

        // Each in turn, the last first: the one asked for is the one on screen, by the bridge's own note.
        for (want in listed.reversed()) {
            e.select(want)
            until("${want.displayName} on screen") { e.preset == want }
            assertEquals(want.displayName, e.presetName)
            assertTrue(note.readLines()[1].replace('\\', '/').endsWith(want.filePath))
        }
        assertEquals(listed.first().id, chosen.last())

        // "Previous" walks back through what was on screen, and does not bounce between two.
        assertTrue(e.canGoBack)
        e.previous()
        until("the one before") { e.preset == listed[1] }
        e.previous()
        until("the one before that") { e.preset == listed[2] }
        until("the window to be told of the walk back") { chosen.last() == listed[2].id }
        e.select(listed.first())
        until("the first again") { e.preset == listed.first() }

        // "Next" is a choice too, and the window hears where it landed.
        e.next()
        until("the next one") { e.preset != listed.first() }
        until("the window to be told") { chosen.last() == e.preset!!.id }
        e.stop()

        // Opened again on the one last kept; and on one that is gone, on some other.
        val again = MilkDropEngine(null, { given }, note).also { engine = it }
        again.settings = MilkDropSettings(rotation = PresetRotationMode.Off)
        again.startPresetId = listed[3].id
        again.start(160, 90)
        until("the kept preset") { again.preset == listed[3] }
        again.stop()
        again.startPresetId = "preset:gone"
        again.start(160, 90)
        until("some preset") { again.status is MilkDropEngine.Status.Running && again.preset != null }
        // A start has nothing to go back to.
        assertFalse(again.canGoBack)
    }

    @Test
    fun `the catalogue is read for the settings without MilkDrop running, once`() {
        val root = folder.newFolder("library")
        val listed = listOf(VisualizerPreset("preset:a", "A - one", "presets/a.milk"), VisualizerPreset("preset:b", "B - two", "presets/b.milk"))
        val given = InstalledProjectMAssets(root, File(root, "presets"), File(root, "textures"), File(root, "catalog.json"), "test")
        given.catalogFile.writeText(Json.encodeToString(listed))
        val asked = AtomicLong(0L)
        val e = MilkDropEngine(null, { asked.incrementAndGet(); Thread.sleep(50); given }).also { engine = it }
        assertTrue(e.catalog.isEmpty())
        e.loadCatalog()
        e.loadCatalog()
        until("the catalogue") { e.catalog == listed }
        e.loadCatalog()
        Thread.sleep(150)
        assertEquals("the presets were asked for more than once", 1L, asked.get())
        // Nothing was started for it.
        assertEquals(MilkDropEngine.Status.Off, e.status)
        // And where there are no presets, it stays empty and says nothing.
        val none = MilkDropEngine(null, { throw IllegalStateException("the presets are not in this build") })
        none.loadCatalog()
        Thread.sleep(150)
        assertTrue(none.catalog.isEmpty())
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
