package android.graphics

import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ImageInfo

/**
 * Android's `Bitmap`, as far as the shared glass code uses it: pixels a
 * [BitmapShader] can sample. [of] is this build's way in, for a cover
 * decoded by Skia.
 */
class Bitmap private constructor(internal val skia: org.jetbrains.skia.Bitmap) {
    enum class Config { ARGB_8888 }

    val width: Int get() = skia.width
    val height: Int get() = skia.height

    companion object {
        /** A transparent bitmap, as Android makes one. */
        @JvmStatic
        fun createBitmap(width: Int, height: Int, @Suppress("UNUSED_PARAMETER") config: Config): Bitmap {
            val pixels = org.jetbrains.skia.Bitmap()
            pixels.allocPixels(ImageInfo.makeN32(width, height, ColorAlphaType.PREMUL))
            pixels.erase(0)
            return Bitmap(pixels)
        }

        fun of(pixels: org.jetbrains.skia.Bitmap): Bitmap = Bitmap(pixels)
    }
}
