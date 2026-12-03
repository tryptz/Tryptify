package android.graphics

import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode

/**
 * Android's `BitmapShader`: a bitmap as a shader.
 *
 * On Android the shader goes on showing a bitmap whose pixels are written
 * again. Skia's shader is of the pixels as they were when it was made, so
 * this one is made again when the bitmap has changed since.
 */
class BitmapShader(
    private val bitmap: Bitmap,
    private val tileX: TileMode,
    private val tileY: TileMode,
) : Shader() {
    /** [FILTER_MODE_DEFAULT] follows the paint on Android, whose default is to filter: linear here. */
    var filterMode: Int = FILTER_MODE_DEFAULT
        set(value) {
            if (field != value) {
                field = value
                made = null
            }
        }

    private var made: org.jetbrains.skia.Shader? = null
    private var madeAt = -1

    override val skia: org.jetbrains.skia.Shader
        get() {
            val current = made
            if (current != null && madeAt == bitmap.generation) return current
            current?.close()
            val sampling = FilterMipmap(
                if (filterMode == FILTER_MODE_NEAREST) FilterMode.NEAREST else FilterMode.LINEAR,
                MipmapMode.NONE,
            )
            val fresh = Image.makeRaster(bitmap.info, bitmap.pixels, bitmap.rowBytes).use { image ->
                image.makeShader(tileX.skia, tileY.skia, sampling, null)
            }
            made = fresh
            madeAt = bitmap.generation
            return fresh
        }

    companion object {
        const val FILTER_MODE_DEFAULT = 0
        const val FILTER_MODE_NEAREST = 1
        const val FILTER_MODE_LINEAR = 2
    }
}
