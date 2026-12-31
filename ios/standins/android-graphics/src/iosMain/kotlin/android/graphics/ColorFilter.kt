package android.graphics

import org.jetbrains.skia.ColorFilter as SkColorFilter
import org.jetbrains.skia.ColorMatrix as SkColorMatrix

/** Android's `ColorFilter`, over Skia's. Null when the filter would change nothing. */
open class ColorFilter internal constructor(internal val skia: SkColorFilter?)

/** One colour blended with every pixel: [color] is the source, the pixel the destination. */
class BlendModeColorFilter(val color: Int, val mode: BlendMode) : ColorFilter(SkColorFilter.makeBlend(color, mode.skia))

class PorterDuffColorFilter(color: Int, mode: PorterDuff.Mode) : ColorFilter(SkColorFilter.makeBlend(color, mode.skia))

/** Each channel times [mul], plus [add]; alpha as it was. */
class LightingColorFilter(mul: Int, add: Int) : ColorFilter(SkColorFilter.makeLighting(mul, add))

class ColorMatrixColorFilter(array: FloatArray) : ColorFilter(SkColorFilter.makeMatrix(inUnits(array))) {
    constructor(matrix: ColorMatrix) : this(matrix.array)

    private companion object {
        /** Android's fifth column is in 0..255, Skia's in 0..1. */
        fun inUnits(m: FloatArray): SkColorMatrix {
            if (m.size < 20) throw IndexOutOfBoundsException()
            val out = m.copyOf(20)
            for (i in 4 until 20 step 5) out[i] = out[i] / 255f
            return SkColorMatrix(out)
        }
    }
}

/** Android's 4 by 5 colour matrix. */
class ColorMatrix() {
    val array = FloatArray(20)

    init {
        reset()
    }

    constructor(src: FloatArray) : this() {
        set(src)
    }

    constructor(src: ColorMatrix) : this(src.array)

    fun reset() {
        array.fill(0f)
        array[0] = 1f
        array[6] = 1f
        array[12] = 1f
        array[18] = 1f
    }

    fun set(src: ColorMatrix) = set(src.array)
    fun set(src: FloatArray) {
        src.copyInto(array, 0, 0, 20)
    }

    fun setScale(rScale: Float, gScale: Float, bScale: Float, aScale: Float) {
        array.fill(0f)
        array[0] = rScale
        array[6] = gScale
        array[12] = bScale
        array[18] = aScale
    }

    fun setSaturation(sat: Float) {
        reset()
        val inv = 1 - sat
        val r = 0.213f * inv
        val g = 0.715f * inv
        val b = 0.072f * inv
        array[0] = r + sat; array[1] = g; array[2] = b
        array[5] = r; array[6] = g + sat; array[7] = b
        array[10] = r; array[11] = g; array[12] = b + sat
    }

    /** This becomes matA of matB. */
    fun setConcat(matA: ColorMatrix, matB: ColorMatrix) {
        val a = matA.array
        val b = matB.array
        val out = FloatArray(20)
        var index = 0
        for (j in 0 until 20 step 5) {
            for (i in 0 until 4) {
                out[index++] = a[j] * b[i] + a[j + 1] * b[i + 5] + a[j + 2] * b[i + 10] + a[j + 3] * b[i + 15]
            }
            out[index++] = a[j] * b[4] + a[j + 1] * b[9] + a[j + 2] * b[14] + a[j + 3] * b[19] + a[j + 4]
        }
        out.copyInto(array)
    }

    fun preConcat(prematrix: ColorMatrix) = setConcat(this, prematrix)
    fun postConcat(postmatrix: ColorMatrix) = setConcat(postmatrix, this)
}
