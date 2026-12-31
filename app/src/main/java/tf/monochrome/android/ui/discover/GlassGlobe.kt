package tf.monochrome.android.ui.discover

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.PixelFormat
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import tf.monochrome.android.domain.model.GlobeFxSettings
import tf.monochrome.android.domain.model.WorldRadioData

/** Everything a picture of the globe depends on. Colours are red, green, blue, 0 to 1. */
internal data class GlassScene(
    val camera: GlobeCamera,
    val width: Int,
    val height: Int,
    val accent: Triple<Float, Float, Float>,
    val base: Triple<Float, Float, Float>,
    val ink: Triple<Float, Float, Float>,
    val light: Boolean,
    val fx: GlobeFxSettings,
    /** The picked city's place in the dataset, or -1. */
    val picked: Int,
)

/** One finished picture, and the scene it shows: names are placed by that, or they would swim. */
internal class GlassFrame(
    val bitmap: Bitmap,
    val scene: GlassScene,
    /** How much of the bitmap was drawn, from its bottom left corner. */
    val usedWidth: Int,
    val usedHeight: Int,
)

/**
 * What each picture on its way shows, by the time it is stamped with.
 *
 * They used to be told apart by order, one note a picture. The two fell a
 * picture out of step on the owner's phone (2026-12-31), and one drawn at 80%
 * was shown as a whole one: the globe jumped into the corner and back each
 * time it began to move.
 */
internal class PictureNotes<T> {
    private val notes = ArrayDeque<Pair<Long, T>>()
    val size: Int get() = notes.size

    fun add(time: Long, note: T) = notes.addLast(time to note)

    /** The note of the picture stamped [time], or null; it and every older one are done with. */
    fun take(time: Long): T? {
        var found: T? = null
        while (notes.isNotEmpty() && notes.first().first <= time) {
            val (at, note) = notes.removeFirst()
            if (at == time) found = note
        }
        return found
    }

    /** The newest note, for a phone that does not keep the stamps. */
    fun takeLast(): T? = notes.lastOrNull()?.second.also { notes.clear() }

    fun clear() = notes.clear()
}

/** The radius the land's top is at: a slab of the same depth on screen however close the camera is. */
internal fun glassTop(zoom: Float): Float = 1f + 0.02f / max(1f, zoom / 2f)

