package android.graphics

import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathDirection
import org.jetbrains.skia.PathFillMode
import org.jetbrains.skia.PathOp
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Path as SkPath

/** Android's `Path`. Skia's own no longer changes once made: this one is a builder and the path it last gave. */
open class Path() {
    enum class FillType(internal val skia: PathFillMode) {
        WINDING(PathFillMode.WINDING),
        EVEN_ODD(PathFillMode.EVEN_ODD),
        INVERSE_WINDING(PathFillMode.INVERSE_WINDING),
        INVERSE_EVEN_ODD(PathFillMode.INVERSE_EVEN_ODD),
    }

    enum class Direction(internal val skia: PathDirection) {
        CW(PathDirection.CLOCKWISE),
        CCW(PathDirection.COUNTER_CLOCKWISE),
    }

    enum class Op(internal val skia: PathOp) {
        DIFFERENCE(PathOp.DIFFERENCE),
        INTERSECT(PathOp.INTERSECT),
        UNION(PathOp.UNION),
        XOR(PathOp.XOR),
        REVERSE_DIFFERENCE(PathOp.REVERSE_DIFFERENCE),
    }

    private var builder = PathBuilder()
    private var made: SkPath? = null

    constructor(src: Path?) : this() {
        if (src != null) set(src)
    }

    internal constructor(skia: SkPath) : this() {
        take(skia)
    }

    /** The path as it is now. */
    internal val skia: SkPath get() = made ?: builder.snapshot().also { made = it }

    private inline fun change(edit: PathBuilder.() -> Unit) {
        made?.close()
        made = null
        builder.edit()
    }

    private fun take(path: SkPath) {
        fillType = FillType.entries.first { it.skia == path.fillMode }
        made?.close()
        made = null
        builder.close()
        builder = PathBuilder(path)
    }

    var fillType: FillType = FillType.WINDING
        set(value) {
            field = value
            change { setFillType(value.skia) }
        }

    val isEmpty: Boolean get() = skia.isEmpty
    val isConvex: Boolean get() = skia.isConvex

    fun isInverseFillType(): Boolean = fillType == FillType.INVERSE_WINDING || fillType == FillType.INVERSE_EVEN_ODD

    fun toggleInverseFillType() {
        fillType = FillType.entries[(fillType.ordinal + 2) % 4]
    }

    fun set(src: Path) {
        if (src !== this) take(src.skia)
    }

    /** Empty again, the fill type kept. */
    fun reset() {
        val kept = fillType
        change { reset() }
        fillType = kept
    }

    /** Empty again, the fill type as in a new path. */
    fun rewind() {
        change { reset() }
        fillType = FillType.WINDING
    }

    fun incReserve(extraPtCount: Int) = Unit

