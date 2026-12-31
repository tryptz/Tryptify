package android.graphics

import org.jetbrains.skia.ClipMode
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Canvas as SkCanvas
import org.jetbrains.skia.Paint as SkPaint

/**
 * Android's `Canvas`, over Skia's: a bitmap's, or the one Compose is drawing
 * on (`nativeCanvas`), which costs one small object to wrap.
 */
open class Canvas private constructor(private var sk: SkCanvas?, private var bitmap: Bitmap?) {
    enum class VertexMode(internal val skia: org.jetbrains.skia.VertexMode) {
        TRIANGLES(org.jetbrains.skia.VertexMode.TRIANGLES),
        TRIANGLE_STRIP(org.jetbrains.skia.VertexMode.TRIANGLE_STRIP),
        TRIANGLE_FAN(org.jetbrains.skia.VertexMode.TRIANGLE_FAN),
    }

    /** One that draws nowhere until it is given a bitmap. */
    constructor() : this(null, null)

    constructor(skia: SkCanvas) : this(skia, null)

    constructor(bitmap: Bitmap) : this(null, null) {
        setBitmap(bitmap)
    }

    fun setBitmap(bitmap: Bitmap?) {
        if (bitmap != null) {
            check(!bitmap.isRecycled) { "Canvas: trying to use a recycled bitmap $bitmap" }
            check(bitmap.isMutable) { "Immutable bitmap passed to Canvas constructor" }
        }
        this.bitmap = bitmap
        sk = bitmap?.let { SkCanvas(it.forCanvas()) }
    }

    /** Skia's own canvas. */
    val skia: SkCanvas get() = sk ?: NOWHERE

    private inline fun draw(block: (SkCanvas) -> Unit) {
        block(skia)
        bitmap?.changed()
    }

    /** [block] for the paint's shadow, moved, and then for what is drawn itself. */
    private inline fun draw(paint: Paint, block: (SkCanvas, SkPaint) -> Unit) = draw { canvas ->
        paint.layers { dx, dy, p ->
            if (dx == 0f && dy == 0f) {
                block(canvas, p)
            } else {
                canvas.save()
                canvas.translate(dx, dy)
                block(canvas, p)
                canvas.restore()
            }
        }
    }

    val isHardwareAccelerated: Boolean get() = bitmap == null
    val width: Int get() = bitmap?.width ?: clipBounds.width()
    val height: Int get() = bitmap?.height ?: clipBounds.height()

    /** What can still be drawn on, in this canvas's own measure. */
    val clipBounds: Rect
        get() = Rect().also { getClipBounds(it) }

    fun getClipBounds(bounds: Rect): Boolean {
        val b = skia.localClipBounds
        RectF(b.left, b.top, b.right, b.bottom).roundOut(bounds)
        return !bounds.isEmpty
    }

    // --- the matrix and the clip

    val saveCount: Int get() = skia.saveCount
    fun save(): Int = skia.save()
    fun restore() {
        // A layer is drawn as it is closed.
        skia.restore()
        bitmap?.changed()
    }

    fun restoreToCount(saveCount: Int) {
        require(saveCount >= 1) { "Underflow in restoreToCount - more restores than saves" }
        skia.restoreToCount(saveCount)
        bitmap?.changed()
    }

    fun saveLayer(bounds: RectF?, paint: Paint?): Int = skia.saveLayer(bounds?.skia, paint?.skia())
    fun saveLayer(left: Float, top: Float, right: Float, bottom: Float, paint: Paint?): Int =
        skia.saveLayer(left, top, right, bottom, paint?.skia())

    fun saveLayerAlpha(bounds: RectF?, alpha: Int): Int {
        val paint = SkPaint()
        paint.color = alpha.coerceIn(0, 255) shl 24
        return skia.saveLayer(bounds?.skia, paint).also { paint.close() }
    }

    fun saveLayerAlpha(left: Float, top: Float, right: Float, bottom: Float, alpha: Int): Int =
        saveLayerAlpha(RectF(left, top, right, bottom), alpha)

    fun translate(dx: Float, dy: Float) {
        if (dx != 0f || dy != 0f) skia.translate(dx, dy)
    }

