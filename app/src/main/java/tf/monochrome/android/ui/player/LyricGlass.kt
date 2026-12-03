package tf.monochrome.android.ui.player

import android.graphics.RenderEffect
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import tf.monochrome.android.performance.LocalLowPerformance

// The lyrics' own glass: the letters as refractive glass, and the FXAA pass
// over them. It is made from the same shader and the same effect as every
// pane's (LiquidGlass.kt, which the Windows build compiles too); what is
// here needs the lyric settings, the god rays and the music links, which are
// not shared yet.

/**
 * "Liquid glass" treatment for the lyric surfaces: an AGSL RenderEffect that
 * turns the already-drawn glyphs into real, refractive glass. The bevel normal
 * is derived from the text's own alpha field (so it stays draw-only — layout,
 * font size and line spacing are untouched); the glyph body is rendered
 * see-through, the smooth album-tinted backdrop is reconstructed and *lensed*
 * through that bevel (with chromatic aberration), and a bright specular rim
 * rides the beveled edge. The light direction follows device tilt (gravity
 * sensor) plus a slow autonomous drift. Nothing travels across the surface:
 * the living motion undulates in place, so the glass never draws the eye.
 *
 * [tint] is the album colour the reconstructed backdrop and the glass frost are
 * tinted with — pass the active accent so the refraction matches what's behind
 * the lyrics.
 *
 * Requires API 33 (RuntimeShader); below that, or if the shader fails to
 * compile on some GPU driver, the modifier is a no-op and lyrics render as the
 * solid text they were handed.
 */
