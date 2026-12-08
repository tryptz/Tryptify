package tf.monochrome.android.ui.player

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import android.content.Context
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import tf.monochrome.android.ui.glyph.LocalAppTvShader
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import tf.monochrome.android.performance.LocalLowPerformance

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
 * What actually sits behind the lyric glass, so the shader can lens the real
 * album tones (Apple-OS style) instead of only a flat wash. Provided at the
 * player route from the album palette + the "Blurred Album Background" setting.
 * The default (disabled) leaves the glass numerically identical to the flat
 * single-tint reconstruction it used before.
 */
internal data class PlayerBackdrop(
    val blurredArt: Boolean = false,
    val dominant: Color = Color(0xFF101018),
    val secondary: Color = Color(0xFF101018),
    /**
     * The cover as a shader input, when one has decoded. Present only while
     * [blurredArt] is on, because that is the only time the artwork is what is
     * actually behind the glass; otherwise the backdrop is the flat wash the
     * shader already reconstructs exactly.
     */
    val art: BackdropArt? = null,
    /** How [art] maps onto the pane — see [BackdropArtFit]. */
    val fit: BackdropArtFit = BackdropArtFit.ROOT,
)

internal val LocalPlayerBackdrop = androidx.compose.runtime.compositionLocalOf { PlayerBackdrop() }

// One process-wide epoch so every rememberFrameSeconds() instance reports the
// same timeline: a surface composed later (e.g. the lyrics expand morph)
// continues the animation phase instead of restarting it from zero.
@Volatile
private var frameClockEpochNanos = -1L

/**
 * The single state object every glass surface animates from.
 *
 * It used to be one `mutableFloatStateOf` *per call site*, and there are six of
 * them — the lyric glass, the panel, the player chrome, two per-letter lyric
 * paths and the Studio preview. With the player open, six independent state
 * objects were each written every frame, so one frame dirtied six separate
 * invalidation scopes even though all six held the identical number.
 *
 * Sharing one holder makes that one write and one scope. The per-surface
 * `withFrameNanos` loops stay (they are a single Choreographer callback list,
 * and they all compute the same value, so the redundant writes are equal-valued
 * and Compose's structural-equality policy drops them for free).
 *
 * Deliberately NOT gated on `surfaceMotion`: the default is 0.53 and every
 * shipped theme animates, so a "no motion" gate would essentially never fire.
 * The glass is a continuously-animated effect by design.
 */
private val frameClockSeconds = mutableFloatStateOf(0f)

/**
 * The 3D letter wave's own clock: seconds of wave, not of time. Each frame it
 * moves on by the frame's length times the wave speed (with its music link),
 * so a new speed speeds the wave up or slows it down from where it is.
 *
 * It was the app clock multiplied by the speed, which made the speed a
 * multiplier on everything the clock had counted since the app started:
 * every step of the slider threw the letters to a new pose ten minutes in,
 * dragging it scrambled them, and a music link on it would have shaken them
 * every frame. One for the whole app, as [frameClockSeconds] is, so every line
 * and row rides the one wave, and a line composed later joins it in step.
 */
private val letterWaveSeconds = mutableFloatStateOf(0f)

@Volatile
private var letterWaveFrameNanos = -1L

/**
 * Where the wave wraps: 20π is a whole number of turns of every term the
 * letters use (1.5 rad/s and 0.8 rad/s), so the wrap has no seam, and the
 * float never grows past where it loses its fine steps.
 */
private const val LETTER_WAVE_WRAP = (20.0 * Math.PI).toFloat()

/**
 * The 3D letter wave's clock ([letterWaveSeconds]), run while anything draws
 * the wave and stopped by "Disable animations". Unlike [rememberFrameSeconds]
 * it keeps running under the CRT effect over the whole app: the wave is the
 * sung line alone, on the lyrics, and stopped there it was frozen letters
 * rather than glass that holds still. [speed] is read each frame, outside
 * composition, so a linked speed moves it with no recomposition; read the
 * clock in a layer block.
 */
@Composable
internal fun rememberLetterWaveSeconds(speed: () -> Float): State<Float> {
    val currentSpeed by androidx.compose.runtime.rememberUpdatedState(speed)
    if (!LocalLowPerformance.current.disableAnimations) {
        LaunchedEffect(Unit) {
            while (true) {
                withFrameNanos { now ->
                    // Every line runs this loop; the first one each frame moves
                    // the shared wave, the rest see the frame already counted.
                    val last = letterWaveFrameNanos
                    if (now != last) {
                        letterWaveFrameNanos = now
                        // A first frame, or one after the loop slept (the screen
                        // was off, the lyrics closed), adds nothing: no jump.
                        val dt = if (last < 0L || now < last) 0f
                        else ((now - last) / 1_000_000_000f).coerceAtMost(0.1f)
                        letterWaveSeconds.floatValue =
                            (letterWaveSeconds.floatValue + dt * currentSpeed()) % LETTER_WAVE_WRAP
                    }
                }
            }
        }
    }
    return letterWaveSeconds
}

/**
 * Per-frame clock in seconds on a shared app-wide timeline. Read it from draw
 * or layout lambdas (graphicsLayer, drawBehind) so animation never recomposes.
 *
 * Pass `animated = false` when the calling surface's shader has no live
 * time-varying term — every `uTime` use in [LIQUID_GLASS_SRC] is now scaled by
 * `uLiquid`, so a surface at `surfaceMotion = 0` renders identically frame to
 * frame and has no reason to drive one.
 *
 * The gate matters most for the mini player, which is mounted app-wide by the
 * nav host: with its motion at zero, the library, search and settings screens
 * stop being pinned at display refresh rate by a strip of glass that isn't
 * moving. The `if` is deliberate — flipping [animated] recomposes, which
 * enters or leaves the effect, so the loop starts and stops with it.
 */
@Composable
internal fun rememberFrameSeconds(animated: Boolean = true): State<Float> {
    // "Disable animations" stops this loop for the whole app. It is the single
    // most expensive thing the setting touches: while the player or the mini
    // player is on screen this pins the process at display refresh rate, and
    // the mini player is mounted by the nav host on every tab.
    // Under the CRT effect over the whole app the glass holds still too: the
    // app is one layer through two full-screen shader passes, and every
    // frame of glass motion re-ran both over every pixel — a phone running
    // hot on the library screen (seen on device). The tube and the mask
    // hide a breath of glass anyway.
    if (animated && !LocalLowPerformance.current.disableAnimations && !LocalAppTvShader.current) {
        LaunchedEffect(Unit) {
            while (true) {
                withFrameNanos { now ->
                    if (frameClockEpochNanos < 0L) frameClockEpochNanos = now
                    frameClockSeconds.floatValue = (now - frameClockEpochNanos) / 1_000_000_000f
                }
            }
        }
    }
    return frameClockSeconds
}

/**
 * Adds ~±1 LSB of static triangular noise to break 8-bit banding in smooth
 * gradients. Apply to dedicated background nodes so only the gradient pays
 * the offscreen pass. No-op below API 33 or if the shader fails to compile
 * (banding stays, exactly as before).
 */
@Composable
internal fun Modifier.dithered(): Modifier {
    // Dropped in low-performance mode: it's a full-screen offscreen shader pass
    // every frame, which is exactly the cost that mode exists to shed. Gradient
    // banding comes back, and that is the accepted trade.
    val low = LocalLowPerformance.current
    // And at the Fast rendering quality, for the same reason (RenderQuality).
    if (low.disableLiquidGlass || !low.renderQuality.dither) return this
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val shader = ditherShader ?: return this
    return this.graphicsLayer {
        renderEffect = RenderEffect
            .createRuntimeShaderEffect(shader, "content")
            .asComposeRenderEffect()
    }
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

/**
 * Player-chrome glass settings (the transport buttons), provided at the player
 * route from the persisted [tf.monochrome.android.domain.model.PlayerGlassSettings].
 */
val LocalPlayerGlass = compositionLocalOf { tf.monochrome.android.domain.model.PlayerGlassSettings.INITIAL }

/**
 * Whether [playerGlass] will actually do anything here.
 *
 * The modifier is a silent no-op in four cases — glass switched off, the
 * low-performance override, below API 33, or a device whose driver will not
 * compile the shader — and a caller cannot otherwise tell. That matters because
 * the slab a caller draws underneath it is meant to be turned *into* glass: at
 * full opacity it is a solid rounded rectangle until the shader bevels it, so
 * the honest choice of fill depends on whether the shader is coming.
 *
 * This existed as a guess before, and the guess was to draw the slab at a tenth
 * of its opacity so the failure mode would be a faint tint. That made every
 * panel that *did* have the shader look nothing like the mini player, which
 * draws its slab solid: the shader builds its bevel and rim from the alpha
 * heightfield of what is under it, and a near-transparent fill gives it almost
 * no heightfield to read — a soft smudge with no edge instead of a pane.
 *
 * The compile attempt is remembered unconditionally, before any of the state
 * that can change, so this never alters the shape of a caller's composition.
 */
@Composable
fun rememberLiquidGlassAvailable(): Boolean = rememberLiquidGlassAvailable(LocalPlayerGlass.current)

/**
 * The same, for a pane drawn with [glass] rather than the screen's
 * [LocalPlayerGlass]. A pane asks of its own settings: the screen's can be
 * another material, or the default where no screen provides one, and asked
 * of those a pane with its glass on could be told the shader will not run
 * and draw its slab as a faint smudge.
 */
@Composable
fun rememberLiquidGlassAvailable(glass: tf.monochrome.android.domain.model.PlayerGlassSettings): Boolean {
    val compiles = remember { liquidGlassCompiles }
    val flat = LocalLowPerformance.current.disableLiquidGlass
    return compiles && !flat && glass.enabled
}

/**
 * Whether the full player's glass bends the live backdrop: there is a player
 * haze source to draw, the device may blur, glass is on, and the live lens
 * compiles. The disc and the dock ask this for their slab's `liveUnder`, and
 * [PlayerGlassHaze] asks it for what to draw under them, so the two agree.
 */
@Composable
fun rememberPlayerLiveLens(): Boolean {
    val haze = LocalPlayerHaze.current
    val profile = tf.monochrome.android.performance.LocalPerformanceProfile.current
    return LIVE_LENS_GLASS && liveLensCompiles && haze != null && profile.allowHazeBlur &&
        rememberLiquidGlassAvailable()
}

/**
 * Whether [LIQUID_GLASS_SRC] compiles on this device: whether there is a
 * [liquidGlassShader]. It used to be asked by every caller as it composed,
 * each building and throwing away a whole RuntimeShader to get a yes.
 *
 * Asked on every Android version, so the version goes first: below 13 the
 * RuntimeShader class does not exist, and reading the shader at all would
 * cast to it.
 */
private val liquidGlassCompiles: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && liquidGlassShader != null

/**
 * [LIQUID_GLASS_SRC], compiled once for the whole process and shared by every
 * pane, button and lyric line that draws glass. Null below API 33, or where
 * the driver will not take it.
 *
 * It was one shader per call site, and each was a full SkSL parse of the
 * largest shader in the app on the main thread: a page of chips, search bars
 * and panels built 10 to 20 of them, again whenever a row came back into
 * composition, on exactly the frames where a screen is being built.
 *
 * Sharing it is safe for one reason, and only while it holds: an effect takes
 * its own copy of the uniforms and the bound child shaders when it is made, so
 * a pane's effect keeps its values after the next pane sets its own. Every
 * pane already relied on that from one frame to the next, with the last
 * frame's effect still on the render thread while the next frame set new
 * values. Two things keep it true:
 * - every effect is made by [liquidGlassEffect], which sets every uniform the
 *   shader declares and binds `uArt` first, so no pane inherits the last
 *   pane's values (a fresh shader started at zero; this one never does);
 * - it is only ever a RenderEffect, made in a layer block on the main
 *   thread. A Paint or brush shader is read later on the render thread, by
 *   which time another pane may have changed it.
 * `SharedShaderUniformsTest` holds both.
 */
private val liquidGlassShader: RuntimeShader? by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        null
    } else {
        runCatching { RuntimeShader(LIQUID_GLASS_SRC) }
            .onSuccess { LyricsDebug.log("liquid-glass shader compiled") }
            .onFailure { LyricsDebug.log("liquid-glass shader FAILED to compile: ${it.message}") }
            .getOrNull()
    }
}

