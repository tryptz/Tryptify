package tf.tryptify.desktop.visualizer

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import tf.monochrome.android.visualizer.InstalledProjectMAssets
import tf.monochrome.android.visualizer.ProjectMPresetPack
import java.io.File

/**
 * MilkDrop's picture, where the page puts it: drawn like any other picture,
 * so the frame's glass bends it and a page can write over it. While this is
 * on screen the engine runs, at the size of this view; off screen it stops
 * and gives its OpenGL context back.
 */
@Composable
internal fun MilkDropView(engine: MilkDropEngine, modifier: Modifier = Modifier) {
    val bytes = remember { PictureBytes() }
    DisposableEffect(engine) {
        onDispose { engine.stop() }
    }
    Canvas(
        modifier.onSizeChanged { size ->
            val (width, height) = MilkDropEngine.pictureSize(size.width, size.height)
            // The first size starts it; a later one is a new size for what runs.
            engine.start(width, height)
        },
    ) {
        // Read, so this is drawn again at each picture the engine makes.
        engine.frame
        val image = engine.picture { pixels, width, height -> bytes.image(pixels, width, height) } ?: return@Canvas
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            native.save()
            // OpenGL keeps the bottom row first.
            native.translate(0f, size.height)
            native.scale(1f, -1f)
            native.drawImageRect(
                image,
                Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
                Rect.makeWH(size.width, size.height),
                FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE),
                null,
                true,
            )
            native.restore()
            image.close()
        }
    }
}

/** The picture's bytes on the JVM's side, kept between frames so a frame allocates nothing of that size. */
private class PictureBytes {
    private var bytes = ByteArray(0)

    fun image(pixels: java.nio.ByteBuffer, width: Int, height: Int): Image {
        val size = width * height * 4
        if (bytes.size != size) bytes = ByteArray(size)
        pixels.get(bytes, 0, size)
        return Image.makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE), bytes, width * 4)
    }
}

/** MilkDrop's presets on this PC: the pack inside the program, unpacked once into the listener's own app data. */
internal object MilkDropPresets {
    private const val RESOURCE = "/" + ProjectMPresetPack.PACK_PATH

    /** `%LOCALAPPDATA%\Tryptify`, or the same idea elsewhere: what can be made again and is too big to roam. */
    fun dataDir(): File =
        System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { File(it, "Tryptify") }
            ?: File(File(System.getProperty("user.home"), ".cache"), "tryptify")

    /** Whether this build carries the pack. */
    val inThisBuild: Boolean get() = MilkDropPresets::class.java.getResource(RESOURCE) != null

    /** The presets, unpacked under [base] if they were not. Throws where this build has no pack. */
    fun install(base: File = File(dataDir(), "projectm")): InstalledProjectMAssets =
        ProjectMPresetPack(base) {
            MilkDropPresets::class.java.getResourceAsStream(RESOURCE) ?: throw IllegalStateException("the presets are not in this build")
        }.ensureInstalled()
}
