package tf.tryptify.desktop.visualizer

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tf.monochrome.android.visualizer.ProjectMNativeBridge
import tf.tryptify.desktop.touch.NativeLibraries
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * MilkDrop itself: projectM with the phone's bridge, drawing the phone's
 * presets on a stage with no window, read back as a picture.
 *
 * It runs where the library was built (Windows by the build; Linux where the
 * projectM submodule and the EGL headers are, `native/visualizer/build-linux.sh`)
 * and the machine has an OpenGL that will do. Where either is missing it says
 * it was skipped, and why.
 */
class MilkDropRenderTest {
    @get:Rule val folder = TemporaryFolder()

    private val presets: File? = System.getProperty("tryptify.presets.dir")?.let(::File)?.takeIf { it.isDirectory }

    /** A folder as projectM is given one: a few of the phone's presets, and an empty textures folder (the app ships none). */
    private fun assets(count: Int = 5): File {
        val root = folder.newFolder("projectm")
        val into = File(root, "presets").apply { mkdirs() }
        File(root, "textures").mkdirs()
        // The same few every run: sorted by path, one every so often.
        val all = presets!!.walkTopDown().filter { it.extension == "milk" }.sortedBy { it.path }.toList()
        val step = all.size / count
        for (i in 0 until count) all[i * step + step / 2].let { it.copyTo(File(into, "%02d ${it.name}".format(i))) }
        return root
    }

