package tf.monochrome.android.ui.player

import android.graphics.BlendMode
import android.graphics.BlendModeColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeEffectDrawScope
import dev.chrisbanes.haze.HazeEffectFactory
import dev.chrisbanes.haze.HazeEffectLayoutScope
import dev.chrisbanes.haze.HazeEffectRenderer
import dev.chrisbanes.haze.HazeEffectRuntimeDrawScope
import dev.chrisbanes.haze.InternalHazeApi
import dev.chrisbanes.haze.TrimMemoryLevel
import tf.monochrome.android.domain.model.PlayerGlassSettings
import kotlin.math.ceil

/**
 * Whether frosted panes draw with [GlassFrostEffect] (the small backdrop, on)
 * or with Haze 2's own blur at its default settings (off): Settings › System ›
 * Performance, "Small frost backdrop", for comparing the two with the FPS
 * counter on. Set by MainActivity from the preference; read by [glassFrost]
 * in composition, so a change redraws every pane at once. The frame log
 * (tag `FrameStall`, whose seconds count the frost's draws) says which it is.
 */
object FrostBackdrop {
    var small by mutableStateOf(true)
        private set

    fun use(value: Boolean) {
        if (value == small) return
        small = value
        android.util.Log.i("FrameStall", "frost: " + if (value) "small backdrop (GlassFrostEffect)" else "Haze's own blur")
    }
}

/**
 * What a frosted pane is drawn from: [glass] is read while drawing, so a music
 * link moving Backdrop blur or tint redraws the pane without a recomposition
 * ([rememberLinkedGlass]); [ground] and [isDark] are fixed for the pane.
 */
@Immutable
internal data class GlassFrostStyle(
    val glass: State<PlayerGlassSettings>,
    val ground: Color,
    val isDark: Boolean,
)

/**
 * The frost every haze pane is drawn with, on Haze 2's custom-effect API.
 *
 * Haze 2's own blur will not shrink the backdrop below half its width and
 * height (a quarter of the pixels: `HazePerformanceMode.Performance`), and the
 * frost is blurred from a sixteenth of them at the default blur
 * ([frostInputScale], the fix for the sheets that halved the frame rate on a
 * 165 Hz phone, 2026-11-18). So the frost is drawn here, the way Haze 1.7 drew
 * it, at the app's own scale: the [GlassFrostStyle.ground] and the backdrop
 * recorded small, blurred with the radius made small with them, the tint laid
 * over in the same effect, and the result drawn back up, clipped to the pane's
 * rectangle as Haze 1.7 clipped it. The layer reaches a blur's radius past the
 * pane on each side, so the edge mixes in what lies just beyond it.
 *
 * API 31 and later: RenderEffect. Below that [glassFrost] uses Haze's own
 * blur, whose fallback there is the same tinted scrim as Haze 1.7's.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal object GlassFrostEffect : HazeEffectFactory<GlassFrostStyle> {
    override fun createRenderer(): HazeEffectRenderer<GlassFrostStyle> = GlassFrostRenderer()
}

@RequiresApi(Build.VERSION_CODES.S)
@OptIn(InternalHazeApi::class)
private class GlassFrostRenderer : HazeEffectRenderer<GlassFrostStyle> {
    private var layer: GraphicsLayer? = null
    private var layerContext: androidx.compose.ui.graphics.GraphicsContext? = null
    private var effectKey: FrostEffectKey? = null

    override fun HazeEffectLayoutScope.calculateLayerBounds(style: GlassFrostStyle): Rect {
        val radiusPx = style.glass.value.hazeBlurDp.dp.toPx()
        return if (radiusPx >= 1f) modifierBounds.inflate(radiusPx) else modifierBounds
    }

    override fun HazeEffectDrawScope.draw(style: GlassFrostStyle) {
        val runtime = this as? HazeEffectRuntimeDrawScope ?: return
        // This scope is the pane's own: its size, its origin at the pane's
        // corner. The input is drawn in the effect's layer, which reaches the
        // blur's radius past the pane and holds it at layerOffset; the layer
        // is recorded at that size and drawn back moved by -layerOffset, as
        // Haze's own blur draws it.
        val layerSize = runtime.layerSize
        if (size.minDimension <= 0f || !layerSize.isSpecified || layerSize.minDimension <= 0f) return
        val glass = style.glass.value
        val scale = frostInputScale(glass.hazeBlurDp)
        val scaled = IntSize(ceil(layerSize.width * scale).toInt(), ceil(layerSize.height * scale).toInt())
        if (scaled.width <= 0 || scaled.height <= 0) return

        val target = layer?.takeUnless { it.isReleased }
            ?: runtime.requireGraphicsContext().let { context ->
                context.createGraphicsLayer().also { layer = it; layerContext = context }
            }
        target.record(scaled) {
            drawRect(style.ground)
            scale(scale, pivot = Offset.Zero) {
                // The runtime scope's DrawScope.drawInput draws the sources
                // into this recording; its plain drawInput() would draw them
                // to the pane's own canvas instead.
                val into = this
                with(runtime) { into.drawInput() }
            }
        }
        val key = FrostEffectKey(
            radiusPx = glass.hazeBlurDp.dp.toPx() * scale,
            tint = playerFrostTint(glass, style.isDark),
        )
        if (key != effectKey || target.renderEffect == null) {
            target.renderEffect = frostRenderEffect(key)
            effectKey = key
        }
        tf.monochrome.android.debug.FrameStallLog.drew(
            tf.monochrome.android.debug.FrameStallLog.Effect.FROST,
            (size.width * size.height).toLong(),
        )
        val offset = runtime.layerOffset
        clipRect(0f, 0f, size.width, size.height) {
            translate(-offset.x, -offset.y) {
                scale(1f / scale, pivot = Offset.Zero) { drawLayer(target) }
            }
        }
    }

    override fun onTrimMemory(level: TrimMemoryLevel) = dispose()

    override fun dispose() {
        layer?.let { if (!it.isReleased) layerContext?.releaseGraphicsLayer(it) }
        layer = null
        layerContext = null
        effectKey = null
    }
}

/** What the frost's RenderEffect is made of; a change rebuilds it. */
private data class FrostEffectKey(val radiusPx: Float, val tint: Color)

/**
 * The blur, then the tint over it (src-over, as Haze's tint was), in one
 * effect. A tint too faint to see is left out, as Haze left it out.
 */
@RequiresApi(Build.VERSION_CODES.S)
private fun frostRenderEffect(key: FrostEffectKey): androidx.compose.ui.graphics.RenderEffect {
    val blur = if (key.radiusPx >= 0.5f) {
        RenderEffect.createBlurEffect(key.radiusPx, key.radiusPx, Shader.TileMode.CLAMP)
    } else {
        // No blur asked for: an identity, so the tint still has an input.
        RenderEffect.createOffsetEffect(0f, 0f)
    }
    val effect = if (key.tint.alpha >= 0.005f) {
        RenderEffect.createColorFilterEffect(BlendModeColorFilter(key.tint.toArgb(), BlendMode.SRC_OVER), blur)
    } else {
        blur
    }
    return effect.asComposeRenderEffect()
}
