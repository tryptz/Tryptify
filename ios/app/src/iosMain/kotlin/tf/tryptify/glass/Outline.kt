package tf.tryptify.glass

import androidx.compose.ui.unit.dp

// An even bright line round every pane of the app's own glass and round every
// glyph cut out of one, on iPhone only. The glass's own edge is lit from one
// side and dims with the glass theme, which can leave a cut-out icon at 1.2:1
// against its pane; this line owes nothing to the theme. ios/port/edits puts
// it into the phone's shader (LiquidGlass.kt) and says which panes are carved.

/** What a pane's line runs round. */
enum class GlassOutline {
    /** The slab's own rounded rect, measured from its corner: no texture reads, so a full sheet costs next to nothing. */
    SLAB,

    /** Every edge in the layer's alpha, at eight reads a pixel: a glyph, or a slab with glyphs cut out of it. */
    EDGES,
}

/** How strong the line is. */
internal const val OUTLINE = 0.9f

/** How wide it is. */
internal val OUTLINE_WIDTH = 1.25.dp

/** `uOutline` and `uOutlineW`, for the top of the phone's shader. */
internal const val OUTLINE_UNIFORMS = "uniform float uOutline; uniform float uOutlineW;"

/**
 * The line, for the end of the phone's shader: over the finished glass, before
 * its colour is premultiplied. It reads `a`, `col3`, `outA`, `lightXY`, `p` and
 * the uniforms. `uOutlineW` is the width in px, below 0 for [GlassOutline.SLAB].
 */
internal const val OUTLINE_SKSL = """
    if (uOutline > 0.001) {
        float line;
        float2 away;   // out of the glass, toward the nearest edge
        if (uOutlineW < 0.0) {
            float2 hs = uSize * 0.5;
            float2 c = p - hs;
            float2 q = abs(c) - (hs - uLensR);
            float2 qp = max(q, float2(0.0));
            float d = length(qp) + min(max(q.x, q.y), 0.0) - uLensR;
            line = clamp(d - uOutlineW + 0.5, 0.0, 1.0);
            away = (max(q.x, q.y) > 0.0) ? qp
                 : ((q.x > q.y) ? float2(1.0, 0.0) : float2(0.0, 1.0));
            away *= float2(c.x < 0.0 ? -1.0 : 1.0, c.y < 0.0 ? -1.0 : 1.0);
        } else {
            // On it when anything within its width is more see-through.
            float ow = uOutlineW;
            float od = uOutlineW * 0.7071;
            float oL = float(content.eval(p + float2(-ow, 0.0)).a);
            float oR = float(content.eval(p + float2( ow, 0.0)).a);
            float oU = float(content.eval(p + float2(0.0, -ow)).a);
            float oD = float(content.eval(p + float2(0.0,  ow)).a);
            float lo = min(min(min(oL, oR), min(oU, oD)),
                           min(min(float(content.eval(p + float2(-od, -od)).a),
                                   float(content.eval(p + float2( od, -od)).a)),
                               min(float(content.eval(p + float2(-od,  od)).a),
                                   float(content.eval(p + float2( od,  od)).a))));
            line = clamp((a - lo) / a, 0.0, 1.0);
            away = float2(oL - oR, oU - oD);
        }
        line *= uOutline;
        float al = length(away);
        float facing = (al > 1e-3) ? dot(away / al, lightXY) : 0.0;
        col3 = mix(col3, mix(float3(1.0), uTint, 0.12) * (0.88 + 0.08 * facing), line);
        outA = mix(outA, a, line);
    }
"""
