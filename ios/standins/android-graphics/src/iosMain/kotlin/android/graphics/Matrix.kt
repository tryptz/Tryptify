package android.graphics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.jetbrains.skia.Matrix33

/** Android's `Matrix`: nine floats, row by row, multiplied as Skia multiplies them (in doubles). */
class Matrix() {
    enum class ScaleToFit { FILL, START, CENTER, END }

    private val m = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    constructor(src: Matrix?) : this() {
        set(src)
    }

    val isIdentity: Boolean
        get() = m[0] == 1f && m[1] == 0f && m[2] == 0f && m[3] == 0f && m[4] == 1f && m[5] == 0f &&
            m[6] == 0f && m[7] == 0f && m[8] == 1f

    val isAffine: Boolean get() = m[6] == 0f && m[7] == 0f && m[8] == 1f

    /** Whether a rectangle stays one: scales, moves and quarter turns. */
    fun rectStaysRect(): Boolean {
        if (!isAffine) return false
        val straight = m[1] == 0f && m[3] == 0f && m[0] != 0f && m[4] != 0f
        val turned = m[0] == 0f && m[4] == 0f && m[1] != 0f && m[3] != 0f
        return straight || turned
    }

    internal val skia: Matrix33 get() = Matrix33(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8])

    fun set(src: Matrix?) {
        if (src == null) reset() else src.m.copyInto(m)
    }

    fun reset() = put(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    private fun put(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, g: Float, h: Float, i: Float) {
        m[0] = a; m[1] = b; m[2] = c
        m[3] = d; m[4] = e; m[5] = f
        m[6] = g; m[7] = h; m[8] = i
    }

    fun getValues(values: FloatArray) {
        if (values.size < 9) throw IndexOutOfBoundsException()
        m.copyInto(values)
    }

    fun setValues(values: FloatArray) {
        if (values.size < 9) throw IndexOutOfBoundsException()
        values.copyInto(m, 0, 0, 9)
    }

    fun setTranslate(dx: Float, dy: Float) = put(1f, 0f, dx, 0f, 1f, dy, 0f, 0f, 1f)
    fun setScale(sx: Float, sy: Float) = put(sx, 0f, 0f, 0f, sy, 0f, 0f, 0f, 1f)
    fun setScale(sx: Float, sy: Float, px: Float, py: Float) = put(sx, 0f, px - sx * px, 0f, sy, py - sy * py, 0f, 0f, 1f)
    fun setSkew(kx: Float, ky: Float) = put(1f, kx, 0f, ky, 1f, 0f, 0f, 0f, 1f)
    fun setSkew(kx: Float, ky: Float, px: Float, py: Float) = put(1f, kx, -kx * py, ky, 1f, -ky * px, 0f, 0f, 1f)
    fun setRotate(degrees: Float) = setRotate(degrees, 0f, 0f)

    fun setRotate(degrees: Float, px: Float, py: Float) {
        val radians = degrees * (PI.toFloat() / 180f)
        setSinCos(nearlyZero(sin(radians)), nearlyZero(cos(radians)), px, py)
    }

    fun setSinCos(s: Float, c: Float) = setSinCos(s, c, 0f, 0f)
    fun setSinCos(s: Float, c: Float, px: Float, py: Float) {
        val one = 1 - c
        put(c, -s, dot(s, py, one, px), s, c, dot(-s, px, one, py), 0f, 0f, 1f)
    }

    private fun nearlyZero(v: Float): Float = if (abs(v) <= 1f / (1 shl 16)) 0f else v

    /** This becomes a of b: b is applied first. */
    fun setConcat(a: Matrix, b: Matrix): Boolean {
        val x = a.m
        val y = b.m
        val out = FloatArray(9)
        for (row in 0 until 3) for (column in 0 until 3) {
            out[row * 3 + column] = (
                x[row * 3].toDouble() * y[column] +
                    x[row * 3 + 1].toDouble() * y[column + 3] +
                    x[row * 3 + 2].toDouble() * y[column + 6]
                ).toFloat()
        }
        out.copyInto(m)
        return true
    }

    fun preConcat(other: Matrix): Boolean = setConcat(this, other)
    fun postConcat(other: Matrix): Boolean = setConcat(other, this)

    private inline fun pre(set: Matrix.() -> Unit): Boolean = preConcat(Matrix().apply(set))
    private inline fun post(set: Matrix.() -> Unit): Boolean = postConcat(Matrix().apply(set))

    fun preTranslate(dx: Float, dy: Float): Boolean = pre { setTranslate(dx, dy) }
    fun preScale(sx: Float, sy: Float): Boolean = pre { setScale(sx, sy) }
    fun preScale(sx: Float, sy: Float, px: Float, py: Float): Boolean = pre { setScale(sx, sy, px, py) }
    fun preRotate(degrees: Float): Boolean = pre { setRotate(degrees) }
    fun preRotate(degrees: Float, px: Float, py: Float): Boolean = pre { setRotate(degrees, px, py) }
    fun preSkew(kx: Float, ky: Float): Boolean = pre { setSkew(kx, ky) }
    fun postTranslate(dx: Float, dy: Float): Boolean = post { setTranslate(dx, dy) }
    fun postScale(sx: Float, sy: Float): Boolean = post { setScale(sx, sy) }
    fun postScale(sx: Float, sy: Float, px: Float, py: Float): Boolean = post { setScale(sx, sy, px, py) }
    fun postRotate(degrees: Float): Boolean = post { setRotate(degrees) }
    fun postRotate(degrees: Float, px: Float, py: Float): Boolean = post { setRotate(degrees, px, py) }
    fun postSkew(kx: Float, ky: Float): Boolean = post { setSkew(kx, ky) }

    /** False, and a matrix that shows nothing, when [src] is empty. */
    fun setRectToRect(src: RectF, dst: RectF, stf: ScaleToFit): Boolean {
        if (src.isEmpty) {
            reset()
            return false
        }
        if (dst.isEmpty) {
            put(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
            return true
        }
        var sx = dst.width() / src.width()
        var sy = dst.height() / src.height()
        var xLarger = false
        if (stf != ScaleToFit.FILL) {
            if (sx > sy) {
                xLarger = true
                sx = sy
            } else {
                sy = sx
            }
        }
        var tx = dst.left - src.left * sx
        var ty = dst.top - src.top * sy
        if (stf == ScaleToFit.CENTER || stf == ScaleToFit.END) {
            var spare = if (xLarger) dst.width() - src.width() * sy else dst.height() - src.height() * sy
            if (stf == ScaleToFit.CENTER) spare *= 0.5f
            if (xLarger) tx += spare else ty += spare
        }
        put(sx, 0f, tx, 0f, sy, ty, 0f, 0f, 1f)
        return true
    }

    /** False when there is no way back; [inverse] is then left as it was. */
    fun invert(inverse: Matrix): Boolean {
        val a = DoubleArray(9) { m[it].toDouble() }
        val c0 = a[4] * a[8] - a[5] * a[7]
        val c1 = a[5] * a[6] - a[3] * a[8]
        val c2 = a[3] * a[7] - a[4] * a[6]
        val det = a[0] * c0 + a[1] * c1 + a[2] * c2
        if (abs(det) <= 1.0 / (4096.0 * 4096.0 * 4096.0)) return false
        val k = 1.0 / det
        inverse.put(
            (c0 * k).toFloat(), ((a[2] * a[7] - a[1] * a[8]) * k).toFloat(), ((a[1] * a[5] - a[2] * a[4]) * k).toFloat(),
            (c1 * k).toFloat(), ((a[0] * a[8] - a[2] * a[6]) * k).toFloat(), ((a[2] * a[3] - a[0] * a[5]) * k).toFloat(),
            (c2 * k).toFloat(), ((a[1] * a[6] - a[0] * a[7]) * k).toFloat(), ((a[0] * a[4] - a[1] * a[3]) * k).toFloat(),
        )
        return true
    }

    fun mapPoints(pts: FloatArray) = mapPoints(pts, 0, pts, 0, pts.size shr 1)
    fun mapPoints(dst: FloatArray, src: FloatArray) {
        if (dst.size != src.size) throw IndexOutOfBoundsException()
        mapPoints(dst, 0, src, 0, dst.size shr 1)
    }

    fun mapPoints(dst: FloatArray, dstIndex: Int, src: FloatArray, srcIndex: Int, pointCount: Int) {
        for (i in 0 until pointCount) {
            val x = src[srcIndex + i * 2]
            val y = src[srcIndex + i * 2 + 1]
            val w = if (isAffine) 1f else m[6] * x + m[7] * y + m[8]
            val k = if (w == 0f) 0f else 1f / w
            dst[dstIndex + i * 2] = (m[0] * x + m[1] * y + m[2]) * k
            dst[dstIndex + i * 2 + 1] = (m[3] * x + m[4] * y + m[5]) * k
        }
    }

    /** Directions: turned and scaled, not moved. */
    fun mapVectors(vecs: FloatArray) {
        for (i in 0 until vecs.size - 1 step 2) {
            val x = vecs[i]
            val y = vecs[i + 1]
            vecs[i] = m[0] * x + m[1] * y
            vecs[i + 1] = m[3] * x + m[4] * y
        }
    }

    fun mapRect(rect: RectF): Boolean = mapRect(rect, rect)

    /** The box round the four corners. */
    fun mapRect(dst: RectF, src: RectF): Boolean {
        val p = floatArrayOf(src.left, src.top, src.right, src.top, src.right, src.bottom, src.left, src.bottom)
        mapPoints(p)
        dst.set(
            min(min(p[0], p[2]), min(p[4], p[6])), min(min(p[1], p[3]), min(p[5], p[7])),
            max(max(p[0], p[2]), max(p[4], p[6])), max(max(p[1], p[3]), max(p[5], p[7])),
        )
        return rectStaysRect()
    }

    fun mapRadius(radius: Float): Float {
        val v = floatArrayOf(radius, 0f, 0f, radius)
        mapVectors(v)
        return sqrt(PointF.length(v[0], v[1]) * PointF.length(v[2], v[3]))
    }

    override fun equals(other: Any?): Boolean = other is Matrix && m.contentEquals(other.m)
    override fun hashCode(): Int = 44
    override fun toString(): String = "Matrix{[${m[0]}, ${m[1]}, ${m[2]}][${m[3]}, ${m[4]}, ${m[5]}][${m[6]}, ${m[7]}, ${m[8]}]}"

    companion object {
        const val MSCALE_X = 0
        const val MSKEW_X = 1
        const val MTRANS_X = 2
        const val MSKEW_Y = 3
        const val MSCALE_Y = 4
        const val MTRANS_Y = 5
        const val MPERSP_0 = 6
        const val MPERSP_1 = 7
        const val MPERSP_2 = 8

        private fun dot(a: Float, b: Float, c: Float, d: Float): Float = a * b + c * d
    }
}
