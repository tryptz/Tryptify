package tf.monochrome.android.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

// The shadow a pane of glass casts: under the play disc and the dock, the
// mini player and the tab bar, and the Windows build's bars.

/**
 * A soft drop shadow for a [shape] surface (the play disc, the dock slab) — a
 * blurred, tinted shape we draw ourselves instead of the platform elevation
 * shadow (which facets a CircleShape into a visible octagon on some GPUs).
 * [depth] offsets + darkens it, [softness] sets the blur radius. Below API 31
 * blur is a no-op, so it degrades to a hard (still true-shaped) fill.
 */
@Composable
internal fun BoxScope.GlassDropShadow(
    glass: tf.monochrome.android.domain.model.PlayerGlassSettings,
    tint: Color,
    shape: Shape = CircleShape,
) {
    // Depth, softness and tint are read in the layer and draw blocks, from the
    // glass as the music links have it this frame: a linked shadow breathes
    // with the song and recomposes nothing.
    val linked = rememberLinkedGlass(glass)
    Box(
        modifier = Modifier
            .matchParentSize()
            .graphicsLayer {
                val g = linked.value
                translationY = (2f + g.shadowDepth * 6f).dp.toPx()
                // As Modifier.blur with an unbounded edge: a decal blur, unclipped.
                val r = (5f + g.shadowSoftness * 22f).dp.toPx()
                renderEffect = BlurEffect(r, r, TileMode.Decal)
                clip = false
            }
            .drawBehind {
                val g = linked.value
                drawOutline(
                    shape.createOutline(size, layoutDirection, this),
                    shadowColour(g, tint),
                )
            },
    )
}

/** The glass's drop shadow colour: black toward [tint] by its Shadow tint, as dark as its depth. */
internal fun shadowColour(g: tf.monochrome.android.domain.model.PlayerGlassSettings, tint: Color): Color =
    androidx.compose.ui.graphics.lerp(Color.Black, tint, g.shadowTint).copy(alpha = 0.28f + 0.55f * g.shadowDepth)

/**
 * The drop shadow under a glass bar — the mini player, the tab bar — from the
 * same three Studio knobs as the play disc and the dock: depth darkens and
 * drops it, softness blurs it, tint turns it from black into an accent glow.
 *
 * Call it in a box that is NOT clipped to the bar, before the bar, and only
 * when the bar draws an opaque backdrop pane (the live lens or the haze blur):
 * that pane then covers the shadow's footprint — glass does not show the
 * shadow it casts on itself — and only the spill around the edge reads. Over a
 * bar with no pane the shadow would show through as a dark slab.
 */
@Composable
internal fun BoxScope.GlassBarShadow(
    glass: tf.monochrome.android.domain.model.PlayerGlassSettings,
    tint: Color,
    shape: Shape,
) {
    if (glass.shadowDepth <= 0.01f) return
    GlassDropShadow(glass = glass, tint = tint, shape = shape)
}
