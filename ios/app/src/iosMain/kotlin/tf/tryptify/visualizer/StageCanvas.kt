package tf.tryptify.visualizer

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.Volatile
import kotlin.concurrent.withLock
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.cinterop.autoreleasepool
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import tf.monochrome.android.visualizer.AMBIENT_KNEE
import tf.monochrome.android.visualizer.AmbientVisualizerSettings
import tf.monochrome.android.visualizer.ProjectMEngineRepository
import tf.monochrome.android.visualizer.VisualizerPacer
import tf.tryptify.android.IosHost
import tf.tryptify.android.onMain
import tf.tryptify.jvm.System
import tf.tryptify.jvm.Thread

// MilkDrop on iPhone. projectM draws with OpenGL, which has no view here that
// Compose could lay glass over; so it draws off screen, on a thread of its
// own, and Compose draws the picture like any other. The phone's two views
// (ProjectMRendererView, ProjectMOverlayView) are these two composables.

/** The visualizer alone, filling [modifier]. */
@Composable
internal fun StageCanvas(repository: ProjectMEngineRepository, isPlaying: Boolean, modifier: Modifier = Modifier) {
    val stage = rememberStage(repository, isPlaying)
    Canvas(modifier.onSizeChanged { stage.resize(it.width, it.height) }) {
        drawRect(Color.Black)
        val picture = stage.picture ?: return@Canvas
        drawIntoCanvas {
            it.nativeCanvas.drawImageRect(
                picture, Rect.makeWH(picture.width.toFloat(), picture.height.toFloat()), Rect.makeWH(size.width, size.height),
                SamplingMode.LINEAR, null, true,
            )
        }
    }
}

/** The visualizer blended over the blurred [cover]: the player's background. */
@Composable
internal fun AmbientStageCanvas(
    repository: ProjectMEngineRepository,
    settings: () -> AmbientVisualizerSettings,
    cover: Bitmap?,
    scrim: Color,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val stage = rememberStage(repository, isPlaying)
    val album = remember(cover) { cover?.takeUnless { it.isRecycled }?.let { Image.makeFromBitmap(it.asImageBitmap().asSkiaBitmap()) } }
    DisposableEffect(album) { onDispose { album?.close() } }
    val paint = remember { Paint() }
    Canvas(modifier.onSizeChanged { stage.resize(it.width, it.height) }) {
        // Until the first frame there is nothing to blend: the player's own backdrop shows.
        val picture = stage.picture ?: return@Canvas
        val now = settings()
        val shader = ambient(picture, album, now, scrim, size.width, size.height)
        paint.shader = shader
        drawIntoCanvas { it.nativeCanvas.drawRect(Rect.makeWH(size.width, size.height), paint) }
        paint.shader = null
        shader.close()
    }
}

@Composable
private fun rememberStage(repository: ProjectMEngineRepository, isPlaying: Boolean): Stage {
    val stage = remember(repository) { Stage(repository) }
    SideEffect { stage.play(isPlaying) }
    DisposableEffect(stage) {
        stage.start()
        onDispose { stage.stop() }
    }
    return stage
}

/** One visualizer's thread and the last picture it drew. The functions here are the main thread's. */
private class Stage(private val repository: ProjectMEngineRepository) {
    var picture: Image? by mutableStateOf(null)
        private set

    private val lock = ReentrantLock()
    private val wake = lock.newCondition()
    @Volatile
    private var running = false
    private var playing = false
    private var told = false
    private var asked = true
    private var width = 0
    private var height = 0
    private var thread: Thread? = null

    // Drawn already, and still in the frame on its way to the screen.
    private val old = ArrayDeque<Image>()

    fun play(isPlaying: Boolean) {
        // The engine outlives every view, and the last one may have left it paused.
        if (told && playing == isPlaying) return
        told = true
        repository.setPlaybackPaused(!isPlaying)
        change { playing = isPlaying }
    }

    /** In pixels of the screen; drawn at no more than [mostPixels], which a blurred warp does not show. */
    fun resize(screenWidth: Int, screenHeight: Int) {
        if (screenWidth <= 0 || screenHeight <= 0) return
        val scale = min(1.0, sqrt(mostPixels / (screenWidth.toDouble() * screenHeight)))
        change {
            width = (screenWidth * scale).roundToInt().coerceAtLeast(16)
            height = (screenHeight * scale).roundToInt().coerceAtLeast(16)
        }
    }

    fun start() {
        running = true
        repository.setRenderTrigger(this) { change { } }
        thread = Thread({ run() }, "ProjectMStage").also { it.start() }
    }

