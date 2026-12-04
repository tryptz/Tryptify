package tf.monochrome.android.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import tf.monochrome.android.domain.model.LyricsFxSettings
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt


/**
 * Screen-position registry for the active lyric line. [bassBeat] reports the
 * line's root-coordinate bounds here; the full-screen, UNCLIPPED [LyricsFxLayer]
 * reads them to bloom a soft album-accent glow behind the line. Because the FX
 * draws on a layer with no clipping ancestor, the glow can never be cut by any
 * canvas/container — it only ever runs off the physical screen edge.
 */
class LyricGlyphAnchors {
    var lineCenter by mutableStateOf<Offset?>(null)
    var lineHalf by mutableStateOf(Size.Zero)
    fun reset() {
        lineCenter = null
        lineHalf = Size.Zero
    }
}

val LocalLyricGlyphAnchors = compositionLocalOf<LyricGlyphAnchors?> { null }

/** Shared bass pulse so the line pump and the full-screen glow use one analyzer stake and breathe together. */
val LocalBeatPulse = compositionLocalOf<State<Float>?> { null }

/** The kick and the bass's fundamentals: what the beat engine listens to. */
/**
 * Line-level part of the beat FX: the element pumps with the bass (scale).
 * It also reports the line's root-coordinate bounds into [anchors] so
 * [LyricsFxLayer] can bloom a glow behind the whole line. Nothing is drawn
 * inside this element, so nothing here can be clipped.
 */
internal fun Modifier.bassBeat(
    pulse: State<Float>,
    fx: LyricsFxSettings,
    anchors: LyricGlyphAnchors?,
    live: VisualLinkLive = VisualLinkLive.None,
): Modifier {
    if (fx.bassReact <= 0.01f) return this
    var mod = this.graphicsLayer {
        val p = pulse.value * fx.bassReact
        val s = 1f + live.lyrics(fx).pumpAmount * p
        scaleX = s
        scaleY = s
    }
    if (anchors != null) {
        mod = mod.onGloballyPositioned { coords ->
            anchors.lineCenter = coords.boundsInRoot().center
            anchors.lineHalf = Size(coords.size.width / 2f, coords.size.height / 2f)
        }
    }
    return mod
}

/**
 * Full-screen glow layer: one soft album-accent bloom behind the whole active
 * line, breathing with the bass. Lives on a layer with no clipping ancestor, so
 * the light can never be cut by a canvas. Draw-phase only.
 *
 * With [edgeHug] on (the album-cover glow), the bloom instead hugs the anchored
 * rectangle's edges and pumps outward — so it reads as a halo around the opaque
 * album art rather than a faint wash lost behind it.
 */
@Composable
internal fun LyricsFxLayer(
    anchors: LyricGlyphAnchors,
    pulse: State<Float>,
    accent: Color,
    fx: LyricsFxSettings,
    modifier: Modifier = Modifier,
    edgeHug: Boolean = false,
) {
    if (fx.bassReact <= 0.01f) return
    val live = LocalVisualLinks.current
    val baseFx = fx
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .drawBehind {
                val fx = live.lyrics(baseFx)
                val p = (pulse.value * fx.bassReact).coerceIn(0f, 1.6f)
                if (p <= 0.03f) return@drawBehind

                anchors.lineCenter?.let { lc ->
                    val c = lc - origin
                    if (edgeHug) {
                        // Album cover: envelop the whole square (half-diagonal) and
                        // bloom brightest right at its edge, pumping outward.
                        val half = hypot(
                            anchors.lineHalf.width.toDouble(),
                            anchors.lineHalf.height.toDouble(),
                        ).toFloat()
                        drawArtGlow(c, half, p, accent, fx)
                    } else {
                        // One soft album-accent bloom behind the whole active line.
                        val glowR = anchors.lineHalf.height + fx.glowRadiusDp.dp.toPx() * (1f + p)
                        drawGlow(c, glowR, p, accent, fx)
                    }
                }
            },
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlow(
    center: Offset,
    radius: Float,
    p: Float,
    accent: Color,
    fx: LyricsFxSettings,
) {
    if (fx.glowBrightness <= 0.001f || radius <= 1f) return
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                accent.copy(alpha = fx.glowBrightness * p),
                accent.copy(alpha = fx.glowBrightness * 0.32f * p),
                Color.Transparent,
            ),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}

/**
 * Album-cover bloom: a radial glow centred on the art whose brightest ring sits
 * at the cover's edge ([halfSize] = half the square's diagonal) and fades out
 * over an extra [LyricsFxSettings.effectiveArtGlowRadiusDp] that grows with the
 * pulse [p] — the cover's own radius once pinned, the lyric glow's until then.
 * Reading the art knobs rather than the lyric ones is what lets the halo be
 * dialled without moving the glow behind the words.
 * Because the peak is at the edge (not the — hidden — centre), the halo stays
 * visible around the opaque album art and visibly pumps on the kick.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawArtGlow(
    center: Offset,
    halfSize: Float,
    p: Float,
    accent: Color,
    fx: LyricsFxSettings,
) {
    if (fx.effectiveArtGlowBrightness <= 0.001f || halfSize <= 1f) return
    val radius = halfSize + fx.effectiveArtGlowRadiusDp.dp.toPx() * (1f + p)
    if (radius <= 1f) return
    val edge = (halfSize / radius).coerceIn(0.05f, 0.95f)
    val peak = fx.effectiveArtGlowBrightness * p
    drawCircle(
        brush = Brush.radialGradient(
            0f to accent.copy(alpha = peak * 0.45f),
            edge to accent.copy(alpha = peak),
            1f to Color.Transparent,
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}
