package android.graphics

import org.jetbrains.skia.Matrix33

/**
 * Android's `BitmapShader`: a bitmap as a shader. On Android it goes on
 * showing a bitmap whose pixels are written again; Skia's is of the pixels as
 * they were, so this one is made again when the bitmap has changed.
 */
class BitmapShader(
    private val bitmap: Bitmap,
    private val tileX: TileMode,
    private val tileY: TileMode,
) : Shader() {
    init {
        require(!bitmap.isRecycled) { "Bitmap must not be recycled" }
    }

    /**
     * [FILTER_MODE_DEFAULT] follows the paint. A shader given to a
     * [RuntimeShader] has no paint, and is then not smoothed at all.
     */
    var filterMode: Int = FILTER_MODE_DEFAULT
        set(value) {
            require(value in FILTER_MODE_DEFAULT..FILTER_MODE_LINEAR) { "Invalid filter mode $value" }
            if (field != value) {
                field = value
                discard()
            }
        }

    /** Java's way of saying it, which one of the app's files uses. */
    fun setFilterMode(mode: Int) {
        filterMode = mode
    }

    private var madeAt = -1

    override fun isStale(filtered: Boolean): Boolean = madeAt != bitmap.generation

    override fun create(filtered: Boolean, matrix: Matrix33?): org.jetbrains.skia.Shader {
        val smooth = if (filterMode == FILTER_MODE_DEFAULT) filtered else filterMode == FILTER_MODE_LINEAR
        return bitmap.withImage { image ->
            madeAt = bitmap.generation
            image.makeShader(tileX.skia, tileY.skia, if (smooth) Bitmap.LINEAR else Bitmap.NEAREST, matrix)
        }
    }

    companion object {
        const val FILTER_MODE_DEFAULT = 0
        const val FILTER_MODE_NEAREST = 1
        const val FILTER_MODE_LINEAR = 2
    }
}
