package android.graphics

import kotlin.math.ceil
import kotlin.math.floor
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.FontEdging
import org.jetbrains.skia.FontHinting
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.TextLine
import org.jetbrains.skia.Font as SkFont
import org.jetbrains.skia.Paint as SkPaint

open class MaskFilter internal constructor(internal val skia: org.jetbrains.skia.MaskFilter)

class BlurMaskFilter(radius: Float, style: Blur) :
    MaskFilter(org.jetbrains.skia.MaskFilter.makeBlur(style.skia, sigma(radius), true)) {
    enum class Blur(internal val skia: FilterBlurMode) {
        NORMAL(FilterBlurMode.NORMAL),
        SOLID(FilterBlurMode.SOLID),
        OUTER(FilterBlurMode.OUTER),
        INNER(FilterBlurMode.INNER),
    }

    internal companion object {
        fun sigma(radius: Float): Float = if (radius > 0f) 0.57735f * radius + 0.5f else 0f
    }
}

open class PathEffect internal constructor(internal val skia: org.jetbrains.skia.PathEffect)

class DashPathEffect(intervals: FloatArray, phase: Float) :
    PathEffect(org.jetbrains.skia.PathEffect.makeDash(checked(intervals), phase)) {
    private companion object {
        fun checked(intervals: FloatArray): FloatArray {
            if (intervals.size < 2) throw IndexOutOfBoundsException()
            return intervals
        }
    }
}

class CornerPathEffect(radius: Float) : PathEffect(org.jetbrains.skia.PathEffect.makeCorner(radius))

/**
 * Android's `Paint`, on Skia's. What Android leaves to the paint and Skia no
 * longer does (whether a picture is smoothed, the text's size and font, the
 * shadow under what is drawn) is kept here and used by [Canvas].
 */
open class Paint(flags: Int) {
    enum class Style(internal val skia: PaintMode) {
        FILL(PaintMode.FILL),
        STROKE(PaintMode.STROKE),
        FILL_AND_STROKE(PaintMode.STROKE_AND_FILL),
    }

    enum class Cap(internal val skia: PaintStrokeCap) {
        BUTT(PaintStrokeCap.BUTT),
        ROUND(PaintStrokeCap.ROUND),
        SQUARE(PaintStrokeCap.SQUARE),
    }

    enum class Join(internal val skia: PaintStrokeJoin) {
        MITER(PaintStrokeJoin.MITER),
        ROUND(PaintStrokeJoin.ROUND),
        BEVEL(PaintStrokeJoin.BEVEL),
    }

    enum class Align { LEFT, CENTER, RIGHT }

    open class FontMetrics {
        var top = 0f
        var ascent = 0f
        var descent = 0f
        var bottom = 0f
        var leading = 0f
    }

    class FontMetricsInt {
        var top = 0
        var ascent = 0
        var descent = 0
        var bottom = 0
        var leading = 0
    }

    constructor() : this(0)

    constructor(paint: Paint) : this(0) {
        set(paint)
    }

    private val sk = SkPaint()

    /** The shader last handed to Skia: a [Shader] makes a new one when it changes. */
    private var applied: org.jetbrains.skia.Shader? = null

    // Every paint smooths the pictures it draws unless told not to.
    var flags: Int = 0
        set(value) {
            field = value
            sk.isAntiAlias = value and ANTI_ALIAS_FLAG != 0
            sk.isDither = value and DITHER_FLAG != 0
        }

    init {
        this.flags = flags or FILTER_BITMAP_FLAG or EMBEDDED_BITMAP_TEXT_FLAG
    }

    private fun flag(mask: Int): Boolean = flags and mask != 0
    private fun flag(mask: Int, on: Boolean) {
        flags = if (on) flags or mask else flags and mask.inv()
    }