/**
 * The radio globe in 3D: the continents as slabs of frosted glass on a glass
 * ball, drawn by the GPU and handed to Compose as a picture.
 *
 * A picture, and not a GLSurfaceView or TextureView, because the page's panels
 * are glass and haze can only frost what the window itself draws (the reason
 * the galaxy is drawn on canvases). The GPU draws into an [ImageReader]'s
 * buffers, and each is wrapped as a hardware bitmap: nothing is copied.
 *
 * It draws when it is asked to and not otherwise, so a still globe costs
 * nothing. A phone that cannot keep up draws fewer pixels while the globe
 * moves, and all of them once it rests.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal class GlassGlobe(private val data: WorldRadioData) {

    /** The newest picture, for the page to draw; null until there is one. */
    var frame by mutableStateOf<GlassFrame?>(null)
        private set

    /** This phone cannot draw it: the page goes back to the flat globe. */
    var failed by mutableStateOf(false)
        private set

    private val thread = HandlerThread("GlassGlobe").apply { start() }
    private val gl = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val wanted = AtomicReference<GlassScene?>()

    // On the main thread: the pictures still held, oldest first.
    private val shown = ArrayDeque<Pair<Image, Bitmap>>()
    private var released = false

    // On the GL thread.
    private val egl = Egl()
    private var painter: GlassPainter? = null
    private var reader: ImageReader? = null
    private val drawn = PictureNotes<GlassFrameInfo>()
    private var stamp = 0L
    private var share = 1f
    private var slowInARow = 0

    /** Whether pictures come back with the stamps they were given. Without them all are drawn whole. */
    private var stamped = true
    private var stopped = false

    /** Pictures drawn that the main thread has yet to take: past two, the next one waits. */
    private var onTheWay = 0

    private class GlassFrameInfo(val scene: GlassScene, val width: Int, val height: Int)

    init {
        gl.post {
            guarded {
                check(egl.open()) { "no OpenGL ES 3 context" }
                painter = GlassPainter(meshOf(data), data)
            }
        }
    }

    /** Asks for a picture of [scene]. Only the newest asked for is drawn. */
    fun show(scene: GlassScene) {
        if (scene.width <= 0 || scene.height <= 0 || released) return
        if (wanted.getAndSet(scene) == null) gl.post { guarded { drawWanted() } }
    }

    /** Lets everything go. The globe is not used again. */
    fun release() {
        released = true
        frame = null
        gl.removeCallbacksAndMessages(null)
        gl.post {
            stop()
            // Anything already on its way to the main thread lands before this.
            main.post { shown.forEach { (image, _) -> image.close() }; shown.clear() }
            thread.quitSafely()
        }
    }

    private inline fun guarded(work: () -> Unit) {
        if (stopped) return
        try {
            work()
        } catch (e: Exception) {
            Log.e(TAG, "glass globe not drawn, back to the flat one: ${e.message}")
            stop()
            main.post { failed = true; frame = null }
        }
    }

    private fun stop() {
        if (stopped) return
        stopped = true
        reader?.setOnImageAvailableListener(null, null)
        egl.close()
        reader?.close()
        reader = null
        painter = null
    }

    private fun drawWanted() {
        // Left where it is; a picture being taken comes back here for it.
        if (onTheWay >= 2) return
        val scene = wanted.getAndSet(null) ?: return
        gl.removeCallbacks(settle)
        val took = draw(scene, share)
        // Slower than a 60 Hz frame leaves room for, and fewer pixels are drawn
        // while it moves; the next rest puts them all back.
        // The first few after a rest are slow on any phone, while its GPU wakes.
        slowInARow = if (took > SLOW_MS) slowInARow + 1 else 0
        if (slowInARow >= 4) {
            share = max(0.5f, share * 0.8f)
            slowInARow = 0
        } else if (took < SLOW_MS / 3) {
            share = min(1f, share * 1.05f)
        }
        if (!stamped) share = 1f
        resting = scene
        if (share < 1f) gl.postDelayed(settle, SETTLE_MS)
    }

    private var resting: GlassScene? = null
    private val settle: Runnable = object : Runnable {
        override fun run() = guarded {
            if (onTheWay >= 2) gl.postDelayed(this, SETTLE_MS) else resting?.let { draw(it, 1f) }
        }
    }

    /** Draws [scene] over [part] of each side of the buffer. Returns how long the GPU took, ms. */
    private fun draw(scene: GlassScene, part: Float): Float {
        val fit = min(1f, MAX_SHORT_SIDE.toFloat() / min(scene.width, scene.height))
        val width = (scene.width * fit).roundToInt()
        val height = (scene.height * fit).roundToInt()
        surfaceOf(width, height)
        val w = max(1, (width * part).roundToInt())
        val h = max(1, (height * part).roundToInt())
        val began = System.nanoTime()
        checkNotNull(painter).draw(scene, w, h)
        // The buffer is read by another context, which on older Androids waits for nothing.
        GLES30.glFinish()
        val took = (System.nanoTime() - began) / 1e6f
        val error = GLES30.glGetError()
        check(error == GLES30.GL_NO_ERROR) { "GL error 0x${error.toString(16)}" }
        stamp = max(stamp + 1, System.nanoTime())
        egl.stamp(stamp)
        drawn.add(stamp, GlassFrameInfo(scene, w, h))
        onTheWay++
        check(egl.swap()) { "the picture was not taken: 0x${EGL14.eglGetError().toString(16)}" }
        return took
    }

    private fun surfaceOf(width: Int, height: Int) {
        val old = reader
        if (old != null && old.width == width && old.height == height) return
        val next = ImageReader.newInstance(
            width, height, PixelFormat.RGBA_8888, HELD + 3,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT,
        )
        check(egl.drawInto(next.surface)) { "no surface: 0x${EGL14.eglGetError().toString(16)}" }
        reader = next
        onTheWay -= drawn.size
        drawn.clear()
        next.setOnImageAvailableListener({ guarded { take(it) } }, gl)
        if (old != null) {
            old.setOnImageAvailableListener(null, null)
            // Its pictures may still be on screen: closed once newer ones have replaced them.
            main.postDelayed({ old.close() }, OLD_READER_MS)
        }
    }

    private fun take(from: ImageReader) {
        if (from !== reader) return
        // The newest there is: any it passes over would only be shown late.
        val image = from.acquireLatestImage() ?: return
        val before = drawn.size
        val info = drawn.take(image.timestamp) ?: run {
            if (stamped) Log.w(TAG, "glass globe: pictures lose their stamps, drawing them all whole")
            stamped = false
            share = 1f
            // One drawn smaller cannot be told from a whole one here, so it is not shown.
            drawn.takeLast()?.takeIf { it.width == from.width && it.height == from.height }
        }
        // Those passed over are done with; this one is until the main thread has it.
        onTheWay -= before - drawn.size - 1
        val buffer = image.hardwareBuffer
        if (info == null || buffer == null) {
            image.close()
            onTheWay--
            drawWanted()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) image.fence.use { if (it.isValid) it.awaitForever() }
        val bitmap = Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB))
        buffer.close()
        if (bitmap == null) {
            image.close()
            error("the picture cannot be wrapped")
        }
        main.post {
            if (released) {
                image.close()
                return@post
            }
            gl.post { guarded { onTheWay--; drawWanted() } }
            frame = GlassFrame(bitmap, info.scene, info.width, info.height)
            shown.addLast(image to bitmap)
            // The screen may still be reading the last ones.
            while (shown.size > HELD) shown.removeFirst().first.close()
        }
    }

    companion object {
        private const val TAG = "GalaxyFx"
        private const val SLOW_MS = 11f
        private const val SETTLE_MS = 140L
        private const val OLD_READER_MS = 500L

        /** Pictures kept out of the GPU's hands: the one showing and the two before it. */
        private const val HELD = 3

        /** The most pixels the short side is drawn with; the names over it stay the screen's own. */
        private const val MAX_SHORT_SIDE = 1080

        fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        // The page is a tab: coming back to it should not cut the world up again.
        @Volatile private var known: java.lang.ref.SoftReference<Pair<WorldRadioData, GlobeMesh>>? = null

        private fun meshOf(data: WorldRadioData): GlobeMesh {
            known?.get()?.let { (of, mesh) -> if (of === data) return mesh }
            return GlobeMesh.build(data).also { known = java.lang.ref.SoftReference(data to it) }
        }
    }
}

