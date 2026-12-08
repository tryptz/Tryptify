package tf.monochrome.android.ui.player

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import dev.chrisbanes.haze.HazeEffectDrawScope
import dev.chrisbanes.haze.HazeEffectFactory
import dev.chrisbanes.haze.HazeEffectLayoutScope
import dev.chrisbanes.haze.HazeEffectRenderer
import dev.chrisbanes.haze.HazeEffectRuntimeDrawScope
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeSourceRetention
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.InternalHazeApi
import dev.chrisbanes.haze.TrimMemoryLevel
import dev.chrisbanes.haze.hazeEffect
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.monochrome.android.performance.LocalLowPerformance
import kotlin.math.ceil

/**
 * Glass that bends the real screen behind it, the way iOS draws it.
 *
 * Every other pane in the app refracts a stand-in: [LIQUID_GLASS_SRC] spends its
 * one RenderEffect input on the alpha heightfield its bevel is built from, so the
 * backdrop it lenses has to be reconstructed or handed over as a thumbnail. The
 * lens rim does not need a heightfield — it is computed from the pane's corner —
 * and that frees the input for the backdrop itself.
 *
 * So this pane is a Haze effect of its own ([LiveLensEffect]): Haze hands it
 * the haze sources behind it, positioned for it (the same recording the frost
 * samples), and it blurs them and then runs [LIVE_LENS_SRC] over the blurred
 * result: blur first, then bend. What comes out is the live backdrop, bent by
 * the same rounded rim as the slab, under the same frost tint the haze pane
 * used.
 *
 * It replaces the haze pane under a punched slab; the slab still draws on top
 * and supplies the tint, the rim light and the control holes.
 *
 * Same rule as any haze pane: it must be a sibling of the haze source, never
 * inside it. Haze 2 leaves out every source the pane sits inside (its
 * `HazeSourceSelection.Behind`), which the lens did by hand under Haze 1.7.
 *
 * Prototype: wired into [GlassPanel], the full player's disc and dock, and
 * the mini player and tab bar, behind [LIVE_LENS_GLASS]. The mini player and
 * the tab bar are one material: same lens, same [LIVE_LENS_CHROME_BLUR_SHARE],
 * same tint (docs/ui-invariants.md).
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun Modifier.liveGlassLens(
    hazeState: HazeState,
    corner: Dp,
    frost: Color,
    glass: PlayerGlassSettings,
    /**
     * The blur as a share of `hazeBlurDp`. The chrome bars pass
     * [LIVE_LENS_CHROME_BLUR_SHARE], a little more than panels get, so the page
     * behind does not fight their labels; both bars pass the same, so they match.
     */
    blurShare: Float = LIVE_LENS_BLUR_SHARE,
    /**
     * What lies behind the page, laid under the capture so the lens is opaque.
     * The same colour the frost of the pane it replaces uses as its ground.
     */
    ground: Color = MaterialTheme.colorScheme.background,
): Modifier {
    val shader = liveLensShader ?: return this
    // The screen's own ask (the galaxy's lighter glass) or the app-wide
    // rendering quality, whichever draws it smaller.
    val divisor = maxOf(LocalLensDivisor.current, LocalLowPerformance.current.renderQuality.lensDivisor)
    val shape = remember(corner) { lensClipShape(corner) }
    // Music links move this pane's blur and bend while it draws, and only a
    // link to the glass redraws it (rememberLinkedGlass).
    val linked = rememberLinkedGlass(glass)
    // A pane whose backdrop is gone shows the ground, not the last frame.
    val input = remember(hazeState) {
        HazeInput.Sources(hazeState, retention = HazeSourceRetention.ClearWhenUnavailable)
    }
    return this
        .clip(shape)
        .hazeEffect(
            factory = LiveLensEffect,
            input = input,
            style = LiveLensStyle(
                lensShader = shader,
                glass = linked,
                corner = corner,
                frost = frost,
                blurShare = blurShare,
                // Haze's capture holds only the page's content, not the app
                // background behind it, so it is transparent between the
                // text. Drawn as is, the lens was see-through exactly where it
                // mattered: the blurred, bent copy of a line of text lay over
                // the real, sharp line underneath, and the sharp one read
                // straight through. So [ground] goes down first, opaque.
                ground = ground.copy(alpha = 1f),
                divisor = divisor,
            ),
        )
}