/**
 * [DITHER_SRC], compiled once for the whole process. It has no uniforms of its
 * own, so there is nothing one layer could leave behind for the next.
 */
private val ditherShader: RuntimeShader? by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        null
    } else {
        runCatching { RuntimeShader(DITHER_SRC) }.getOrNull()
    }
}

/**
 * [FXAA_SRC], compiled once for the whole process. Shared as [liquidGlassShader]
 * is, on the same terms: its one uniform is set before every effect.
 */
private val fxaaShader: RuntimeShader? by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        null
    } else {
        runCatching { RuntimeShader(FXAA_SRC) }
            .onSuccess { LyricsDebug.log("FXAA shader compiled") }
            .onFailure { LyricsDebug.log("FXAA shader FAILED to compile: ${it.message}") }
            .getOrNull()
    }
}

/**
 * The player background as a haze source, for the chrome that sits over it.
 *
 * Null off the player route and on devices that can't blur. When set, the
 * transport, dock, status tiles and hero can each frost the real, blurred album
 * art behind them — the same live haze the mini player gets from the nav host —
 * rather than only relighting their own fill with the shader. Carried as a local
 * so a tile buried three composables deep gets it without every layer between
 * passing it down.
 *
 * It must be provided *outside* the node marked as the source: a haze effect
 * cannot sample a layer it is drawn inside, which paints the source's flat base
 * colour instead of a blur — the slab-not-glass bug this whole path exists to
 * avoid.
 */
val LocalPlayerHaze = compositionLocalOf<dev.chrisbanes.haze.HazeState?> { null }

/** How long the frost takes to settle onto a surface, or to leave it. */
private const val HAZE_FADE_MILLIS = 400

/**
 * The blurred-backdrop layer that goes *under* a piece of player glass.
 *
 * This is the haze — an actual gaussian blur of whatever [LocalPlayerHaze]
 * captured — as distinct from the frost, which is the tint carried on top of it.
 * Both are here because a sheet of real glass is both: you see the blurred room
 * through it *and* it has a colour. Draw this first, then the shader slab, then
 * the content; on the punched tiles (dock, transport) the icon holes then reveal
 * this blur rather than the raw art.
 *
 * It fades rather than appears. Glass frosting over is a thing that happens to
 * a surface, and switching it on used to swap the artwork behind a panel for a
 * blur of it between one frame and the next — a cut, which reads as the picture
 * changing rather than the surface. The same fade runs backwards when the blur
 * is turned off, so the layer leaves the way it arrived instead of blinking
 * out; it follows the app's "Disable animations" setting like everything else.
 *
 * Draws nothing whenever there is no source, the device can't blur, glass is
 * off, or the blur radius is zero, so callers can place it unconditionally.
 */
@Composable
fun PlayerGlassHaze(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.ui.graphics.RectangleShape,
    /**
     * The corner of the slab above, when that slab is a rounded rect filling
     * this pane ([Dp.Infinity] for the disc). Given, and where the live lens
     * runs, this draws the real backdrop bent by the lens rim instead of a
     * blur of it — see [liveGlassLens]. The slab must then be told
     * (`playerGlass(liveUnder = rememberPlayerLiveLens())`).
     */
    lensCorner: Dp = Dp.Unspecified,
) {
    val haze = LocalPlayerHaze.current ?: return
    val g = LocalPlayerGlass.current
    val profile = tf.monochrome.android.performance.LocalPerformanceProfile.current
    val live = lensCorner.isSpecified && rememberPlayerLiveLens()
    // The live lens is glass even at zero blur (clear glass); the haze pane at
    // zero blur has nothing to draw.
    val lit = profile.allowHazeBlur && g.enabled && (live || g.hazeBlurDp > 0f)

    val millis = tf.monochrome.android.ui.theme.motionMillis(HAZE_FADE_MILLIS)
    val fade = remember { Animatable(0f) }
    LaunchedEffect(lit, millis) {
        fade.animateTo(if (lit) 1f else 0f, tween(durationMillis = millis))
    }
    // Composed while it is still on its way out, which is what lets it fade out
    // at all: a layer removed from the tree cannot animate its own departure.
    //
    // Gated on the value rather than on `isRunning`, which was the wrong
    // question by exactly one frame. On the composition where `lit` goes false
    // the previous fade has already finished, so nothing is running yet -- the
    // LaunchedEffect body only starts afterwards -- and this returned, taking
    // the layer out of the tree. Starting the animation then set `isRunning`,
    // which scheduled another composition that put the layer back at full
    // strength to fade down. The frost snapped off, blinked back on and only
    // then faded: the cut this exists to remove, with a flash added.
    //
    // `derivedStateOf` so the read costs two recompositions across the whole
    // animation rather than one per frame -- the value itself is read in the
    // layer block below.
    val leaving by remember { derivedStateOf { fade.value > 0.001f } }
    if (!lit && !leaving) return

    val frostBg = LocalPlayerGlassGround.current
    val isDark = frostBg.luminance() <= 0.5f
    // The blur is the haze; this is the frost, and it is the thin part — most
    // of what reads through should be the blurred art.
    val frostTint = playerFrostTint(g, isDark)

    if (live && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        androidx.compose.foundation.layout.Box(
            modifier
                .graphicsLayer { alpha = fade.value }
                .liveGlassLens(hazeState = haze, corner = lensCorner, frost = frostTint, glass = g, ground = frostBg),
        )
        return
    }
    androidx.compose.foundation.layout.Box(
        modifier
            // Read in the layer block, not the composition: the fade would
            // otherwise recompose this on every frame it runs.
            .graphicsLayer { alpha = fade.value }
            .clip(shape)
            .glassFrost(state = haze, glass = g, ground = frostBg, isDark = isDark),
    )
}

/**
 * The ground the player's glass is a sheet over.
 *
 * Frosted panes ask their backdrop two things — what colour to reconstruct
 * behind the blur (the frost's ground), and whether it is dark (which
 * side of [playerFrostTint] to use). Both used to ask
 * `MaterialTheme.colorScheme.background`, which is the wrong surface: the
 * player sits on [dynamicPlayerBackground], ending on
 * [PlayerDesignTokens.BackgroundBlack] — dark under *every* theme, which is why
 * its chrome is hardcoded white. On a light theme the frost therefore laid
 * white at 0.26 over a near-black ground: milky grey slabs, glyphs washed out.
 *
 * Keep deriving `isDark` from `luminance()` rather than hardcoding `true`, so
 * the frost follows if the player's ground ever lightens.
 */
val PlayerGlassGround: Color = PlayerDesignTokens.BackgroundBlack

/**
 * The ground the glass in *this* subtree is over, defaulting to the player's.
 *
 * Only the Player Visuals Studio needs to override it: its preview draws the
 * chrome over a swatch the listener picks, which can be any colour including a
 * light one, so the player's ground would frost dark over a light backdrop —
 * the theme bug pointed the other way, on the screen meant to show the glass.
 *
 * Provided next to [LocalPlayerHaze], because the ground is a property of the
 * haze source. Nested chrome (the dock frosts inside itself) picks it up for
 * free, which a parameter could not reach.
 */
val LocalPlayerGlassGround = compositionLocalOf { PlayerGlassGround }