    fun stop() {
        repository.clearRenderTrigger(this)
        lock.withLock {
            running = false
            wake.signalAll()
        }
        thread = null
        told = false
        // Not waited for: the next stage's thread waits for this one instead (Turn).
        picture?.close()
        picture = null
        while (old.isNotEmpty()) old.removeFirst().close()
    }

    private inline fun change(what: () -> Unit) = lock.withLock {
        what()
        asked = true
        wake.signalAll()
    }

    // The picture the main thread has not taken yet. A newer one takes its
    // place: a page that holds the main thread is not owed sixty a second, of
    // four megabytes each.
    private var coming: Image? = null

    private fun show(next: Image) {
        lock.withLock { coming.also { coming = next } }?.let { return it.close() }
        onMain {
            val newest = lock.withLock { coming.also { coming = null } } ?: return@onMain
            if (!running) return@onMain newest.close()
            picture?.let { old.addLast(it) }
            picture = newest
            while (old.size > 2) old.removeFirst().close()
        }
    }

    /** Waits for something to draw. False when this stage is done. */
    private fun next(): Boolean = lock.withLock {
        while (running && (width == 0 || !(playing || asked))) wake.await()
        asked = false
        running
    }

    private fun run() = Turn.holding {
        val w: Int
        val h: Int
        if (!next()) return@holding
        lock.withLock { w = width; h = height }
        if (!Turn.mayDraw { running }) return@holding
        var nowW = w
        var nowH = h
        val stage = GlStage.create(nowW, nowH)
        if (stage == 0L) {
            Turn.drawn()
            Log.e(TAG, "no OpenGL for the visualizer: ${GlStage.lastError()}")
            return@holding
        }
        Log.i(TAG, "${GlStage.describe(stage)} at ${nowW}x$nowH")
        var attached = false
        try {
            repository.onSurfaceAttached(this, nowW, nowH)
            attached = true
            Turn.drawn()
            val pacer = VisualizerPacer()
            var pixels = ByteArray(nowW * nowH * 4)
            lock.withLock { asked = true }
            while (next()) {
                pace(pacer)
                if (!Turn.mayDraw { running }) break
                // A thread of ours has no pool of its own for what Apple's side hands out.
                try { autoreleasepool {
                    val (wantW, wantH) = lock.withLock { width to height }
                    if (wantW != nowW || wantH != nowH) {
                        if (GlStage.resize(stage, wantW, wantH)) {
                            nowW = wantW
                            nowH = wantH
                            pixels = ByteArray(nowW * nowH * 4)
                            repository.onSurfaceResized(nowW, nowH)
                        } else {
                            Log.w(TAG, "the visualizer keeps its size: ${GlStage.lastError()}")
                        }
                    }
                    val drew = repository.renderFrame(System.nanoTime(), requireFreshFrame = true)
                    if (drew && GlStage.readPixels(stage, pixels, nowW, nowH)) {
                        show(Image.makeRaster(ImageInfo(nowW, nowH, ColorType.RGBA_8888, ColorAlphaType.OPAQUE), pixels, nowW * 4))
                    }
                } } finally {
                    Turn.drawn()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "the visualizer stopped", e)
        } finally {
            // In front, as drawing is: taking the engine down is OpenGL's work
            // too, and a page can go while the app is behind.
            Turn.mayDraw { true }
            try {
                if (attached) runCatching { repository.onSurfaceDetached(this) }
                GlStage.destroy(stage)
            } finally {
                Turn.drawn()
            }
        }
    }

    private fun pace(pacer: VisualizerPacer) {
        val wait = pacer.waitNanos(System.nanoTime(), FRAMES)
        if (wait > 0) java.util.concurrent.locks.LockSupport.parkNanos(wait)
    }

    private companion object {
        const val TAG = "ProjectMStage"
        const val FRAMES = 60f
        /** A simulated iPhone has no graphics chip for OpenGL: every pixel is worked out by the Mac's processor. */
        val mostPixels: Double =
            if (platform.Foundation.NSProcessInfo.processInfo.environment["SIMULATOR_UDID"] != null) 20_000.0 else 1_000_000.0
    }
}

/**
 * Two rules for all stages. One at a time: the engine is one, and a stage
 * going away has to be out of it before the next begins. And none in the
 * background: iOS ends an app whose OpenGL draws there, so leaving the app
 * waits for the frame under way.
 */
private object Turn {
    private val turn = ReentrantLock()
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    @Volatile
    private var allowed = true
    private var drawing = false
    private var listening = false

    fun holding(block: () -> Unit) = turn.withLock {
        onMain(::listen)
        block()
    }

