package android.graphics

import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.nio.Buffer
import java.nio.ByteBuffer

/**
 * Android's `Bitmap`, as far as the shared code uses it: pixels a
 * [BitmapShader] samples, written whole from a buffer
 * ([copyPixelsFromBuffer]: the 3D spectrogram's two height maps, new every
 * frame). The pixels are kept here as bytes and handed to Skia when a
 * shader is made from them.
 */
class Bitmap private constructor(val width: Int, val height: Int, val config: Config) {
    enum class Config(internal val bytesPerPixel: Int, internal val colorType: ColorType) {
        ALPHA_8(1, ColorType.ALPHA_8),
        ARGB_8888(4, ColorType.RGBA_8888),
    }

    internal val info: ImageInfo = ImageInfo(width, height, config.colorType, ColorAlphaType.PREMUL)
    internal val rowBytes: Int = width * config.bytesPerPixel
    internal val pixels = ByteArray(rowBytes * height)

    /** Goes up each time the pixels change: a shader made from an older count is stale. */
    @Volatile
    internal var generation = 0
        private set

    var isRecycled = false
        private set

    /** The buffer's bytes become the pixels, in the bitmap's own layout. The buffer's position moves past them. */
    fun copyPixelsFromBuffer(src: Buffer) {
        require(src is ByteBuffer) { "only a ByteBuffer is taken here" }
        require(src.remaining() >= pixels.size) { "the buffer holds ${src.remaining()} bytes, the bitmap ${pixels.size}" }
        src.get(pixels, 0, pixels.size)
        generation++
    }

    fun recycle() {
        isRecycled = true
    }

    companion object {
        /** A transparent bitmap, as Android makes one. */
        @JvmStatic
        fun createBitmap(width: Int, height: Int, config: Config): Bitmap = Bitmap(width, height, config)
    }
}