/** One pane's lens; [glass] is read while drawing, so a music link redraws it alone. */
@Immutable
private data class LiveLensStyle(
    val lensShader: RuntimeShader,
    val glass: State<PlayerGlassSettings>,
    val corner: Dp,
    val frost: Color,
    val blurShare: Float,
    val ground: Color,
    val divisor: Int,
)

/**
 * The lens's blur (px) for [glass]. See [LIVE_LENS_BLUR_SHARE] for why a fifth.
 * The slider is the only say: 0 is crisp, unblurred refraction. A 6dp floor
 * was tried and taken out on device — at 0 the listener wants clear glass.
 */
private fun Density.lensBlurPx(glass: PlayerGlassSettings, share: Float): Float =
    glass.hazeBlurDp * share * density

/**
 * The backdrop is blurred first, then bent, and the blur runs over a margin of
 * the page around the pane as well as under it. That makes it a real backdrop
 * blur: the rim mixes in whatever lies just past the glass. Blurring only the
 * pane's own rectangle clamps at its edges, and smears the edge row straight
 * into the rim, which is the one band that refracts. A gaussian reaches about
 * 3 sigma, and Android's blur radius maps to sigma ≈ 0.58 × radius + 0.5:
 * twice the radius plus 2px covers that. The pane's clip trims it back.
 */
