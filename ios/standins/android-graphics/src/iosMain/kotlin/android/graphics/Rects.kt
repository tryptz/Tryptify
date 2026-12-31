package android.graphics

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Android's `Rect`: whole pixels, right and bottom outside it. */
class Rect(var left: Int, var top: Int, var right: Int, var bottom: Int) {
    constructor() : this(0, 0, 0, 0)
    constructor(r: Rect?) : this(r?.left ?: 0, r?.top ?: 0, r?.right ?: 0, r?.bottom ?: 0)

    val isEmpty: Boolean get() = left >= right || top >= bottom
    fun width(): Int = right - left
    fun height(): Int = bottom - top
    fun centerX(): Int = (left + right) shr 1
    fun centerY(): Int = (top + bottom) shr 1
    fun exactCenterX(): Float = (left + right) * 0.5f
    fun exactCenterY(): Float = (top + bottom) * 0.5f

    fun setEmpty() = set(0, 0, 0, 0)
    fun set(src: Rect) = set(src.left, src.top, src.right, src.bottom)
    fun set(left: Int, top: Int, right: Int, bottom: Int) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
    }

    fun offset(dx: Int, dy: Int) = set(left + dx, top + dy, right + dx, bottom + dy)
    fun offsetTo(newLeft: Int, newTop: Int) = set(newLeft, newTop, right + newLeft - left, bottom + newTop - top)
    fun inset(dx: Int, dy: Int) = set(left + dx, top + dy, right - dx, bottom - dy)

    fun contains(x: Int, y: Int): Boolean = !isEmpty && x >= left && x < right && y >= top && y < bottom
    fun contains(r: Rect): Boolean = !isEmpty && left <= r.left && top <= r.top && right >= r.right && bottom >= r.bottom

    fun intersect(r: Rect): Boolean = intersect(r.left, r.top, r.right, r.bottom)
    fun intersect(left: Int, top: Int, right: Int, bottom: Int): Boolean {
        if (!intersects(left, top, right, bottom)) return false
        set(max(this.left, left), max(this.top, top), min(this.right, right), min(this.bottom, bottom))
        return true
    }

    fun intersects(left: Int, top: Int, right: Int, bottom: Int): Boolean =
        this.left < right && left < this.right && this.top < bottom && top < this.bottom

    fun union(r: Rect) = union(r.left, r.top, r.right, r.bottom)
    fun union(left: Int, top: Int, right: Int, bottom: Int) {
        if (left >= right || top >= bottom) return
        if (isEmpty) return set(left, top, right, bottom)
        set(min(this.left, left), min(this.top, top), max(this.right, right), max(this.bottom, bottom))
    }

    fun sort() = set(min(left, right), min(top, bottom), max(left, right), max(top, bottom))

    override fun equals(other: Any?): Boolean =
        other is Rect && left == other.left && top == other.top && right == other.right && bottom == other.bottom

    override fun hashCode(): Int = 31 * (31 * (31 * left + top) + right) + bottom
    override fun toString(): String = "Rect($left, $top - $right, $bottom)"

    companion object {
        fun intersects(a: Rect, b: Rect): Boolean = a.intersects(b.left, b.top, b.right, b.bottom)
    }
}

/** Android's `RectF`. */
class RectF(var left: Float, var top: Float, var right: Float, var bottom: Float) {
    constructor() : this(0f, 0f, 0f, 0f)
    constructor(r: RectF?) : this(r?.left ?: 0f, r?.top ?: 0f, r?.right ?: 0f, r?.bottom ?: 0f)
    constructor(r: Rect?) : this(
        (r?.left ?: 0).toFloat(), (r?.top ?: 0).toFloat(), (r?.right ?: 0).toFloat(), (r?.bottom ?: 0).toFloat(),
    )

    val isEmpty: Boolean get() = left >= right || top >= bottom
    fun width(): Float = right - left
    fun height(): Float = bottom - top
    fun centerX(): Float = (left + right) * 0.5f
    fun centerY(): Float = (top + bottom) * 0.5f