    fun moveTo(x: Float, y: Float) = change { moveTo(x, y) }
    fun rMoveTo(dx: Float, dy: Float) = change { rMoveTo(dx, dy) }
    fun lineTo(x: Float, y: Float) = change { lineTo(x, y) }
    fun rLineTo(dx: Float, dy: Float) = change { rLineTo(dx, dy) }
    fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) = change { quadTo(x1, y1, x2, y2) }
    fun rQuadTo(dx1: Float, dy1: Float, dx2: Float, dy2: Float) = change { rQuadTo(dx1, dy1, dx2, dy2) }
    fun conicTo(x1: Float, y1: Float, x2: Float, y2: Float, weight: Float) = change { conicTo(x1, y1, x2, y2, weight) }
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) =
        change { cubicTo(x1, y1, x2, y2, x3, y3) }

    fun rCubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) =
        change { rCubicTo(x1, y1, x2, y2, x3, y3) }

    fun arcTo(oval: RectF, startAngle: Float, sweepAngle: Float) = arcTo(oval, startAngle, sweepAngle, false)
    fun arcTo(oval: RectF, startAngle: Float, sweepAngle: Float, forceMoveTo: Boolean) =
        arcTo(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle, forceMoveTo)

    fun arcTo(
        left: Float, top: Float, right: Float, bottom: Float, startAngle: Float, sweepAngle: Float, forceMoveTo: Boolean,
    ) = change { arcTo(left, top, right, bottom, startAngle, sweepAngle, forceMoveTo) }

    fun close() = change { closePath() }

    fun addRect(rect: RectF, dir: Direction) = addRect(rect.left, rect.top, rect.right, rect.bottom, dir)
    fun addRect(left: Float, top: Float, right: Float, bottom: Float, dir: Direction) =
        change { addRect(left, top, right, bottom, dir.skia) }

    fun addOval(oval: RectF, dir: Direction) = addOval(oval.left, oval.top, oval.right, oval.bottom, dir)
    fun addOval(left: Float, top: Float, right: Float, bottom: Float, dir: Direction) =
        change { addOval(left, top, right, bottom, dir.skia) }

    fun addCircle(x: Float, y: Float, radius: Float, dir: Direction) = change { addCircle(x, y, radius, dir.skia) }

    fun addArc(oval: RectF, startAngle: Float, sweepAngle: Float) =
        addArc(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle)

    fun addArc(left: Float, top: Float, right: Float, bottom: Float, startAngle: Float, sweepAngle: Float) =
        change { addArc(left, top, right, bottom, startAngle, sweepAngle) }

    fun addRoundRect(rect: RectF, rx: Float, ry: Float, dir: Direction) =
        addRoundRect(rect.left, rect.top, rect.right, rect.bottom, rx, ry, dir)

    fun addRoundRect(left: Float, top: Float, right: Float, bottom: Float, rx: Float, ry: Float, dir: Direction) =
        change { addRRect(RRect.makeLTRB(left, top, right, bottom, rx, ry), dir.skia) }

    /** Eight radii: x and y for each corner, from the top left clockwise. */
    fun addRoundRect(rect: RectF, radii: FloatArray, dir: Direction) {
        if (radii.size < 8) throw IndexOutOfBoundsException("radii[] needs 8 values")
        change { addRRect(rect.left, rect.top, rect.right, rect.bottom, radii.copyOf(8), dir.skia) }
    }

    fun addPath(src: Path) = addPath(src, 0f, 0f)
    fun addPath(src: Path, dx: Float, dy: Float) {
        // Its own path would be closed by the change: a copy is added to itself.
        val other = if (src === this) Path(src) else src
        val from = other.skia
        change { addPath(from, dx, dy) }
    }

    fun addPath(src: Path, matrix: Matrix) {
        val other = if (src === this) Path(src) else src
        val from = other.skia
        change { addPath(from, matrix.skia) }
    }

    fun offset(dx: Float, dy: Float) = change { offset(dx, dy) }
    fun transform(matrix: Matrix) = change { transform(matrix.skia) }
    fun transform(matrix: Matrix, dst: Path?) {
        if (dst == null || dst === this) return transform(matrix)
        dst.set(this)
        dst.transform(matrix)
    }

    fun setLastPoint(dx: Float, dy: Float) = change { setLastPt(dx, dy) }

    fun op(path: Path, op: Op): Boolean = op(this, path, op)

    /** False, this path left as it was, when Skia cannot work it out. */
    fun op(path1: Path, path2: Path, op: Op): Boolean {
        val result = SkPath.makeCombining(path1.skia, path2.skia, op.skia) ?: return false
        take(result)
        result.close()
        return true
    }

    /** The box of every point, control points included. */
    fun computeBounds(bounds: RectF, exact: Boolean) {
        val b = skia.bounds
        bounds.set(b.left, b.top, b.right, b.bottom)
    }

    fun computeBounds(bounds: RectF) = computeBounds(bounds, true)
}

/** Android's `PathMeasure`, of the path as it was when given. */
class PathMeasure() {
    private var skia = org.jetbrains.skia.PathMeasure()

    constructor(path: Path?, forceClosed: Boolean) : this() {
        setPath(path, forceClosed)
    }

    fun setPath(path: Path?, forceClosed: Boolean) {
        skia.close()
        skia = org.jetbrains.skia.PathMeasure(path?.skia, forceClosed)
    }

    val length: Float get() = skia.length
    val isClosed: Boolean get() = skia.isClosed
    fun nextContour(): Boolean = skia.nextContour()

    fun getPosTan(distance: Float, pos: FloatArray?, tan: FloatArray?): Boolean {
        val at = skia.getPosition(distance) ?: return false
        val along = skia.getTangent(distance) ?: return false
        pos?.let { it[0] = at.x; it[1] = at.y }
        tan?.let { it[0] = along.x; it[1] = along.y }
        return true
    }

    fun getSegment(startD: Float, stopD: Float, dst: Path, startWithMoveTo: Boolean): Boolean {
        val part = PathBuilder()
        val done = skia.getSegment(startD, stopD, part, startWithMoveTo)
        if (done) {
            val path = part.snapshot()
            dst.addPath(Path(path))
            path.close()
        }
        part.close()
        return done
    }
}
