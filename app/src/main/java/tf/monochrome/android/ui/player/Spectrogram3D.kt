package tf.monochrome.android.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import tf.monochrome.android.audio.eq.SpectrumAnalyzerTap
import tf.monochrome.android.debug.FrameStallLog
import tf.monochrome.android.domain.model.Spectrogram3DSettings
import tf.monochrome.android.domain.model.SpectrogramColors
import tf.monochrome.android.domain.model.VisualLinkTargets
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import tf.monochrome.android.audio.eq.SpectrogramFeed

/**
 * The 3D spectrogram's own feed ([SpectrumAnalyzerTap.spectrogramBins], read
 * in the frame loop), provided once around the player: the spectrum the other
 * views draw is re-levelled every frame, which a history of spectra must not
 * be. Without one the overlay is handed what its caller has.
 */
val LocalSpectrogramBins = androidx.compose.runtime.staticCompositionLocalOf<(() -> FloatArray)?> { null }

/**
 * The same analyzer's spectra as they are made, several to a frame
 * ([SpectrogramFeed]): what the 3D spectrogram draws from where it is
 * provided, at the sound's own pace ([SpectrogramPlayhead]). Without it the
 * view takes one spectrum a frame from its `bins`.
 */
val LocalSpectrogramFeed = androidx.compose.runtime.staticCompositionLocalOf<SpectrogramFeed?> { null }

/**
 * The 3D spectrogram is drawn as one mesh with `drawVertices`, which Android
 * draws on the GPU from Android 10 on. Below that the view is not offered.
 */
internal val SPECTROGRAM_3D_SUPPORTED: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

/**
 * The cover's 3D spectrogram: the music as a landscape, time sideways (the
 * newest at the right edge), pitch into the distance (bass at the front).
 * One mesh gives it its shape; from Android 13 a shader lights every pixel of
 * it from the full-resolution history ([Spectrogram3DGpu]), and below that,
 * or at Low quality, each mesh point is lit instead. It moves by the time
 * between frames, never by counting them, so it scrolls at the same speed
 * whatever the frame rate limit is.
 */
@Composable
internal fun Spectrogram3DOverlay(
    bins: () -> FloatArray,
    settings: Spectrogram3DSettings,
    /** The album's colour: the floor. */
    color: Color,
    /** The album's second colour: the loudest tops and the light glowing through the ridges. */
    glow: Color,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    /** A new value (the next song) clears the landscape. */
    resetKey: Any? = null,
    /**
     * The words being sung, as a light: fills in where it stands (root px),
     * its colour and how much of it is on. Called in the draw phase. Null
     * where no lyrics are drawn over the surface.
     */
    lyricLight: ((SpectrogramLamp) -> Unit)? = null,
    /**
     * The analyzer's spectra as they are made, where the picture is of the
     * live sound: it is played back at the sound's pace, and [bins] is left
     * for a picture of something else (the Settings preview's demo signal).
     */
    feed: SpectrogramFeed? = LocalSpectrogramFeed.current,
    /**
     * A hand on the record (the cover's scratch): while it is held the
     * landscape slides with the sound, and after it lets go the stretch the
     * song is about to play again is dropped from the newest end.
     */
    scratch: ScratchHandle? = null,
) {
    val scene = remember { Spectrogram3DScene() }
    val playhead = remember(feed) { feed?.let { SpectrogramPlayhead(it) } }
    // While this is on screen and playing, the analyzer makes a spectrum
    // for every hop, not one a frame.
    if (feed != null) {
        DisposableEffect(feed, isPlaying) {
            if (isPlaying) feed.acquire()
            onDispose { if (isPlaying) feed.release() }
        }
    }
    val currentPlayhead by rememberUpdatedState(playhead)
    val playing by rememberUpdatedState(isPlaying)
    // What was last said in the log of how this is drawn. Not state: the draw phase's own.
    val said = remember { IntArray(4) }
    val lamp = remember { SpectrogramLamp() }
    // The box's left edge in root px. Not state: read in the draw phase only.
    val leftInRoot = remember { FloatArray(1) }
    val currentLyricLight by rememberUpdatedState(lyricLight)
    val gpu = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Spectrogram3DGpu.createOrNull() else null
    }
    val plainPaint = remember { android.graphics.Paint().apply { this.color = android.graphics.Color.WHITE } }
    val palettes = remember { SpectrogramPaletteCache() }
    var frame by remember { mutableIntStateOf(0) }
    val currentSettings by rememberUpdatedState(settings)
    val currentBins by rememberUpdatedState(bins)
    // The music links over this view (the player's, or the Studio's preview).
    // Only the object is read here; its values are read in the draw block,
    // where a new value redraws and recomposes nothing.
    val links = LocalVisualLinks.current
    LaunchedEffect(resetKey) {
        scene.clear()
        frame++
    }
    val holding = scratch?.holding == true
    LaunchedEffect(scratch?.rewound) {
        val s = scratch ?: return@LaunchedEffect
        if (s.rewound == 0) return@LaunchedEffect
        scene.rewind((s.rewindSeconds / scene.columnSeconds(currentSettings)).roundToInt())
        frame++
    }
    // Paused, the landscape stands still and nothing asks for frames; held
    // (a scratch), it moves with the record and nothing new comes in.
    LaunchedEffect(isPlaying, holding) {
        if (holding) {
            while (true) withFrameNanos { frame++ }
        }
        if (!isPlaying) {
            frame++
            return@LaunchedEffect
        }
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else (now - last) / 1e9f
                last = now
                val head = currentPlayhead
                if (head != null) {
                    val s = currentSettings
                    head.advance(dt) { spectrum, seconds -> scene.advance(spectrum, s, seconds) }
                } else {
                    scene.advance(currentBins(), currentSettings, dt)
                }
                frame++
            }
        }
    }
    Canvas(
        modifier
            .clipToBounds()
            .onGloballyPositioned { leftInRoot[0] = it.positionInRoot().x }
            // Motion blur: the picture scrolls sideways and nowhere else, so
            // it is a blur along x alone, as long as the surface moves while
            // the picture is exposed. Standing still (paused) there is none.
            // Android 12 and later; before that the layer has no effects.
            .graphicsLayer {
                val s = currentSettings
                // A link on Bend moves the bend every frame, and the blur
                // goes by the saved one: a sheet linked up to the half record
                // kept the straight sheet's whole sideways blur. Following it
                // here would make a blur effect for every frame, so while
                // such a link runs there is none. (The keys change when the
                // links do, not with the frames: safe to read here.)
                val bendLinked = VisualLinkTargets.SPECTROGRAM_BEND in links.linkedKeys
                val sigma = if (playing && !bendLinked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Bent, the sheet moves round, not along x: the blur fades
                    // out as the bend grows, gone at the half record.
                    Spectrogram3DScene.motionBlurSigmaPx(s.motionBlur, size.width, s.secondsAcross) *
                        (1f - s.bendDeg / Spectrogram3DSettings.MAX_BEND_DEG).coerceIn(0f, 1f)
                } else {
                    0f
                }
                renderEffect = if (sigma >= Spectrogram3DScene.MIN_BLUR_SIGMA_PX) {
                    BlurEffect(Spectrogram3DScene.blurRadiusFor(sigma), 0f, TileMode.Clamp)
                } else {
                    null
                }
            },
    ) {
        // Read here so a new frame redraws without recomposing.
        @Suppress("UNUSED_EXPRESSION") frame
        // The look with this frame's linked values in it: the camera, the
        // peaks and the light follow the music; the saved settings never move.
        val s = links.spectrogram(currentSettings)
        // The last palette, kept: made again only when a colour or the
        // palette picked changes, not for every frame.
        val palette = palettes.of(color.toArgb(), glow.toArgb(), s)
        val shaded = gpu != null && s.quality > Spectrogram3DSettings.MIN_QUALITY
        lamp.strength = 0f
        currentLyricLight?.invoke(lamp)
        lamp.x -= leftInRoot[0]
        val scrub = if (scratch?.holding == true) -scratch.offsetSeconds() / scene.columnSeconds(s) else 0f
        scene.build(size.width, size.height, s, palette, lit = !shaded, lamp = lamp, scrubColumns = scrub)
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (scene.indexCount > 0) {
                if (shaded && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gpu!!.draw(native, scene, palette, s, lamp)
                } else {
                    native.drawVertices(
                        android.graphics.Canvas.VertexMode.TRIANGLES,
                        scene.vertexCount * 2, scene.verts, 0,
                        null, 0,
                        scene.colors, 0,
                        scene.indices, 0, scene.indexCount,
                        plainPaint,
                    )
                }
            }
        }
        FrameStallLog.drew(FrameStallLog.Effect.SPECTROGRAM, (size.width * size.height).toLong())
        // Once, and again when it changes: which way this phone draws it and
        // at what size. A phone that refuses the shader draws the simple
        // version and would otherwise say nothing.
        val how = SpectrogramRenderer.of(s.quality, Build.VERSION.SDK_INT, gpu != null)
        // Not again for a new size: the cover is animated, and its width
        // changes every frame of that.
        if (said[0] != how.ordinal + 1 || said[1] != s.quality || said[2] != scene.texColumns ||
            said[3] != scene.texRows
        ) {
            said[0] = how.ordinal + 1; said[1] = s.quality; said[2] = scene.texColumns
            said[3] = scene.texRows
            Log.i(
                SPECTROGRAM_TAG,
                "drawn by $how at quality ${s.quality}: history ${scene.texColumns}x${scene.texRows}, " +
                    "${scene.vertexCount} points, ${size.width.toInt()}x${size.height.toInt()} px" +
                    (Spectrogram3DGpu.refusal?.let { ", shader refused: ${it.lineSequence().firstOrNull().orEmpty()}" } ?: ""),
            )
        }
    }
}

private const val SPECTROGRAM_TAG = "Spectrogram3D"

/**
 * 3D spectrogram › Behind the player: the share of the screen's height it
 * takes, from the bottom, as it does under expanded lyrics.
 */
internal const val SPECTROGRAM_BACKGROUND_SHARE = 0.42f

/**
 * Which way the 3D spectrogram is drawn on this phone, and why. Settings says
 * it under Quality and the log says it once: a phone that draws the simple
 * version looks nothing like one that draws the shader, and it used to be
 * told apart only by looking.
 */
internal enum class SpectrogramRenderer {
    /** Each pixel lit by the shader: shadows, ripples, light through the swells, the lyrics' light. */
    SHADER,
    /** Each mesh point lit, because Quality is Low. */
    MESH_QUALITY_LOW,
    /** Each mesh point lit, because the shader needs Android 13. */
    MESH_ANDROID_BELOW_13,
    /** Each mesh point lit, because this phone would not compile the shader. */
    MESH_SHADER_REFUSED;