    fun setEmpty() = set(0f, 0f, 0f, 0f)
    fun set(src: RectF) = set(src.left, src.top, src.right, src.bottom)
    fun set(src: Rect) = set(src.left.toFloat(), src.top.toFloat(), src.right.toFloat(), src.bottom.toFloat())
    fun set(left: Float, top: Float, right: Float, bottom: Float) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
    }

    fun offset(dx: Float, dy: Float) = set(left + dx, top + dy, right + dx, bottom + dy)
    fun offsetTo(newLeft: Float, newTop: Float) = set(newLeft, newTop, right + newLeft - left, bottom + newTop - top)
    fun inset(dx: Float, dy: Float) = set(left + dx, top + dy, right - dx, bottom - dy)

    fun contains(x: Float, y: Float): Boolean = !isEmpty && x >= left && x < right && y >= top && y < bottom
    fun contains(r: RectF): Boolean = !isEmpty && left <= r.left && top <= r.top && right >= r.right && bottom >= r.bottom
    fun contains(left: Float, top: Float, right: Float, bottom: Float): Boolean =
        !isEmpty && this.left <= left && this.top <= top && this.right >= right && this.bottom >= bottom

    fun intersect(r: RectF): Boolean = intersect(r.left, r.top, r.right, r.bottom)
    fun intersect(left: Float, top: Float, right: Float, bottom: Float): Boolean {
        if (!intersects(left, top, right, bottom)) return false
        set(max(this.left, left), max(this.top, top), min(this.right, right), min(this.bottom, bottom))
        return true
    }

    fun intersects(left: Float, top: Float, right: Float, bottom: Float): Boolean =
        this.left < right && left < this.right && this.top < bottom && top < this.bottom

    fun union(r: RectF) = union(r.left, r.top, r.right, r.bottom)
    fun union(left: Float, top: Float, right: Float, bottom: Float) {
        if (left >= right || top >= bottom) return
        if (isEmpty) return set(left, top, right, bottom)
        set(min(this.left, left), min(this.top, top), max(this.right, right), max(this.bottom, bottom))
    }

    fun union(x: Float, y: Float) = set(min(left, x), min(top, y), max(right, x), max(bottom, y))
    fun sort() = set(min(left, right), min(top, bottom), max(left, right), max(top, bottom))

    fun round(dst: Rect) = dst.set(rounded(left), rounded(top), rounded(right), rounded(bottom))
    fun roundOut(dst: Rect) = dst.set(
        kotlin.math.floor(left).toInt(), kotlin.math.floor(top).toInt(),
        kotlin.math.ceil(right).toInt(), kotlin.math.ceil(bottom).toInt(),
    )

    private fun rounded(v: Float): Int = kotlin.math.floor(v.toDouble() + 0.5).toInt()

    internal val skia: org.jetbrains.skia.Rect
        get() = org.jetbrains.skia.Rect(left, top, right, bottom)

    override fun equals(other: Any?): Boolean =
        other is RectF && left == other.left && top == other.top && right == other.right && bottom == other.bottom

    override fun hashCode(): Int = 31 * (31 * (31 * left.toBits() + top.toBits()) + right.toBits()) + bottom.toBits()
    override fun toString(): String = "RectF($left, $top, $right, $bottom)"

    companion object {
        fun intersects(a: RectF, b: RectF): Boolean = a.intersects(b.left, b.top, b.right, b.bottom)
    }
}

class Point(var x: Int, var y: Int) {
    constructor() : this(0, 0)

    fun set(x: Int, y: Int) {
        this.x = x
        this.y = y
    }

    override fun equals(other: Any?): Boolean = other is Point && x == other.x && y == other.y
    override fun hashCode(): Int = 31 * x + y
    override fun toString(): String = "Point($x, $y)"
}

class PointF(var x: Float, var y: Float) {
    constructor() : this(0f, 0f)

    fun set(x: Float, y: Float) {
        this.x = x
        this.y = y
    }

    fun set(p: PointF) = set(p.x, p.y)
    fun offset(dx: Float, dy: Float) = set(x + dx, y + dy)
    fun negate() = set(-x, -y)
    fun length(): Float = length(x, y)

    override fun equals(other: Any?): Boolean = other is PointF && x == other.x && y == other.y
    override fun hashCode(): Int = 31 * x.toBits() + y.toBits()
    override fun toString(): String = "PointF($x, $y)"

    companion object {
        fun length(x: Float, y: Float): Float = sqrt(x.toDouble() * x + y.toDouble() * y).toFloat()
    }
}