    var isAntiAlias: Boolean
        get() = flag(ANTI_ALIAS_FLAG)
        set(value) = flag(ANTI_ALIAS_FLAG, value)
    var isDither: Boolean
        get() = flag(DITHER_FLAG)
        set(value) = flag(DITHER_FLAG, value)
    var isFilterBitmap: Boolean
        get() = flag(FILTER_BITMAP_FLAG)
        set(value) = flag(FILTER_BITMAP_FLAG, value)
    var isSubpixelText: Boolean
        get() = flag(SUBPIXEL_TEXT_FLAG)
        set(value) = flag(SUBPIXEL_TEXT_FLAG, value)
    var isLinearText: Boolean
        get() = flag(LINEAR_TEXT_FLAG)
        set(value) = flag(LINEAR_TEXT_FLAG, value)
    var isFakeBoldText: Boolean
        get() = flag(FAKE_BOLD_TEXT_FLAG)
        set(value) = flag(FAKE_BOLD_TEXT_FLAG, value)
    var isUnderlineText: Boolean
        get() = flag(UNDERLINE_TEXT_FLAG)
        set(value) = flag(UNDERLINE_TEXT_FLAG, value)
    var isStrikeThruText: Boolean
        get() = flag(STRIKE_THRU_TEXT_FLAG)
        set(value) = flag(STRIKE_THRU_TEXT_FLAG, value)

    var color: Int
        get() = sk.color
        set(value) {
            sk.color = value
        }

    /** 0..255. The colour's own alpha, and the only thing of it that changes. */
    var alpha: Int
        get() = sk.color ushr 24
        set(value) {
            sk.color = (value.coerceIn(0, 255) shl 24) or (sk.color and 0xFFFFFF)
        }

    fun setARGB(a: Int, r: Int, g: Int, b: Int) {
        color = Color.argb(a, r, g, b)
    }

    var style: Style = Style.FILL
        set(value) {
            field = value
            sk.mode = value.skia
        }
    var strokeWidth: Float
        get() = sk.strokeWidth
        set(value) {
            if (value >= 0f) sk.strokeWidth = value
        }
    var strokeMiter: Float
        get() = sk.strokeMiter
        set(value) {
            if (value >= 0f) sk.strokeMiter = value
        }
    var strokeCap: Cap = Cap.BUTT
        set(value) {
            field = value
            sk.strokeCap = value.skia
        }
    var strokeJoin: Join = Join.MITER
        set(value) {
            field = value
            sk.strokeJoin = value.skia
        }

    var shader: Shader? = null

    var colorFilter: ColorFilter? = null
        set(value) {
            if (field === value) return
            field = value
            sk.colorFilter = value?.skia
        }

    /** The older name of [blendMode]. */
    var xfermode: Xfermode? = null
        set(value) {
            field = value
            sk.blendMode = value?.skia ?: org.jetbrains.skia.BlendMode.SRC_OVER
        }

    var blendMode: BlendMode?
        get() = BlendMode.entries.first { it.skia == sk.blendMode }
        set(value) {
            xfermode = value?.let { Xfermode(it.skia) }
        }

    var maskFilter: MaskFilter? = null
        set(value) {
            field = value
            sk.maskFilter = value?.skia
        }
    var pathEffect: PathEffect? = null
        set(value) {
            field = value
            sk.pathEffect = value?.skia
        }

    private var shadow: Shadow? = null

    private class Shadow(val radius: Float, val dx: Float, val dy: Float, val color: Int) {
        val filter = org.jetbrains.skia.ColorFilter.makeBlend(color, org.jetbrains.skia.BlendMode.SRC_IN)
        val blur = org.jetbrains.skia.MaskFilter.makeBlur(FilterBlurMode.NORMAL, BlurMaskFilter.sigma(radius), true)
    }

    /** A blurred copy in [shadowColor] under whatever this paint draws. A radius of 0 takes it away. */
    fun setShadowLayer(radius: Float, dx: Float, dy: Float, shadowColor: Int) {
        shadow = if (radius > 0f) Shadow(radius, dx, dy, shadowColor) else null
    }

    fun clearShadowLayer() {
        shadow = null
    }