/** A GL ES 3 context that draws into one surface at a time. GL thread only. */
private class Egl {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var config: EGLConfig? = null

    fun open(): Boolean {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) return false
        config = choose(4) ?: choose(0) ?: return false
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        if (context == EGL14.EGL_NO_CONTEXT) return false
        // Something to be current on until the first picture's size is known.
        surface = EGL14.eglCreatePbufferSurface(
            display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        return surface != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, surface, surface, context)
    }

    private fun choose(samples: Int): EGLConfig? {
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL14.EGL_SAMPLES, samples,
            EGL14.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        return if (EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, count, 0) && count[0] > 0) found[0] else null
    }

    fun drawInto(target: android.view.Surface): Boolean {
        val next = EGL14.eglCreateWindowSurface(display, config, target, intArrayOf(EGL14.EGL_NONE), 0)
        if (next == null || next == EGL14.EGL_NO_SURFACE) return false
        val old = surface
        surface = next
        val current = EGL14.eglMakeCurrent(display, next, next, context)
        if (old != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, old)
        return current
    }

    /** Marks the next picture swapped; it comes out of the reader as its timestamp. */
    fun stamp(time: Long): Boolean = EGLExt.eglPresentationTimeANDROID(display, surface, time)

    fun swap(): Boolean = EGL14.eglSwapBuffers(display, surface)

    // Not eglTerminate: the display is the process's, and MilkDrop's context lives on it too.
    fun close() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        surface = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        display = EGL14.EGL_NO_DISPLAY
        EGL14.eglReleaseThread()
    }
}

/** The globe's meshes, textures and programs. The context's end frees them all. */
private class GlassPainter(mesh: GlobeMesh, data: WorldRadioData) {

    private class Program(vertex: String, fragment: String) {
        val id: Int = GLES30.glCreateProgram()
        private val places = HashMap<String, Int>()

