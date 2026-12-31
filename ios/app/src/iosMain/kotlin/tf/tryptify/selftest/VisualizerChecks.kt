package tf.tryptify.selftest

import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import tf.monochrome.android.visualizer.InstalledProjectMAssets
import tf.monochrome.android.visualizer.ProjectMNativeBridge
import tf.tryptify.jvm.*
import tf.tryptify.visualizer.GlStage

internal fun visualizerChecks(): List<Check> = listOf(
    // The first time it unpacks them all, which the app itself began at its start.
    Check("presets", 170) {
        val presets = parts.presets().ensureInstalled()
        "${some(presets.presetDir, 100_000).size} presets"
    },
    Check("milkdrop", 60) {
        val presets = parts.presets().ensureInstalled()
        val done = CompletableDeferred<Result<String>>()
        // One thread for all of it, as the visualizer's own is.
        Thread({ done.complete(runCatching { draw(presets) }) }, "selftest-milkdrop").start()
        done.await().getOrThrow()
    },
)

private fun some(folder: File, most: Int): List<File> {
    val found = ArrayList<File>()
    fun look(at: File) {
        for (file in at.listFiles()?.sortedBy { it.name }.orEmpty()) {
            if (found.size >= most) return
            if (file.isDirectory) look(file) else if (file.name.endsWith(".milk")) found += file
        }
    }
    look(folder)
    return found
}

private const val WIDTH = 360
private const val HEIGHT = 640

/** Three presets for a second each, with a beat to move to. At least one of them lights the picture. */
private fun draw(presets: InstalledProjectMAssets): String {
    val stage = GlStage.create(WIDTH, HEIGHT)
    check(stage != 0L) { "no OpenGL: ${GlStage.lastError()}" }
    val engine = ProjectMNativeBridge()
    try {
        check(engine.initialize(presets.rootDir.absolutePath, WIDTH, HEIGHT, 32, 24)) { "projectM did not start on ${GlStage.describe(stage)}" }
        val pixels = ByteArray(WIDTH * HEIGHT * 4)
        val sound = FloatArray(800 * 2) { i -> (0.6 * sin(2 * PI * 110 * (i / 2) / 48_000)).toFloat() }
        var most = 0
        for (preset in some(File(presets.presetDir, "Geometric"), 3)) {
            SelfTest.at = preset.name
            check(engine.setPreset(preset.absolutePath)) { "the preset was not taken" }
            repeat(60) { frame ->
                engine.pushPcm(sound, 2, 48_000)
                engine.renderFrame(System.nanoTime(), true)
                if (frame % 20 == 19) {
                    check(GlStage.readPixels(stage, pixels, WIDTH, HEIGHT)) { "the picture could not be read" }
                    most = maxOf(most, (0 until WIDTH * HEIGHT).count { p -> (0..2).any { (pixels[4 * p + it].toInt() and 0xFF) > 24 } })
                }
                Thread.sleep(8)
            }
        }
        SelfTest.at = ""
        check(most > WIDTH * HEIGHT / 100) { "black: $most of ${WIDTH * HEIGHT} pixels are lit, on ${GlStage.describe(stage)}" }
        return "${most * 100 / (WIDTH * HEIGHT)}% lit, ${GlStage.describe(stage)}"
    } finally {
        engine.release()
        GlStage.destroy(stage)
    }
}