@Composable
internal fun Modifier.liquidGlass(
    enabled: Boolean = true,
    tint: Color = Color(0xFF8FB4FF),
    /** The god rays over these letters, if any: the glass catches their light. */
    rayLight: LyricRayLight? = null,
): Modifier {
    val fx = LocalLyricsFx.current
    val backdrop = LocalPlayerBackdrop.current
    if (LocalLowPerformance.current.disableLiquidGlass) return this
    if (!enabled || !fx.liquidGlass || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    return this.then(liquidGlassModifier(tint, fx, LocalVisualLinks.current, backdrop, rayLight))
}

/**
 * Post-process FXAA (single-pass luma edge anti-aliasing) for the lyric
 * surface: smooths the jagged edges the 3D letter tilts, the glass relight and
 * a reduced panel resolution leave behind. Chain it OUTSIDE (before) the
 * [liquidGlass] modifier so it runs on the glass output.
 *
 * Requires API 33 (RuntimeShader) and the fx toggle; below that, or if the
 * shader fails to compile, the modifier is a no-op and lyrics render unchanged.
 */
@Composable
internal fun Modifier.fxaa(): Modifier {
    val fx = LocalLyricsFx.current
    // Nothing left to anti-alias once the glass relight is gone.
    if (LocalLowPerformance.current.disableLiquidGlass) return this
    if (!fx.fxaa || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    return this.then(fxaaModifier(fx, LocalVisualLinks.current))
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun fxaaModifier(fx: tf.monochrome.android.domain.model.LyricsFxSettings, live: VisualLinkLive): Modifier {
    val shader = fxaaShader ?: return Modifier
    return Modifier.graphicsLayer {
        if (size.minDimension > 0f) {
            // Read here, so a music link on the strength moves it each frame.
            // Its one uniform, set before every effect: the shader is shared.
            shader.setFloatUniform("uStrength", live.lyrics(fx).fxaaStrength)
            renderEffect = RenderEffect
                .createRuntimeShaderEffect(shader, "content")
                .asComposeRenderEffect()
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun liquidGlassModifier(
    tint: Color,
    fx: tf.monochrome.android.domain.model.LyricsFxSettings,
    live: VisualLinkLive,
    backdrop: PlayerBackdrop,
    rayLight: LyricRayLight?,
): Modifier {
    val baseFx = fx
    val shader = liquidGlassShader ?: return Modifier
    val quality = LocalLowPerformance.current.renderQuality

    // The same two gates the player glass has. Every uTime term is scaled by
    // uLiquid and every uTilt term by uTiltAmount, so still letters need no
    // frame clock and tilt-blind ones no gravity sensor. (The per-letter wave
    // keeps its own clock; this one is the glass's.)
    val timeSec = rememberFrameSeconds(animated = fx.glassSurfaceMotion > 0f)
    val tilt = if (fx.glassTiltReactivity > 0f) rememberGravityTilt() else NoTilt
    val anchor = rememberBackdropAnchor()
    val scrim = remember(backdrop.dominant) { backdropScrimTone(backdrop.dominant) }

    return Modifier.backdropAnchor(anchor).graphicsLayer {
        if (size.minDimension > 0f) {
            // This frame's settings, music links included: read here, in the
            // layer block, so a link redraws the glass and recomposes nothing.
            val fx = live.lyrics(baseFx)
            // The god rays' light, in root px, moved into these
            // letters' own pixels through their root position.
            val light = rayLight
            val ray = if (light != null && fx.glassRayCatch > 0f) {
                light.frameFor(Offset(anchor.rect.left, anchor.rect.top))
            } else {
                null
            }
            renderEffect = liquidGlassEffect(
                shader,
                size = size,
                time = timeSec.value,
                tilt = tilt.value,
                tint = tint,
                // Second album tone + how strongly the lensed backdrop bleeds
                // into the glass body. Only non-zero when the blurred album
                // background is on, so the glass reads as sitting over the real
                // artwork (Apple-OS style); otherwise uBackdropMix = 0 keeps the
                // flat single-tint look unchanged.
                tint2 = backdrop.secondary,
                backdropMix = if (backdrop.blurredArt) 0.6f else 0f,
                art = backdrop.art,
                artFit = backdrop.fit,
                artScrim = scrim,
                // The surface's position only with art to place, as on the
                // player glass: read without it, this block re-ran on every
                // frame the surface moved (the expand morph) for a value the
                // uniforms do not take.
                artAnchor = if (backdrop.art != null) anchor.rect else AnchorRect.Unset,
                bodyOpacity = fx.glassBodyOpacity,
                refraction = fx.glassRefraction,
                rimGain = fx.glassRimBrightness,
                dispersion = fx.glassDispersion,
                // Held to what the rendering quality runs (RenderQuality).
                sampleRings = quality.glassRings(fx.glassSampleRings).toFloat(),
                // The Player Glass optics, mapped exactly as playerGlassModifier
                // maps them. These were pinned (1, 1, 1, 1, 90, 0.7, 135°, 5, 0)
                // before the lyrics had knobs for them, and each LyricsFxSettings
                // default reproduces its pin: gloss 0.29167 → 90, edge 0.5 → 5.
                roundness = fx.glassRoundness,
                depth = fx.glassDepth,
                liquid = fx.glassSurfaceMotion,
                reflection = fx.glassReflection,
                gloss = 20f + 240f * fx.glassGloss,
                tiltAmount = fx.glassTiltReactivity,
                lightAngle = fx.glassLightAngleDeg * 0.017453292f,
                fresnelPower = 8f - 6f * fx.glassEdgeWidth,
                frost = fx.glassFrost,
                bulge = Offset(0.5f, 0.5f),
                bulgeAmount = 0f,
                bulgeRadius = 0f,
                // Glyphs are not one rounded rect, so no lens rim: the alpha
                // bevel is the right shape for a letter.
                lensR = 0f,
                lensW = 0f,
                liveUnder = 0f,
                rays = if (light != null && ray != null) {
                    GlassRays(
                        light = ray.light,
                        lift = GodRayGeometry.glassLightLift(ray.elevationDeg),
                        amount = GodRayGeometry.glassRayAmount(fx.glassRayCatch, ray.exposure),
                        color = light.color,
                        reach = ray.density * ray.scale,
                        decay = fx.godRayDecay,
                        back = if (fx.godRaySource == tf.monochrome.android.domain.model.LyricsFxSettings.GOD_RAYS_BACKLIGHT) 1f else 0f,
                    )
                } else {
                    null
                },
            )
        }
    }
}
