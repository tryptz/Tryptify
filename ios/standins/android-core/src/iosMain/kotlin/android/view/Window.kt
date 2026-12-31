package android.view

import android.content.Context
import android.os.Handler
import android.util.DisplayMetrics
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.useContents
import platform.CoreFoundation.CFRunLoopAddObserver
import platform.CoreFoundation.CFRunLoopGetMain
import platform.CoreFoundation.CFRunLoopObserverCreate
import platform.CoreFoundation.kCFRunLoopBeforeWaiting
import platform.CoreFoundation.kCFRunLoopCommonModes
import platform.UIKit.UIScreen
import tf.tryptify.android.IosHost
import tf.tryptify.android.askMain
import tf.tryptify.android.currentWindow
import tf.tryptify.android.onMain
import kotlin.math.roundToInt

/** The activity's window: the whole of the app's window on iOS. */
class Window internal constructor(val context: Context) {
    fun interface OnFrameMetricsAvailableListener {
        fun onFrameMetricsAvailable(window: Window, frameMetrics: FrameMetrics, dropCountSinceLastInvocation: Int)
    }

    val decorView: View by lazy { ViewGroup(context) }

    private var held = WindowManager.LayoutParams()
    var attributes: WindowManager.LayoutParams
        get() = held
        set(value) {
            held = value
            KeepAwake.set(this, value.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
            if (value.screenBrightness >= 0f) onMain { UIScreen.mainScreen.brightness = value.screenBrightness.toDouble().coerceIn(0.0, 1.0) }
        }

    fun addFlags(flags: Int) = setFlags(flags, flags)
    fun clearFlags(flags: Int) = setFlags(0, flags)
    fun setFlags(flags: Int, mask: Int) {
        held.flags = (held.flags and mask.inv()) or (flags and mask)
        attributes = held
    }

    // The bars are iOS's: clear, with the app under them.
    var statusBarColor: Int = 0
    var navigationBarColor: Int = 0
    var isNavigationBarContrastEnforced: Boolean = false
    fun setBackgroundDrawable(drawable: Any?) = Unit
    fun setBackgroundDrawableResource(resId: Int) = Unit
    fun setDecorFitsSystemWindows(decorFitsSystemWindows: Boolean) = Unit

    fun addOnFrameMetricsAvailableListener(listener: OnFrameMetricsAvailableListener, handler: Handler?) =
        FrameTimer.add(this, listener, handler)

    fun removeOnFrameMetricsAvailableListener(listener: OnFrameMetricsAvailableListener) = FrameTimer.remove(listener)
}

/** One frame's times, in nanoseconds. What iOS does not tell is 0, or -1 where the app takes that for "not known". */
class FrameMetrics internal constructor(private val vsync: Long, private val busy: Long, private val deadline: Long) {
    fun getMetric(id: Int): Long = when (id) {
        TOTAL_DURATION, ANIMATION_DURATION -> busy
        DEADLINE -> deadline
        INTENDED_VSYNC_TIMESTAMP, VSYNC_TIMESTAMP -> vsync
        GPU_DURATION -> -1L
        else -> 0L
    }

    companion object {
        const val UNKNOWN_DELAY_DURATION = 0
        const val INPUT_HANDLING_DURATION = 1
        const val ANIMATION_DURATION = 2
        const val LAYOUT_MEASURE_DURATION = 3
        const val DRAW_DURATION = 4
        const val SYNC_DURATION = 5
        const val COMMAND_ISSUE_DURATION = 6
        const val SWAP_BUFFERS_DURATION = 7
        const val TOTAL_DURATION = 8
        const val FIRST_DRAW_FRAME = 9
        const val INTENDED_VSYNC_TIMESTAMP = 10
        const val VSYNC_TIMESTAMP = 11
        const val GPU_DURATION = 12
        const val DEADLINE = 13
    }
}

/**
 * How long the main thread works on each frame: from the display's tick to
 * the thread going to rest. Compose lays out and draws in between, so this is
 * the app's part of a frame; iOS tells nothing of the graphics chip's.
 */
internal object FrameTimer {
    private class Watch(val window: Window, val listener: Window.OnFrameMetricsAvailableListener, val handler: Handler?)

    private var watches: List<Watch> = emptyList()
    private var tick = 0L
    private var interval = 0L
    private var observing = false

    fun add(window: Window, listener: Window.OnFrameMetricsAvailableListener, handler: Handler?) = onMain {
        watches = watches + Watch(window, listener, handler)
        if (watches.size == 1) Choreographer.getInstance().postFrameCallback(ticks)
        if (observing) return@onMain
        observing = true
        val rest = staticCFunction { _: platform.CoreFoundation.CFRunLoopObserverRef?, _: platform.CoreFoundation.CFRunLoopActivity, _: kotlinx.cinterop.COpaquePointer? ->
            atRest()
        }
        val observer = CFRunLoopObserverCreate(null, kCFRunLoopBeforeWaiting, true, Long.MAX_VALUE, rest, null)
        CFRunLoopAddObserver(CFRunLoopGetMain(), observer, kCFRunLoopCommonModes)
    }

    fun remove(listener: Window.OnFrameMetricsAvailableListener) = onMain { watches = watches.filterNot { it.listener === listener } }