    fun scale(sx: Float, sy: Float) {
        if (sx != 1f || sy != 1f) skia.scale(sx, sy)
    }

    fun scale(sx: Float, sy: Float, px: Float, py: Float) {
        if (sx == 1f && sy == 1f) return
        skia.translate(px, py)
        skia.scale(sx, sy)
        skia.translate(-px, -py)
    }

    fun rotate(degrees: Float) {
        if (degrees != 0f) skia.rotate(degrees)
    }

    fun rotate(degrees: Float, px: Float, py: Float) {
        if (degrees != 0f) skia.rotate(degrees, px, py)
    }

    fun skew(sx: Float, sy: Float) {
        if (sx != 0f || sy != 0f) skia.skew(sx, sy)
    }

    fun concat(matrix: Matrix?) {
        if (matrix != null) skia.concat(matrix.skia)
    }

    fun setMatrix(matrix: Matrix?) {
        skia.setMatrix(matrix?.skia ?: Matrix33.IDENTITY)
    }

    // A canvas clips with soft edges on the GPU and hard ones in a bitmap, as Android's two do.
    private val softClip: Boolean get() = bitmap == null

    private val hasClip: Boolean get() = skia.localClipBounds.let { it.right > it.left && it.bottom > it.top }

    fun clipRect(rect: RectF): Boolean = clipRect(rect.left, rect.top, rect.right, rect.bottom)
    fun clipRect(rect: Rect): Boolean = clipRect(rect.left, rect.top, rect.right, rect.bottom)
    fun clipRect(left: Int, top: Int, right: Int, bottom: Int): Boolean =
        clipRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    fun clipRect(left: Float, top: Float, right: Float, bottom: Float): Boolean {
        skia.clipRect(left, top, right, bottom, ClipMode.INTERSECT, softClip)
        return hasClip
    }

    fun clipOutRect(rect: RectF): Boolean = clipOutRect(rect.left, rect.top, rect.right, rect.bottom)
    fun clipOutRect(left: Float, top: Float, right: Float, bottom: Float): Boolean {
        skia.clipRect(left, top, right, bottom, ClipMode.DIFFERENCE, softClip)
        return hasClip
    }

    fun clipPath(path: Path): Boolean {
        skia.clipPath(path.skia, ClipMode.INTERSECT, softClip)
        return hasClip
    }

    fun clipOutPath(path: Path): Boolean {
        skia.clipPath(path.skia, ClipMode.DIFFERENCE, softClip)
        return hasClip
    }

    fun quickReject(rect: RectF): Boolean = quickReject(rect.left, rect.top, rect.right, rect.bottom)
    fun quickReject(left: Float, top: Float, right: Float, bottom: Float): Boolean {
        val b = skia.localClipBounds
        return !(left < b.right && b.left < right && top < b.bottom && b.top < bottom)
    }

    // --- colour over everything

    fun drawColor(color: Int) = drawColor(color, org.jetbrains.skia.BlendMode.SRC_OVER)
    fun drawColor(color: Int, mode: PorterDuff.Mode) = drawColor(color, mode.skia)
    fun drawColor(color: Int, mode: BlendMode) = drawColor(color, mode.skia)

    private fun drawColor(color: Int, mode: org.jetbrains.skia.BlendMode) = draw { canvas ->
        val paint = SkPaint()
        paint.color = color
        paint.blendMode = mode
        canvas.drawPaint(paint)
        paint.close()
    }

    fun drawRGB(r: Int, g: Int, b: Int) = drawColor(Color.rgb(r, g, b))
    fun drawARGB(a: Int, r: Int, g: Int, b: Int) = drawColor(Color.argb(a, r, g, b))
    fun drawPaint(paint: Paint) = draw { it.drawPaint(paint.skia()) }

    // --- shapes

    fun drawPoint(x: Float, y: Float, paint: Paint) = draw(paint) { canvas, p -> canvas.drawPoint(x, y, p) }
    fun drawPoints(pts: FloatArray, paint: Paint) = drawPoints(pts, 0, pts.size, paint)