    companion object {
        fun of(quality: Int, sdk: Int, shaderCompiled: Boolean): SpectrogramRenderer = when {
            sdk < Build.VERSION_CODES.TIRAMISU -> MESH_ANDROID_BELOW_13
            !shaderCompiled -> MESH_SHADER_REFUSED
            quality <= Spectrogram3DSettings.MIN_QUALITY -> MESH_QUALITY_LOW
            else -> SHADER
        }

        /** How this phone draws it at [quality]. Compiles the shader once to know. */
        fun here(quality: Int): SpectrogramRenderer {
            val sdk = Build.VERSION.SDK_INT
            val compiled = sdk >= Build.VERSION_CODES.TIRAMISU && Spectrogram3DGpu.compiles
            return of(quality, sdk, compiled)
        }
    }
}

/**
 * The light the words being sung throw on the surface: a lamp standing behind
 * the field. [x] is its centre and [width] its width in px across the picture,
 * [strength] how much of it is on (0 none), and its colour.
 */
internal class SpectrogramLamp {
    var x = 0f
    var width = 0f
    var strength = 0f
    var red = 1f
    var green = 1f
    var blue = 1f
}

/**
 * The landscape's two colours, made fit to draw with: the floor's from the
 * album's colour (kept saturated and neither dark nor pale, whatever the
 * album gave), the tops' from its second colour at full strength. A second
 * colour with no hue of its own (the grey of a dark background) takes one set
 * well apart from the floor's.
 *
 * With a palette picked ([Spectrogram3DSettings.gradient]) the water's body
 * runs through [ramp] instead ([SpectrogramColors.RAMP_STOPS] colours, quiet
 * to loud, 0..1 each), and the floor and tops are the gradient's own: its
 * colour a third of the way up, for the haze and the cut face, and near its
 * loud end, for the light through the ridges.
 */