    /** Skia's paint as this one is now, for one draw. */
    internal fun skia(): SkPaint {
        val now = shader?.skia(isFilterBitmap)
        if (now !== applied) {
            sk.shader = now
            applied = now
        }
        return sk
    }

    /** Runs [draw] for the shadow, if there is one, and then for the thing itself: (dx, dy, paint). */
    internal inline fun layers(draw: (Float, Float, SkPaint) -> Unit) {
        val paint = skia()
        underlay(paint)?.let { (dx, dy, under) ->
            draw(dx, dy, under)
            under.close()
        }
        draw(0f, 0f, paint)
    }

    internal fun underlay(paint: SkPaint): Triple<Float, Float, SkPaint>? {
        val s = shadow ?: return null
        val under = paint.makeClone()
        under.maskFilter = s.blur
        under.colorFilter = s.filter
        return Triple(s.dx, s.dy, under)
    }

    // --- text

    var textAlign: Align = Align.LEFT
    var textSize: Float = 12f
        set(value) {
            if (value >= 0f) field = value
        }
    var textScaleX: Float = 1f
    var textSkewX: Float = 0f
    var letterSpacing: Float = 0f

    var typeface: Typeface? = null

    internal fun font(): SkFont {
        val font = SkFont((typeface ?: Typeface.DEFAULT).skia, textSize, textScaleX, textSkewX)
        font.edging = if (isAntiAlias) FontEdging.ANTI_ALIAS else FontEdging.ALIAS
        font.hinting = FontHinting.NONE
        font.isSubpixel = true
        font.isEmboldened = isFakeBoldText
        return font
    }

    /** [text] shaped, with other fonts for the letters this one does not have. */
    internal fun line(text: String): TextLine = TextLines.of(text, this)

    /** The width of [text] with [letterSpacing], which Android gives in ems. */
    internal fun advance(text: String): Float {
        if (text.isEmpty()) return 0f
        return line(text).width + letterSpacing * textSize * text.codePoints()
    }

    fun measureText(text: String): Float = ceil(advance(text))
    fun measureText(text: String, start: Int, end: Int): Float = ceil(advance(text.substring(start, end)))
    fun measureText(text: CharSequence, start: Int, end: Int): Float = ceil(advance(text.substring(start, end)))
    fun measureText(text: CharArray, index: Int, count: Int): Float = ceil(advance(text.concatToString(index, index + count)))

    fun getTextBounds(text: String, start: Int, end: Int, bounds: Rect) {
        val font = font()
        val b = font.measureText(text.substring(start, end))
        font.close()
        bounds.set(floor(b.left).toInt(), floor(b.top).toInt(), ceil(b.right).toInt(), ceil(b.bottom).toInt())
    }

    fun ascent(): Float = metrics().ascent
    fun descent(): Float = metrics().descent
    val fontSpacing: Float get() = metrics().let { it.descent - it.ascent + it.leading }

    val fontMetrics: FontMetrics get() = FontMetrics().also { getFontMetrics(it) }

    fun getFontMetrics(metrics: FontMetrics?): Float {
        val m = metrics()
        metrics?.let {
            it.top = m.top
            it.ascent = m.ascent
            it.descent = m.descent
            it.bottom = m.bottom
            it.leading = m.leading
        }
        return m.descent - m.ascent + m.leading
    }

    val fontMetricsInt: FontMetricsInt
        get() = FontMetricsInt().also {
            val m = metrics()
            it.top = floor(m.top).toInt()
            it.ascent = floor(m.ascent + 0.5f).toInt()
            it.descent = floor(m.descent + 0.5f).toInt()
            it.bottom = ceil(m.bottom).toInt()
            it.leading = floor(m.leading + 0.5f).toInt()
        }

    private fun metrics(): org.jetbrains.skia.FontMetrics {
        val font = font()
        return font.metrics.also { font.close() }
    }