/**
 * The wash that goes over the blur — the *frost*, as opposed to the haze.
 *
 * One function because this recipe was written out by hand in three places
 * (here, [tf.monochrome.android.ui.components.GlassPanel], and the player's
 * audio-tools sheet) and they were free to drift. Every sheet of glass in the
 * app now frosts by the same rule, scaled by the listener's own "Backdrop
 * tint" from the Player Visuals Studio.
 *
 * The light-theme wash used to be nearly twice the dark one (0.45 white
 * against 0.32 black). On a light or warm theme that is most of a solid
 * colour laid over the blur, which is why those panels read as milky slabs
 * rather than glass — the blurred artwork was there, just buried. The two
 * sides are even now, and anyone who liked the heavier look can put it back
 * by raising Backdrop tint, which reaches 2.0.
 */
fun playerFrostTint(glass: tf.monochrome.android.domain.model.PlayerGlassSettings, isDark: Boolean): Color {
    val base = if (isDark) Color.Black.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.26f)
    return base.copy(alpha = (base.alpha * glass.hazeTint).coerceIn(0f, 1f))
}

/**
 * A haze pane frosted by [glass]: its Backdrop blur, and [playerFrostTint]
 * over it toward [ground]. The one recipe every frosted pane uses.
 *
 * The blur and the tint are read while the frost draws, so a music link on
 * Backdrop blur or tint moves it every frame without a recomposition.
 *
 * Android 12 and later draw it with [GlassFrostEffect], which blurs the
 * backdrop at [frostInputScale]; Haze 2's own blur goes no smaller than a
 * quarter of the pixels. Below that, Haze's own blur draws it, and there it is
 * Haze's tinted scrim, as it was under Haze 1.7. With [FrostBackdrop.small]
 * off, Haze's own blur draws it everywhere, at its default sampling: the
 * comparison the Performance page offers.
 */
@Composable
fun Modifier.glassFrost(
    state: dev.chrisbanes.haze.HazeState,
    glass: tf.monochrome.android.domain.model.PlayerGlassSettings,
    ground: Color,
    isDark: Boolean = ground.luminance() <= 0.5f,
): Modifier {
    val linked = rememberLinkedGlass(glass)
    // Panes come and go: a pane whose backdrop is gone draws the ground, as
    // Haze 1.7 did, not the last frame it saw.
    val input = remember(state) {
        dev.chrisbanes.haze.HazeInput.Sources(
            state,
            retention = dev.chrisbanes.haze.HazeSourceRetention.ClearWhenUnavailable,
        )
    }
    // FrostBackdrop.small off: Haze's own blur at its defaults, only to
    // compare frame rates (Settings › System › Performance).
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S && FrostBackdrop.small) {
        return hazeEffect(
            factory = GlassFrostEffect,
            input = input,
            style = GlassFrostStyle(glass = linked, ground = ground, isDark = isDark),
        )
    }
    // Remembered: Haze 2 compares a built style by identity.
    val style = remember(linked, ground, isDark) {
        dev.chrisbanes.haze.blur.HazeBlurStyle {
            val g = linked.value
            backgroundColor(ground)
            blurRadius(g.hazeBlurDp.dp)
            colorEffects(listOf(dev.chrisbanes.haze.blur.HazeColorEffect.tint(playerFrostTint(g, isDark))))
            noiseFactor(0f)
        }
    }
    return drawBehind {
        tf.monochrome.android.debug.FrameStallLog.drew(
            tf.monochrome.android.debug.FrameStallLog.Effect.FROST,
            (size.width * size.height).toLong(),
        )
    }.hazeBlur(input = input, style = style)
}

/**
 * The size a frosted pane's backdrop is blurred at, of its size on the page.
 *
 * Haze blurs what is behind a pane again whenever that moves, and behind the
 * player's sheets it always moves (the glass's surface, the progress, a
 * visualizer). At full size that was the whole pane through a 40 dp blur on
 * every frame: the audio tools sheet and the song menu each halved the frame
 * rate on a 165 Hz phone (the owner's report, 2026-11-18). A wide blur cannot
 * show the detail it is given, so the backdrop is made small first and blurred
 * there, with the radius made small with it: the same soft colour, from a
 * sixteenth of the pixels at the default blur.
 *
 * The scale keeps the blur at [FROST_SMALL_BLUR_DP] or more at the small
 * size, so a narrow blur, which does show detail, is left at full size, and
 * no pane goes under a quarter.
 */
internal fun frostInputScale(blurDp: Float): Float =
    if (blurDp <= FROST_SMALL_BLUR_DP) 1f else (FROST_SMALL_BLUR_DP / blurDp).coerceIn(FROST_MIN_SCALE, 1f)

internal const val FROST_SMALL_BLUR_DP = 10f
internal const val FROST_MIN_SCALE = 0.25f

/**
 * The SAME refractive lyric glass ([LIQUID_GLASS_SRC]) applied to a player
 * button's icon, so the play/skip shapes read as 3D chrome liquid glass just
 * like the active lyric line. Reads [LocalPlayerGlass] for its parameters
 * (tunable in the Studio's "Player Glass" tab). Apply it to the Icon so the
 * shader bevels the (solid) glyph shape. No-op when disabled, below API 33, or
 * on shader-compile failure.
 */
/**
 * True inside a frosted pane (a menu, a dialog, a sheet): every glass button,
 * pill and row in it holds still too, as the pane itself does
 * (`playerGlass(moves = false)`). A menu's rows are glass of their own, a
 * dozen panes rebuilt on every frame at the surface motion: with the menu
 * open the app ran at 118 to 143 fps instead of 165, with the backdrop blur
 * at zero and the pane's own glass already still (the owner, 2026-11-18).
 */
val LocalGlassHoldsStill = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * How many frosted panes (menus, dialogs, sheets) are open. While any is, every
 * glass surface in the app holds still, the ones under the pane included.
 *
 * Glass on glass was the cost, found by the owner on 2026-11-18: the legacy
 * player, with a few glass panes, held 165 fps with the three-dot menu open;
 * the player, with about 30 glass panes each re-run on every frame by the
 * surface motion, fell to 75 to 120 with the menu over it, and to 165 again
 * once it closed. Stilled, those panes are drawn once and kept while the menu
 * is up; their drift under a dimmed menu is not seen anyway.
 */
internal val frostedPanesOpen = androidx.compose.runtime.mutableIntStateOf(0)

/** Holds every glass surface still while this is in the composition (see [frostedPanesOpen]). */
@Composable
internal fun HoldGlassStillWhileShown() {
    androidx.compose.runtime.DisposableEffect(Unit) {
        frostedPanesOpen.intValue++
        onDispose { frostedPanesOpen.intValue = (frostedPanesOpen.intValue - 1).coerceAtLeast(0) }
    }
}

/**
 * Draws this content as one still picture while a frosted pane is open over
 * it ([frostedPanesOpen]), and live again once it closes.
 *
 * Holding the glass still was not enough: with the menu open the glass was no
 * longer rebuilt, and the player still fell to 50 to 140 frames a second,
 * the GPU at 9 to 30 ms a frame. The menu's frost blurs the player under it,
 * and the player is about 30 glass panes, each a shader, all drawn again
 * whenever anything under the menu changes. The legacy player, a few panes,
 * held 165 under the same menu. As a picture, the player under a menu costs
 * one image, and the frost over it has nothing new to blur.
 *
 * The picture is taken a frame after the pane opens, from what was last drawn,
 * so it is what was on screen. Goes after the content's hazeSource, so the
 * source records the picture too. A picture that cannot be taken leaves the
 * content live.
 */
@Composable
internal fun Modifier.stillUnderFrostedPanes(): Modifier {
    val frozen = frostedPanesOpen.intValue > 0
    val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    var still by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(frozen) {
        still = null
        if (frozen) still = runCatching { layer.toImageBitmap() }.getOrNull()
    }
    val picture = if (frozen) still else null
    return drawWithContent {
        if (picture != null) {
            drawImage(picture)
        } else {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }
    }
}