    /** [count] numbers, two to a point. */
    fun drawPoints(pts: FloatArray, offset: Int, count: Int, paint: Paint) {
        if (count < 2) return
        val part = part(pts, offset, count)
        draw(paint) { canvas, p -> canvas.drawPoints(part, p) }
    }

    fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float, paint: Paint) =
        draw(paint) { canvas, p -> canvas.drawLine(startX, startY, stopX, stopY, p) }

    fun drawLines(pts: FloatArray, paint: Paint) = drawLines(pts, 0, pts.size, paint)

    /** [count] numbers, four to a line. */
    fun drawLines(pts: FloatArray, offset: Int, count: Int, paint: Paint) {
        if (count < 4) return
        val part = part(pts, offset, count)
        draw(paint) { canvas, p -> canvas.drawLines(part, p) }
    }

    fun drawRect(rect: RectF, paint: Paint) = drawRect(rect.left, rect.top, rect.right, rect.bottom, paint)
    fun drawRect(r: Rect, paint: Paint) =
        drawRect(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat(), paint)

    fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) =
        draw(paint) { canvas, p -> canvas.drawRect(left, top, right, bottom, p) }

    fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) =
        drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, rx, ry, paint)

    fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, rx: Float, ry: Float, paint: Paint) {
        if (rx <= 0f || ry <= 0f) return drawRect(left, top, right, bottom, paint)
        draw(paint) { canvas, p -> canvas.drawRRect(RRect.makeLTRB(left, top, right, bottom, rx, ry), p) }
    }

    fun drawOval(oval: RectF, paint: Paint) = drawOval(oval.left, oval.top, oval.right, oval.bottom, paint)
    fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) =
        draw(paint) { canvas, p -> canvas.drawOval(left, top, right, bottom, p) }

    fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) =
        draw(paint) { canvas, p -> canvas.drawCircle(cx, cy, radius, p) }

    fun drawArc(oval: RectF, startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint) =
        drawArc(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle, useCenter, paint)

    fun drawArc(
        left: Float, top: Float, right: Float, bottom: Float,
        startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint,
    ) = draw(paint) { canvas, p -> canvas.drawArc(left, top, right, bottom, startAngle, sweepAngle, useCenter, p) }

    fun drawPath(path: Path, paint: Paint) = draw(paint) { canvas, p -> canvas.drawPath(path.skia, p) }

    /**
     * Triangles, each corner with a place in the paint's shader ([texs]) and a
     * colour multiplied with it ([colors]). [vertexCount] counts numbers, two
     * to a corner; a null [paint] is Android's own mistake to make.
     */
    fun drawVertices(
        mode: VertexMode,
        vertexCount: Int,
        verts: FloatArray,
        vertOffset: Int,
        texs: FloatArray?,
        texOffset: Int,
        colors: IntArray?,
        colorOffset: Int,
        indices: ShortArray?,
        indexOffset: Int,
        indexCount: Int,
        paint: Paint,
    ) {
        if (vertexCount < 2) return
        val count = vertexCount and 1.inv()
        val at = part(verts, vertOffset, count)
        val from = texs?.let { part(it, texOffset, count) }
        val tint = colors?.let {
            check(colorOffset, count / 2, it.size)
            if (colorOffset == 0 && it.size == count / 2) it else it.copyOfRange(colorOffset, colorOffset + count / 2)
        }
        val order = indices?.takeIf { indexCount > 0 }?.let {
            check(indexOffset, indexCount, it.size)
            if (indexOffset == 0 && it.size == indexCount) it else it.copyOfRange(indexOffset, indexOffset + indexCount)
        }
        draw { it.drawVertices(mode.skia, at, tint, from, order, org.jetbrains.skia.BlendMode.MODULATE, paint.skia()) }
    }

    /** Skia here takes a whole array: the part asked for, copied unless it is all of it. */
    private fun part(values: FloatArray, offset: Int, count: Int): FloatArray {
        check(offset, count, values.size)
        return if (offset == 0 && count == values.size) values else values.copyOfRange(offset, offset + count)
    }

    private fun check(offset: Int, count: Int, size: Int) {
        if (offset or count < 0 || offset + count > size) throw IndexOutOfBoundsException()
    }

    // --- pictures

    fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) =
        drawBitmap(bitmap, null, RectF(left, top, left + bitmap.width, top + bitmap.height), paint)

    fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: Rect, paint: Paint?) = drawBitmap(bitmap, src, RectF(dst), paint)

    /** The part [src] of the picture, all of it when null, stretched over [dst]. */
    fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: RectF, paint: Paint?) {
        check(!bitmap.isRecycled) { "Canvas: trying to use a recycled bitmap $bitmap" }
        val from = if (src == null) {
            org.jetbrains.skia.Rect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        } else {
            org.jetbrains.skia.Rect(src.left.toFloat(), src.top.toFloat(), src.right.toFloat(), src.bottom.toFloat())
        }
        val to = dst.skia
        val sampling = if (paint?.isFilterBitmap == true) Bitmap.LINEAR else Bitmap.NEAREST
        bitmap.withImage { image ->
            if (paint == null) {
                draw { it.drawImageRect(image, from, to, sampling, null, false) }
            } else {
                draw(paint) { canvas, p -> canvas.drawImageRect(image, from, to, sampling, p, false) }
            }
        }
    }

    fun drawBitmap(bitmap: Bitmap, matrix: Matrix, paint: Paint?) {
        skia.save()
        skia.concat(matrix.skia)
        drawBitmap(bitmap, 0f, 0f, paint)
        skia.restore()
    }

    // --- text

    fun drawText(text: String, x: Float, y: Float, paint: Paint) = drawLine(text, x, y, paint)
    fun drawText(text: String, start: Int, end: Int, x: Float, y: Float, paint: Paint) =
        drawLine(text.substring(start, end), x, y, paint)

    fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: Paint) =
        drawLine(text.substring(start, end), x, y, paint)

    fun drawText(text: CharArray, index: Int, count: Int, x: Float, y: Float, paint: Paint) =
        drawLine(text.concatToString(index, index + count), x, y, paint)

    fun drawTextRun(
        text: CharSequence, start: Int, end: Int, contextStart: Int, contextEnd: Int,
        x: Float, y: Float, isRtl: Boolean, paint: Paint,
    ) = drawLine(text.substring(start, end), x, y, paint)

    /** [y] is the line the letters stand on. */
    private fun drawLine(text: String, x: Float, y: Float, paint: Paint) {
        if (text.isEmpty()) return
        val wide = paint.advance(text)
        val left = when (paint.textAlign) {
            Paint.Align.LEFT -> x
            Paint.Align.CENTER -> x - wide / 2f
            Paint.Align.RIGHT -> x - wide
        }
        draw(paint) { canvas, p ->
            if (paint.letterSpacing == 0f) {
                canvas.drawTextLine(paint.line(text), left, y, p)
            } else {
                spaced(canvas, text, left, y, paint, p)
            }
            if (paint.isUnderlineText || paint.isStrikeThruText) {
                val m = paint.fontMetrics
                val thick = paint.textSize / 18f
                if (paint.isUnderlineText) canvas.drawRect(left, y + m.descent * 0.4f, left + wide, y + m.descent * 0.4f + thick, p)
                if (paint.isStrikeThruText) {
                    val at = y - paint.textSize * 0.28f
                    canvas.drawRect(left, at, left + wide, at + thick, p)
                }
            }
        }
    }

    /** Letter by letter, half the space before each and half after, as Android spaces them. */
    private fun spaced(canvas: SkCanvas, text: String, x: Float, y: Float, paint: Paint, p: SkPaint) {
        val gap = paint.letterSpacing * paint.textSize
        var at = x
        var i = 0
        while (i < text.length) {
            val end = if (text[i].isHighSurrogate() && i + 1 < text.length) i + 2 else i + 1
            val line = paint.line(text.substring(i, end))
            canvas.drawTextLine(line, at + gap / 2f, y, p)
            at += line.width + gap
            i = end
        }
    }

    private companion object {
        /** What a canvas without a bitmap draws on. */
        val NOWHERE: SkCanvas by lazy { org.jetbrains.skia.Surface.makeNull(1, 1).canvas }
    }
}
