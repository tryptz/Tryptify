package tf.monochrome.android.visualizer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.TextureView
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The ambient MilkDrop layer: projectM composited over the blurred album
 * artwork, drawn as the player's background — under every player element,
 * which is why it must be a [TextureView] and not a [android.view.SurfaceView].
 *
 * ## Why this is a TextureView and the hero visualizer is not
 *
 * The hero's GLSurfaceView is a SurfaceView: SurfaceFlinger composites it
 * either behind the window (hole-punched — hidden here by the theme's opaque
 * window background) or on top of the entire window. A TextureView is an
 * ordinary view: its content sits exactly where the view sits in the z-order,
 * which is what "visualizer over the backdrop, under the controls" needs.
 * It costs an extra copy per frame and it does not get GLSurfaceView's render
 * thread for free, which is what the rest of this file manages.
 *
 * ## One engine, one surface, one thread — the lifecycle rules
 *
 * `ProjectMEngineRepository` refcounts attachments, re-initializes the native
 * engine on every attach (the engine is EGL-context-coupled), and keeps ONE
 * render-trigger slot. The rules that keep this view from fighting the hero:
 *
 *  1. The render trigger is registered in [onAttachedToWindow] and cleared in
 *     [onDetachedFromWindow], keyed by `this` — the same discipline as
 *     `ProjectMRendererView`, never inside start/stop where teardown races
 *     used to clobber the other view's registration.
 *  2. Exactly one render thread per view, guaranteed by an atomic flag: a new
 *     thread is refused while the previous one is still draining (a join
 *     timeout used to let two threads attach the engine under two contexts).
 *  3. `onSurfaceDetached` runs exactly once per attach, in the thread's
 *     finally, so the repository's count can never leak upward.
 *  4. The ambient view is only ever composed while the hero is not
 *     (the route gates it on view mode) — the two share the engine slot.
 *
 * ## The `update*` methods are diff-aware
 *
 * Compose calls the AndroidView `update` block on every recomposition of the
 * player — album-color crossfades tick many times a second. Re-uploading the
 * album texture and re-requesting frames at that rate is churn with nothing
 * to show for it, so every setter compares against the last applied value
 * and returns early when nothing changed.
 */