        init {
            for ((kind, source) in listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment)) {
                val shader = GLES30.glCreateShader(kind)
                GLES30.glShaderSource(shader, source)
                GLES30.glCompileShader(shader)
                val ok = IntArray(1)
                GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
                check(ok[0] != 0) { "shader: ${GLES30.glGetShaderInfoLog(shader)}" }
                GLES30.glAttachShader(id, shader)
                GLES30.glDeleteShader(shader)
            }
            GLES30.glLinkProgram(id)
            val ok = IntArray(1)
            GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "program: ${GLES30.glGetProgramInfoLog(id)}" }
        }

        /** Where a uniform is; -1, which GL ignores, for one this program has no use for. */
        operator fun get(name: String): Int = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
    }

    /** Attributes of one buffer: place, floats, and how far apart in floats; [each] for one an instance. */
    private class Attribute(val at: Int, val size: Int, val stride: Int, val offset: Int, val each: Boolean)

    private class Shape(val vao: Int, val vertices: Int, val instances: Int)

    private val ball = Program(GlassGlobeShaders.BALL_VERTEX, GlassGlobeShaders.BALL_FRAGMENT)
    private val land = Program(GlassGlobeShaders.LAND_VERTEX, GlassGlobeShaders.LAND_FRAGMENT)
    private val wall = Program(GlassGlobeShaders.WALL_VERTEX, GlassGlobeShaders.WALL_FRAGMENT)
    private val line = Program(GlassGlobeShaders.LINE_VERTEX, GlassGlobeShaders.LINE_FRAGMENT)
    private val city = Program(GlassGlobeShaders.CITY_VERTEX, GlassGlobeShaders.CITY_FRAGMENT)

    private val square = bufferOf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val ballShape = shape(4, 0, square to listOf(Attribute(0, 2, 2, 0, false)))
    private val landShape = shape(mesh.land.size / 3, 0, bufferOf(mesh.land) to listOf(Attribute(0, 3, 3, 0, false)))
    private val wallShape = shape(mesh.walls.size / 4, 0, bufferOf(mesh.walls) to listOf(Attribute(0, 4, 4, 0, false)))
    private val coastShape = lines(mesh.coast)
    private val borderShape = lines(mesh.borders)
    private val cityShape = shape(
        4, mesh.cities.size / 4,
        square to listOf(Attribute(0, 2, 2, 0, false)),
        bufferOf(mesh.cities) to listOf(Attribute(1, 4, 4, 0, true)),
    )

    init {
        // Bytes a row of any width.
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        texture(0, MASK_W, MASK_H, landMask(data), mips = true)
        texture(1, GlobeMesh.GLOW_W, GlobeMesh.GLOW_H, ByteBuffer.wrap(mesh.glow), mips = false)
    }

    fun draw(scene: GlassScene, width: Int, height: Int) {
        val radius = globeRadius(scene.width.toFloat(), scene.height.toFloat(), scene.camera.zoom)
        // From here on in the picture's own pixels, which may be fewer than the screen's.
        val scale = width.toFloat() / scene.width
        val turn = GlobeLandClip.Turn(scene.camera.yaw, scene.camera.pitch).matrix()
        val fx = scene.fx

        fun use(p: Program) {
            GLES30.glUseProgram(p.id)
            GLES30.glUniformMatrix3fv(p["uRot"], 1, false, turn, 0)
            GLES30.glUniform2f(p["uHalf"], scene.width / 2f / radius, scene.height / 2f / radius)
            GLES30.glUniform1f(p["uPx"], 1f / (radius * scale))
            GLES30.glUniform1f(p["uTop"], glassTop(scene.camera.zoom))
            scene.accent.let { (r, g, b) -> GLES30.glUniform3f(p["uAcc"], r, g, b) }
            scene.base.let { (r, g, b) -> GLES30.glUniform3f(p["uBase"], r, g, b) }
            scene.ink.let { (r, g, b) -> GLES30.glUniform3f(p["uInk"], r, g, b) }
            GLES30.glUniform1f(p["uLight"], if (scene.light) 1f else 0f)
            GLES30.glUniform1i(p["uMask"], 0)
            GLES30.glUniform1i(p["uCities"], 1)
            GLES30.glUniform1f(p["uBlur"], fx.blur)
            GLES30.glUniform1f(p["uLand"], fx.landFill)
            GLES30.glUniform1f(p["uLit"], fx.illumination)
            GLES30.glUniform1f(p["uGlow"], fx.glowBrightness)
            GLES30.glUniform1f(p["uGlowWidth"], fx.glowWidth)
            GLES30.glUniform1i(p["uTaps"], if (fx.blur < 0.02f) 4 else 12)
        }

        GLES30.glViewport(0, 0, width, height)
        GLES30.glDepthMask(true)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        // The slabs first and the ball behind them, so no pixel of glass is worked out twice.
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        if (fx.landFill > 0.01f) {
            use(land)
            paint(landShape, GLES30.GL_TRIANGLES)
        }
        use(ball)
        paint(ballShape, GLES30.GL_TRIANGLE_STRIP)

        // Colours come out of every shader already multiplied by their alpha.
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        if (fx.landFill > 0.01f) {
            use(wall)
            paint(wallShape, GLES30.GL_TRIANGLES)
        }
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)

        // The app's own ink on a light page and white on a dark one, moved toward the accent.
        val (ir, ig, ib) = scene.ink
        val (ar, ag, ab) = scene.accent
        val lit = fx.illumination
        fun stroke(shape: Shape, half: Float, alpha: Float, soft: Boolean, toAccent: Float) {
            use(line)
            GLES30.glUniform1f(line["uWidth"], half * scale)
            GLES30.glUniform1f(line["uSoft"], if (soft) 1f else 0f)
            GLES30.glUniform4f(
                line["uColour"], ir + (ar - ir) * toAccent, ig + (ag - ig) * toAccent, ib + (ab - ib) * toAccent, alpha,
            )
            paint(shape, GLES30.GL_TRIANGLE_STRIP)
        }
        if (fx.glowing) stroke(coastShape, 1.6f * fx.glowWidth, fx.glowBrightness * 0.45f, true, 1f)
        stroke(borderShape, 0.9f, (0.2f + 0.02f * scene.camera.zoom).coerceIn(0.2f, 0.5f), false, lit * 0.6f)
        stroke(coastShape, 1.1f, 0.85f, false, lit)

        use(city)
        GLES30.glUniform1f(city["uCloseness"], cityCloseness(scene.camera.zoom) * scale)
        GLES30.glUniform1i(city["uPicked"], scene.picked)
        paint(cityShape, GLES30.GL_TRIANGLE_STRIP)
        GLES30.glBindVertexArray(0)
    }

    private fun paint(shape: Shape, mode: Int) {
        if (shape.vertices == 0) return
        GLES30.glBindVertexArray(shape.vao)
        if (shape.instances > 0) GLES30.glDrawArraysInstanced(mode, 0, shape.vertices, shape.instances)
        else GLES30.glDrawArrays(mode, 0, shape.vertices)
    }

    private fun lines(ends: FloatArray) = shape(
        4, ends.size / 6,
        square to listOf(Attribute(0, 2, 2, 0, false)),
        bufferOf(ends) to listOf(Attribute(1, 3, 6, 0, true), Attribute(2, 3, 6, 3, true)),
    )

    private fun shape(vertices: Int, instances: Int, vararg buffers: Pair<Int, List<Attribute>>): Shape {
        val vao = IntArray(1)
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glBindVertexArray(vao[0])
        for ((buffer, attributes) in buffers) {
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
            for (a in attributes) {
                GLES30.glEnableVertexAttribArray(a.at)
                GLES30.glVertexAttribPointer(a.at, a.size, GLES30.GL_FLOAT, false, a.stride * 4, a.offset * 4)
                if (a.each) GLES30.glVertexAttribDivisor(a.at, 1)
            }
        }
        GLES30.glBindVertexArray(0)
        return Shape(vao[0], vertices, instances)
    }

    private fun bufferOf(values: FloatArray): Int {
        val id = IntArray(1)
        GLES30.glGenBuffers(1, id, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, id[0])
        val floats = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values)
        floats.position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, values.size * 4, floats, GLES30.GL_STATIC_DRAW)
        return id[0]
    }

    /** Longitude and latitude laid flat, one byte a pixel, left bound to [unit] for good. */
    private fun texture(unit: Int, width: Int, height: Int, pixels: Buffer, mips: Boolean) {
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, width, height, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, pixels,
        )
        if (mips) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        fun set(what: Int, to: Int) = GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, what, to)
        set(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        set(GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        set(GLES30.GL_TEXTURE_MIN_FILTER, if (mips) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR)
        set(GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    }

    /** The land, white on nothing: what shows, blurred, through the ball. */
    private fun landMask(data: WorldRadioData): Buffer {
        val scale = (data.scale.takeIf { it > 0 } ?: 100).toFloat()
        val path = android.graphics.Path().apply { fillType = android.graphics.Path.FillType.EVEN_ODD }
        for (ring in data.land) {
            for (i in 0 until ring.size / 2) {
                val x = (ring[i * 2] / scale / 360f + 0.5f) * MASK_W
                val y = (0.5f - ring[i * 2 + 1] / scale / 180f) * MASK_H
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
        val bitmap = Bitmap.createBitmap(MASK_W, MASK_H, Bitmap.Config.ALPHA_8)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        android.graphics.Canvas(bitmap).drawPath(path, paint)
        check(bitmap.rowBytes == MASK_W) { "mask rows are ${bitmap.rowBytes} bytes" }
        val pixels = ByteBuffer.allocateDirect(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(pixels)
        bitmap.recycle()
        pixels.position(0)
        return pixels
    }

    private companion object {
        const val MASK_W = 2048
        const val MASK_H = 1024
    }
}

/** How much bigger the cities' dots are drawn at [zoom]; see `cityDotRadius`, which uses it too. */
internal fun cityCloseness(zoom: Float): Float = (0.7f + 0.35f * ln(1f + zoom)).coerceIn(0.75f, 2.4f)
