package tf.tryptify.desktop.visualizer

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tf.monochrome.android.visualizer.InstalledProjectMAssets
import tf.monochrome.android.visualizer.PresetRotationMode
import tf.tryptify.desktop.shell.DesktopSettings
import tf.tryptify.desktop.touch.NativeLibraries
import java.io.File

/**
 * A preset that took the app down while it was new is left out from then on;
 * one that had been drawing for a while when the app ended is not blamed.
 */
class MilkDropCrashGuardTest {
    @get:Rule val folder = TemporaryFolder()

    private var engine: MilkDropEngine? = null

    @After
    fun stop() {
        engine?.close()
    }

    private val me = 4242L
    private val gone = 1111L
    private val other = 2222L

    private fun guard(note: File) = MilkDropCrashGuard(note, thisProcess = me, running = { it == other || it == me })

    @Test
    fun `only a preset that died new is blamed, and one death is judged once`() {
        val note = File(folder.root, "active-preset")
        val settled = File(folder.root, "active-preset.settled")

        // Nothing left behind: a clean stop.
        assertNull(guard(note).takeCrashedPreset())

        // The last process died with a preset it had only just loaded.
        note.writeText("$gone\n/presets/a.milk\n")
        assertEquals("/presets/a.milk", guard(note).takeCrashedPreset())
        assertFalse(note.exists())
        assertNull("judged twice", guard(note).takeCrashedPreset())

        // It died with a preset that had been drawing for a while: the PC was switched off, not the preset's doing.
        note.writeText("$gone\n/presets/a.milk\n")
        guard(note).settled("/presets/a.milk")
        assertTrue(settled.exists())
        assertNull(guard(note).takeCrashedPreset())
        assertFalse(note.exists() || settled.exists())

        // The one before had settled, and the next one killed it at once.
        guard(note).settled("/presets/a.milk")
        note.writeText("$gone\n/presets/b.milk\n")
        assertEquals("/presets/b.milk", guard(note).takeCrashedPreset())
        assertFalse(settled.exists())

        // A second Tryptify, still running, is showing that preset: nobody died, and its note is left to it.
        note.writeText("$other\n/presets/a.milk\n")
        assertNull(guard(note).takeCrashedPreset())
        assertTrue(note.exists())

        // This process's own note, and a note nobody can read: nothing to blame, and both are cleared away.
        note.writeText("$me\n/presets/a.milk\n")
        assertNull(guard(note).takeCrashedPreset())
        assertFalse(note.exists())
        note.writeText("not a note")
        assertNull(guard(note).takeCrashedPreset())
        assertFalse(note.exists())

        // A settled note with no other is swept up, and a clean stop removes its own.
        settled.writeText("/presets/a.milk")
        assertNull(guard(note).takeCrashedPreset())
        assertFalse(settled.exists())
        guard(note).settled("/presets/a.milk")
        guard(note).stopped()
        assertFalse(settled.exists())
    }

    @Test
    fun `what this PC flagged is kept under the phone's name, counted, and forgiven`() {
        val file = File(folder.root, "flagged.properties")
        val store = FlaggedPresetStore(DesktopSettings(file))
        assertEquals(0, store.count)
        store.add("Fractal/b.milk")
        store.add("Dancer/a.milk")
        store.add("Fractal/b.milk")
        assertEquals(2, store.count)
        assertTrue("visualizer_crashed_presets" in file.readText())
        // The next start has them.
        val again = FlaggedPresetStore(DesktopSettings(file))
        assertEquals(setOf("Dancer/a.milk", "Fractal/b.milk"), again.all())
        assertEquals(2, again.count)
        again.forgive()
        assertEquals(0, again.count)
        assertEquals(emptySet<String>(), FlaggedPresetStore(DesktopSettings(file)).all())
    }

    @Test
    fun `a flagged preset is spelled every way projectM may list it`() {
        val dir = File(folder.root, "presets")
        val all = MilkDropCrashGuard.spellings(dir, "Fractal/b.milk")
        assertTrue(File(File(dir, "Fractal"), "b.milk").absolutePath in all)
        assertTrue(dir.absolutePath + "/Fractal/b.milk" in all)
        assertEquals(all.size, all.distinct().size)
    }

    private val presets: File? = System.getProperty("tryptify.presets.dir")?.let(::File)?.takeIf { it.isDirectory }

    private fun canDraw(): Boolean {
        if (NativeLibraries.loadVisualizer().isFailure || presets == null) return false
        var can = false
        Thread { can = GlStage.open(16, 16).map { it.close() }.isSuccess }.apply { start(); join() }
        return can
    }

    private fun until(what: String, millis: Long = 30_000, done: () -> Boolean) {
        val end = System.nanoTime() + millis * 1_000_000
        while (!done()) {
            if (System.nanoTime() > end) throw AssertionError("waited $millis ms for: $what (${engine?.status}, frame ${engine?.frame})")
            Thread.sleep(5)
        }
    }

    @Test
    fun `the engine leaves out the preset the last start died on, and says when one has settled`() {
        assumeTrue("MilkDrop cannot draw here", canDraw())
        // Three of the phone's presets, in folders as the pack has them.
        val root = folder.newFolder("projectm")
        val dir = File(root, "presets").apply { mkdirs() }
        val all = presets!!.walkTopDown().filter { it.extension == "milk" }.sortedBy { it.path }.toList()
        val names = listOf("One/first.milk", "Two/second.milk", "Two/third.milk")
        names.forEachIndexed { i, name -> all[(i + 1) * all.size / 5 + all.size / 15].copyTo(File(dir, name)) }
        val given = InstalledProjectMAssets(root, dir, File(root, "textures").apply { mkdirs() }, File(root, "catalog.json"), "test")
        val note = File(root, "active-preset")
        val settled = File(root, "active-preset.settled")
        val still = MilkDropSettings(rotation = PresetRotationMode.Off)

        // A first start, to learn how the bridge itself spells a preset's path on this system.
        val first = MilkDropEngine(null, { given }, note).also { engine = it }
        first.settings = still
        first.start(160, 90)
        until("a preset on screen") { first.presetName != null && note.isFile }
        val spelled = note.readLines()[1]
        val died = File(spelled).relativeTo(dir).invariantSeparatorsPath
        assertTrue("the bridge named $spelled", died in names)
        // Drawn for a while, it is past its first frames, and the guard is told.
        until("the preset to settle", millis = 15_000) { settled.isFile && settled.readText() == spelled }
        first.stop()
        assertFalse("a clean stop left its notes", note.exists() || settled.exists())

        // The last process died on that preset, new: its note is here and nothing says it settled.
        note.writeText("2147483646\n$spelled\n")
        val flagged = FlaggedPresetStore(DesktopSettings.inMemory())
        val second = MilkDropEngine(null, { given }, note, flagged = flagged).also { engine = it }
        second.settings = still
        second.start(160, 90)
        until("the second start") { second.status is MilkDropEngine.Status.Running && second.presetName != null }
        assertEquals(setOf(died), flagged.all())
        assertEquals(1, flagged.count)

        // It is never shown again: round the playlist more than once, only the other two come up.
        val seen = HashSet<String>()
        repeat(8) {
            val before = second.presetName
            seen += before!!
            second.next()
            until("another preset after $before") { second.presetName != before }
        }
        seen += second.presetName!!
        assertEquals(names.filter { it != died }.map { File(it).nameWithoutExtension }.toSet(), seen)
    }
}