    /** A kick drum of sorts: a low tone with a beat every half second, in stereo. */
    private fun sound(frames: Int, from: Long, rate: Int = 48_000): FloatArray {
        val out = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = (from + i).toDouble() / rate
            val beat = 1.0 - ((t * 2.0) % 1.0)
            val v = (0.6 * beat * beat * sin(2 * PI * 60.0 * t) + 0.2 * sin(2 * PI * 440.0 * t) + 0.1 * sin(2 * PI * 3_000.0 * t)).toFloat()
            out[i * 2] = v
            out[i * 2 + 1] = v
        }
        return out
    }

    private fun lit(pixels: ByteBuffer, width: Int, height: Int): Int {
        var count = 0
        for (i in 0 until width * height) {
            val r = pixels.get(i * 4).toInt() and 0xFF
            val g = pixels.get(i * 4 + 1).toInt() and 0xFF
            val b = pixels.get(i * 4 + 2).toInt() and 0xFF
            if (r + g + b > 48) count++
        }
        return count
    }

    private fun save(pixels: ByteBuffer, width: Int, height: Int, name: String) {
        // OpenGL keeps the bottom row first; a picture has the top one first.
        val rows = ByteArray(width * height * 4)
        for (y in 0 until height) {
            pixels.position((height - 1 - y) * width * 4)
            pixels.get(rows, y * width * 4, width * 4)
        }
        pixels.position(0)
        val image = Image.makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE), rows, width * 4)
        val dir = File(System.getProperty("tryptify.pictures.dir") ?: "build/shell-pictures").apply { mkdirs() }
        File(dir, "$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun `projectM draws the phone's presets to the sound, and the picture is read back`() {
        val library = NativeLibraries.loadVisualizer()
        assumeTrue("MilkDrop's library is not in this build: ${library.exceptionOrNull()?.message}", library.isSuccess)
        assumeTrue("the phone's preset pack is not here", presets != null)
        val width = 640
        val height = 360
        val opened = GlStage.open(width, height)
        assumeTrue("this machine has no OpenGL for it: ${opened.exceptionOrNull()?.message}", opened.isSuccess)
        val stage = opened.getOrThrow()
        try {
            println("MilkDrop is drawn by: ${stage.description}")
            assertTrue(stage.description.isNotBlank())
            assertTrue(ProjectMNativeBridge.isLibraryLoaded)

            val root = assets()
            val sentinel = File(folder.root, "active-preset")
            val bridge = ProjectMNativeBridge()
            assertTrue(
                "projectM did not start",
                bridge.initialize(root.absolutePath, width, height, meshWidth = 32, meshHeight = 24, crashSentinel = sentinel),
            )
            try {
                // The preset being loaded is named in the file, as on the phone: what a crash would be blamed on.
                assertTrue("the preset being loaded is not named", sentinel.isFile && sentinel.readText().contains(".milk"))

                val pixels = GlStage.buffer(width, height)
                val first = GlStage.buffer(width, height)
                var heard = 0L
                fun frames(count: Int, startAt: Int) {
                    for (frame in startAt until startAt + count) {
                        // A sixtieth of a second of sound a frame, as a player hands it over.
                        bridge.pushPcm(sound(800, heard), channelCount = 2, sampleRate = 48_000)
                        heard += 800
                        bridge.renderFrame(frame * 16_666_667L)
                    }
                }
                frames(30, 0)
                assertTrue(stage.read(first))
                frames(30, 30)
                assertTrue(stage.read(pixels))
                save(pixels, width, height, "milkdrop-first")

                // Something was drawn, and it moves.
                val drawn = lit(pixels, width, height)
                assertTrue("the picture is dark: $drawn of ${width * height} pixels lit", drawn > width * height / 50)
                var differ = 0
                for (i in 0 until width * height * 4 step 4) {
                    if (abs((pixels.get(i).toInt() and 0xFF) - (first.get(i).toInt() and 0xFF)) > 8) differ++
                }
                assertTrue("half a second on, the picture is the same: $differ pixels differ", differ > width * height / 200)

                // Next is another of the presets it was given.
                val names = File(root, "presets").listFiles()!!.map { it.absolutePath }.sorted()
                val next = bridge.nextPreset()
                assertNotNull("there was no next preset", next)
                assertTrue("the next preset is not one of those given: $next", next in names)

                // Each by its name, drawn for a second and a half. A preset may be dark for a while by its own
                // design, so not every one is held to a bright picture: most are, and each is kept to look at.
                assertFalse("a preset that is not there was taken", bridge.setPreset(File(root, "presets/none.milk").absolutePath))
                var at = 60
                val shown = names.mapIndexed { i, name ->
                    assertTrue("$name was not taken", bridge.setPreset(name))
                    frames(90, at)
                    at += 90
                    assertTrue(stage.read(pixels))
                    save(pixels, width, height, "milkdrop-preset-$i")
                    val drawn = lit(pixels, width, height)
                    println("MilkDrop preset ${File(name).name}: $drawn of ${width * height} pixels lit")
                    drawn
                }
                val bright = shown.count { it > width * height / 50 }
                assertTrue("only $bright of ${names.size} presets drew a picture: $shown", bright >= names.size - 1)

                // Another size: the stage's and projectM's together, and the picture is that size.
                assertTrue(stage.resize(320, 180))
                bridge.resize(320, 180)
                assertEquals(320, stage.width)
                val small = GlStage.buffer(320, 180)
                frames(60, at)
                assertTrue(stage.read(small))
                assertTrue("the smaller picture is dark", lit(small, 320, 180) > 320 * 180 / 50)
                // A buffer too small for the stage is refused on this side, before anything is written.
                assertTrue(runCatching { stage.read(ByteBuffer.allocateDirect(16)) }.isFailure)
            } finally {
                bridge.release()
            }
            // Released, the file that names the preset being loaded is gone: nothing was loading when it stopped.
            assertFalse("the file naming the preset outlived the engine", sentinel.exists())
        } finally {
            stage.close()
        }
    }

    @Test
    fun `a stage belongs to its thread`() {
        assumeTrue(NativeLibraries.loadVisualizer().isSuccess)
        val opened = GlStage.open(64, 64)
        assumeTrue(opened.isSuccess)
        val stage = opened.getOrThrow()
        try {
            var refused: Throwable? = null
            Thread { refused = runCatching { stage.read(GlStage.buffer(64, 64)) }.exceptionOrNull() }.apply { start(); join() }
            assertTrue("another thread read the stage", refused is IllegalStateException)
        } finally {
            stage.close()
        }
    }
}