    /** How many letters of [text] fit in [maxWidth], and their width in measuredWidth. */
    fun breakText(text: String, measureForwards: Boolean, maxWidth: Float, measuredWidth: FloatArray?): Int {
        var count = 0
        var width = 0f
        while (count < text.length) {
            val more = if (measureForwards) text.substring(0, count + 1) else text.substring(text.length - count - 1)
            val next = advance(more)
            if (next > maxWidth) break
            width = next
            count++
        }
        measuredWidth?.set(0, width)
        return count
    }

    fun set(src: Paint) {
        if (src === this) return
        reset()
        flags = src.flags
        color = src.color
        style = src.style
        strokeWidth = src.strokeWidth
        strokeMiter = src.strokeMiter
        strokeCap = src.strokeCap
        strokeJoin = src.strokeJoin
        shader = src.shader
        colorFilter = src.colorFilter
        xfermode = src.xfermode
        maskFilter = src.maskFilter
        pathEffect = src.pathEffect
        shadow = src.shadow
        textAlign = src.textAlign
        textSize = src.textSize
        textScaleX = src.textScaleX
        textSkewX = src.textSkewX
        letterSpacing = src.letterSpacing
        typeface = src.typeface
    }

    fun reset() {
        flags = FILTER_BITMAP_FLAG or EMBEDDED_BITMAP_TEXT_FLAG
        color = Color.BLACK
        style = Style.FILL
        strokeWidth = 0f
        strokeMiter = 4f
        strokeCap = Cap.BUTT
        strokeJoin = Join.MITER
        shader = null
        colorFilter = null
        xfermode = null
        maskFilter = null
        pathEffect = null
        shadow = null
        textAlign = Align.LEFT
        textSize = 12f
        textScaleX = 1f
        textSkewX = 0f
        letterSpacing = 0f
        typeface = null
    }

    companion object {
        const val ANTI_ALIAS_FLAG = 0x01
        const val FILTER_BITMAP_FLAG = 0x02
        const val DITHER_FLAG = 0x04
        const val UNDERLINE_TEXT_FLAG = 0x08
        const val STRIKE_THRU_TEXT_FLAG = 0x10
        const val FAKE_BOLD_TEXT_FLAG = 0x20
        const val LINEAR_TEXT_FLAG = 0x40
        const val SUBPIXEL_TEXT_FLAG = 0x80
        const val EMBEDDED_BITMAP_TEXT_FLAG = 0x400
        const val HINTING_OFF = 0
        const val HINTING_ON = 1
    }
}

internal fun String.codePoints(): Int = count { !it.isLowSurrogate() }

/**
 * Shaped lines, kept: a label is measured and then drawn, sixty times a second
 * (the globe's cities), and each paint is a new one. Not closed when dropped,
 * since a draw may still hold one: the collector does that.
 */
private object TextLines {
    private data class Key(
        val text: String, val face: Int, val size: Float, val scale: Float, val skew: Float, val flags: Int,
    )

    private const val KEPT = 256
    private const val LONGEST = 64
    private val lock = platform.Foundation.NSLock()
    private val lines = LinkedHashMap<Key, TextLine>()

    fun of(text: String, paint: Paint): TextLine {
        if (text.length > LONGEST) return make(text, paint)
        val key = Key(
            text, (paint.typeface ?: Typeface.DEFAULT).skia.uniqueId, paint.textSize, paint.textScaleX, paint.textSkewX,
            paint.flags and (Paint.ANTI_ALIAS_FLAG or Paint.FAKE_BOLD_TEXT_FLAG),
        )
        lock.lock()
        try {
            // Taken out and put back: the map's order is then the order of last use.
            val line = lines.remove(key) ?: make(text, paint)
            lines[key] = line
            if (lines.size > KEPT) lines.remove(lines.keys.first())
            return line
        } finally {
            lock.unlock()
        }
    }

    private fun make(text: String, paint: Paint): TextLine {
        val font = paint.font()
        return try {
            TextLine.make(text, font)
        } finally {
            font.close()
        }
    }
}