@Suppress("ViewConstructor") // Programmatic-only view; needs the repository.
class ProjectMOverlayView(
    context: Context,
    private val repository: ProjectMEngineRepository,
) : TextureView(context) {

    @Volatile private var renderThread: RenderThread? = null

    // Set when a RenderThread enters run() and cleared in its finally. While
    // true, startRenderer refuses to spawn a second thread: the old one is
    // still draining (its join timed out), and a second onSurfaceAttached
    // would re-initialize the engine under the new thread's context while the
    // old one kept rendering into it — garbage, then a crash.
    private val threadAlive = AtomicBoolean(false)

    private val pass = AmbientCompositePass()

    @Volatile private var settings = AmbientVisualizerSettings()

    // A music link's values for this frame, NaN for the setting as saved.
    @Volatile private var liveOpacity = Float.NaN
    @Volatile private var liveBlackPoint = Float.NaN
    @Volatile private var scrimTone = floatArrayOf(0f, 0f, 0f)
    @Volatile private var playing = true
    // Whether this view has told the engine yet. The engine outlives every
    // view: leaving the player told it "paused" through the view that went,
    // and a new view starting out "playing" skipped telling it otherwise, so
    // coming back to the player left the engine paused (seen on device).
    private var playbackSent = false
    private var lastAlbum: Bitmap? = null
    private var resolution = VISUALIZER_RESOLUTION_NATIVE

    init {
        // The composite writes an opaque frame — it *is* the background, not a
        // pane over one — so there is nothing for the compositor to blend.
        isOpaque = true
        surfaceTextureListener = object : SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surface: SurfaceTexture,
                width: Int,
                height: Int,
            ) {
                val size = sizeBuffers(surface, width, height)
                startRenderer(surface, size.width, size.height)
            }

            override fun onSurfaceTextureSizeChanged(
                surface: SurfaceTexture,
                width: Int,
                height: Int,
            ) {
                val size = sizeBuffers(surface, width, height)
                renderThread?.resize(size.width, size.height)
                applyFrameRateHint()
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                stopRenderer()
                // True: the thread has joined, so the SurfaceTexture is ours to
                // hand back and the platform may release it.
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                renderThread?.textureUpdated()
            }
        }
    }

    fun updatePlayback(isPlaying: Boolean) {
        if (playbackSent && isPlaying == playing) return
        playbackSent = true
        playing = isPlaying
        renderThread?.resetSample()
        repository.setPlaybackPaused(!isPlaying)
        // A paused visualizer still has to draw once, or the last frame it
        // produced stays on screen without the composite over it.
        renderThread?.requestRender()
        applyFrameRateHint()
    }

    /** The Resolution setting, in percent of the phone's own pixels. */
    fun updateResolution(percent: Int) {
        if (percent == resolution) return
        resolution = percent
        // None yet: the listener sizes the surface when it comes.
        val surface = surfaceTexture ?: return
        val buffers = sizeBuffers(surface, width, height)
        renderThread?.resize(buffers.width, buffers.height)
    }

    /**
     * Gives [surface]'s buffers the size the setting asks for, and says which.
     * TextureView makes them the view's size just before it calls the listener,
     * so this has to follow every one of those calls. It stretches whatever the
     * buffers hold over the view. The cover is drawn at this size too, which
     * does not show: it is a blur.
     */
    private fun sizeBuffers(surface: SurfaceTexture, viewWidth: Int, viewHeight: Int): VisualizerRenderSize {
        val size = visualizerRenderSize(viewWidth, viewHeight, resolution)
        if (size.width > 0 && size.height > 0) surface.setDefaultBufferSize(size.width, size.height)
        return size
    }

    fun updateSettings(next: AmbientVisualizerSettings) {
        if (next == settings) return
        settings = next
        renderThread?.requestRender()
    }

    /**
     * The opacity and black point a music link has them at this frame (0–1
     * each, as [AmbientVisualizerSettings.opacity] and `blackPoint` read), or
     * NaN for the saved settings. Drawn on the next frame, paused or not.
     */
    fun updateLive(opacity: Float, blackPoint: Float) {
        if (same(opacity, liveOpacity) && same(blackPoint, liveBlackPoint)) return
        liveOpacity = opacity
        liveBlackPoint = blackPoint
        renderThread?.requestRender()
    }

    // NaN is "none", and NaN == NaN is false.
    private fun same(a: Float, b: Float) = a == b || (a.isNaN() && b.isNaN())

    /** The mid-screen scrim colour, matching `PlayerBlurredArtBackground`. */
    fun updateScrimTone(red: Float, green: Float, blue: Float) {
        val current = scrimTone
        if (current[0] == red && current[1] == green && current[2] == blue) return
        scrimTone = floatArrayOf(red, green, blue)
        renderThread?.requestRender()
    }

    fun updateAlbum(bitmap: Bitmap?) {
        // Identity, not equality: a new track decodes a new Bitmap instance,
        // and a recomposition re-presenting the same instance must not reset
        // the upload state.
        if (bitmap === lastAlbum) return
        lastAlbum = bitmap
        pass.setAlbum(bitmap)
        renderThread?.requestRender()
    }

    private fun startRenderer(surface: SurfaceTexture, width: Int, height: Int) {
        if (renderThread != null) return
        if (!threadAlive.compareAndSet(false, true)) {
            // The previous thread missed its join deadline but is on its way
            // out (its finally clears this flag and detaches the engine).
            // Starting a second one now would attach the engine twice.
            Log.e(TAG, "previous ambient render thread still exiting — " +
                "refusing to start a second renderer")
            return
        }
        renderThread = RenderThread(surface, width, height).also { it.start() }
        applyFrameRateHint()
    }

    private fun stopRenderer() {
        val thread = renderThread ?: return
        applyFrameRateHint(active = false)
        renderThread = null
        thread.finish()
        // Joined rather than left to die: the GL teardown and the repository
        // detach both happen on that thread, and returning true from
        // onSurfaceTextureDestroyed promises the surface is no longer in use.
        runCatching { thread.join(JOIN_TIMEOUT_MS) }
        if (thread.isAlive) {
            // Not fatal: the thread's finally still clears threadAlive and
            // detaches the engine exactly once — but nothing new may start
            // until it does, which startRenderer enforces.
            Log.e(TAG, "ambient render thread did not exit within " +
                "${JOIN_TIMEOUT_MS}ms; new renderers blocked until it does")
        }
    }

    private var visibleToUser = false

    /** The display this is on, for the GL thread to read its rate from. */
    @Volatile private var screen: Display? = null

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visibleToUser = isVisible
        applyFrameRateHint()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        screen = display
        // Lets the engine ask for a frame while paused (preset changes need a
        // frame to land on). Keyed by `this`, mirroring ProjectMRendererView —
        // a teardown from the other view can no longer clobber this slot.
        repository.setRenderTrigger(this) { renderThread?.requestRender() }
    }

    override fun onDetachedFromWindow() {
        // Clear before the surface goes away; keyed clear is a no-op if the
        // hero has already taken the slot back.
        repository.clearRenderTrigger(this)
        applyFrameRateHint(active = false)
        super.onDetachedFromWindow()
    }

    /**
     * Tell the display what frame rate this surface wants — the same
     * per-surface content hint ProjectMRendererView applies: no resolution,
     * no mode id, scoped to this TextureView's surface, cleared to
     * "no preference" whenever frames stop. Without it the panel drops to its
     * idle rate and the visualizer, one frame per vblank, drops with it.
     */
    private fun applyFrameRateHint(active: Boolean = playing && renderThread != null) {
        val wanted = requestVisualizerRefresh(active, visibleToUser, inWindow = true)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val texture = surfaceTexture ?: return
        val surface = Surface(texture)
        try {
            if (!surface.isValid) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(
                    wanted,
                    Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    Surface.CHANGE_FRAME_RATE_ALWAYS,
                )
            } else {
                surface.setFrameRate(wanted, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            }
        } catch (_: IllegalStateException) {
            // The surface went away between the validity check and here.
        } finally {
            surface.release()
        }
    }

    private inner class RenderThread(
        private val surface: SurfaceTexture,
        @Volatile private var width: Int,
        @Volatile private var height: Int,
    ) : Thread("ProjectMAmbient") {

        // A Condition rather than Object.wait: `java.lang.Object` is a
        // platform class Kotlin would rather not see, and the wake conditions
        // here ("playing", "a frame was asked for", "stop") read better as one
        // guarded predicate than as a notifyAll everybody has to remember.
        private val lock = ReentrantLock()
        private val wake: Condition = lock.newCondition()
        @Volatile private var running = true
        @Volatile private var renderRequested = true
        @Volatile private var sizeChanged = true
        // Frames still owed to a new size. Two, because a driver may take its
        // next buffer while it shows the last one: the first frame then lands in
        // a buffer of the old size, and while paused no other would replace it.
        private var framesForSize = 0
        private var lastSwapInterval = -1
        private val pacer = VisualizerPacer()
        // These samples measure TextureView acquisitions, not just GL submissions.
        // A slow UI can miss an image even when the engine reports a high FPS.
        @Volatile private var submitted = 0L
        private var lastSubmitted = 0L
        private var sampleStart = 0L
        private var previousUpdate = 0L
        private var worstGap = 0L
        private var updates = 0

        /** Whether the last frame is still to be seen. Under [lock]. */
        private val unseen = UnseenFrames()

        fun textureUpdated() {
            lock.withLock {
                unseen.shown(System.nanoTime())
                wake.signalAll()
            }
            if (!playing) return
            val now = System.nanoTime()
            if (sampleStart == 0L) {
                sampleStart = now
                previousUpdate = now
                lastSubmitted = submitted
                return
            }
            worstGap = maxOf(worstGap, now - previousUpdate)
            previousUpdate = now
            updates++
            val elapsed = now - sampleStart
            if (elapsed < 5_000_000_000L) return
            val count = submitted
            Log.d(TAG, "ambient: ${elapsed / 1_000_000}ms, swaps=${count - lastSubmitted}, " +
                "textureUpdates=$updates, longestGap=${worstGap / 1_000_000}ms, " +
                "age=${lock.withLock { unseen.age() }}, skipUnseen=${repository.skipUnseenFrames}, vsync=${repository.vsyncEnabled}")
            sampleStart = now
            lastSubmitted = count
            updates = 0
            worstGap = 0
        }

        fun resetSample() {
            sampleStart = 0
            updates = 0
            worstGap = 0
        }

        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

        fun requestRender() = lock.withLock {
            renderRequested = true
            wake.signalAll()
        }

        fun resize(newWidth: Int, newHeight: Int) = lock.withLock {
            width = newWidth
            height = newHeight
            sizeChanged = true
            renderRequested = true
            wake.signalAll()
        }

        fun finish() = lock.withLock {
            running = false
            wake.signalAll()
        }

        // Only idle while paused. No UI tick grants a render permit;
        // awaitSeen only holds a frame back, and never for long. VisualizerPacer keeps this to the frames the
        // screen can show.
        private fun awaitPlayback(): Boolean = lock.withLock {
            while (shouldWaitForPlayback(running, playing, renderRequested)) wake.await()
            renderRequested = false
            running
        }

        /** Holds the next frame until the last one has been seen; see [UnseenFrames]. */
        private fun awaitSeen() = lock.withLock {
            while (running && playing && !sizeChanged && repository.skipUnseenFrames) {
                val left = unseen.holdNanos(System.nanoTime())
                if (left <= 0L) return@withLock
                wake.awaitNanos(left)
            }
        }

        override fun run() {
            var attached = false
            try {
                if (!initEgl()) {
                    releaseEgl()
                    return
                }
                pass.ensureCreated()
                repository.onSurfaceAttached(this@ProjectMOverlayView, width, height)
                attached = true

                while (awaitPlayback()) {
                    awaitSeen()
                    if (!running) break
                    // Vsync or not: a TextureView's surface takes frames as fast as
                    // they are drawn and drops them, whatever the swap interval. With
                    // vsync on the owner's phone drew 319 a second for 60 shown.
                    pacer.beforeFrame(screen, vsync = false)
                    drawFrame(System.nanoTime())
                }
            } catch (t: Throwable) {
                Log.e(TAG, "ambient render thread stopped", t)
            } finally {
                running = false
                // Exactly once per attach, whether the loop exited cleanly,
                // threw, or was torn down — the repository's surface count
                // must never leak upward through this view.
                if (attached) runCatching { repository.onSurfaceDetached(this@ProjectMOverlayView) }
                runCatching { pass.release() }
                releaseEgl()
                threadAlive.set(false)
            }
        }

        private fun drawFrame(tick: Long) {
            if (sizeChanged) {
                sizeChanged = false
                framesForSize = 2
            }
            if (framesForSize > 0) {
                framesForSize--
                pass.resize(width, height)
                repository.onSurfaceResized(width, height)
                if (framesForSize > 0) requestRender()
            }
            applyVsyncIfChanged()

            // projectM presets assume they own an opaque, usually black
            // framebuffer, and many depend on reading back what they drew last
            // frame. Nothing about that changes here: it renders exactly as it
            // does for the hero visualizer, into the composite's own texture,
            // and the transparency is worked out afterwards from the pixels.
            // False when projectM drew nothing new; the composite then reuses
            // the last frame in that texture.
            val target = pass.target
            if (target == 0) {
                GLES30.glClearColor(0f, 0f, 0f, 1f)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            }
            val drew = repository.renderFrame(tick, target = target)

            val current = settings
            val opacity = liveOpacity
            val blackPoint = liveBlackPoint
            val composited = pass.composite(
                opacity = if (opacity.isNaN()) current.opacity else opacity,
                blackPoint = if (blackPoint.isNaN()) current.blackPoint else blackPoint,
                blend = current.blend,
                scrim = scrimTone,
                freshFrame = drew,
            )
            if (!composited && !drew) return // Keep the previous buffer on screen.
            if (!composited) {
                // Only a failed program or capture target needs the raw fallback.
                Log.v(TAG, "composite skipped; presenting the raw frame")
            }
            // Before the swap: the screen can take the frame before it returns.
            lock.withLock { unseen.submitted(tick, System.nanoTime()) }
            if (EGL14.eglSwapBuffers(display, eglSurface)) submitted++
        }

        private fun applyVsyncIfChanged() {
            val want = if (repository.vsyncEnabled) 1 else 0
            if (want != lastSwapInterval) {
                EGL14.eglSwapInterval(display, want)
                lastSwapInterval = want
            }
        }

        private fun initEgl(): Boolean {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return false
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                // Presets draw geometry that expects a depth buffer, the same
                // as the GLSurfaceView config the hero renderer gets by default.
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val configCount = IntArray(1)
            if (!EGL14.eglChooseConfig(
                    display, configAttribs, 0, configs, 0, 1, configCount, 0,
                ) || configCount[0] == 0
            ) {
                Log.e(TAG, "no ES3 config for the ambient overlay")
                return false
            }
            val config = configs[0] ?: return false

            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
            )
            if (context == EGL14.EGL_NO_CONTEXT) return false

            eglSurface = EGL14.eglCreateWindowSurface(
                display, config, surface, intArrayOf(EGL14.EGL_NONE), 0,
            )
            if (eglSurface == EGL14.EGL_NO_SURFACE) return false

            return EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)
        }

        private fun releaseEgl() {
            if (display == EGL14.EGL_NO_DISPLAY) return
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT,
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (context != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(display, context)
                context = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(display)
            display = EGL14.EGL_NO_DISPLAY
        }
    }

    private companion object {
        const val TAG = "ProjectMOverlay"
        const val JOIN_TIMEOUT_MS = 2000L
    }
}