private fun lensMarginPx(blurPx: Float): Float = if (blurPx >= 0.5f) ceil(blurPx * 2f + 2f) else 0f

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object LiveLensEffect : HazeEffectFactory<LiveLensStyle> {
    override fun createRenderer(): HazeEffectRenderer<LiveLensStyle> = LiveLensRenderer()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@OptIn(InternalHazeApi::class)
private class LiveLensRenderer : HazeEffectRenderer<LiveLensStyle> {
    private var backdrop: GraphicsLayer? = null
    private var backdropContext: androidx.compose.ui.graphics.GraphicsContext? = null
    private val effect = LensEffectCache()

    override fun HazeEffectLayoutScope.calculateLayerBounds(style: LiveLensStyle): Rect =
        modifierBounds.inflate(lensMarginPx(lensBlurPx(style.glass.value, style.blurShare)))

    override fun HazeEffectDrawScope.draw(style: LiveLensStyle) {
        val runtime = this as? HazeEffectRuntimeDrawScope ?: return
        // This scope is the pane's own: its size, its origin at the pane's
        // corner. The input is drawn in the effect's layer, which reaches the
        // blur's margin past the pane and holds it at layerOffset; the layer
        // is recorded at that size and drawn back moved by -layerOffset.
        val layerSize = runtime.layerSize
        val offset = runtime.layerOffset
        if (size.minDimension <= 0f || !layerSize.isSpecified || layerSize.minDimension <= 0f) return
        val pane = Rect(offset, size)
        val glass = style.glass.value
        val blurPx = lensBlurPx(glass, style.blurShare)
        val blurOn = blurPx >= 0.5f
        val (lensR, lensW) = lensRimPx(style.corner, pane.size, glass.roundness)
        // Asked for lighter glass (LocalLensDivisor), and only where the blur
        // is wide enough that a smaller copy loses next to nothing it would
        // keep: the backdrop, its blur and its bend all run at 1 / k
        // resolution, every px size scaled with them, and the result is drawn
        // back up to the pane. The bend is the same — the rim's slope is a
        // ratio of its own width — and the clip, the slab and its rim light on
        // top stay at full resolution, so the edge is as crisp as ever.
        val k = lensDivisorFor(style.divisor, blurPx).toFloat()
        val layer = backdrop?.takeUnless { it.isReleased }
            ?: runtime.requireGraphicsContext().let { context ->
                context.createGraphicsLayer().also { backdrop = it; backdropContext = context }
            }
        layer.renderEffect = effect.get(
            LensEffectKey(pane.size, pane.topLeft, blurPx, lensR, lensW, glass, style.frost, k),
        ) {
            val lens = liveLensEffect(
                style.lensShader,
                size = Size(pane.width / k, pane.height / k),
                margin = Offset(pane.left / k, pane.top / k),
                lensR = lensR / k,
                lensW = lensW / k,
                refraction = glass.refraction,
                depth = glass.depth,
                dispersion = glass.dispersion,
                frost = style.frost,
            )
            // Chain order: the inner effect (the blur) runs first and the
            // outer one (the lens) bends its output.
            if (blurOn) {
                RenderEffect.createChainEffect(
                    lens,
                    RenderEffect.createBlurEffect(blurPx / k, blurPx / k, Shader.TileMode.CLAMP),
                )
            } else {
                lens
            }.asComposeRenderEffect()
        }
        val small = IntSize(ceil(layerSize.width / k).toInt(), ceil(layerSize.height / k).toInt())
        layer.record(small) {
            drawRect(style.ground)
            scale(1f / k, pivot = Offset.Zero) {
                // The runtime scope's DrawScope.drawInput draws the sources
                // into this recording; its plain drawInput() would draw them
                // to the pane's own canvas instead.
                val into = this
                with(runtime) { into.drawInput() }
            }
        }
        tf.monochrome.android.debug.FrameStallLog.drew(
            tf.monochrome.android.debug.FrameStallLog.Effect.LENS,
            small.width.toLong() * small.height,
        )
        translate(-offset.x, -offset.y) {
            if (k == 1f) drawLayer(layer) else scale(k, pivot = Offset.Zero) { drawLayer(layer) }
        }
        // With nothing to draw the lens is the ground bent: the page does not
        // show. Say so once, so a report from a device carries it in its
        // recent log.
        if (!runtime.hasDrawableInput && !LensDiagnostics.warnedEmpty) {
            LensDiagnostics.warnedEmpty = true
            android.util.Log.w(LENS_TAG, "no haze source to draw behind a lens")
        }
    }

    override fun onTrimMemory(level: TrimMemoryLevel) = dispose()

    override fun dispose() {
        backdrop?.let { if (!it.isReleased) backdropContext?.releaseGraphicsLayer(it) }
        backdrop = null
        backdropContext = null
        effect.clear()
    }
}

/** Everything the lens's RenderEffect is built from; a change rebuilds it. */
private data class LensEffectKey(
    val size: Size,
    val margin: Offset,
    val blurPx: Float,
    val lensR: Float,
    val lensW: Float,
    val glass: PlayerGlassSettings,
    val frost: Color,
    val divisor: Float,
)

/**
 * The last RenderEffect and the key it was built from. The shader's uniforms
 * are read when the effect is created, so it is rebuilt whenever an input
 * changes. Otherwise the same effect is kept, so an idle frame allocates
 * nothing.
 */
private class LensEffectCache {
    private var key: LensEffectKey? = null
    private var value: androidx.compose.ui.graphics.RenderEffect? = null

    fun get(
        k: LensEffectKey,
        build: () -> androidx.compose.ui.graphics.RenderEffect,
    ): androidx.compose.ui.graphics.RenderEffect {
        val v = value
        if (v != null && k == key) return v
        return build().also { key = k; value = it }
    }

    fun clear() {
        key = null
        value = null
    }
}

/**
 * One pane's lens: every uniform [LIVE_LENS_SRC] declares, set on the shared
 * [shader], and the effect made from them. The only place an effect is made
 * from it; the parameters are the uniforms, in the shader's px, and none has
 * a default, so no pane can inherit another's (see [liveLensShader]).
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun liveLensEffect(
    shader: RuntimeShader,
    size: Size,
    margin: Offset,
    lensR: Float,
    lensW: Float,
    refraction: Float,
    depth: Float,
    dispersion: Float,
    frost: Color,
): RenderEffect {
    shader.setFloatUniform("uSize", size.width, size.height)
    shader.setFloatUniform("uMargin", margin.x, margin.y)
    shader.setFloatUniform("uLensR", lensR)
    shader.setFloatUniform("uLensW", lensW)
    shader.setFloatUniform("uRefraction", refraction)
    shader.setFloatUniform("uDepth", depth)
    shader.setFloatUniform("uDispersion", dispersion)
    // Premultiplied, for a plain src-over in the shader. Zero: the live lens
    // is clear glass. Any frost veil read on device as a dull, frosted pane
    // over the backdrop, which was asked to go; the slab's thin tint on top is
    // the only colour the glass adds.
    val fa = frost.alpha * LIVE_LENS_FROST_SHARE
    shader.setFloatUniform("uFrost", frost.red * fa, frost.green * fa, frost.blue * fa, fa)
    return RenderEffect.createRuntimeShaderEffect(shader, "content")
}

/**
 * The clip for a lens of [corner], which may be [Dp.Infinity] for a disc or a
 * pill. `RoundedCornerShape(Dp.Infinity)` cannot be drawn: Compose scales
 * corners that overflow the box by minDimension / their sum, which for
 * infinite corners is 0, and infinity × 0 is NaN — it throws on the first
 * frame. The full player's disc crashed exactly that way. 50% is the same
 * shape with finite corners.
 */
internal fun lensClipShape(corner: Dp): Shape =
    if (corner.value.isFinite()) RoundedCornerShape(corner) else RoundedCornerShape(percent = 50)

/** Off restores the haze pane under every GlassPanel and the player's disc and dock, exactly. */
internal const val LIVE_LENS_GLASS = true

/**
 * The live lens's resolution, as a divisor: 1 is full; 2 runs its backdrop,
 * blur and bend at half resolution and draws the result back up. Provided by
 * a screen whose backdrop redraws every frame — the galaxy, when the
 * listener asks for lighter glass — where every pane's lens is redone every
 * frame with it. See [liveGlassLens].
 */
internal val LocalLensDivisor = staticCompositionLocalOf { 1 }

/**
 * The least blur (radius, px) a lens is run smaller with. At half resolution
 * that is still a sigma of four of its px: a gaussian that wide passes
 * nothing near the half-size grid's limit, so what the blur keeps fits the
 * half-size copy. What is not exact is the shrink before it — a sharp point
 * finer than two px is averaged in, not filtered out — which is why this is a
 * switch the listener judges by eye. Narrower than this, the lens stays full.
 */
private const val REDUCED_LENS_MIN_BLUR_PX = 12f

/**
 * The divisor a lens blurred by [blurPx] really runs at when [asked] for one:
 * the largest up to it that still leaves the blur [REDUCED_LENS_MIN_BLUR_PX]
 * wide at half size, the same six of the small layer's own px at any divisor.
 * So a third of the size needs a blur of 18 px, and a lens with a narrower
 * one is run at half, or whole. 1 when nothing smaller was asked for.
 */
internal fun lensDivisorFor(asked: Int, blurPx: Float): Int {
    var k = asked.coerceAtLeast(1)
    while (k > 1 && blurPx < REDUCED_LENS_MIN_BLUR_PX * k / 2f) k--
    return k
}

private const val LENS_TAG = "LiveGlassLens"

/** One-shot flags for the lens's own diagnostics, so they log once per process. */
private object LensDiagnostics {
    @Volatile var warnedEmpty = false
}

/**
 * The live lens's blur as a share of the haze pane's (`hazeBlurDp`): a fifth,
 * 6.4dp on Liquid. Glass frosts what is behind it as well as bending it — at
 * 2-3dp page text read straight through and fought the labels on top. Much
 * more and there is no detail left to bend: at 10dp the rim's bend all but
 * vanished (checked offline before shipping). Everything shares it.
 */
private const val LIVE_LENS_BLUR_SHARE = 0.2f

/**
 * The mini player's and the tab bar's blur share. The same as every other
 * pane's now; kept as its own name so the two bars keep passing one value.
 */
internal const val LIVE_LENS_CHROME_BLUR_SHARE: Float = LIVE_LENS_BLUR_SHARE

/** The live lens's frost as a share of the haze pane's tint alpha: none, clear glass. */
private const val LIVE_LENS_FROST_SHARE = 0f


/**
 * Whether [LIVE_LENS_SRC] compiles here: whether there is a [liveLensShader].
 * Asked on every Android version, so the version goes first: below 13 there
 * is no RuntimeShader class for reading the shader to cast to.
 */
internal val liveLensCompiles: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && liveLensShader != null

/**
 * [LIVE_LENS_SRC], compiled once for the whole process and shared by every
 * lens: the mini player, the tab bar, every `GlassPanel` and the player's
 * disc and dock. Null below API 33, or where it will not compile.
 *
 * Shared on the same terms as the slab's shader (see `liquidGlassShader`): an
 * effect copies the uniforms as it is made, every effect is made by
 * [liveLensEffect], which sets all of them first, and it is never a paint
 * shader. It was one per pane, a fresh SkSL parse on the main thread whenever
 * a pane came into composition.
 */
private val liveLensShader: RuntimeShader? by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        null
    } else {
        runCatching { RuntimeShader(LIVE_LENS_SRC) }
            .onFailure { android.util.Log.w(LENS_TAG, "live lens shader did not compile: ${it.message}") }
            .getOrNull()
    }
}