    private fun listen() {
        if (listening) return
        listening = true
        lock.withLock { allowed = IosHost.isForeground; changed.signalAll() }
        IosHost.onForeground { lock.withLock { allowed = true; changed.signalAll() } }
        IosHost.onBackground {
            lock.withLock {
                allowed = false
                var left = 1_000_000_000L
                while (drawing && left > 0) left = changed.awaitNanos(left)
            }
        }
    }

    /** Waits for the app to be in front. True: draw now, then say [drawn]. */
    inline fun mayDraw(crossinline still: () -> Boolean): Boolean = lock.withLock {
        while (!allowed && still()) changed.awaitNanos(250_000_000L)
        if (!still()) return@withLock false
        drawing = true
        true
    }

    fun drawn() = lock.withLock {
        drawing = false
        changed.signalAll()
    }
}

private val ambientEffect: RuntimeEffect by lazy { RuntimeEffect.makeForShader(AMBIENT) }

private fun ambient(
    fx: Image, album: Image?, settings: AmbientVisualizerSettings, scrim: Color, width: Float, height: Float,
): org.jetbrains.skia.Shader {
    val fxShader = fx.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
    val albumShader = album?.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
        ?: org.jetbrains.skia.Shader.makeColor(0xFF000000.toInt())
    val builder = RuntimeShaderBuilder(ambientEffect)
    builder.child("uFx", fxShader)
    builder.child("uAlbum", albumShader)
    builder.uniform("uSize", width, height)
    builder.uniform("uFxSize", fx.width.toFloat(), fx.height.toFloat())
    builder.uniform("uAlbumSize", (album?.width ?: 1).toFloat(), (album?.height ?: 1).toFloat())
    builder.uniform("uScrimTone", scrim.red, scrim.green, scrim.blue)
    builder.uniform("uOpacity", settings.opacity)
    builder.uniform("uBlackPoint", settings.blackPoint)
    builder.uniform("uKnee", AMBIENT_KNEE)
    builder.uniform("uBlend", settings.blend.ordinal.toFloat())
    return builder.makeShader().also {
        builder.close()
        fxShader.close()
        albumShader.close()
    }
}

/**
 * AMBIENT_FRAGMENT_SHADER (visualizer/AmbientVisualizer.kt) in Skia's own
 * shading language. Both pictures start at the top here, so nothing is
 * flipped. The two are kept in step by hand.
 */
private const val AMBIENT = """
uniform shader uFx;
uniform shader uAlbum;
uniform float2 uSize;
uniform float2 uFxSize;
uniform float2 uAlbumSize;
uniform float3 uScrimTone;
uniform float uOpacity;
uniform float uBlackPoint;
uniform float uKnee;
uniform float uBlend;

float3 albumBackdrop(float2 uv) {
    float3 art = float3(uAlbum.eval(uv * uAlbumSize).rgb);
    float y = clamp(uv.y, 0.0, 1.0);
    float top = 1.0 - smoothstep(0.0, 0.5, y);
    float bot = smoothstep(0.5, 1.0, y);
    float mid = 1.0 - top - bot;
    float keep = 0.42 * top + 0.48 * mid + 0.28 * bot;
    return art * keep + uScrimTone * (0.52 * mid);
}

float ambientAlpha(float3 c) {
    float peak = max(c.r, max(c.g, c.b));
    float lum = dot(c, float3(0.2126, 0.7152, 0.0722));
    float ramp = smoothstep(uBlackPoint, uBlackPoint + uKnee, max(peak * 0.8, lum));
    return clamp(pow(ramp, 0.8) * uOpacity, 0.0, 1.0);
}

float3 softLight(float3 bg, float3 fx) {
    float3 d = mix(sqrt(bg), ((16.0 * bg - 12.0) * bg + 4.0) * bg, step(bg, float3(0.25)));
    float3 lo = bg - (1.0 - 2.0 * fx) * bg * (1.0 - bg);
    float3 hi = bg + (2.0 * fx - 1.0) * (d - bg);
    return mix(hi, lo, step(fx, float3(0.5)));
}

float3 blended(float3 bg, float3 fx) {
    if (uBlend > 2.5) return softLight(bg, fx);
    if (uBlend > 1.5) return min(float3(1.0), bg + fx);
    if (uBlend > 0.5) return 1.0 - (1.0 - bg) * (1.0 - fx);
    return fx;
}

half4 main(float2 at) {
    float2 uv = at / uSize;
    float3 fx = float3(uFx.eval(uv * uFxSize).rgb);
    float3 bg = albumBackdrop(uv);
    float a = ambientAlpha(fx);
    return half4(half3(mix(bg, blended(bg, fx), a)), 1.0);
}
"""