@Composable
internal fun Modifier.playerGlass(
    tint: Color,
    bulgeCenter: Offset = Offset(0.5f, 0.5f),
    bulgeAmount: () -> Float = { 0f },
    /**
     * How wide the press dome is, as a fraction of the pane's longest side.
     *
     * Zero keeps the shader's own default of a sixth of the width, which is what
     * the transport and the mini player's carved-out controls were tuned around:
     * there the dome is meant to pick out one button on a bar of several. A pane
     * that is *itself* the button wants the swell across the whole of it, and a
     * sixth of the width on a full-width sheet is a dimple nobody can see.
     */
    bulgeRadiusFraction: Float = 0f,
    /**
     * The box the backdrop art is drawn across, when that is not the window —
     * glass lying on the hero cover rather than on the blurred background.
     * Recorded with [backdropFrame]; null keeps the window-wide mapping.
     */
    artFrame: BackdropAnchor? = null,
    /**
     * The corner radius of the slab this layer draws, when that slab is a
     * rounded rect filling the layer — [Dp.Infinity] for a pill or a disc.
     *
     * Set, the shader gives the pane a lens rim as wide as its corner, which is
     * what makes the backdrop bend toward the edge the way a real pane does.
     * Unspecified keeps the alpha-only bevel, the right shape for a glyph or an
     * icon; a slab that is not a rounded rect must leave it unspecified, or the
     * rim lands where its edge is not.
     */
    lensCorner: Dp = Dp.Unspecified,
    /**
     * True when a [liveGlassLens] draws the real backdrop under this slab. The
     * slab then drops its stand-in refraction and keeps only a thin tint and
     * the rim light, so the bent backdrop is what shows through.
     */
    liveUnder: Boolean = false,
    /**
     * False for a large pane of text over a page: a menu, a dialog, a sheet.
     * Its surface does not move with the clock, so its glass is drawn once and
     * kept, instead of re-run over its whole area on every frame. A menu's
     * glass at the player's surface motion cost the app a quarter to a third
     * of its frame rate (the owner, 2026-11-18: 165 fps down to 100 to 120
     * with the three-dot menu or the audio tools sheet open, visualizer off).
     * The rim and the press dome still answer; only the slow drift is gone.
     */
    moves: Boolean = true,
): Modifier {
    val g = LocalPlayerGlass.current
    if (LocalLowPerformance.current.disableLiquidGlass) return this
    if (!g.enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    return this.then(
        playerGlassModifier(tint, g, bulgeCenter, bulgeAmount, bulgeRadiusFraction, artFrame, lensCorner, liveUnder, moves),
    )
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun playerGlassModifier(
    tint: Color,
    base: tf.monochrome.android.domain.model.PlayerGlassSettings,
    bulgeCenter: Offset,
    bulgeAmount: () -> Float,
    bulgeRadiusFraction: Float,
    artFrame: BackdropAnchor?,
    lensCorner: Dp,
    liveUnder: Boolean,
    moves: Boolean,
): Modifier {
    val shader = liquidGlassShader ?: return Modifier
    val quality = LocalLowPerformance.current.renderQuality
    // Unlike the lyric glass and the panel, which pin uLiquid to 1, this
    // surface's motion is user-tunable — and every uTime term in the shader is
    // scaled by uLiquid, so at zero it renders identically frame to frame and
    // has no reason to drive a clock. This is the mini player, mounted app-wide
    // by the nav host, so the gate reaches every screen.
    val timeSec = rememberFrameSeconds(
        animated = moves && !LocalGlassHoldsStill.current && frostedPanesOpen.intValue == 0 && base.surfaceMotion > 0f,
    )
    // The same argument for the sensor. Every uTilt term in the shader is
    // multiplied by uTiltAmount, and tilt reactivity defaults to zero, so at
    // the default this surface's pixels do not depend on the phone's attitude
    // at all — yet holding the listener kept a 50Hz gravity sensor running
    // app-wide (this is the mini player, the tab bar and every search bar)
    // and wrote a new tilt into this layer on each event, redrawing it ~50
    // times a second even with surface motion at zero. The surfaces that do
    // read tilt — the lyric glass, the panel, a non-zero reactivity here —
    // still acquire it, and they share the one listener as before.
    val tilt = if (base.tiltReactivity > 0f) rememberGravityTilt() else NoTilt
    val backdrop = LocalPlayerBackdrop.current
    val anchor = rememberBackdropAnchor()
    val scrim = remember(backdrop.dominant) { backdropScrimTone(backdrop.dominant) }
    // The music links move this glass in the layer block alone, so a linked
    // glass setting redraws this layer each frame and recomposes nothing; a
    // link to anything else leaves it be (rememberLinkedGlass).
    val linked = rememberLinkedGlass(base)
    return Modifier.backdropAnchor(anchor).graphicsLayer {
        if (size.minDimension > 0f) {
            val g = linked.value
            // The transport and the mini player sit directly on the artwork, so
            // this is where lensing the real thing shows most: the play glyph
            // carries the cover's own colour through it instead of a wash.
            // The pane's position is read only when there is art to place: a
            // read here re-runs this block, and rebuilds the effect, whenever
            // the pane moves, and a pane with no art (a search bar, a card in
            // a list) did that on every frame of a scroll for a value it never
            // uses. Without art the uniforms take no anchor at all.
            val art = backdrop.art
            val (lensR, lensW) = lensRimPx(lensCorner, size, g.roundness)
            renderEffect = liquidGlassEffect(
                shader,
                size = size,
                time = timeSec.value,
                tilt = tilt.value,
                tint = tint,
                tint2 = tint,
                backdropMix = 0f,
                art = art,
                artFit = backdrop.fit,
                artScrim = scrim,
                artAnchor = when {
                    art == null -> AnchorRect.Unset
                    artFrame != null -> anchorInFrame(anchor.rect, artFrame.rect)
                    else -> anchor.rect
                },
                bodyOpacity = g.bodyOpacity,
                refraction = g.refraction,
                // Rim fades out with the last stretch of body opacity: at 0 the
                // body is invisible and a full-strength rim would leave floating
                // box outlines around every plate (visible on the transport
                // skips). Above 0.15 body the rim is untouched.
                rimGain = g.rimBrightness * (g.bodyOpacity / 0.15f).coerceIn(0f, 1f),
                dispersion = g.dispersion,
                // Held to what the rendering quality runs (RenderQuality).
                sampleRings = quality.glassRings(g.sampleRings).toFloat(),
                roundness = g.roundness,
                depth = g.depth,
                // Player-tunable relight (Studio "Player Glass" tab). Surface
                // motion replaces the old fixed 0.25 calm; gloss maps to a
                // specular exponent (20 = soft/frosted-wide .. 260 = tight
                // mirror), edge width to the Fresnel falloff (8 = thin crisp ..
                // 2 = broad shoulder).
                liquid = g.surfaceMotion,
                reflection = g.reflection,
                gloss = 20f + 240f * g.gloss,
                tiltAmount = g.tiltReactivity,
                lightAngle = g.lightAngleDeg * 0.017453292f,
                fresnelPower = 8f - 6f * g.edgeWidth,
                frost = g.frost,
                bulge = bulgeCenter,
                bulgeAmount = bulgeAmount(),
                bulgeRadius = if (bulgeRadiusFraction > 0f) {
                    max(size.width, size.height) * bulgeRadiusFraction
                } else {
                    0f
                },
                lensR = lensR,
                lensW = lensW,
                liveUnder = if (liveUnder) 1f else 0f,
                rays = null,
            )
        }
    }
}

/**
 * The god rays' light as the lyric glass catches it, already moved into the
 * letters' own pixels: `uRayLight` (with [lift] as its z), `uRayAmount`,
 * `uRayColor`, `uRayReach`, `uRayDecay` and `uRayBack`.
 */
private class GlassRays(
    val light: Offset,
    val lift: Float,
    val amount: Float,
    val color: Color,
    val reach: Float,
    val decay: Float,
    val back: Float,
)

/**
 * One pane's glass this frame: every uniform [LIQUID_GLASS_SRC] declares, set
 * on the shared [shader], and the effect made from them.
 *
 * This is the only place an effect is made from it. The parameters are the
 * uniforms, already in the shader's units, and none has a default, so a pane
 * cannot leave one out: whatever it left unset it would inherit from the last
 * pane that drew. Nothing else runs between the first uniform and the effect,
 * which takes its copy of them as it is made. A new uniform in the shader
 * needs a parameter here; `SharedShaderUniformsTest` fails until it has one.
 *
 * `uArt` is bound on every path (SkSL fails the draw on an unbound child), and
 * [rays] null sets [setNoRayLight]: every pane takes the rays' neutral values,
 * not whatever the lyric glass last caught.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun liquidGlassEffect(
    shader: RuntimeShader,
    size: Size,
    time: Float,
    tilt: Offset,
    tint: Color,
    tint2: Color,
    backdropMix: Float,
    art: BackdropArt?,
    artFit: BackdropArtFit,
    artScrim: Color,
    artAnchor: AnchorRect,
    bodyOpacity: Float,
    refraction: Float,
    rimGain: Float,
    dispersion: Float,
    sampleRings: Float,
    roundness: Float,
    depth: Float,
    liquid: Float,
    reflection: Float,
    gloss: Float,
    tiltAmount: Float,
    lightAngle: Float,
    fresnelPower: Float,
    frost: Float,
    bulge: Offset,
    bulgeAmount: Float,
    bulgeRadius: Float,
    lensR: Float,
    lensW: Float,
    liveUnder: Float,
    rays: GlassRays?,
): androidx.compose.ui.graphics.RenderEffect {
    shader.setFloatUniform("uSize", size.width, size.height)
    shader.setFloatUniform("uTime", time)
    shader.setFloatUniform("uTilt", tilt.x, tilt.y)
    shader.setFloatUniform("uTint", tint.red, tint.green, tint.blue)
    shader.setFloatUniform("uTint2", tint2.red, tint2.green, tint2.blue)
    shader.setFloatUniform("uBackdropMix", backdropMix)
    shader.bindBackdropArt(
        art = art,
        fit = artFit,
        scrim = artScrim,
        anchor = artAnchor,
        paneW = size.width,
        paneH = size.height,
    )
    shader.setFloatUniform("uBodyOpacity", bodyOpacity)
    shader.setFloatUniform("uRefraction", refraction)
    shader.setFloatUniform("uRimGain", rimGain)
    shader.setFloatUniform("uDispersion", dispersion)
    shader.setFloatUniform("uSampleRings", sampleRings)
    shader.setFloatUniform("uRoundness", roundness)
    shader.setFloatUniform("uDepth", depth)
    shader.setFloatUniform("uLiquid", liquid)
    shader.setFloatUniform("uReflection", reflection)
    shader.setFloatUniform("uGloss", gloss)
    shader.setFloatUniform("uTiltAmount", tiltAmount)
    shader.setFloatUniform("uLightAngle", lightAngle)
    shader.setFloatUniform("uFresnelPower", fresnelPower)
    shader.setFloatUniform("uFrost", frost)
    shader.setFloatUniform("uBulge", bulge.x, bulge.y)
    shader.setFloatUniform("uBulgeAmt", bulgeAmount)
    shader.setFloatUniform("uBulgeR", bulgeRadius)
    shader.setFloatUniform("uLensR", lensR)
    shader.setFloatUniform("uLensW", lensW)
    shader.setFloatUniform("uLiveUnder", liveUnder)
    if (rays != null) {
        shader.setFloatUniform("uRayLight", rays.light.x, rays.light.y, rays.lift)
        shader.setFloatUniform("uRayAmount", rays.amount)
        shader.setFloatUniform("uRayColor", rays.color.red, rays.color.green, rays.color.blue)
        shader.setFloatUniform("uRayReach", rays.reach)
        shader.setFloatUniform("uRayDecay", rays.decay)
        shader.setFloatUniform("uRayBack", rays.back)
    } else {
        setNoRayLight(shader)
    }
    tf.monochrome.android.debug.FrameStallLog.drew(
        tf.monochrome.android.debug.FrameStallLog.Effect.SLAB,
        (size.width * size.height).toLong(),
    )
    return RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
}

/** Glass with no god rays to catch: every pane, and lyrics without rays. Bit-identical to before they existed. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun setNoRayLight(shader: RuntimeShader) {
    shader.setFloatUniform("uRayLight", 0f, 0f, 1f)
    shader.setFloatUniform("uRayAmount", 0f)
    shader.setFloatUniform("uRayColor", 0f, 0f, 0f)
    shader.setFloatUniform("uRayReach", 1f)
    shader.setFloatUniform("uRayDecay", 1f)
    shader.setFloatUniform("uRayBack", 0f)
}

/** The widest a lens rim gets, however large the corner it sits in. */
internal val LensRimMax = 24.dp

/** A tilt that never changes, for a surface whose shader would ignore it anyway. */
internal val NoTilt: State<Offset> = mutableStateOf(Offset.Zero)

/**
 * Low-pass-filtered gravity in [-1, 1] per axis; Offset.Zero if no sensor.
 *
 * Every glass surface (each lyric line, the panel, every player button) reads
 * the same tilt, so instead of each modifier registering its OWN gravity
 * listener — the player alone had ~7 running at once — they all share ONE
 * process-wide [GravityTiltSource], ref-counted so the single hardware
 * registration lives exactly as long as at least one glass surface is composed.
 */
@Composable
internal fun rememberGravityTilt(): State<Offset> {
    val context = LocalContext.current
    // The sensor runs only while the screen is started: in the background, or
    // with the phone off, there is no glass on screen to tilt.
    androidx.lifecycle.compose.LifecycleStartEffect(context) {
        GravityTiltSource.acquire(context)
        onStopOrDispose { GravityTiltSource.release() }
    }
    return GravityTiltSource.tilt
}

/**
 * Shared, ref-counted gravity tilt for all liquid-glass surfaces. Registers a
 * single [SensorEventListener] on the first [acquire] and unregisters it a
 * moment after the last [release]. All access is on the main thread (Compose
 * effects + the main-Looper sensor callback), so the counter, the filter and
 * the pending-stop token need no locking.
 *
 * The delay is the point. Navigating between two glass screens disposes the old
 * one before the new one composes, so the count passes through zero every time
 * — a device log shows register → unregister → register inside 120ms, twice in
 * two seconds. Two costs came with that: a pair of binder round trips to the
 * sensor service on every screen change, and — visibly — [fx]/[fy] starting
 * again from zero, so the tilt on the incoming screen snapped to neutral and
 * eased back rather than continuing from where the phone actually is.
 *
 * [STOP_DELAY_MS] is long enough to cover a navigation and short enough that
 * leaving the glass behind still stops a 50Hz sensor promptly.
 */
private object GravityTiltSource : SensorEventListener {
    val tilt = mutableStateOf(Offset.Zero)
    private var manager: SensorManager? = null
    private var refCount = 0
    private var fx = 0f
    private var fy = 0f

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val stop = Runnable { stopNow() }

    fun acquire(context: Context) {
        // Cancel a pending stop first, whatever the count: arriving inside the
        // grace period means the listener is still live and the filter still
        // holds the phone's real attitude, so this re-acquire is free.
        handler.removeCallbacks(stop)
        if (refCount++ > 0) return
        if (manager != null) return
        val mgr = context.applicationContext
            .getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = mgr?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: mgr?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (mgr != null && sensor != null) {
            manager = mgr
            mgr.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun release() {
        if (refCount <= 0) return
        if (--refCount == 0) {
            handler.removeCallbacks(stop)
            handler.postDelayed(stop, STOP_DELAY_MS)
        }
    }

    /** The real unregister, once the grace period has passed with nobody back. */
    private fun stopNow() {
        if (refCount > 0) return
        manager?.unregisterListener(this)
        manager = null
    }

    private const val STOP_DELAY_MS = 2_000L

    override fun onSensorChanged(event: SensorEvent) {
        val gx = (event.values[0] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        val gy = (event.values[1] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        fx += (gx - fx) * 0.12f
        fy += (gy - fy) * 0.12f
        // Only a move the glass can show. Every reading made every tilted
        // surface draw again, 50 times a second with the phone still on a
        // table: the god rays and the glass ran their shaders at the sensor's
        // rate for a tremor no one could see (the phone ran hot, on device).
        val shown = tilt.value
        if (abs(fx - shown.x) >= TILT_STEP || abs(fy - shown.y) >= TILT_STEP) tilt.value = Offset(fx, fy)
    }

    /** About a third of a degree of the phone's lean: below it, the tilt stays as drawn. */
    private const val TILT_STEP = 0.006f

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

// Static (not time-animated) noise: fixes banding without shimmer. Noise is
// scaled by alpha to stay premultiplied-valid.
private const val DITHER_SRC = """
uniform shader content;

half4 main(float2 p) {
    half4 c = content.eval(p);
    float n1 = fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
    float n2 = fract(sin(dot(p + 17.13, float2(26.651, 41.778))) * 24634.6345);
    float d = (n1 + n2 - 1.0) * (1.5 / 255.0);
    float a = float(c.a);
    float3 rgb = clamp(float3(c.rgb) + d * a, 0.0, a);
    return half4(half3(rgb), c.a);
}
"""

// Single-pass luma FXAA (the classic NVIDIA/Geeks3D formulation). Operates on
// the premultiplied-alpha lyric surface: luma is read from premultiplied rgb so
// glyph alpha-edges register, and the directional 4-tap blend runs on the full
// premultiplied colour (averaging premultiplied samples stays valid). uStrength
// cross-fades the anti-aliased result back over the original.
private const val FXAA_SRC = """
uniform shader content;
uniform float uStrength;

half4 main(float2 frag) {
    float3 luma = float3(0.299, 0.587, 0.114);
    float SPAN_MAX = 8.0;
    float REDUCE_MUL = 1.0 / 8.0;
    float REDUCE_MIN = 1.0 / 128.0;

    half4 c = content.eval(frag);
    float lumaM  = dot(float3(c.rgb), luma);
    float lumaNW = dot(float3(content.eval(frag + float2(-1.0, -1.0)).rgb), luma);
    float lumaNE = dot(float3(content.eval(frag + float2( 1.0, -1.0)).rgb), luma);
    float lumaSW = dot(float3(content.eval(frag + float2(-1.0,  1.0)).rgb), luma);
    float lumaSE = dot(float3(content.eval(frag + float2( 1.0,  1.0)).rgb), luma);

    float lumaMin = min(lumaM, min(min(lumaNW, lumaNE), min(lumaSW, lumaSE)));
    float lumaMax = max(lumaM, max(max(lumaNW, lumaNE), max(lumaSW, lumaSE)));

    // Flat region: nothing to smooth, return the source untouched.
    if (lumaMax - lumaMin < 0.02) {
        return c;
    }

    float2 dir = float2(
        -((lumaNW + lumaNE) - (lumaSW + lumaSE)),
         ((lumaNW + lumaSW) - (lumaNE + lumaSE)));
    float dirReduce = max((lumaNW + lumaNE + lumaSW + lumaSE) * (0.25 * REDUCE_MUL), REDUCE_MIN);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
    // frag is in pixels (see the +/-1px luma taps above), so the blend offsets
    // must stay in pixels too — no texel-size (1/uSize) scaling here.
    dir = clamp(dir * rcpDirMin, -SPAN_MAX, SPAN_MAX);

    // Do the blend in float precision (the codebase's convention) to avoid
    // half/float mismatch on scalar-vector ops, then convert back at the end.
    float4 rgbA = 0.5 * (
        float4(content.eval(frag + dir * (1.0 / 3.0 - 0.5))) +
        float4(content.eval(frag + dir * (2.0 / 3.0 - 0.5))));
    float4 rgbB = rgbA * 0.5 + 0.25 * (
        float4(content.eval(frag + dir * -0.5)) +
        float4(content.eval(frag + dir *  0.5)));

    float lumaB = dot(rgbB.rgb, luma);
    float4 aa = (lumaB < lumaMin || lumaB > lumaMax) ? rgbA : rgbB;
    return half4(mix(float4(c), aa, uStrength));
}
"""

// The lens rim, shared by the slab glass and the live lens so the two bend
// identically. For a rounded rect of [size] with corner [r], it takes the exact
// distance to the edge and lays a rounded (circular) edge across a band [w]
// wide, h = sqrt(1 - (1-x)^2): vertical at the rim, easing to flat by the
// inner edge, so the backdrop bends hardest at the rim and not at all across
// the middle. Circular, not a squircle: the squircle (1-(1-x)^4)^(1/4) is flat
// for most of its width, so only the outermost few pixels bent and on device
// the refraction read as too weak; at the band's midpoint this has ~4x the
// slope. Returns the surface slope, pointing outward; the caller scales it
// by depth and adds it to the normal's xy. w <= r keeps the band inside the
// corner arcs, where the distance field has no mitre crease.
internal const val LENS_RIM_SKSL = """
float2 lensRimSlope(float2 p, float2 size, float r, float w) {
    float2 hs = size * 0.5;
    float2 c = p - hs;
    float2 q = abs(c) - (hs - r);
    float2 qp = max(q, float2(0.0));
    float d = length(qp) + min(max(q.x, q.y), 0.0) - r;   // < 0 inside
    // Outward direction of the nearest edge (the distance field's gradient).
    float2 n = (max(q.x, q.y) > 0.0) ? qp / max(length(qp), 1e-4)
             : ((q.x > q.y) ? float2(1.0, 0.0) : float2(0.0, 1.0));
    n *= float2(c.x < 0.0 ? -1.0 : 1.0, c.y < 0.0 ? -1.0 : 1.0);
    float m = 1.0 - clamp(-d / w, 0.0, 1.0);
    float m3 = m * m * m;
    // dh/dx of the circular edge; unbounded at the rim, so capped.
    float slope = m / sqrt(max(1.0 - m * m, 1e-3));
    return n * min(slope, 6.0);
}
"""

/**
 * The lens rim's corner and band width in px, as `uLensR`/`uLensW` take them.
 * The corner is clamped to the short half-side, so a pill or disc can pass
 * [Dp.Infinity]. The band is at most the corner (no crease) and at most
 * [LensRimMax], so a tall pill keeps a flat middle; roundness widens it,
 * 0.5..2 → 5/8..all of that. Unspecified gives (0, 0): no rim.
 */
internal fun Density.lensRimPx(corner: Dp, size: Size, roundness: Float): Pair<Float, Float> {
    if (!corner.isSpecified) return 0f to 0f
    val r = min(corner.value * density, size.minDimension / 2f)
    return r to min(r, LensRimMax.toPx()) * (0.5f + 0.25f * roundness)
}

// True refractive glass. Output stays in premultiplied alpha (RenderEffect
// contract): the final rgb is clamped to <= the emitted alpha, so anti-aliased
// glyph edges remain valid and halo-free. The glyph body is emitted at reduced
// alpha (the backdrop shows through), while the beveled rim rises back to full
// alpha so its bright specular can read as a crisp glass edge.
//
// Smooth-backdrop note: the field the glass refracts is reconstructed in-shader
// (a soft vertical wash + top glow + two off-axis pools, album-tinted) to
// mirror the smooth gradient that actually sits behind the lyrics. Because that
// real backdrop is low-frequency, a reconstructed field lenses
// indistinguishably from sampling the real pixels — and it needs no fragile
// per-frame backdrop capture.
//
// Optics model (three layers, all riding the existing uniforms):
//  - bevel refraction: Snell bend where the alpha-field normal turns (edges);
//  - interior slab parallax: tilt/drift offset of the backdrop across FLAT
//    faces, scaling with uRefraction — the "thickness" a bevel-only model
//    lacks;
//  - liquid: fast edge shimmer (edge-gated, three interfering octaves with a
//    slow breath) + a slow ~600px face swell (ungated, far too broad to
//    lattice a button disc);
//  - shine: the glint twinkles in hash-staggered 4px cells with a slowly
//    cycling chromatic spread — scaled by uLiquid so surfaceMotion = 0 presets
//    stay perfectly still. No pass travels across the pane; see the shader's
//    own note where the light sheet used to be.
private const val LIQUID_GLASS_SRC = """
$LENS_RIM_SKSL
uniform shader content;
uniform float2 uSize;
uniform float uTime;
uniform float2 uTilt;
uniform float3 uTint;
uniform float uBodyOpacity;   // glass body opacity (lower = more see-through)
uniform float uRefraction;    // how hard the bevel lenses the backdrop
uniform float uRimGain;       // brightness of the specular glass edge
uniform float uDispersion;    // chromatic aberration at the refracting edges
uniform float uSampleRings;   // bevel sample rings 1/2/3 → 5/9/13 taps per pixel
uniform float3 uTint2;        // second album tone (blurred-art backdrop)
uniform float uBackdropMix;   // 0 = flat single-tint wash; >0 = lens the album art
uniform float uRoundness;     // bevel shoulder width: 1 = neutral, higher = rounder/softer edge
uniform float uDepth;         // profondeur: 1 = neutral, higher = steeper relief / more 3D
uniform float uLiquid;        // surface unrest: 1 = full moving sheen, lower = calmer, cleaner glass
uniform float uReflection;    // environment ("room") reflection strength
uniform float uGloss;         // specular exponent: higher = tighter, mirror-polished glint
uniform float uTiltAmount;    // how strongly device tilt moves the light/reflection
uniform float uLightAngle;    // key-light direction, radians
uniform float uFresnelPower;  // Fresnel falloff: lower = broader reflective rim
uniform float uFrost;         // frosted roughness: 0 = clear, higher = misted
uniform float2 uBulge;        // press-bulge centre, normalized (0..1) in the surface
uniform float uBulgeAmt;      // press-bulge swell, 0 = none .. 1 = full dome
uniform float uBulgeR;        // press-bulge dome radius in px; <=0 falls back to uSize.x/6
uniform float uLensR;         // lens rim: the slab's corner radius in px (rounded rect filling uSize)
uniform float uLensW;         // lens rim: bevel band width in px, <= uLensR; 0 = alpha-only bevel
uniform float uLiveUnder;     // 1 = a LiveGlassLens draws the real backdrop under this slab

// The lyric god rays' light, for glass letters to catch (LyricRayLight). A
// point light at the rays' own position, so a glint sits on the bevels that
// face the shafts' source and moves with it. uRayAmount = 0 — every pane, and
// lyrics without rays — leaves every pixel bit-identical.
uniform float3 uRayLight;     // xy = the light's point on this layer, px; z = how far it stands off the glass
uniform float uRayAmount;     // how much of it the glass catches
uniform float3 uRayColor;     // the light's colour
uniform float uRayReach;      // px over which it fades: the shafts' length
uniform float uRayDecay;      // the shafts' decay per 1/50 of uRayReach
uniform float uRayBack;       // 1 = the light is behind the glass, and glows through its rims

// The real backdrop, when there is one to lens. uArt is ALWAYS bound (SkSL
// requires every child shader to be set); uArtMix is what decides whether it
// is used, so a pane with no decoded cover pays one uniform write and nothing
// else. See GlassBackdropArt.kt for why this is a bitmap and not a live layer.
uniform shader uArt;          // artwork pixels behind this pane
uniform float uArtMix;        // 0 = reconstructed field only, 1 = the real thing
uniform float4 uArtRect;      // this pane inside the art: xy = origin, zw = size, art px
uniform float4 uArtScreen;    // this pane inside the root layout, normalized 0..1
uniform float3 uArtScrim;     // the scrim's mid-screen album tone (already darkened)

// Smooth album-tinted backdrop field, reconstructed so the glass can lens it.
// Returns a 0..1 luminance weight for the tint at uv (matches the vertical
// wash + soft top glow drawn behind the lyrics). Two soft off-axis pools give
// the field low-frequency STRUCTURE: a featureless gradient displaces into
// itself and refraction reads as nothing — these pools are what make the
// lensing visible while staying smooth enough to pass for the real backdrop.
float backdropField(float2 uv) {
    float wash = mix(0.45, 0.0, clamp(uv.y, 0.0, 1.0));
    float glow = smoothstep(1.0, 0.0, distance(uv, float2(0.5, 0.22)) * 1.5);
    float pool1 = smoothstep(0.85, 0.0, distance(uv, float2(0.22, 0.65))) * 0.16;
    float pool2 = smoothstep(0.95, 0.0, distance(uv, float2(0.80, 0.38))) * 0.12;
    return clamp(wash + glow * 0.5 + pool1 + pool2, 0.0, 1.0);
}

// Album tone the glass lenses at uv. With the blurred cover behind the lyrics
// (uBackdropMix > 0) this is a two-tone album blend, so the refraction carries
// real colour variation like a photo behind glass. The blend runs mostly down
// the surface with a slight diagonal lean, so HORIZONTAL displacement also
// crosses a colour boundary (a pure-vertical blend made sideways lensing
// invisible). With no blurred art (uBackdropMix = 0) it collapses to uTint —
// identical to the old single tone.
float3 backdropTintAt(float2 uv) {
    float t = clamp(uv.y * 0.82 + uv.x * 0.18, 0.0, 1.0);
    float3 two = mix(uTint, uTint2, smoothstep(0.0, 1.0, t));
    return mix(uTint, two, uBackdropMix);
}

// PlayerBlurredArtBackground lays a heavy vertical scrim over the stretched
// cover — black at 0.58 up top, a darkened album tone at 0.52 through the
// middle, black at 0.72 at the foot — so what is actually on screen is a good
// deal darker than the artwork itself. Lensing the raw cover would light every
// pane up like a lamp. This puts the same scrim back, and does it in SCREEN
// space (uArtScreen), because the gradient runs down the display, not down the
// pane: two panes at different heights must come out differently dark.
float3 artScrimmed(float2 uv, float3 art) {
    float y = clamp(uArtScreen.y + clamp(uv.y, 0.0, 1.0) * uArtScreen.w, 0.0, 1.0);
    float top = 1.0 - smoothstep(0.0, 0.5, y);
    float bot = smoothstep(0.5, 1.0, y);
    float mid = 1.0 - top - bot;
    float keep = 0.42 * top + 0.48 * mid + 0.28 * bot;
    return art * keep + uArtScrim * (0.52 * mid);
}

// The screen behind this pane, in the artwork's own pixels. uArtRect carries
// the pane's rect there (see backdropArtRect), so a control low on the screen
// lenses the part of the cover actually behind it rather than the whole image
// squashed into its bounds — the difference between glass and a decal.
//
// Sampler output is premultiplied, so it is divided back out: an opaque cover
// is unchanged by that, and one with transparent corners stops fringing dark.
float3 artAt(float2 uv) {
    float4 c = float4(uArt.eval(uArtRect.xy + uv * uArtRect.zw));
    float3 rgb = (c.a > 0.003) ? c.rgb / c.a : float3(0.0);
    return artScrimmed(uv, rgb);
}

// Procedural studio environment, sampled by the reflection vector. A soft
// vertical light gradient plus a moving key light and a cooler fill, so the
// glass catches a believable "room" that streaks across the bevel as the
// surface normal turns — instead of one flat, generic highlight. Device tilt
// and a slow drift move the lights so the reflections stay alive.
float3 environment(float3 r, float2 tilt, float2 keyDir, float t, float liquid) {
    float2 d = r.xy;
    // Screen y is down, so the bright sky is where the reflection points up
    // (r.y < 0): a soft top->bottom studio gradient.
    float up = clamp(0.5 - 0.5 * r.y, 0.0, 1.0);
    float3 sky = mix(float3(0.05, 0.06, 0.08), float3(0.82, 0.88, 1.0),
                     smoothstep(0.12, 0.96, up));
    // Bright soft key light placed along the chosen light angle (keyDir),
    // nudged by device tilt + a slow drift.
    float2 key = keyDir + tilt * 0.5
               + 0.06 * float2(sin(t * 0.40), cos(t * 0.33)) * liquid;
    float keyI = smoothstep(0.55, 0.0, distance(d, key));
    // Cooler fill light from the opposite corner.
    float2 fill = -keyDir * 0.85 - tilt * 0.4;
    float fillI = smoothstep(0.72, 0.0, distance(d, fill)) * 0.5;
    return sky + float3(1.0, 0.97, 0.92) * keyI * 1.7
              + float3(0.65, 0.82, 1.0) * fillI;
}

half4 main(float2 p) {
    half4 src = content.eval(p);
    float a = float(src.a);
    // Outside the glyphs the surface is empty, so the glass exists only where a
    // letter is: hand those pixels straight back (transparent) and the real
    // backdrop behind the lyric layer shows through untouched.
    if (a < 0.004) {
        return src;
    }

    // Bevel normals from the glyph alpha field. The sample count is a user
    // setting (uSampleRings): the fine cross is always taken; the broad ring and
    // the diagonal ring are gated so lower quality skips those texture fetches —
    // fewer taps per pixel is a real GPU saving.
    // Roundness widens the taps: a broader sampling radius reads the alpha edge
    // over a wider band, so the bevel shoulder rolls off round and pillowy
    // instead of a tight, sharp edge (rr = 1 reproduces the original look).
    float rr = uRoundness;
    float aL1 = float(content.eval(p + float2(-1.25 * rr, 0.0)).a);
    float aR1 = float(content.eval(p + float2( 1.25 * rr, 0.0)).a);
    float aU1 = float(content.eval(p + float2(0.0, -1.25 * rr)).a);
    float aD1 = float(content.eval(p + float2(0.0,  1.25 * rr)).a);
    float2 grad = float2(aL1 - aR1, aU1 - aD1);

    if (uSampleRings > 1.5) {
        // Broad ring: rounder, softer bevel.
        float aL2 = float(content.eval(p + float2(-2.5 * rr, 0.0)).a);
        float aR2 = float(content.eval(p + float2( 2.5 * rr, 0.0)).a);
        float aU2 = float(content.eval(p + float2(0.0, -2.5 * rr)).a);
        float aD2 = float(content.eval(p + float2(0.0,  2.5 * rr)).a);
        grad += 0.4 * float2(aL2 - aR2, aU2 - aD2);
    }
    if (uSampleRings > 2.5) {
        // Diagonal ring: smoother normals on curved strokes.
        float aNW = float(content.eval(p + float2(-1.8 * rr, -1.8 * rr)).a);
        float aNE = float(content.eval(p + float2( 1.8 * rr, -1.8 * rr)).a);
        float aSW = float(content.eval(p + float2(-1.8 * rr,  1.8 * rr)).a);
        float aSE = float(content.eval(p + float2( 1.8 * rr,  1.8 * rr)).a);
        grad += 0.3 * float2((aNW + aSW) - (aNE + aSE),
                             (aNW + aNE) - (aSW + aSE));
    }

    // Liquid, two scales:
    // 1) Edge shimmer — the original fine ripple, gated by the real bevel
    //    strength (the geometric gradient BEFORE the ripple) so the fast
    //    undulation only lives where there already IS an edge. Ungated, a big
    //    flat face — a button disc, the dock slab — became a lattice of ripple
    //    highlights. Thin glyphs are all edge, so lyrics keep their liquid life.
    float edge = clamp(length(grad) * 1.5, 0.0, 1.0);
    float w1 = sin(p.x * 0.055 + uTime * 1.7) * cos(p.y * 0.081 - uTime * 1.3);
    float w2 = sin((p.x + p.y) * 0.035 - uTime * 0.9);
    // A third, counter-running octave breaks the two-wave moiré into organic
    // caustic-like interference, and a slow breath swells the whole shimmer in
    // and out so the motion never settles into a loop the eye can lock onto.
    float w3 = sin(p.y * 0.047 - p.x * 0.021 + uTime * 2.3);
    float breathe = 0.8 + 0.2 * sin(uTime * 0.7);
    grad += (0.04 * float2(w1, w2) + 0.02 * float2(w3, -w3))
            * uLiquid * a * edge * breathe;
    // 2) Face swell — a much longer wavelength (~600px vs ~100px) at a quarter
    //    of the amplitude, NOT edge-gated. This is what makes a flat pane read
    //    as liquid: one slow dome drifting across the face, far too broad to
    //    lattice, gently steering the interior lensing below.
    float s1 = sin(p.x * 0.010 + uTime * 0.55) * sin(p.y * 0.012 - uTime * 0.42);
    float s2 = sin((p.x - p.y) * 0.007 + uTime * 0.31);
    grad += 0.011 * uLiquid * float2(s1, s2) * a;

    // Press bulge: a soft dome that swells the glass under a pressed button. The
    // radial slope peaks mid-radius (derivative of a dome) so the surface reads as
    // a smooth bump that lenses the backdrop; uBulgeAmt animates it in/out.
    if (uBulgeAmt > 0.001) {
        float2 bc = uBulge * uSize;
        float R = (uBulgeR > 0.0) ? uBulgeR : (uSize.x / 6.0);
        float rr2 = distance(p, bc);
        float dome = smoothstep(R, 0.0, rr2);
        float2 bdir = (rr2 > 0.5) ? (p - bc) / rr2 : float2(0.0, 0.0);
        grad += bdir * (dome * (1.0 - dome)) * uBulgeAmt * 10.0;
    }

    // Lens rim, for a slab the caller says is a rounded rect filling the layer.
    // The alpha heightfield alone cannot make one: a solid fill steps from 0 to
    // 1 across its single anti-aliased pixel, so the bevel above is 2-4px wide
    // and everything inside it is dead flat — nothing for refract() to bend.
    // See LENS_RIM_SKSL for the profile.
    float2 lensSlope = (uLensW > 0.5)
        ? lensRimSlope(p, uSize, uLensR, uLensW) * uDepth
        : float2(0.0);

    // Surface normal from the alpha heightfield. Depth (profondeur) scales how
    // hard the bevel tips the normal off the surface — the dominant "3D" knob,
    // now a strong multiplier on the slope instead of a small z-base nudge.
    float slopeGain = 3.5 * uDepth;
    float3 N = normalize(float3(grad * slopeGain + lensSlope, 1.0));

    // Frost: per-pixel micro-roughness scatters the reflection, refraction and
    // glint into a misted, frosted surface. Gated so uFrost = 0 is unchanged.
    if (uFrost > 0.001) {
        float h1 = fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
        float h2 = fract(sin(dot(p, float2(39.346, 11.135))) * 24634.6345);
        N = normalize(N + float3((float2(h1, h2) - 0.5) * uFrost * 0.6, 0.0));
    }

    // The normal the LIGHT reads. Without a lens rim it is N. With one, the
    // rim's full slope is right for bending the backdrop but wrong for light:
    // the glint and the room's key light peak where the surface tilts ~15deg
    // toward them, which on the full rim is several dp inside the edge — a
    // second bright edge inside the alpha bevel's crisp outer line, so the
    // pane read as two layers depending on the light angle (seen on device).
    // Lighting a flatter copy of the rim (10% of its slope) moves that peak
    // to within ~1dp of the outer edge, where it joins the bevel line as one
    // edge.
    float3 NL = N;
    if (uLensW > 0.5) {
        NL = normalize(float3(grad * slopeGain + lensSlope * 0.1, 1.0));
        if (uFrost > 0.001) {
            float g1 = fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
            float g2 = fract(sin(dot(p, float2(39.346, 11.135))) * 24634.6345);
            NL = normalize(NL + float3((float2(g1, g2) - 0.5) * uFrost * 0.6, 0.0));
        }
    }

    float2 uv = p / uSize;
    float3 I = float3(0.0, 0.0, -1.0);   // view ray, into the screen

    // Fresnel (Schlick, F0 = 0.04 for glass): ~4% reflection head-on, climbing
    // to ~100% at grazing edges. This is what makes the rim catch the light and
    // the face stay see-through — the core of the glass look. uFresnelPower sets
    // how broad the reflective rim band is (lower = wider shoulder).
    float cosV = clamp(NL.z, 0.0, 1.0);
    float fres = 0.04 + 0.96 * pow(1.0 - cosV, uFresnelPower);

    // Refraction (Snell, via refract) with a per-channel index of refraction so
    // R/G/B bend by different amounts — true chromatic dispersion, strongest at
    // the edges where the bevel turns. eta = n_air / n_glass ~ 0.66.
    float dispSpread = 0.06 * uDispersion;
    float3 Tr = refract(I, N, 0.66 - dispSpread);
    float3 Tg = refract(I, N, 0.66);
    float3 Tb = refract(I, N, 0.66 + dispSpread);
    // How far a bent ray travels, in uv. Without a lens rim it is a fixed share
    // of the pane, as it always was. With one it is measured in pixels against
    // the rim's own width — a fraction of the pane would push a long bar's
    // backdrop several times further sideways than up — at 5 rim widths per
    // unit of refraction, two at the 0.4 maximum. Keep the 5 equal to
    // LIVE_LENS_SRC's, so the slab and the live lens under it move together.
    float2 power = uRefraction *
        ((uLensW > 0.5) ? float2(uLensW * 5.0) / uSize : float2(1.6));

    // Interior slab parallax: a real glass pane offsets what's behind it even
    // where the surface is dead flat (thickness x viewing angle), which the
    // bevel-only refract() above can't produce — flat face ⇒ N = (0,0,1) ⇒ no
    // bend. Device tilt supplies the viewing angle and a slow drift keeps the
    // face alive when the phone is still; both scale with uRefraction so the
    // existing presets keep their meaning (refraction 0 stays perfectly flat).
    // The per-channel spread fringes the interior under high dispersion, so a
    // "prism" preset fringes the whole pane, not just its rim.
    float2 faceOfs = (uTilt * uTiltAmount * 0.35
                    + 0.05 * float2(sin(uTime * 0.23), cos(uTime * 0.19)) * uLiquid)
                    * uRefraction;
    float chroma = 0.30 * uDispersion;
    float2 uvR = uv + Tr.xy * power + faceOfs * (1.0 + chroma);
    float2 uvG = uv + Tg.xy * power + faceOfs;
    float2 uvB = uv + Tb.xy * power + faceOfs * (1.0 - chroma);
    float3 refr = float3(
        backdropTintAt(uvR).r * backdropField(uvR),
        backdropTintAt(uvG).g * backdropField(uvG),
        backdropTintAt(uvB).b * backdropField(uvB));

    // Real artwork, lensed at the SAME three displaced coordinates, so the
    // dispersion survives the swap: R, G and B each land on the pixel their own
    // index of refraction bends them to. At uArtMix = 0 the line above is
    // returned untouched — bit-identical to the reconstruction-only glass, which
    // is what lets this ship without re-tuning a single preset.
    if (uArtMix > 0.001) {
        refr = mix(refr, float3(artAt(uvR).r, artAt(uvG).g, artAt(uvB).b), uArtMix);
    }

    // Vibrancy: glass slightly saturates what shows through it (thin-slab
    // absorption). A restrained boost — enough to make the transmitted colour
    // read richer than the raw backdrop without posterizing dark tones.
    float lum = dot(refr, float3(0.299, 0.587, 0.114));
    refr = clamp(mix(float3(lum), refr, 1.22), 0.0, 1.0);

    // Reflected environment: the room the glass catches, turning with N so the
    // reflection streaks across the bevel as the surface curves. The key light
    // sits along uLightAngle; uTiltAmount scales how much device tilt sways it.
    float2 keyDir = float2(cos(uLightAngle), -sin(uLightAngle)) * 0.69;
    float3 refl = environment(reflect(I, NL), uTilt * uTiltAmount, keyDir, uTime, uLiquid);

    // Crisp specular glint from the same key light (uLightAngle + tilt), with a
    // uGloss-controlled exponent (higher = tighter mirror), dispersed for sparkle.
    float2 lightXY = float2(cos(uLightAngle), -sin(uLightAngle));
    float3 L = normalize(float3(
        // Scaled by uLiquid like every other time-varying term: the file's own
        // contract is that surfaceMotion = 0 "stays perfectly still", and these
        // three were the exceptions that kept the glint and the dispersion
        // drifting anyway — which meant a still preset still cost a frame clock.
        lightXY.x * 0.5 - uTilt.x * 0.8 * uTiltAmount + 0.25 * sin(uTime * 0.37) * uLiquid,
        lightXY.y * 0.5 + uTilt.y * 0.8 * uTiltAmount + 0.20 * cos(uTime * 0.29) * uLiquid,
        0.85));
    float3 H = normalize(L + float3(0.0, 0.0, 1.0));
    float ndh   = max(dot(NL, H), 0.0);
    float spec  = pow(ndh, uGloss);
    // The rainbow spread of the glint slowly widens and narrows, so the
    // chromatic fringe cycles instead of sitting frozen on the bevel.
    float dsp   = 0.015 * uDispersion * (1.0 + 0.35 * sin(uTime * 0.9) * uLiquid);
    float specR = pow(max(dot(normalize(NL + float3(dsp, 0.0, 0.0)), H), 0.0), uGloss);
    float specB = pow(max(dot(normalize(NL - float3(dsp, 0.0, 0.0)), H), 0.0), uGloss);

    // Edge twinkle: 4px cells pulse the glint with hash-staggered phases and
    // rates, so bevel highlights sparkle as points firing off one another
    // instead of glowing statically. Zero-mean-ish (baseline -0.15 against a
    // ~0.27 mean pulse) and scaled by uLiquid, so calm presets keep a steady
    // glint and the average brightness barely moves.
    float twHash = fract(sin(dot(floor(p * 0.25), float2(127.1, 311.7))) * 43758.5453);
    float twinkle = pow(0.5 + 0.5 * sin(uTime * (1.5 + 3.0 * twHash) + twHash * 6.2831), 4.0);
    float glintGain = 1.0 + (0.6 * twinkle - 0.15) * uLiquid;

    // The god rays' light on the glass. In front of the letters it lights the
    // bevels that face it — brighter than the flat face by however much more
    // they turn toward it — and throws a glint off them. Behind them (the
    // backlight) it shines through instead: the rims facing it glow, the way
    // the edge of a glass catches a light behind it. It only ever ADDS light:
    // darkening the bevels turned away, and the whole letter under a
    // backlight, read on device as shadows on the letters, and the lyrics'
    // shadow belongs on the background (lyricShadow).
    float3 rayAdd = float3(0.0);
    if (uRayAmount > 0.001) {
        float2 toRay = uRayLight.xy - p;
        float rd = length(toRay);
        float3 Lr = normalize(float3(toRay / max(uRayReach, 1.0), uRayLight.z));
        // Fades with distance from the light as the shafts do, never quite out.
        float k = uRayAmount * mix(0.35, 1.0, pow(uRayDecay, 50.0 * rd / max(uRayReach, 1.0)));
        float3 Hr = normalize(Lr + float3(0.0, 0.0, 1.0));
        float rayGlint = pow(max(dot(NL, Hr), 0.0), uGloss);
        if (uRayBack > 0.5) {
            float edgeness = length(N.xy);
            float2 out2 = (edgeness > 1e-4) ? N.xy / edgeness : float2(0.0);
            float toward = (rd > 0.5) ? max(dot(out2, toRay / rd), 0.0) : 1.0;
            rayAdd = uRayColor * k * (edgeness * (0.2 + toward) * 0.9 + rayGlint * 0.5);
        } else {
            // The bevels are 2-4px wide, so on its own their light reads as a
            // faint emboss; the face takes a share of it too (more the more
            // squarely the light falls on it), so the whole letter is seen
            // to be lit by the shafts' source.
            float facing = dot(N, Lr) - Lr.z;
            rayAdd = uRayColor * k * (max(facing, 0.0) * 2.4 + rayGlint * fres * 2.5 + Lr.z * 0.3);
        }
    }

    // Body: the glyph's own colour (kept legible) with a hint of the lensed
    // backdrop; leans more see-through over real blurred art.
    float3 glyphTint = float3(src.rgb) / a;
    float bodyMix = mix(0.72, 0.42, uBackdropMix);
    float3 bodyCol = mix(refr, glyphTint, bodyMix);
    // Over a live lens the real, bent backdrop is already underneath, so the
    // stand-in refraction here would only veil it with a smeared copy of the
    // cover. The body becomes a thin wash of plain tint (half the body
    // opacity, 10% at the default) and the rim, reflection and glint carry the
    // glass, as the demo's live-screen mode draws it.
    float bodyA = uBodyOpacity;
    if (uLiveUnder > 0.5) {
        bodyCol = glyphTint;
        bodyA = uBodyOpacity * 0.5;
    }

    // Fresnel-blend the reflection over the body (edges reflect, the face
    // transmits), then add the dispersed glint. uRimGain scales both the
    // reflection and the glint, so "Edge highlight" is a real brightness knob.
    // The glint is Fresnel-weighted too, so it rides the bevel edge rather than
    // washing the whole flat face white (a front-facing flat surface would
    // otherwise fire the specular uniformly).
    float3 col3 = mix(bodyCol, refl * uReflection, clamp(fres * 1.1, 0.0, 1.0));
    col3 += float3(specR, spec, specB) * uRimGain * fres * glintGain;
    col3 += rayAdd;

    // There is deliberately no traveling light sheet here. A soft diagonal band
    // used to glide across every pane every ~7s — the classic "shine" pass — and
    // it was the one motion here you could not look away from: it crosses the
    // whole pane, it is the brightest thing on it while it does, and unlike the
    // shimmer and the swell it has somewhere to be, so the eye tracks it off the
    // edge and then waits for the next one. Removed rather than damped: at any
    // brightness a band crossing the pane still reads as an event, and glass is
    // meant to be a surface, not a signal. The other liquid terms stay — they
    // undulate in place, so they read as material rather than as something
    // happening. Do not reintroduce a sweep here without asking.

    // Highlight shoulder: every edge term above stacks additively in the same
    // 1-2px band (Fresnel rim + glint, each gained by its own knob), and
    // the premultiply clamp below used to flatten any overflow into a solid
    // max-brightness line — the over-sharpened halo look when several edge
    // settings run hot. Roll intensities above the knee off asymptotically
    // toward white instead; pixels below the knee are bit-identical, so calm
    // presets keep their exact look and only blown rim pixels are compressed.
    float3 overHi = max(col3 - 0.82, float3(0.0));
    col3 = min(col3, float3(0.82)) + 0.18 * (1.0 - exp(-overHi / 0.18));

    // Transparent face, opaque bright rim: alpha is low across the body (backdrop
    // reads through) and climbs to full where Fresnel and the glint peak, so the
    // rim highlight reads as a crisp glass edge rather than being clamped away.
    // Same shoulder as the colour: the outline saturates to opaque gradually
    // instead of snapping, so the rim doesn't etch a hard 1px contour.
    // A lit edge carries alpha too, or the premultiply clamp below would cut
    // the rays' light off wherever the body is see-through.
    float rimSum = fres * 1.2 + spec + dot(rayAdd, float3(0.3333));
    float rim = min(rimSum, 0.82) + 0.18 * (1.0 - exp(-max(rimSum - 0.82, 0.0) / 0.18));
    float outA = clamp(a * (bodyA + (1.0 - bodyA) * rim), 0.0, a);

    float3 col = col3 * outA;              // premultiplied
    col = min(col, float3(outA));          // keep rgb <= alpha (premult-valid)
    return half4(half3(col), half(outA));
}
"""
