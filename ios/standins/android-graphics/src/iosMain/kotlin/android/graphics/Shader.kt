package android.graphics

import org.jetbrains.skia.Color4f
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Shader as SkShader

/**
 * Android's `Shader`. Under it is Skia's, made when a draw first asks and made
 * again when something about it has changed since: Android's own way.
 */
open class Shader internal constructor() {
    enum class TileMode(internal val skia: FilterTileMode) {
        CLAMP(FilterTileMode.CLAMP),
        REPEAT(FilterTileMode.REPEAT),
        MIRROR(FilterTileMode.MIRROR),
        DECAL(FilterTileMode.DECAL),
    }

    private var made: SkShader? = null
    private var madeFiltered = false
    private var localMatrix: Matrix? = null

    /** The shader's own space, copied: a change to [localM] afterwards is not seen. */
    fun setLocalMatrix(localM: Matrix?) {
        val now = localM?.takeUnless { it.isIdentity }
        if (now == localMatrix) return
        localMatrix = now?.let { Matrix(it) }
        discard()
    }

    fun getLocalMatrix(localM: Matrix): Boolean {
        val own = localMatrix ?: return false
        localM.set(own)
        return true
    }

    /** Drops what was made. What Skia still draws with it, it keeps. */
    internal fun discard() {
        made?.close()
        made = null
    }

    /** Whether what was made no longer shows what this shader stands for. */
    internal open fun isStale(filtered: Boolean): Boolean = false

    internal open fun create(filtered: Boolean, matrix: Matrix33?): SkShader =
        throw IllegalStateException("${this::class.simpleName} has no shader")

    /** [filtered]: the paint's own smoothing of pictures, for a bitmap that names none. */
    internal fun skia(filtered: Boolean): SkShader {
        made?.let {
            if (madeFiltered == filtered && !isStale(filtered)) return it
            discard()
        }
        return create(filtered, localMatrix?.skia).also {
            made = it
            madeFiltered = filtered
        }
    }
}

/** Colours blended premultiplied, as Android blends every gradient. */
private fun gradient(colors: IntArray, positions: FloatArray?, tile: Shader.TileMode): Gradient {
    require(colors.size >= 2) { "needs >= 2 number of colors" }
    require(positions == null || positions.size == colors.size) { "color and position arrays must be of equal length" }
    return Gradient(
        Gradient.Colors(Array(colors.size) { Color4f(colors[it]) }, positions?.copyOf(), tile.skia),
        Gradient.Interpolation(inPremul = Gradient.Interpolation.InPremul.YES),
    )
}

class LinearGradient(
    private val x0: Float,
    private val y0: Float,
    private val x1: Float,
    private val y1: Float,
    colors: IntArray,
    positions: FloatArray?,
    tile: TileMode,
) : Shader() {
    private val gradient = gradient(colors, positions, tile)

    constructor(x0: Float, y0: Float, x1: Float, y1: Float, color0: Int, color1: Int, tile: TileMode) :
        this(x0, y0, x1, y1, intArrayOf(color0, color1), null, tile)

    override fun create(filtered: Boolean, matrix: Matrix33?): SkShader =
        SkShader.makeLinearGradient(x0, y0, x1, y1, gradient, matrix)
}

class RadialGradient(
    private val centerX: Float,
    private val centerY: Float,
    private val radius: Float,
    colors: IntArray,
    stops: FloatArray?,
    tileMode: TileMode,
) : Shader() {
    private val gradient = gradient(colors, stops, tileMode)

    init {
        require(radius > 0f) { "ending radius must be > 0" }
    }

    constructor(centerX: Float, centerY: Float, radius: Float, centerColor: Int, edgeColor: Int, tileMode: TileMode) :
        this(centerX, centerY, radius, intArrayOf(centerColor, edgeColor), null, tileMode)

    override fun create(filtered: Boolean, matrix: Matrix33?): SkShader =
        SkShader.makeRadialGradient(centerX, centerY, radius, gradient, matrix)
}

class SweepGradient(private val cx: Float, private val cy: Float, colors: IntArray, positions: FloatArray?) : Shader() {
    private val gradient = gradient(colors, positions, TileMode.CLAMP)

    constructor(cx: Float, cy: Float, color0: Int, color1: Int) : this(cx, cy, intArrayOf(color0, color1), null)

    override fun create(filtered: Boolean, matrix: Matrix33?): SkShader = SkShader.makeSweepGradient(cx, cy, gradient, matrix)
}

/** [shaderB] over [shaderA]: A is the destination of the blend. */
class ComposeShader private constructor(
    private val shaderA: Shader,
    private val shaderB: Shader,
    private val mode: org.jetbrains.skia.BlendMode,
) : Shader() {
    constructor(shaderA: Shader, shaderB: Shader, mode: PorterDuff.Mode) : this(shaderA, shaderB, mode.skia)
    constructor(shaderA: Shader, shaderB: Shader, blendMode: BlendMode) : this(shaderA, shaderB, blendMode.skia)

    private var a: SkShader? = null
    private var b: SkShader? = null

    override fun isStale(filtered: Boolean): Boolean = shaderA.skia(filtered) !== a || shaderB.skia(filtered) !== b

    override fun create(filtered: Boolean, matrix: Matrix33?): SkShader {
        val dst = shaderA.skia(filtered).also { a = it }
        val src = shaderB.skia(filtered).also { b = it }
        val blend = SkShader.makeBlend(mode, dst, src)
        if (matrix == null) return blend
        return blend.makeWithLocalMatrix(matrix).also { if (it !== blend) blend.close() }
    }
}