internal class SpectrogramPalette(val base: FloatArray, val glow: FloatArray, val ramp: FloatArray? = null) {
    companion object {
        /** Where on a palette the floor's colour is taken (haze, the cut face) and the tops' (the glow through the ridges). */
        const val RAMP_FLOOR_AT = 0.35f
        const val RAMP_GLOW_AT = 0.8f

        /**
         * How loud a place is on the palette: its height over this, so the
         * loudest tops (from about 0.85 of a full peak) reach its loud end.
         */
        const val RAMP_TOP = 0.85f

        fun of(baseArgb: Int, glowArgb: Int, gradient: IntArray?): SpectrogramPalette =
            if (gradient == null || gradient.isEmpty()) {
                of(baseArgb, glowArgb)
            } else {
                SpectrogramPalette(
                    SpectrogramColors.at(gradient, RAMP_FLOOR_AT),
                    SpectrogramColors.at(gradient, RAMP_GLOW_AT),
                    SpectrogramColors.ramp(gradient),
                )
            }

        /**
         * [ramp] at [t] (0 quiet, 1 loud) into [out], as the shader's
         * `ramp` reads it: straight between the two colours either side.
         * Into an array of the caller's, since it runs for every mesh point.
         */
        fun rampAt(ramp: FloatArray, t: Float, out: FloatArray) {
            val last = SpectrogramColors.RAMP_STOPS - 1
            val x = t.coerceIn(0f, 1f) * last
            val i = x.toInt().coerceAtMost(last - 1)
            val f = x - i
            for (c in 0 until 3) {
                val a = ramp[i * 3 + c]
                out[c] = a + (ramp[(i + 1) * 3 + c] - a) * f
            }
        }

        fun of(baseArgb: Int, glowArgb: Int): SpectrogramPalette {
            val b = hsv(baseArgb)
            val g = hsv(glowArgb)
            val baseHue = b[0]
            val floor = rgb(baseHue, b[1].coerceIn(0.55f, 0.9f), b[2].coerceIn(0.6f, 0.88f))
            val glowHue = if (g[1] < 0.15f || g[2] < 0.06f) (baseHue + 140f) % 360f else g[0]
            val top = rgb(glowHue, g[1].coerceIn(0.7f, 1f), 1f)
            return SpectrogramPalette(floor, top)
        }

        private fun hsv(argb: Int): FloatArray {
            val r = ((argb shr 16) and 0xFF) / 255f
            val g = ((argb shr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val d = mx - mn
            val h = when {
                d < 1e-5f -> 0f
                mx == r -> 60f * (((g - b) / d) % 6f)
                mx == g -> 60f * ((b - r) / d + 2f)
                else -> 60f * ((r - g) / d + 4f)
            }
            return floatArrayOf((h + 360f) % 360f, if (mx <= 0f) 0f else d / mx, mx)
        }

        private fun rgb(h: Float, s: Float, v: Float): FloatArray {
            val c = v * s
            val hp = (h % 360f) / 60f
            val x = c * (1f - kotlin.math.abs(hp % 2f - 1f))
            val (r, g, b) = when (hp.toInt()) {
                0 -> Triple(c, x, 0f)
                1 -> Triple(x, c, 0f)
                2 -> Triple(0f, c, x)
                3 -> Triple(0f, x, c)
                4 -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            val m = v - c
            return floatArrayOf(r + m, g + m, b + m)
        }
    }
}

/**
 * The palette last made for a view, kept until what it is made from changes:
 * the two album colours, the palette picked and the Custom palette's colours.
 * Made in the draw block for every frame, a picked palette was about forty
 * small arrays a frame (its gradient, the floor's and the tops' colours and
 * the nine colours the shader takes), for a palette that changes when the
 * listener picks another or the song does. The same object comes back while
 * nothing changed, which is also how the shader knows its colours still hold
 * ([Spectrogram3DGpu]).
 */
internal class SpectrogramPaletteCache {
    private var baseArgb = 0
    private var glowArgb = 0
    private var colors: String? = null
    private var customColors: List<Int>? = null
    private var palette: SpectrogramPalette? = null

    fun of(baseArgb: Int, glowArgb: Int, s: Spectrogram3DSettings): SpectrogramPalette {
        val kept = palette
        // The Custom colours by the list itself: a look with this frame's
        // linked values in it is a copy that still holds the same list.
        if (kept != null && baseArgb == this.baseArgb && glowArgb == this.glowArgb &&
            s.colors == colors && s.customColors === customColors
        ) {
            return kept
        }
        this.baseArgb = baseArgb
        this.glowArgb = glowArgb
        colors = s.colors
        customColors = s.customColors
        return SpectrogramPalette.of(baseArgb, glowArgb, s.gradient()).also { palette = it }
    }
}

/**
 * The shader that lights the landscape, a pixel at a time, and what feeds
 * it: the history as two 8-bit textures (the high and the low byte of a
 * 16-bit height, in the alpha channel, which no colour management touches;
 * the decode is linear, so the GPU's own filtering interpolates heights
 * exactly) and the camera. The mesh hands each pixel its place in the
 * history as texture coordinates.
 *
 * Two pairs of bitmaps, used turn about: the frame being drawn on the render
 * thread reads one while the next is written into the other.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class Spectrogram3DGpu private constructor(private val shader: RuntimeShader) {
    private class Textures(width: Int, height: Int) {
        val hi: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        val lo: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        val hiShader = BitmapShader(hi, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
        }
        val loShader = BitmapShader(lo, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
        }
    }

    private var pairs: Array<Textures>? = null
    private var turn = 0
    /** The palette whose colours the shader holds. */
    private var told: SpectrogramPalette? = null
    private val paint = android.graphics.Paint().apply { color = android.graphics.Color.WHITE }

    fun draw(
        canvas: android.graphics.Canvas,
        scene: Spectrogram3DScene,
        palette: SpectrogramPalette,
        s: Spectrogram3DSettings,
        lamp: SpectrogramLamp,
    ) {
        val w = scene.texColumns
        val h = scene.texRows
        var p = pairs
        if (p == null || p[0].hi.width != w || p[0].hi.height != h) {
            p?.forEach { it.hi.recycle(); it.lo.recycle() }
            p = arrayOf(Textures(w, h), Textures(w, h))
            pairs = p
        }
        turn = 1 - turn
        val t = p[turn]
        t.hi.copyPixelsFromBuffer(ByteBuffer.wrap(scene.texHi))
        t.lo.copyPixelsFromBuffer(ByteBuffer.wrap(scene.texLo))
        shader.setInputShader("uHi", t.hiShader)
        shader.setInputShader("uLo", t.loShader)
        shader.setFloatUniform("uGrid", scene.worldPerColumn, scene.worldPerRow, scene.lift)
        shader.setFloatUniform("uFan", scene.bend, scene.fanScale, scene.fanShift)
        shader.setFloatUniform("uOrigin", scene.originU, scene.originX)
        shader.setFloatUniform("uCam", scene.camY, scene.camZ, scene.camScale)
        shader.setFloatUniform("uTilt", scene.camSin, scene.camCos)
        // The colours, told to the shader when they change and not for every
        // frame: a shader keeps its uniforms, and the overlay hands over the
        // same palette until a colour or the palette picked changes
        // ([SpectrogramPaletteCache]).
        if (palette !== told) {
            told = palette
            shader.setFloatUniform("uBase", palette.base)
            shader.setFloatUniform("uGlow", palette.glow)
            // The palette, nine colours quiet to loud (one uniform each: plain
            // uniforms are what every phone's compiler takes), and whether the
            // water is coloured by it or by the album.
            val ramp = palette.ramp
            shader.setFloatUniform("uRampOn", if (ramp != null) 1f else 0f)
            for (i in 0 until SpectrogramColors.RAMP_STOPS) {
                if (ramp != null) {
                    shader.setFloatUniform(RAMP_UNIFORMS[i], ramp[i * 3], ramp[i * 3 + 1], ramp[i * 3 + 2])
                } else {
                    shader.setFloatUniform(RAMP_UNIFORMS[i], 0f, 0f, 0f)
                }
            }
        }
        shader.setFloatUniform("uLook", s.gloss, s.subsurface, s.haze, (h - 1).toFloat())
        shader.setFloatUniform("uWater", scene.waterColumn, Spectrogram3DScene.shadowSteps(s.quality), s.ripples, s.shadows)
        shader.setFloatUniform("uRipA", scene.rippleA)
        shader.setFloatUniform("uRipB", scene.rippleB)
        shader.setFloatUniform("uRipOff", scene.rippleOffsets)
        shader.setFloatUniform("uSun", Spectrogram3DScene.SUN)
        shader.setFloatUniform("uLamp", scene.lampX, Spectrogram3DScene.LAMP_Y, Spectrogram3DScene.LAMP_Z, lamp.strength * s.lyricLight)
        shader.setFloatUniform("uLampCol", lamp.red, lamp.green, lamp.blue, scene.lampHalfWidth)
        paint.shader = shader
        canvas.drawVertices(
            android.graphics.Canvas.VertexMode.TRIANGLES,
            scene.vertexCount * 2, scene.verts, 0,
            scene.texs, 0,
            null, 0,
            scene.indices, 0, scene.indexCount,
            paint,
        )
    }

    companion object {
        /** The palette's uniforms, uRamp0 to uRamp8, named once rather than every frame. */
        private val RAMP_UNIFORMS = Array(SpectrogramColors.RAMP_STOPS) { "uRamp$it" }

        /** Why this phone would not compile the shader, once it has been tried; null if it did. */
        @Volatile var refusal: String? = null
            private set

        /** Whether this phone compiles the shader. Tried once. */
        val compiles: Boolean by lazy { createOrNull() != null }

        /** A shader of this overlay's own (never shared: it is a paint's shader), or null where it does not compile. */
        fun createOrNull(): Spectrogram3DGpu? =
            runCatching { Spectrogram3DGpu(RuntimeShader(SPECTROGRAM_3D_SHADER)) }
                .onFailure {
                    refusal = (it.message ?: it.javaClass.simpleName).take(300)
                    Log.w(SPECTROGRAM_TAG, "this phone would not compile the shader", it)
                }
                .getOrNull()
    }
}

/**
 * The landscape's light, per pixel. `p` is the pixel's place in the history:
 * x in columns (the texture repeats sideways, so the ring needs no seam), y
 * in rows from the front; under row 0 it is the front wall.
 *
 * Water: a body in the album's colour, deep in the troughs and lighter in
 * the swells, foam on the high ones and the loudest tops in its second
 * colour; small ripples of its own that ride the surface and run with the
 * playing time, the sun's hard glint on them, the sky mirrored more the
 * flatter the look across it (Fresnel), the bright net of caustics on calm
 * water, light glowing through the swells from a lamp behind (subsurface
 * scattering), shade in the hollows, and haze toward the back. The steps the slope is measured over are the texels one pixel covers
 * there, worked out from the camera, so the far rows do not shimmer.
 */
internal const val SPECTROGRAM_3D_SHADER = """
uniform shader uHi;
uniform shader uLo;
uniform float3 uGrid;
uniform float3 uFan;
uniform float2 uOrigin;
uniform float3 uCam;
uniform float2 uTilt;
uniform float3 uBase;
uniform float3 uGlow;
uniform float4 uLook;
uniform float4 uWater;
uniform float4 uRipA;
uniform float4 uRipB;
uniform float4 uRipOff;
uniform float3 uSun;
uniform float4 uLamp;
uniform float4 uLampCol;
// The palette (Spectrogram3DSettings.colors): 1 to colour the water by the
// nine colours below, quiet to loud, evenly spaced; 0 for the album's.
uniform float uRampOn;
uniform float3 uRamp0;
uniform float3 uRamp1;
uniform float3 uRamp2;
uniform float3 uRamp3;
uniform float3 uRamp4;
uniform float3 uRamp5;
uniform float3 uRamp6;
uniform float3 uRamp7;
uniform float3 uRamp8;

// The palette at t (0 quiet, 1 loud), straight between its neighbours. Each
// step takes over once t has passed the colour before it, so no array has to
// be read at a place worked out at run time.
float3 ramp(float t) {
    float x = clamp(t, 0.0, 1.0) * 8.0;
    float3 c = mix(uRamp0, uRamp1, clamp(x, 0.0, 1.0));
    c = mix(c, uRamp2, clamp(x - 1.0, 0.0, 1.0));
    c = mix(c, uRamp3, clamp(x - 2.0, 0.0, 1.0));
    c = mix(c, uRamp4, clamp(x - 3.0, 0.0, 1.0));
    c = mix(c, uRamp5, clamp(x - 4.0, 0.0, 1.0));
    c = mix(c, uRamp6, clamp(x - 5.0, 0.0, 1.0));
    c = mix(c, uRamp7, clamp(x - 6.0, 0.0, 1.0));
    c = mix(c, uRamp8, clamp(x - 7.0, 0.0, 1.0));
    return c;
}

// A child's sample is a `half`, and a literal beside one is typed as a half
// too: a phone's compiler refuses one a half cannot hold ("value is out of
// range for type 'half': 65535") and with it the whole shader. So each
// sample goes into a float first, and the two bytes' weights (65280 and 255
// over 65535) are written as the small numbers they are.
float height(float2 p) {
    float hi = uHi.eval(p).a;
    float lo = uLo.eval(p).a;
    return hi * 0.99610895 + lo * 0.0038910506;
}

// The height to 1 part in 255, at half the cost: for the shadows and the
// shade, which are soft.
float coarse(float2 p) {
    float hi = uHi.eval(p).a;
    return hi * 0.99610895;
}

float hash12(float2 p) {
    float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

// Smooth noise and its slope each way, on a lattice that repeats every
// `period` cells, so the place it is read at may wrap.
float3 noised(float2 x, float2 period) {
    float2 i = floor(x);
    float2 f = x - i;
    float2 u = f * f * (3.0 - 2.0 * f);
    float2 du = 6.0 * f * (1.0 - f);
    float2 i0 = mod(i, period);
    float2 i1 = mod(i + 1.0, period);
    float a = hash12(i0);
    float b = hash12(float2(i1.x, i0.y));
    float c = hash12(float2(i0.x, i1.y));
    float d = hash12(i1);
    float k = a - b - c + d;
    return float3(a + (b - a) * u.x + (c - a) * u.y + k * u.x * u.y,
                  du * (float2(b - a, c - a) + k * u.yx));
}

half4 main(float2 p) {
    float wall = clamp((0.5 - p.y) / 6.0, 0.0, 1.0);
    float2 q = float2(p.x, max(p.y, 0.5));
    float zr = q.y - 0.5;
    float z = zr * uGrid.y;
    float x = uOrigin.y - (q.x - uOrigin.x) * uGrid.x;
    // The bend (Bend in the view's settings): the sheet curved round in the
    // floor's own plane like half a record, its middle at the front, the
    // newest sound at the right end. uFan: the curvature (0 straight), the
    // scale that fits it in the field, and the shift that brings its near
    // edge to the front. T runs along a groove, Rz out across them, and a
    // column is `across` times as long here as on the straight sheet.
    float k = uFan.x;
    float3 T = float3(1.0, 0.0, 0.0);
    float3 Rz = float3(0.0, 0.0, 1.0);
    float across = 1.0;
    float fs = 1.0;
    float3 F = float3(x, 0.0, z);
    if (abs(k) > 0.00001) {
        float A = 1.0 / k;
        float r = A + z;
        float th = x * k;
        float ct = cos(th);
        float st = sin(th);
        T = float3(ct, 0.0, -st);
        Rz = float3(st, 0.0, ct);
        across = r * k;
        fs = uFan.y;
        F = fs * float3(r * st, 0.0, r * ct - A + uFan.z);
    }
    float cz = max(uCam.x * uTilt.x + (F.z - uCam.y) * uTilt.y, 0.05);
    // Texels one pixel covers here, each way.
    float pu = cz / (uCam.z * uGrid.x * across * fs);
    float pv = cz * cz / (uCam.z * uCam.x * uGrid.y * fs);
    float fu = max(2.0, pu);
    float fv = max(1.25, pv);

    // How far back: the row on the straight sheet, the depth itself bent.
    float zn = abs(k) > 0.00001 ? clamp(F.z, 0.0, 1.0) : clamp(zr / uLook.w, 0.0, 1.0);
    float haze = uLook.z;
    // The far rows go out of focus with the haze: measured over a wider step.
    float soft = haze * smoothstep(0.4, 1.0, zn);
    fu *= 1.0 + 3.0 * soft;
    fv *= 1.0 + 3.0 * soft;

    float h = height(q);
    float hl = height(float2(q.x - fu, q.y));
    float hr = height(float2(q.x + fu, q.y));
    float hd = height(float2(q.x, q.y - fv));
    float hu = height(float2(q.x, q.y + fv));
    float around = 0.25 * (hl + hr + hd + hu);
    h = mix(h, around, 0.7 * soft);
    float lift = uGrid.z;
    float sx = (hl - hr) * lift / (2.0 * fu * uGrid.x);
    float sz = (hu - hd) * lift / (2.0 * fv * uGrid.y);

    // The water's own ripples: two layers of smooth noise, a broad one and
    // a fine one, that ride the surface as it scrolls and drift across each
    // other with the playing time. Each fades out where its cells would be
    // finer than a pixel, so the far water does not sparkle falsely.
    float col0 = uWater.x - q.x;
    float amount = uWater.z;
    float3 na = noised(float2(col0 * uRipA.x, zr * uRipA.y) + uRipOff.xy, float2(uRipA.z, 64.0));
    float3 nb = noised(float2(col0 * uRipB.x, zr * uRipB.y) + uRipOff.zw, float2(uRipB.z, 64.0));
    float fa = 1.0 - smoothstep(0.3, 0.8, uRipA.x * pu + uRipA.y * pv);
    float fb = 1.0 - smoothstep(0.3, 0.8, uRipB.x * pu + uRipB.y * pv);
    float2 ga = na.yz * float2(uRipA.x / uGrid.x, uRipA.y / uGrid.y) * uRipA.w * fa;
    float2 gb = nb.yz * float2(uRipB.x / uGrid.x, uRipB.y / uGrid.y) * uRipB.w * fb;
    sx += (ga.x + gb.x) * amount;
    sz += (ga.y + gb.y) * amount;

    // The slopes are the place's own, along the groove and across it; laid
    // along T and Rz they are the world's.
    float3 nf = normalize(float3(-sx / across, 1.0, -sz));
    float3 n = normalize(nf.x * T + float3(0.0, nf.y, 0.0) + nf.z * Rz);
    float y0 = h * lift;
    float3 P = float3(F.x, y0 * fs, F.z);
    float3 V = normalize(float3(0.0, uCam.x, uCam.y) - P);
    float ndv = clamp(dot(n, V), 0.0, 1.0);
    float gloss = uLook.x;
    float subsurface = uLook.y;

    // Light is added up in linear values and brought back through a film
    // curve at the end, so a bright place rolls off to white instead of
    // clipping, as a renderer's picture does.
    float3 base = uBase * uBase;
    float3 glowCol = uGlow * uGlow;

    // The water's body: deep in the troughs, lighter where a swell is thin
    // enough for light to come through, foam on the high ones, and the
    // loudest tops in the album's second colour. Read a little wider than
    // the height, so the bands curve with the surface.
    float hc = mix(h, around, 0.45);
    float3 deep = base * 0.3;
    float3 shallow = mix(base, float3(1.0), 0.12);
    float3 body = mix(deep, shallow, smoothstep(0.0, 0.5, hc));
    body = mix(body, float3(0.8, 0.88, 1.0), smoothstep(0.4, 0.66, hc) * 0.72);
    body = mix(body, glowCol * 0.8, smoothstep(0.58, 0.84, hc) * 0.95);
    // A palette in place of the album's: the water runs through it from the
    // troughs to the loudest tops (SpectrogramPalette.RAMP_TOP), in linear
    // light like the rest.
    float3 rampCol = ramp(hc / 0.85);
    body = mix(body, rampCol * rampCol, uRampOn);

    // Shade in the hollows, near and wide.
    float fu2 = fu * 3.0 + 2.0;
    float fv2 = fv * 3.0 + 1.5;
    float wide = 0.25 * (coarse(q + float2(-fu2, -fv2)) + coarse(q + float2(fu2, -fv2))
        + coarse(q + float2(-fu2, fv2)) + coarse(q + float2(fu2, fv2)));
    float ao = clamp(1.0 - 2.8 * (around - h) - 2.2 * max(wide - h, 0.0), 0.12, 1.0);

    // The key light: a low sun behind the field and to one side. The words
    // being sung are a lamp standing behind the field, and as they light,
    // the key light turns toward it and takes its colour.
    float lampOn = uLamp.w;
    float3 toLamp = float3(clamp(P.x, uLamp.x - uLampCol.a, uLamp.x + uLampCol.a), uLamp.y, uLamp.z) - P;
    float lampDist = max(length(toLamp), 0.001);
    float lampNear = 1.0 / (1.0 + 1.1 * lampDist * lampDist);
    // The lamp is light before it is a colour: half way to white, so it
    // shows on water of its own hue (a teal word over teal water) as it
    // does on any other.
    float3 lampCol = mix(uLampCol.rgb * uLampCol.rgb, float3(1.0), 0.45);
    float turn = lampOn;
    float3 Ll = toLamp / lampDist;
    float3 L = normalize(mix(uSun, Ll, turn));
    float3 keyCol = mix(float3(2.5, 2.36, 2.2), lampCol * (4.2 * lampNear), turn);

    // Shadows and thickness in one walk toward the light over the heights:
    // how far the ray is under the ground on its way is the shadow, softer
    // the farther off what casts it; how long it is under the ground is how
    // much water the light has to come through.
    // The walk is over the heights, so in the place's own frame: the light
    // along the groove and across it.
    float3 Lf = float3(dot(L, T), L.y, dot(L, Rz));
    float2 track = float2(Lf.x, Lf.z);
    float along = max(length(track), 0.001);
    float rise = max(Lf.y, 0.04) / along;
    float2 texPer = float2(-Lf.x / (uGrid.x * across), Lf.z / uGrid.y) / along;
    float reach = min(lift / rise, 0.45);
    float steps = uWater.y;
    float occ = 0.0;
    float thick = 0.0;
    float prev = 0.0;
    for (int i = 0; i < 16; i++) {
        if (float(i) >= steps) { break; }
        float f = (float(i) + 0.6) / steps;
        float t = reach * f * f;
        float d = coarse(q + texPer * t) * lift - (y0 + t * rise);
        occ = max(occ, d / (t * 0.07 + 0.001));
        thick += clamp(d / (0.12 * lift + 0.0001), 0.0, 1.0) * (t - prev);
        prev = t;
    }
    float shadow = mix(1.0, 1.0 - smoothstep(0.0, 1.0, occ), uWater.w);

    float ndl = dot(n, L);
    float direct = shadow * clamp(ndl, 0.0, 1.0);

    // Subsurface scattering. Light that went into the water comes out again
    // in the scatter colour: beside the line where light ends (a soft, tinted
    // edge instead of a hard one), and on the dark side wherever little water
    // lies between the place and the light, so crests and thin ridges glow
    // and a thin ridge's shadow is tinted, not black. Strongest looking
    // toward the light.
    float3 scatter = mix(mix(body, sqrt(body), 0.5), glowCol * 1.3, 0.85 * smoothstep(0.12, 0.5, h));
    float wrap = smoothstep(-0.5, 0.0, ndl) * (1.0 - smoothstep(0.0, 0.35, ndl));
    float through = exp(-thick / (0.004 + 0.022 * subsurface));
    float toward = max(dot(-V, L), 0.0);
    float lit = shadow * smoothstep(-0.05, 0.3, ndl);
    float inside = (1.0 - lit) * through * (0.3 + 1.5 * toward * toward) * (0.3 + 0.7 * h);
    float3 sss = scatter * keyCol * subsurface * (0.3 * wrap * shadow + 0.7 * inside);

    // The sky's light from above and a weak lamp from the front, neither
    // with a shadow, less in the hollows.
    float3 skyCol = mix(base, float3(0.85, 0.92, 1.0), 0.5);
    float3 fill = skyCol * (0.05 + 0.13 * n.y)
        + float3(0.05) * clamp(dot(n, float3(0.27, 0.53, -0.8)), 0.0, 1.0);

    // Each light's own glint on every ripple that faces it: the sun's,
    // and the lamp's under the word that is lit (worked from the lamp's own
    // direction, not the turned key light's, or it lands between the two).
    float sharp = 60.0 + 320.0 * gloss;
    float ndhSun = max(dot(n, normalize(uSun + V)), 0.0);
    float ndhLamp = max(dot(n, normalize(Ll + V)), 0.0);
    float3 glint = (float3(2.5, 2.36, 2.2) * ((1.0 - turn) * (3.2 * pow(ndhSun, sharp) + 0.1 * pow(ndhSun, 14.0)))
        + lampCol * (turn * lampNear * (16.0 * pow(ndhLamp, sharp) + 0.5 * pow(ndhLamp, 14.0)))) * (gloss * shadow);

    // What the water mirrors, more of it the flatter the look across it
    // (Fresnel): the sky, white at the horizon behind and the album's colour
    // overhead, and the lit words, a bar of light the ripples draw out into
    // a streak.
    float3 R = reflect(-V, n);
    float fres = 0.025 + 0.975 * pow(1.0 - ndv, 5.0);
    float3 env = mix(mix(base, float3(0.85, 0.92, 1.0), 0.6), base * 0.22, smoothstep(0.0, 0.34, R.y))
        * smoothstep(-0.25, 0.35, R.z) * (0.45 + 0.55 * ao);
    float3 hit = P + R * ((uLamp.z - P.z) / max(R.z, 0.05));
    float offX = max(abs(hit.x - uLamp.x) - uLampCol.a, 0.0);
    float offY = hit.y - uLamp.y;
    float bar = exp(-offX * offX / 0.012 - offY * offY / 0.02) * step(0.0, R.z);
    env += lampCol * (6.0 * lampOn * bar);

    // Caustics: the bright net the ripples throw on calm water where the
    // light reaches, along the lines where both layers pass through their
    // middle.
    float net = (1.0 - abs(2.0 * na.x - 1.0)) * (1.0 - abs(2.0 * nb.x - 1.0));
    float caustic = net * net * net * amount * fa * (1.0 - smoothstep(0.12, 0.45, h));

    float3 col = body * (keyCol * direct + fill * ao)
        + shallow * keyCol * (caustic * 0.16 * (0.3 + 0.7 * shadow))
        + sss
        + env * fres * (0.5 + 0.9 * gloss)
        + glint;

    col = mix(col, base * 0.5 + 0.02, haze * 0.9 * zn * sqrt(zn));
    // Under the front row the water is cut: its body seen from the side,
    // the light coming down through it and lost with the depth. Never a
    // black wall: the water runs to the bottom of the picture.
    float3 face = mix(body * 0.8 + scatter * (0.35 * subsurface), deep, smoothstep(0.0, 0.7, wall))
        * (keyCol * 0.34 + skyCol * 0.3) * (1.0 - 0.45 * wall);
    col = mix(col, face, step(p.y, 0.499));
    // The film curve, and back out of linear.
    col = col * (2.51 * col + 0.03) / (col * (2.43 * col + 0.59) + 0.14);
    col = sqrt(clamp(col, 0.0, 1.0));
    float alpha = 1.0 - haze * smoothstep(0.4, 1.0, zn);
    return half4(half3(col) * half(alpha), half(alpha));
}
"""

/**
 * The landscape's state and geometry, free of Android so it is held to
 * numbers (`Spectrogram3DSceneTest`): the history of spectra, its textures,
 * the camera and the mesh.
 *
 * History: a ring of columns at the textures' resolution, one pushed every
 * [columnSeconds] of playing time from a live column that follows the sound.
 * The newest pushed column sits [phase] of a column left of the live one, so
 * the landscape glides rather than steps. The floor is there from the start:
 * a cleared history is flat, not missing.
 *
 * Level: the sound's own, not re-levelled each frame. A reference follows the
 * loudest band, up at once and down slowly, and [RANGE_DB] under it is the
 * floor, so a quiet passage lies low and silence is flat.
 */
internal class Spectrogram3DScene {
    /** History and texture size: columns (time, a ring) by rows (pitch). */
    var texColumns = 0; private set
    var texRows = 0; private set
    /** Columns across the front edge: [Spectrogram3DSettings.secondsAcross] of music. */
    var frontColumns = 0; private set
    /**
     * Rows at the front, before the lowest pitch: the surface slopes from the
     * first pitch's height down to the floor over them ([APRON]), so the
     * front edge is never a wall.
     */
    var apronRows = 0; private set
    private val apron = FloatArray(MAX_ROWS)
    private var colStride = 1
    private var rowStride = 1
    private var meshRows = 0

    private var ring = FloatArray(0)
    /** The ring's slot of the newest pushed column. */
    private var head = 0
    /** Columns pushed since the landscape was cleared. */
    var pushes = 0L; private set
    private val live = FloatArray(MAX_ROWS)
    private val sampled = FloatArray(MAX_ROWS)
    private val blurred = FloatArray(MAX_ROWS)
    private val ripple = FloatArray(MAX_ROWS)
    private val before = FloatArray(MAX_ROWS)
    private val pushed = FloatArray(MAX_ROWS)
    private val blurWeight = FloatArray(25)
    private var blurSigma = -1f
    private val rowBin = FloatArray(MAX_ROWS + 1)
    private val rowTilt = FloatArray(MAX_ROWS)
    private var acc = 0f
    /** How far, in columns, the newest pushed column has moved off the live one. */
    var phase = 0f; private set
    /** Playing time since the landscape was cleared: what the ripples drift by. */
    private var playSeconds = 0.0
    /** The level the loudest band was last seen near, in the feed's dB. */
    var referenceDb = MIN_REFERENCE_DB; private set
    private var primed = false
    private var gridKey = ""

    /** The textures: each height's high and low byte, row by row. */
    var texHi = ByteArray(0); private set
    var texLo = ByteArray(0); private set

    // The mesh, as drawVertices takes it.
    var verts = FloatArray(0); private set
    var texs = FloatArray(0); private set
    var colors = IntArray(0); private set
    var indices = ShortArray(0); private set
    var vertexCount = 0; private set
    var indexCount = 0; private set
    /** The surface's indices come first; the front wall's follow. */
    var surfaceIndexCount = 0; private set
    /** Mesh columns in the last build, the live one included. */
    var meshColumns = 0; private set
    private var wx = FloatArray(0)
    private var wy = FloatArray(0)
    private var columnK = IntArray(0)

    // What the shader is told of the last build.
    var worldPerColumn = 0f; private set
    /** The bend's curvature (Bend), per world unit along the sheet; 0 is straight. */
    var bend = 0f; private set
    /** The scale that fits the bent sheet in the field, and the shift that brings its near edge to the front. */
    var fanScale = 1f; private set
    var fanShift = 0f; private set
    var worldPerRow = 0f; private set
    var lift = 0f; private set
    var originU = 0f; private set
    var originX = 0f; private set
    var camY = 0f; private set
    var camZ = 0f; private set
    var camScale = 0f; private set
    var camSin = 0f; private set
    var camCos = 0f; private set
    /** The ripples' place: the column the texture's 0 stands at, wrapped at their period. */
    var waterColumn = 0f; private set
    /** The two ripple layers: cells per column, cells per row, cells in the period, and height. */
    val rippleA = FloatArray(4)
    val rippleB = FloatArray(4)
    /** How far each layer has drifted, in cells, each way: A's, then B's. */
    val rippleOffsets = FloatArray(4)
    /** The lyric lamp's place across the field and half its width, in world units. */
    var lampX = 0f; private set
    var lampHalfWidth = 0f; private set

    /** Seconds of music between two history columns. */
    fun columnSeconds(s: Spectrogram3DSettings): Float = s.secondsAcross / frontColumnsFor(s.quality)

    fun clear() {
        ring.fill(0f)
        live.fill(0f)
        texHi.fill(0)
        texLo.fill(0)
        head = 0
        pushes = 0L
        acc = 0f
        phase = 0f
        playSeconds = 0.0
        referenceDb = MIN_REFERENCE_DB
        primed = false
    }

    /** Sizes the grid for [s]; a new grid starts the landscape afresh. */
    fun prepare(s: Spectrogram3DSettings) {
        val key = "${s.quality}/${s.minHz}/${s.maxHz}"
        if (key == gridKey) return
        gridKey = key
        val q = s.quality.coerceIn(1, 4) - 1
        meshRows = MESH_ROWS[q]
        rowStride = ROW_STRIDE[q]
        colStride = COL_STRIDE[q]
        texRows = (meshRows - 1) * rowStride + 1
        frontColumns = FRONT_COLUMNS[q]
        // The widest field (the lowest camera) is about 1.9 front widths;
        // a multiple of four, so an 8-bit bitmap's rows need no padding.
        texColumns = ((frontColumns * MAX_EXTENT).toInt() + 8 + 3) / 4 * 4
        ring = FloatArray(texColumns * texRows)
        texHi = ByteArray(texColumns * texRows)
        texLo = ByteArray(texColumns * texRows)
        // The front rows are the apron, before the lowest pitch: they read
        // the lowest pitch and lie lower the nearer the edge, from its height
        // down to the floor. The loud bass of the first rows stood the front
        // edge up as a wall to the picture's bottom (the owner, 2026-12-03:
        // "never cut as a wall", "fading smoothly back to 0dB floor").
        apronRows = (APRON * (texRows - 1)).roundToInt()
        val pitchRows = (texRows - 1 - apronRows).toFloat()
        for (j in 0 until texRows) {
            apron[j] = if (j >= apronRows) 1f else smoothStep(j.toFloat() / apronRows)
        }
        // Where each row's edges fall among the feed's log bins. The rows
        // are spread as [rowHz] says, not by the octave.
        val binSpan = ln(BIN_TOP_HZ / BIN_BOTTOM_HZ)
        val last = SpectrumAnalyzerTap.OUTPUT_BINS - 1
        for (j in 0..texRows) {
            val t = ((j - 0.5f - apronRows) / pitchRows).coerceAtLeast(0f)
            val hz = rowHz(t, s.minHz, s.maxHz).coerceAtLeast(BIN_BOTTOM_HZ)
            rowBin[j] = (ln(hz / BIN_BOTTOM_HZ) / binSpan * last).coerceIn(0f, last.toFloat())
        }
        // The feed is tilted up 4 dB an octave, which lays music flat for a
        // single line; a landscape wants its treble lower than its bass, as
        // the sound is, so some of the tilt is taken back.
        for (j in 0 until texRows) {
            val hz = rowHz(((j - apronRows) / pitchRows).coerceAtLeast(0f), s.minHz, s.maxHz)
            rowTilt[j] = -TILT_BACK_DB_PER_OCTAVE * (ln(hz / 1000f) / ln(2f))
        }
        clear()
    }

    /** [dt] seconds of playing time with [bins] (the feed's dB) as the newest sound. */
    fun advance(bins: FloatArray, s: Spectrogram3DSettings, dt: Float) {
        prepare(s)
        // A long gap (the screen was off) is not hours of landscape to catch up on.
        val step = dt.coerceIn(0f, MAX_STEP_SECONDS)
        sample(bins, s, step)
        // Up to a new sound quickly, down from it slowly: a note is there at
        // once and is held as it dies, so a run of short notes on one pitch
        // is one bar with a pinch between them, not a row of bumps.
        val up = follow(step, s.attackMs)
        val down = follow(step, s.releaseMs)
        playSeconds += step
        System.arraycopy(live, 0, before, 0, texRows)
        for (j in 0 until texRows) {
            val d = blurred[j] - live[j]
            live[j] += d * (if (d > 0f) up else down)
        }
        val colSec = columnSeconds(s)
        acc += step
        // At a fast speed several columns are due in one frame: each is a
        // step of the way from the live column as the last frame left it to
        // where it is now, so the surface is a slope there, not a stair.
        val due = (acc / colSec).toInt()
        for (i in 1..due) {
            head = (head - 1 + texColumns) % texColumns
            val f = i.toFloat() / due
            for (j in 0 until texRows) pushed[j] = before[j] + (live[j] - before[j]) * f
            System.arraycopy(pushed, 0, ring, head * texRows, texRows)
            writeSlot(head, pushed)
            pushes++
        }
        acc -= due * colSec
        phase = (acc / colSec).coerceIn(0f, 1f)
        // The live column right of the newest, and a copy beyond it: the
        // slope at the right edge is measured against it, not against the
        // oldest column the ring holds there.
        writeSlot((head - 1 + texColumns) % texColumns, live)
        writeSlot((head - 2 + texColumns) % texColumns, live)
    }

    /** The feed at this grid's pitches, as heights 0..1 against the reference, smoothed across pitch. */
    private fun sample(bins: FloatArray, s: Spectrogram3DSettings, step: Float) {
        val n = bins.size
        var loudest = SILENT_DB
        for (j in 0 until texRows) {
            val db = if (n == 0) {
                SILENT_DB
            } else {
                rowLevel(bins, rowBin[j].coerceAtMost(n - 1f), rowBin[j + 1].coerceAtMost(n - 1f)) + rowTilt[j]
            }
            sampled[j] = db
            if (db > loudest) loudest = db
        }
        // The reference: up to a louder sound within a few frames, down slowly.
        if (!primed && loudest > MIN_REFERENCE_DB + 6f) {
            referenceDb = loudest
            primed = true
        } else if (loudest > referenceDb) {
            referenceDb += (loudest - referenceDb) * (1f - exp(-step / REFERENCE_ATTACK_S))
        } else {
            // Down slowly, so a quiet passage lies low and a rest between
            // two notes moves nothing. Faster only for sound far under it (a
            // far quieter song), never for silence.
            val gap = referenceDb - loudest
            val far = if (loudest > MIN_REFERENCE_DB) max(0f, gap - REFERENCE_NEAR_DB) * REFERENCE_FAR_RATE else 0f
            val fall = REFERENCE_FALL_DB_S + far
            referenceDb = max(referenceDb - fall * step, max(loudest, MIN_REFERENCE_DB))
            // Back at the bottom: the next sound sets it at once.
            if (referenceDb <= MIN_REFERENCE_DB + 0.5f) primed = false
        }
        val floor = referenceDb - s.rangeDb
        val span = s.rangeDb - HEADROOM_DB
        for (j in 0 until texRows) {
            // What lies under the floor still stirs it a little: the ripple
            // the light catches where nothing is loud enough to stand up.
            ripple[j] = ((sampled[j] - (floor - RIPPLE_DB)) / RIPPLE_DB).coerceIn(0f, 1f)
            sampled[j] = heightOf((sampled[j] - floor) / span)
        }
        val sigma = (BLUR_MIN + s.smoothness * BLUR_RANGE) * texRows / 129f
        val radius = (sigma * 2.5f).roundToInt().coerceIn(0, 24)
        // The blur's weights, worked out when the blur changes: this runs
        // for every spectrum, several times a frame.
        if (sigma != blurSigma) {
            blurSigma = sigma
            for (k in 0..24) blurWeight[k] = exp(-0.5f * k * k / (sigma * sigma))
        }
        for (j in 0 until texRows) {
            var sum = 0f
            var weight = 0f
            for (k in -radius..radius) {
                val r = (j + k).coerceIn(0, texRows - 1)
                val w = blurWeight[if (k < 0) -k else k]
                sum += sampled[r] * w
                weight += w
            }
            // Most of the blur, and a little of the detail it took: the
            // fine ripple the light catches on the floor and on the bars.
            val soft = sum / weight
            val shaped = soft + (sampled[j] - soft) * DETAIL
            // The apron, down to the floor at the front edge.
            blurred[j] = (RIPPLE * ripple[j] + (1f - RIPPLE) * shaped) * apron[j]
        }
    }

    /** The loudest of the bins between [from] and [to], or between two where the row is narrower than a bin. */
    private fun rowLevel(bins: FloatArray, from: Float, to: Float): Float {
        val a = kotlin.math.ceil(from).toInt()
        val b = to.toInt()
        if (b < a) {
            val mid = (from + to) / 2f
            val i = mid.toInt().coerceAtMost(bins.size - 1)
            val f = mid - i
            val x = bins[i]
            val y = bins[min(i + 1, bins.size - 1)]
            val v = x + (y - x) * f
            return if (v.isFinite()) v else SILENT_DB
        }
        var loudest = SILENT_DB
        for (i in a..b) {
            val v = bins[i]
            if (v.isFinite() && v > loudest) loudest = v
        }
        return loudest
    }

    private fun writeSlot(slot: Int, column: FloatArray) {
        for (j in 0 until texRows) {
            val q = (column[j].coerceIn(0f, 1f) * 65535f + 0.5f).toInt()
            val at = j * texColumns + slot
            texHi[at] = (q shr 8).toByte()
            texLo[at] = q.toByte()
        }
    }

    /**
     * One ripple layer for the shader: cells [cell] across (the field is 1
     * deep), sloping [slope] at full strength, drifting [drift] cells a
     * second each way. A whole number of cells fits the columns' period, and
     * the drift is wrapped at the lattice's periods, so neither wrap shows.
     */
    private fun ripple(out: FloatArray, at: Int, cell: Float, slope: Float, drift: FloatArray, dx: Float) {
        val cells = max(1L, Math.round(RIPPLE_PERIOD_COLUMNS * dx.toDouble() / cell))
        out[0] = cells.toFloat() / RIPPLE_PERIOD_COLUMNS
        out[1] = worldPerRow / cell
        out[2] = cells.toFloat()
        out[3] = slope * cell
        rippleOffsets[at] = ((playSeconds * drift[0]) % cells).toFloat()
        rippleOffsets[at + 1] = ((playSeconds * drift[1]) % RIPPLE_PERIOD_ROWS).toFloat()
    }

    /**
     * Drops the [columns] newest columns, as if they had not been pushed:
     * after a scratch, the sound the song is about to play again. Their
     * places in the ring are floor again.
     */
    fun rewind(columns: Int) {
        val n = columns.coerceAtMost((texColumns - GUARD).coerceAtLeast(0)).toLong().coerceAtMost(pushes).toInt()
        if (n <= 0) return
        for (i in 0 until n) {
            val slot = (head + i) % texColumns
            java.util.Arrays.fill(ring, slot * texRows, (slot + 1) * texRows, 0f)
            writeSlot(slot, FLOOR)
        }
        head = (head + n) % texColumns
        pushes -= n
        writeSlot((head - 1 + texColumns) % texColumns, live)
        writeSlot((head - 2 + texColumns) % texColumns, live)
    }

    /** History column [k] (0 the newest pushed) at pitch row [j]. */
    fun historyHeight(k: Int, j: Int): Float =
        if (k < 0 || k >= texColumns - GUARD) 0f else ring[((head + k) % texColumns) * texRows + j]

    fun liveHeight(j: Int): Float = live[j]

    /** A texture's height at ring [slot] and row [j], decoded as the shader decodes it. */
    fun textureHeight(slot: Int, j: Int): Float {
        val at = j * texColumns + slot
        return ((texHi[at].toInt() and 0xFF) * 256 + (texLo[at].toInt() and 0xFF)) / 65535f
    }

    /** The slot the live column is written to. */
    val liveSlot: Int get() = (head - 1 + texColumns) % texColumns

    /** The mesh's height at history column [k] (-1 the live one) and row [j]: the mean of the block it stands for. */
    private fun blockHeight(k: Int, j: Int): Float {
        val j0 = max(j - rowStride / 2, 0)
        val j1 = min(j + rowStride / 2, texRows - 1)
        var sum = 0f
        var count = 0
        if (k < 0) {
            for (jj in j0..j1) { sum += live[jj]; count++ }
        } else {
            val k0 = max(k - colStride / 2, 0)
            val k1 = min(k + colStride / 2, texColumns - GUARD - 1)
            for (kk in k0..k1) {
                val base = ((head + kk) % texColumns) * texRows
                for (jj in j0..j1) { sum += ring[base + jj]; count++ }
            }
        }
        return if (count == 0) 0f else sum / count
    }

    /**
     * Builds the mesh for a [width] by [height] box: positions and each
     * point's place in the history ([texs]), and with [lit] each point's
     * colour too, for drawing without the shader.
     */
    fun build(
        width: Float,
        height: Float,
        s: Spectrogram3DSettings,
        palette: SpectrogramPalette,
        lit: Boolean,
        lamp: SpectrogramLamp? = null,
        /**
         * A hand on the record (a scratch): how many columns the landscape
         * has been pulled back (positive, older sound in from the left) or
         * pushed on (negative). 0 is where the sound has it.
         */
        scrubColumns: Float = 0f,
    ) {
        prepare(s)
        vertexCount = 0
        indexCount = 0
        surfaceIndexCount = 0
        if (width <= 0f || height <= 0f || meshRows < 2) return
        val cam = Camera.of(s.angleDeg, width, height)
        val dx = 2f * cam.frontHalfWidth / frontColumns
        val right = cam.fieldHalfWidth
        val fan = fanFor(s.bendDeg, right, cam.frontHalfWidth)
        bend = fan.k; fanScale = fan.s; fanShift = fan.shift
        // Pulled back, the newest columns go off at the right and older ones
        // come in at the left; pushed on, the right is left empty.
        val back = scrubColumns.coerceAtLeast(0f)
        val shift = scrubColumns * dx
        // History columns in view: to a stride past the left edge.
        val kMax = min(texColumns - GUARD - 1, (2f * right / dx + back).toInt() + colStride + 1)
        val kFirst = kotlin.math.ceil(back - phase).toInt().coerceAtLeast(0)
        if (columnK.size < kMax + 3) columnK = IntArray(kMax + 3)
        var columns = 0
        if (kFirst == 0) {
            columnK[columns++] = -1 // the live column, at the right edge
            columnK[columns++] = 0
        } else if (kFirst <= kMax) {
            columnK[columns++] = kFirst
        }
        // Then the columns that stay mesh columns as the history moves on:
        // a point rides the same column of sound until it leaves at the left.
        for (k in max(1, kFirst + 1)..kMax) {
            if ((pushes - 1 - k) % colStride == 0L) columnK[columns++] = k
        }
        if (columns < 2) return
        val count = columns * meshRows
        val total = count + columns * 2
        if (verts.size < total * 2) {
            verts = FloatArray(total * 2)
            texs = FloatArray(total * 2)
            colors = IntArray(total)
            wx = FloatArray(count)
            wy = FloatArray(count)
        }
        val quads = (columns - 1) * (meshRows - 1) + (columns - 1)
        if (indices.size < quads * 6) indices = ShortArray(quads * 6)

        lift = HEIGHT_SCALE * s.peakHeight
        worldPerColumn = dx
        worldPerRow = 1f / (texRows - 1)
        // The texture repeats sideways; a turn is added so no column is negative.
        val u0 = texColumns + head + 0.5f
        originU = u0
        originX = right - phase * dx + shift
        camY = cam.camY; camZ = cam.camZ; camScale = cam.scale; camSin = cam.sinA; camCos = cam.cosA
        // The ripples ride the history's columns: column k of the history
        // is column (pushes - 1 - k) of all that ever passed, wrapped at the
        // ripples' period, which every ripple's phase per column divides.
        waterColumn = ((pushes - 1) % RIPPLE_PERIOD_COLUMNS).toFloat() + u0
        ripple(rippleA, 0, RIPPLE_CELL_A, RIPPLE_SLOPE_A, RIPPLE_DRIFT_A, dx)
        ripple(rippleB, 2, RIPPLE_CELL_B, RIPPLE_SLOPE_B, RIPPLE_DRIFT_B, dx)
        // The lyric lamp stands where the words are across the picture, at
        // its own depth and height: a px there is this much of the world.
        val lampDepth = (cam.camY - LAMP_Y) * cam.sinA + (LAMP_Z - cam.camZ) * cam.cosA
        val worldPerPx = lampDepth / cam.scale
        lampX = if (lamp != null) (lamp.x - width / 2f) * worldPerPx else 0f
        lampHalfWidth = max(MIN_LAMP_HALF_WIDTH, if (lamp != null) lamp.width / 2f * worldPerPx else 0f)

        for (c in 0 until columns) {
            val k = columnK[c]
            val x = (if (k < 0) right else right - (k + phase) * dx) + shift
            val u = u0 + k
            for (m in 0 until meshRows) {
                val j = m * rowStride
                val v = c * meshRows + m
                wx[v] = x
                wy[v] = blockHeight(k, j) * lift
                fan.place(x, wy[v], j * worldPerRow, place)
                cam.project(place[0], place[1], place[2], verts, v * 2)
                texs[v * 2] = u
                texs[v * 2 + 1] = j + 0.5f
            }
        }
        if (lit) {
            val light = Lighting(s, palette, cam)
            for (c in 0 until columns) {
                for (m in 0 until meshRows) {
                    val v = c * meshRows + m
                    val cl = max(c - 1, 0)
                    val cr = min(c + 1, columns - 1)
                    val ml = max(m - 1, 0)
                    val mr = min(m + 1, meshRows - 1)
                    val ddx = wx[cl * meshRows + m] - wx[cr * meshRows + m]
                    val slopeX = if (ddx != 0f) (wy[cl * meshRows + m] - wy[cr * meshRows + m]) / ddx else 0f
                    val slopeZ = (wy[c * meshRows + mr] - wy[c * meshRows + ml]) / ((mr - ml) * rowStride * worldPerRow)
                    val z = m.toFloat() / (meshRows - 1)
                    colors[v] = light.shade(wx[v], wy[v], z, slopeX, slopeZ, if (lift > 0f) wy[v] / lift else 0f, fan)
                }
            }
        }
        // Back to front: the strip nearest the back first, so nearer ridges
        // are drawn over what they hide.
        // Bent, the painter's order (by row) is no longer by depth round the
        // whole fan, and a ridge's back would be drawn over the water before
        // it: a triangle that faces away is left out. Straight, every one is
        // drawn, as it always was.
        val cull = bend != 0f
        var n = 0
        for (m in meshRows - 2 downTo 0) {
            for (c in 0 until columns - 1) {
                val a = c * meshRows + m
                val b = (c + 1) * meshRows + m
                if (!cull || faces(a + 1, b + 1, a)) {
                    indices[n++] = (a + 1).toShort(); indices[n++] = (b + 1).toShort(); indices[n++] = a.toShort()
                }
                if (!cull || faces(b + 1, b, a)) {
                    indices[n++] = (b + 1).toShort(); indices[n++] = b.toShort(); indices[n++] = a.toShort()
                }
            }
        }
        surfaceIndexCount = n
        // The front wall, drawn last: from the front ridge down to the box's
        // bottom, so the cover never shows through under the nearest peaks.
        for (c in 0 until columns) {
            val top = count + c * 2
            val front = c * meshRows
            verts[top * 2] = verts[front * 2]
            verts[top * 2 + 1] = verts[front * 2 + 1]
            if (cull) {
                // Bent, the front row is the fan's inner edge, the record's
                // label hole: its cut face is as deep as the water, not a
                // curtain down to the box's bottom over the middle.
                fan.place(wx[front], -FAN_WALL_DEPTH, 0f, place)
                cam.project(place[0], place[1], place[2], verts, (top + 1) * 2)
            } else {
                verts[(top + 1) * 2] = verts[front * 2]
                verts[(top + 1) * 2 + 1] = height
            }
            texs[top * 2] = texs[front * 2]
            texs[top * 2 + 1] = 0.5f
            texs[(top + 1) * 2] = texs[front * 2]
            texs[(top + 1) * 2 + 1] = 0.5f - WALL_ROWS
            if (lit) {
                colors[top] = Lighting.wallTop(colors[front], palette)
                colors[top + 1] = Lighting.wallFoot(palette)
            }
        }
        for (c in 0 until columns - 1) {
            val a = count + c * 2
            val b = count + (c + 1) * 2
            if (!cull || faces(a, b, a + 1)) {
                indices[n++] = a.toShort(); indices[n++] = b.toShort(); indices[n++] = (a + 1).toShort()
            }
            if (!cull || faces(b, b + 1, a + 1)) {
                indices[n++] = b.toShort(); indices[n++] = (b + 1).toShort(); indices[n++] = (a + 1).toShort()
            }
        }
        meshColumns = columns
        vertexCount = total
        indexCount = n
    }

    private val place = FloatArray(3)

    /**
     * Whether the triangle [a], [b], [c] (vertex numbers) faces the camera:
     * on screen its corners run the way the flat sheet's do, clockwise with
     * y down. Flat, every surface triangle does.
     */
    private fun faces(a: Int, b: Int, c: Int): Boolean {
        val ax = verts[a * 2]; val ay = verts[a * 2 + 1]
        val cross = (verts[b * 2] - ax) * (verts[c * 2 + 1] - ay) - (verts[c * 2] - ax) * (verts[b * 2 + 1] - ay)
        return cross <= 0f
    }

    /**
     * A camera above the front edge looking down at [angleDeg] onto a field
     * 1 deep (pitch) and as wide as it must be to fill the box to the back,
     * fitted so the ground runs from the box's bottom (front) up over the
     * share of its height that goes with the angle ([groundShare]): a low
     * camera sees the ground as a strip with the peaks tall against what is
     * behind, a high one looks down on a ground that fills the box.
     */
    class Camera private constructor(
        val sinA: Float,
        val cosA: Float,
        val camY: Float,
        val camZ: Float,
        /** Pixels a world unit spans at depth 1. */
        val scale: Float,
        private val originX: Float,
        private val originY: Float,
        /** Half the front edge's visible width, in world units. */
        val frontHalfWidth: Float,
        /** Half the field's width: enough to reach the box's sides at the back. */
        val fieldHalfWidth: Float,
    ) {
        /** Writes the screen position of world point ([x], [y], [z]) into [out] at [at]. */
        fun project(x: Float, y: Float, z: Float, out: FloatArray, at: Int) {
            val qy = y - camY
            val qz = z - camZ
            val cy = qy * cosA + qz * sinA
            val cz = max(-qy * sinA + qz * cosA, 0.05f)
            out[at] = originX + x / cz * scale
            out[at + 1] = originY - cy / cz * scale
        }

        companion object {
            fun of(angleDeg: Float, width: Float, height: Float): Camera {
                val a = Math.toRadians(angleDeg.toDouble())
                val sinA = sin(a).toFloat()
                val cosA = cos(a).toFloat()
                val camY = DISTANCE * sinA
                val camZ = TARGET_Z - DISTANCE * cosA
                // Depth along the view of the front and back ground edges.
                val czFront = DISTANCE - TARGET_Z * cosA
                val czBack = DISTANCE + (1f - TARGET_Z) * cosA
                fun py(y: Float, z: Float): Float {
                    val qy = y - camY
                    val qz = z - camZ
                    return (qy * cosA + qz * sinA) / (-qy * sinA + qz * cosA)
                }
                // The ground runs from the box's bottom (the front, the bass)
                // to near its top (the back, the treble), as in a landscape
                // seen from a low camera; the peaks rise over the rows behind.
                val bottom = py(0f, 0f)
                val back = py(0f, 1f)
                val scale = height * groundShare(angleDeg) / max(back - bottom, 1e-3f)
                // How much of the front edge that leaves in view: the field
                // is made wide enough to fill the box at the back.
                val byWidth = width / 2f * czFront
                val frontHalf = byWidth / scale
                val originY = height * FRONT_EDGE + bottom * scale
                return Camera(
                    sinA, cosA, camY, camZ, scale,
                    originX = width / 2f,
                    originY = originY,
                    frontHalfWidth = frontHalf,
                    fieldHalfWidth = frontHalf * czBack / czFront,
                )
            }
        }
    }

    /**
     * The sheet curved round in the floor's own plane (Bend), like half a
     * record seen from the front: curvature [k] along it (0 straight), scaled
     * by [s] to fit the field and moved back by [shift] so its near edge is
     * the front. A row of the straight sheet is a groove, a circle round the
     * label at the front; the front row is the innermost.
     */
    class Fan(val k: Float, val s: Float, val shift: Float) {
        /** Where the straight sheet's point ([x] across, [y] up, [z] back) lies: x, y, z into [out]. */
        fun place(x: Float, y: Float, z: Float, out: FloatArray) {
            if (k == 0f) {
                out[0] = x; out[1] = y; out[2] = z
                return
            }
            val a = 1f / k
            val r = a + z
            val th = x * k
            out[0] = s * r * sin(th)
            out[1] = s * y
            out[2] = s * (r * cos(th) - a + shift)
        }

        companion object {
            val STRAIGHT = Fan(0f, 1f, 0f)
        }
    }

    /**
     * The shader's light at one mesh point, for drawing without it (below
     * Android 13, and at Low quality): the same colours, key light, gloss,
     * glow and haze, from the mesh's own slopes, without the mirrored sky
     * and the shade in the hollows.
     */
    private class Lighting(s: Spectrogram3DSettings, palette: SpectrogramPalette, private val cam: Camera) {
        private val br = palette.base[0]; private val bg = palette.base[1]; private val bb = palette.base[2]
        private val gr = palette.glow[0]; private val gg = palette.glow[1]; private val gb = palette.glow[2]
        /** The palette, when one is picked: the body runs through it instead of the album's colours. */
        private val ramp = palette.ramp
        private val rampColor = FloatArray(3)
        private val gloss = s.gloss
        private val shine = 40f + 260f * s.gloss
        private val subsurface = s.subsurface
        private val haze = s.haze

        private val at = FloatArray(3)

        fun shade(x: Float, y: Float, zFlat: Float, slopeX: Float, slopeZ: Float, h: Float, fan: Fan = Fan.STRAIGHT): Int {
            // Bent, the slopes are the place's own, along the groove and
            // across it: laid along the groove (T) and out across it (R).
            val th = x * fan.k
            val ct = cos(th)
            val st = sin(th)
            val across = if (fan.k != 0f) (1f / fan.k + zFlat) * fan.k else 1f
            var lx = -slopeX / across
            var ly = 1f
            var lz = -slopeZ
            val ll = 1f / sqrt(lx * lx + ly * ly + lz * lz)
            lx *= ll; ly *= ll; lz *= ll
            val nx = lx * ct + lz * st
            val ny = ly
            val nz = -lx * st + lz * ct
            fan.place(x, y, zFlat, at)
            val zn = if (fan.k != 0f) at[2].coerceIn(0f, 1f) else zFlat
            var vx = -at[0]
            var vy = cam.camY - at[1]
            var vz = cam.camZ - at[2]
            val vl = 1f / sqrt(vx * vx + vy * vy + vz * vz)
            vx *= vl; vy *= vl; vz *= vl
            val ndv = (nx * vx + ny * vy + nz * vz).coerceIn(0f, 1f)
            val swell = smooth(0f, 0.5f, h)
            val foam = smooth(0.42f, 0.68f, h) * 0.82f
            val toGlow = smooth(0.66f, 0.88f, h) * 0.94f
            fun body(base: Float, white: Float, glow: Float): Float {
                val water = mix(base * 0.5f, mix(base, 1f, 0.32f), swell)
                return mix(mix(water, white, foam), glow * 0.52f, toGlow)
            }
            var ar: Float
            var ag: Float
            var ab: Float
            if (ramp != null) {
                SpectrogramPalette.rampAt(ramp, h / SpectrogramPalette.RAMP_TOP, rampColor)
                ar = rampColor[0]; ag = rampColor[1]; ab = rampColor[2]
            } else {
                ar = body(br, 0.93f, gr)
                ag = body(bg, 0.97f, gg)
                ab = body(bb, 1f, gb)
            }
            val diffuse = ((nx * KEY_X + ny * KEY_Y + nz * KEY_Z + 0.35f) / 1.35f).coerceIn(0f, 1f)
            var hx = KEY_X + vx; var hy = KEY_Y + vy; var hz = KEY_Z + vz
            val hl = 1f / sqrt(hx * hx + hy * hy + hz * hz)
            hx *= hl; hy *= hl; hz *= hl
            val ndh = (nx * hx + ny * hy + nz * hz).coerceAtLeast(0f)
            val spec = if (gloss > 0f && ndh > 0f) gloss * (1.7f * exp(shine * ln(ndh)) + 0.2f * exp(10f * ln(ndh))) else 0f
            var dx = BACK_X + nx * 0.6f; var dy = BACK_Y + ny * 0.6f; var dz = BACK_Z + nz * 0.6f
            val dl = 1f / sqrt(dx * dx + dy * dy + dz * dz)
            dx *= dl; dy *= dl; dz *= dl
            val through = (-(vx * dx + vy * dy + vz * dz)).coerceAtLeast(0f)
            val rim = (1f - ndv) * (1f - ndv)
            val sss = subsurface * (0.9f * through * through * through + 0.22f * rim) * (0.25f + 0.75f * h.coerceIn(0f, 1f))
            val lit = 0.42f + 0.58f * diffuse
            ar = ar * lit + gr * sss + spec
            ag = ag * lit + gg * sss + spec
            ab = ab * lit + gb * sss + spec
            val fog = haze * 0.9f * zn * sqrt(zn)
            ar = mix(ar, br * 0.6f + 0.08f, fog)
            ag = mix(ag, bg * 0.6f + 0.08f, fog)
            ab = mix(ab, bb * 0.6f + 0.08f, fog)
            val alpha = 1f - haze * smooth(0.4f, 1f, zn)
            return argb(alpha, ar, ag, ab)
        }

        companion object {
            /** The front wall's top edge, the water's cut face: the front row's colour, a little in shade. */
            fun wallTop(front: Int, p: SpectrogramPalette): Int {
                fun ch(shift: Int, base: Float) = (((front ushr shift) and 0xFF) / 255f) * 0.7f + base * 0.5f * 0.3f
                return argb(1f, ch(16, p.base[0]), ch(8, p.base[1]), ch(0, p.base[2]))
            }

            /** The front wall's foot: the deep water's colour, never black. */
            fun wallFoot(p: SpectrogramPalette): Int = argb(1f, p.base[0] * 0.3f, p.base[1] * 0.3f, p.base[2] * 0.3f)

            private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
            private fun smooth(e0: Float, e1: Float, x: Float): Float {
                val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
                return t * t * (3f - 2f * t)
            }
        }
    }

    companion object {
        const val MAX_ROWS = 256
        private val FLOOR = FloatArray(MAX_ROWS)
        /** The feed's bins run log-spaced from 20 Hz to 20 kHz. */
        const val BIN_BOTTOM_HZ = 20f
        const val BIN_TOP_HZ = 20_000f
        /**
         * The floor lies this far under the reference, and a full peak
         * [HEADROOM_DB] under it. Measured on dense music through the short
         * FFT: half of all bands lie about 24 dB under the loudest and a tenth
         * within 9, so a wider range put nearly everything near the top.
         */
        const val RANGE_DB = 23f
        const val HEADROOM_DB = 2.5f
        /** dB an octave of the feed's tilt taken back, about 1 kHz. */
        const val TILT_BACK_DB_PER_OCTAVE = 2.2f
        const val PITCH_KNEE_HZ = 600f
        /** The share of the depth in front of the lowest pitch, sloping down to the floor at the edge. */
        const val APRON = 0.07f

        /** 0 at 0, 1 at 1, level at both ends: the apron's slope. */
        fun smoothStep(x: Float): Float {
            val t = x.coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
        /** The reference never falls under this, so silence is not raised into a landscape. */
        const val MIN_REFERENCE_DB = -78f
        const val REFERENCE_ATTACK_S = 0.12f
        const val REFERENCE_FALL_DB_S = 2f
        /** Past this far under the reference, it falls faster: [REFERENCE_FAR_RATE] dB/s more for each dB. */
        const val REFERENCE_NEAR_DB = 40f
        const val REFERENCE_FAR_RATE = 1f
        const val SILENT_DB = -200f
        /** World height of a full peak at peak height 1 (the field is 1 deep, about 2 wide). */
        const val HEIGHT_SCALE = 0.06f
        const val DISTANCE = 1.6f
        const val TARGET_Z = 0.5f
        /**
         * The front edge's place in the box, from its top: a little under
         * its bottom, so the water runs off the bottom of the picture and
         * no strip is left under it ("I need the floor to run to the
         * bottom", the owner, on a dark band under the water).
         */
        const val FRONT_EDGE = 1.03f
        /**
         * The share of the box's height the ground takes at a camera angle:
         * a third at the lowest, nearly all of it looking down. Fitting the
         * ground to the same share at every angle (as it once was) left the
         * angle nothing to show but the peaks' height.
         */
        fun groundShare(angleDeg: Float): Float =
            GROUND_SHARE_MOST * (1f - exp(-(angleDeg + GROUND_SHARE_LEAD) / GROUND_SHARE_TURN))
        const val GROUND_SHARE_MOST = 0.955f
        const val GROUND_SHARE_LEAD = 0.73f
        const val GROUND_SHARE_TURN = 13.8f
        /** The field at the lowest camera is under this many front widths wide. */
        const val MAX_EXTENT = 1.95f
        /** Ring columns kept out of the history: the live one, its copy, and one between them and the oldest. */
        const val GUARD = 3
        /** How far under the front row the wall's texture coordinates run. */
        const val WALL_ROWS = 6f
        /** Bent, how deep the inner edge's cut face is, in the field's units (twice the tallest peak as shipped). */
        const val FAN_WALL_DEPTH = 0.12f
        /** At the full half record, how much of the front edge's view its width takes. */
        const val FAN_WIDTH_FILL = 0.95f
        const val MAX_STEP_SECONDS = 0.1f
        /**
         * The ripples: two layers of noise, a broad and a fine one. Each its
         * cell's size (the field is 1 deep), its slope at full strength and
         * its drift in cells a second, along time and along pitch; they
         * drift across each other, as wind ripples do.
         */
        const val RIPPLE_CELL_A = 0.034f
        const val RIPPLE_SLOPE_A = 0.2f
        private val RIPPLE_DRIFT_A = floatArrayOf(0.55f, 0.3f)
        const val RIPPLE_CELL_B = 0.015f
        const val RIPPLE_SLOPE_B = 0.16f
        private val RIPPLE_DRIFT_B = floatArrayOf(-0.9f, 0.7f)
        /** The columns' count wraps here for the ripples; the lattice repeats every this many rows of cells. */
        const val RIPPLE_PERIOD_COLUMNS = 4096L
        const val RIPPLE_PERIOD_ROWS = 64.0

        /**
         * The key light: the way to a low sun behind the field and to its
         * left, so the peaks throw their shadows forward and to the right and
         * the light comes through them toward the camera.
         */
        val SUN = floatArrayOf(-0.585f, 0.375f, 0.719f)
        /** The lyric lamp: its height over the water and how far back it stands (the field ends at 1). */
        const val LAMP_Y = 0.24f
        const val LAMP_Z = 1.12f
        const val MIN_LAMP_HALF_WIDTH = 0.08f
        /** Steps of the walk toward the light that finds the shadows, by quality. */
        fun shadowSteps(quality: Int): Float = SHADOW_STEPS[quality.coerceIn(1, 4) - 1]
        private val SHADOW_STEPS = floatArrayOf(0f, 8f, 12f, 16f)

        /**
         * Motion blur, as the sigma in px of a blur along the scroll: what a
         * camera gets of a surface that moves while its shutter is open.
         * [amount] 1 is an exposure of [MAX_EXPOSURE_S]. The front edge
         * crosses the picture's [widthPx] in [secondsAcross]; the rows
         * behind it move less across the screen, so the whole picture takes
         * the middle's share ([MID_SPEED]): one blur for the layer, a little
         * short at the front and a little long at the back. A box that wide
         * is a Gaussian of 0.289 of its width.
         */
        fun motionBlurSigmaPx(amount: Float, widthPx: Float, secondsAcross: Float): Float {
            if (amount <= 0f || widthPx <= 0f || secondsAcross <= 0f) return 0f
            val smear = widthPx / secondsAcross * (amount.coerceAtMost(1f) * MAX_EXPOSURE_S) * MID_SPEED
            return min(smear * 0.2887f, MAX_BLUR_SIGMA_PX)
        }

        /** Android's blur is given a radius, and makes a sigma of 0.57735 of it plus a half. */
        fun blurRadiusFor(sigmaPx: Float): Float = max(0f, (sigmaPx - 0.5f) / 0.57735f)

        const val MAX_EXPOSURE_S = 1f / 24f
        const val MID_SPEED = 0.75f
        /** Under this the blur is not worth a layer of its own. */
        const val MIN_BLUR_SIGMA_PX = 0.75f
        const val MAX_BLUR_SIGMA_PX = 32f

        /** How far a row moves toward its level in [step] seconds with a time constant of [ms]; all the way at 0. */
        fun follow(step: Float, ms: Float): Float = if (ms <= 0.5f) 1f else 1f - exp(-step / (ms / 1000f))
        /** How much of what the pitch blur removed is put back. */
        const val DETAIL = 0.12f
        /** The share of the height the floor's ripple may take, and how far under the floor it is read from. */
        const val RIPPLE = 0.14f
        const val RIPPLE_DB = 36f
        /** Pitch blur, in rows of a 129-row grid, at smoothness 0 and what smoothness 1 adds. */
        const val BLUR_MIN = 0.7f
        const val BLUR_RANGE = 4f

        // Key light: above, toward the camera, a little to the left (unit vector).
        private const val KEY_X = -0.2998f
        private const val KEY_Y = 0.7995f
        private const val KEY_Z = -0.5197f
        // Toward the lamp behind the landscape.
        private const val BACK_X = 0.18f
        private const val BACK_Y = 0.32f
        private const val BACK_Z = 0.93f

        // By quality 1..4: the mesh's rows, texture rows per mesh row, columns
        // across the front edge, and texture columns per mesh column. Sized
        // for a phone 1440 px wide: at Medium a history column is under 4 px
        // at the front and a mesh column under 8. The first sizes were a
        // third of these and drew visible blocks there ("way too low
        // resolution", the owner, of the first build with the shader). The
        // most points one drawVertices call takes is 65,535: Ultra uses
        // about 57,000 at the lowest camera.
        private val MESH_ROWS = intArrayOf(49, 81, 97, 113)
        private val ROW_STRIDE = intArrayOf(2, 2, 2, 2)
        private val FRONT_COLUMNS = intArrayOf(256, 384, 512, 512)
        private val COL_STRIDE = intArrayOf(2, 2, 2, 2)

        fun frontColumnsFor(quality: Int): Int = FRONT_COLUMNS[quality.coerceIn(1, 4) - 1]

        /**
         * The fan for [bendDeg] (Bend) over a field [fieldHalfWidth] each side
         * of the middle, seen with [frontHalfWidth] of its front edge in view.
         * The angle spans the whole field, so at 180 its two ends lie on one
         * line at the front, the record's diameter, with the label between
         * them. Scaled to fit: its depth into the field's, and at the full
         * half record its width into the front edge's view too, eased in so
         * that a small bend is the straight sheet bent and not shrunk.
         */
        fun fanFor(bendDeg: Float, fieldHalfWidth: Float, frontHalfWidth: Float): Fan {
            if (bendDeg <= 0f || fieldHalfWidth <= 0f) return Fan.STRAIGHT
            val b = Math.toRadians(bendDeg.coerceAtMost(180f).toDouble()).toFloat()
            val k = b / (2f * fieldHalfWidth)
            val a = 1f / k
            val shift = a * (1f - cos(b / 2f))
            val depth = 1f + shift
            val wide = (a + 1f) * sin(b / 2f)
            val fitsWidth = (FAN_WIDTH_FILL * frontHalfWidth * depth / wide).coerceAtMost(1f)
            val t = b / Math.PI.toFloat()
            return Fan(k, (1f + (fitsWidth - 1f) * t * t) / depth, shift)
        }

        /**
         * The pitch at depth [t] (0 the front, 1 the back) between [minHz] and
         * [maxHz]: even in ln(1 + f / [PITCH_KNEE_HZ]) (about the mel scale),
         * which is near even in Hz under the knee and by the octave over it. A note's harmonics,
         * evenly spaced in Hz, then lie as evenly spaced bars across the
         * low and middle of the landscape, where by the octave alone they
         * crowd into thin lines toward the back.
         */
        fun rowHz(t: Float, minHz: Float, maxHz: Float): Float {
            val a = ln(1f + minHz / PITCH_KNEE_HZ)
            val b = ln(1f + maxHz / PITCH_KNEE_HZ)
            return PITCH_KNEE_HZ * (exp(a + (b - a) * t) - 1f)
        }

        /**
         * A level [t] (0 at the floor, 1 at a full peak) as a height: nearly
         * flat by the floor, so a noise floor is a ripple and not a field of
         * bumps, and levelling off at the top, so a loud note is a plateau.
         */
        fun heightOf(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            return x * x * (3f - 2f * x)
        }

        private fun argb(a: Float, r: Float, g: Float, b: Float): Int {
            fun ch(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            return (ch(a) shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
        }
    }
}