// The live backdrop, bent by the lens rim. `content` is the screen behind the
// pane and a margin of uMargin around it, already blurred by the chained
// effect. p is in that inflated layer's px; p - uMargin is the pane's own.
//
// The bend is [LIQUID_GLASS_SRC]'s with a lens rim, term for term: the same
// rounded-rim normal, Snell at eta 0.66 with the same per-channel dispersion,
// and the same pixel scale — refraction × rim width × 5 — so this layer and the slab
// on top of it move together. A convex rim bends rays inward, so every sample
// lands inside the pane and the layer's own bounds are always enough.
private const val LIVE_LENS_SRC = """
$LENS_RIM_SKSL
uniform shader content;
uniform float2 uSize;
uniform float2 uMargin;       // where the pane starts in the layer: its margin, px left and top
uniform float uLensR;
uniform float uLensW;
uniform float uRefraction;
uniform float uDepth;
uniform float uDispersion;
uniform float4 uFrost;        // premultiplied tint laid over the bent backdrop

half4 main(float2 p) {
    float4 c;
    if (uLensW < 0.5) {
        c = float4(content.eval(p));
    } else {
        float3 N = normalize(float3(lensRimSlope(p - uMargin, uSize, uLensR, uLensW) * uDepth, 1.0));
        float3 I = float3(0.0, 0.0, -1.0);
        float ds = 0.06 * uDispersion;
        float k = uRefraction * uLensW * 5.0;
        float4 cR = float4(content.eval(p + refract(I, N, 0.66 - ds).xy * k));
        float4 cG = float4(content.eval(p + refract(I, N, 0.66).xy * k));
        float4 cB = float4(content.eval(p + refract(I, N, 0.66 + ds).xy * k));
        c = float4(cR.r, cG.g, cB.b, cG.a);
    }
    return half4(uFrost + c * (1.0 - uFrost.a));
}
"""