    private val ticks = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (watches.isEmpty()) {
                tick = 0L
                return
            }
            tick = now()
            interval = (1_000_000_000.0 / Display.main.refreshRate).toLong()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun now() = platform.posix.clock_gettime_nsec_np(platform.posix.CLOCK_UPTIME_RAW.toUInt()).toLong()

    private fun atRest() {
        val began = tick
        if (began == 0L) return
        tick = 0L
        val frame = FrameMetrics(began, now() - began, interval)
        for (watch in watches) {
            if (watch.handler == null) watch.listener.onFrameMetricsAvailable(watch.window, frame, 0)
            else watch.handler.post { watch.listener.onFrameMetricsAvailable(watch.window, frame, 0) }
        }
    }
}

class WindowManager internal constructor() {
    val defaultDisplay: Display get() = Display.main

    class LayoutParams : ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT) {
        var flags: Int = 0
        var preferredRefreshRate: Float = 0f
        var preferredDisplayModeId: Int = 0
        var screenBrightness: Float = BRIGHTNESS_OVERRIDE_NONE
        var layoutInDisplayCutoutMode: Int = 0
        var dimAmount: Float = 1f

        companion object {
            const val MATCH_PARENT = -1
            const val WRAP_CONTENT = -2
            const val FLAG_DIM_BEHIND = 0x2
            const val FLAG_SECURE = 0x2000
            const val FLAG_KEEP_SCREEN_ON = 0x80
            const val FLAG_FULLSCREEN = 0x400
            const val FLAG_LAYOUT_NO_LIMITS = 0x200
            const val BRIGHTNESS_OVERRIDE_NONE = -1f
            const val BRIGHTNESS_OVERRIDE_FULL = 1f
            const val LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS = 3
            const val LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES = 1
        }
    }
}

/** The phone's screen. It has one mode: iOS moves the rate by itself, up to [refreshRate]. */
class Display private constructor() {
    class Mode internal constructor(val modeId: Int, val physicalWidth: Int, val physicalHeight: Int, val refreshRate: Float) {
        override fun equals(other: Any?): Boolean = other is Mode && other.modeId == modeId && other.refreshRate == refreshRate
        override fun hashCode(): Int = modeId
    }

    val displayId: Int get() = DEFAULT_DISPLAY
    val name: String get() = "Built-in Screen"
    val refreshRate: Float by lazy { askMain { UIScreen.mainScreen.maximumFramesPerSecond.toFloat() } }
    val mode: Mode by lazy {
        val (w, h) = askMain { UIScreen.mainScreen.nativeBounds.useContents { size.width.roundToInt() to size.height.roundToInt() } }
        Mode(1, w, h, refreshRate)
    }

    /** Slower rates an iPhone's screen can show, which is every one that divides its fastest. */
    val supportedModes: Array<Mode>
        get() = listOf(120f, 60f, 40f, 30f).filter { it <= refreshRate + 0.5f }
            .mapIndexed { i, hz -> Mode(i + 1, mode.physicalWidth, mode.physicalHeight, hz) }.toTypedArray()
    val state: Int get() = if (IosHost.isForeground) STATE_ON else STATE_OFF

    val rotation: Int get() = askMain {
        when (currentWindow()?.windowScene?.interfaceOrientation) {
            platform.UIKit.UIInterfaceOrientationLandscapeRight -> Surface.ROTATION_90
            platform.UIKit.UIInterfaceOrientationPortraitUpsideDown -> Surface.ROTATION_180
            platform.UIKit.UIInterfaceOrientationLandscapeLeft -> Surface.ROTATION_270
            else -> Surface.ROTATION_0
        }
    }
    fun getRealMetrics(outMetrics: DisplayMetrics) = outMetrics.setTo(DisplayMetrics.current())
    fun getMetrics(outMetrics: DisplayMetrics) = outMetrics.setTo(DisplayMetrics.current())

    companion object {
        const val DEFAULT_DISPLAY = 0
        const val STATE_OFF = 1
        const val STATE_ON = 2
        internal val main = Display()
    }
}

/** A place to draw. The layer that makes one is above this module; here is what the app asks of it. */
open class Surface protected constructor() : android.os.Parcelable {
    open val isValid: Boolean get() = false
    open fun release() = Unit
    open fun setFrameRate(frameRate: Float, compatibility: Int) = Unit
    open fun setFrameRate(frameRate: Float, compatibility: Int, changeFrameRateStrategy: Int) = Unit

    companion object {
        const val ROTATION_0 = 0
        const val ROTATION_90 = 1
        const val ROTATION_180 = 2
        const val ROTATION_270 = 3
        const val FRAME_RATE_COMPATIBILITY_DEFAULT = 0
        const val FRAME_RATE_COMPATIBILITY_FIXED_SOURCE = 1
        const val CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS = 0
        const val CHANGE_FRAME_RATE_ALWAYS = 1
    }
}

interface SurfaceHolder {
    interface Callback {
        fun surfaceCreated(holder: SurfaceHolder)
        fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int)
        fun surfaceDestroyed(holder: SurfaceHolder)
    }

    val surface: Surface?
    fun addCallback(callback: Callback)
    fun removeCallback(callback: Callback)
    fun setFormat(format: Int)
    fun setFixedSize(width: Int, height: Int)
}
