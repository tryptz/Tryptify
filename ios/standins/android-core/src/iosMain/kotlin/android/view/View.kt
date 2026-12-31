package android.view

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import java.lang.Runnable
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRect
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIColor
import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle
import platform.UIKit.UIScreen
import platform.UIKit.UISelectionFeedbackGenerator
import platform.UIKit.UIView
import platform.darwin.NSObjectProtocol
import tf.tryptify.android.IosHost
import kotlin.math.roundToInt

/**
 * An Android view over a UIView, [uiView]: the app's own few (a web page, the
 * visualizer) and what holds them. iOS lays out and draws; this passes on
 * what the app's subclasses listen for. Sizes are in pixels, as on Android.
 */
open class View(val context: Context) {
    constructor(context: Context, attrs: AttributeSet?) : this(context)

    /** Made when first needed, so a subclass is whole by then. */
    val uiView: UIView by lazy { onCreateUiView() }

    /** The UIView to stand for this one. A view of another kind sits inside a [HostView]. */
    protected open fun onCreateUiView(): UIView = HostView(this)

    var layoutParams: ViewGroup.LayoutParams? = null
        set(value) { field = value; requestLayout() }
    var parent: ViewGroup? = null
        internal set
    var id: Int = NO_ID
    var tag: Any? = null

    val density: Float get() = UIScreen.mainScreen.scale.toFloat()
    val width: Int get() = pixels { it.size.width }
    val height: Int get() = pixels { it.size.height }
    val left: Int get() = pixels { it.origin.x }
    val top: Int get() = pixels { it.origin.y }
    val measuredWidth: Int get() = width
    val measuredHeight: Int get() = height
    private inline fun pixels(what: (CGRect) -> Double): Int = uiView.frame.useContents { (what(this) * density).roundToInt() }

    val isAttachedToWindow: Boolean get() = uiView.window != null
    val windowToken: Any? get() = uiView.window
    val display: Display? get() = if (isAttachedToWindow) Display.main else null
    val rootView: View get() = parent?.rootView ?: this
    val resources: android.content.res.Resources get() = context.resources

    /** GONE while the app is out of sight, as a window's is on Android. */
    val windowVisibility: Int get() = if (isAttachedToWindow && IosHost.isForeground) VISIBLE else GONE

    var visibility: Int = VISIBLE
        set(value) {
            if (field == value) return
            field = value
            uiView.hidden = value != VISIBLE
            onVisibilityChanged(this, value)
            tellAggregated()
        }
    val isShown: Boolean get() = visibility == VISIBLE && (parent?.isShown ?: true)

    var alpha: Float
        get() = uiView.alpha.toFloat()
        set(value) { uiView.alpha = value.toDouble() }
    var isEnabled: Boolean
        get() = uiView.userInteractionEnabled
        set(value) { uiView.userInteractionEnabled = value }
    var isClickable: Boolean = false
    var isFocusable: Boolean = false
    var contentDescription: CharSequence? = null

    /** The screen stays lit while such a view is up. */
    var keepScreenOn: Boolean = false
        set(value) {
            field = value
            KeepAwake.set(this, value && isAttachedToWindow)
        }
    var requestedFrameRate: Float = REQUESTED_FRAME_RATE_CATEGORY_DEFAULT

    open fun setBackgroundColor(color: Int) { uiView.backgroundColor = uiColor(color) }
    fun setLayerType(layerType: Int, paint: Any?) = Unit
    open fun invalidate() { uiView.setNeedsDisplay(); parent?.onDescendantInvalidated(this, this) }
    fun postInvalidate() { post { invalidate() } }
    fun postInvalidateOnAnimation() = postInvalidate()
    open fun requestLayout() { uiView.superview?.setNeedsLayout() }

    // --- What subclasses hear

    protected open fun onAttachedToWindow() = Unit
    protected open fun onDetachedFromWindow() = Unit
    protected open fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = Unit
    protected open fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) = Unit
    protected open fun onVisibilityChanged(changedView: View, visibility: Int) = Unit
    protected open fun onWindowVisibilityChanged(visibility: Int) = Unit
    protected open fun onFinishInflate() = Unit

    /** Whether the listener can see it: it is up, shown, and the app is in front. */
    open fun onVisibilityAggregated(isVisible: Boolean) = Unit
    open fun onTouchEvent(event: MotionEvent): Boolean = false

    private var attached = false
    private var aggregated = false
    private var lastWidth = 0
    private var lastHeight = 0
    private val watching = ArrayList<NSObjectProtocol>()

    internal fun windowChanged() {
        val now = uiView.window != null
        if (now == attached) return
        attached = now
        KeepAwake.set(this, keepScreenOn && now)
        if (now) {
            // Views that share the window hear of the app leaving through this, not through UIKit.
            val center = NSNotificationCenter.defaultCenter
            for (name in listOf(UIApplicationDidEnterBackgroundNotification, UIApplicationWillEnterForegroundNotification)) {
                watching += center.addObserverForName(name, null, NSOperationQueue.mainQueue) { _ -> post { tellAggregated() } }
            }
            onAttachedToWindow()
        } else {
            watching.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
            watching.clear()
        }
        tellAggregated()
        if (!now) onDetachedFromWindow()
    }

    private fun tellAggregated() {
        val now = attached && isShown &&
            UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateBackground
        if (now == aggregated) return
        aggregated = now
        onWindowVisibilityChanged(if (now) VISIBLE else GONE)
        onVisibilityAggregated(now)
    }

    internal fun laidOut() {
        val w = width
        val h = height
        val changed = w != lastWidth || h != lastHeight
        if (changed) {
            val oldW = lastWidth
            val oldH = lastHeight
            lastWidth = w
            lastHeight = h
            onSizeChanged(w, h, oldW, oldH)
        }
        onLayout(changed, left, top, left + w, top + h)
    }

    // --- Posting

    private val poster by lazy { Handler(Looper.getMainLooper()) }
    val handler: Handler? get() = if (isAttachedToWindow) poster else null
    fun post(action: Runnable): Boolean = poster.post(action)
    fun postDelayed(action: Runnable, delayMillis: Long): Boolean = poster.postDelayed(action, delayMillis)
    fun postOnAnimation(action: Runnable) = Choreographer.getInstance().postFrameCallback { action.run() }
    fun removeCallbacks(action: Runnable): Boolean { poster.removeCallbacks(action); return true }

    fun performHapticFeedback(feedbackConstant: Int): Boolean = performHapticFeedback(feedbackConstant, 0)
    fun performHapticFeedback(feedbackConstant: Int, flags: Int): Boolean {
        when (feedbackConstant) {
            HapticFeedbackConstants.NO_HAPTICS -> return false
            HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.TEXT_HANDLE_MOVE, HapticFeedbackConstants.SEGMENT_TICK,
            HapticFeedbackConstants.SEGMENT_FREQUENT_TICK -> UISelectionFeedbackGenerator().selectionChanged()
            HapticFeedbackConstants.LONG_PRESS, HapticFeedbackConstants.CONFIRM, HapticFeedbackConstants.REJECT ->
                UIImpactFeedbackGenerator(style = UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium).impactOccurred()
            else -> UIImpactFeedbackGenerator(style = UIImpactFeedbackStyle.UIImpactFeedbackStyleLight).impactOccurred()
        }
        return true
    }

    companion object {
        const val VISIBLE = 0
        const val INVISIBLE = 4
        const val GONE = 8
        const val NO_ID = -1
        const val LAYER_TYPE_NONE = 0
        const val LAYER_TYPE_SOFTWARE = 1
        const val LAYER_TYPE_HARDWARE = 2
        const val OVER_SCROLL_NEVER = 2
        const val REQUESTED_FRAME_RATE_CATEGORY_DEFAULT = 0f
        const val REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE = -1f
        const val REQUESTED_FRAME_RATE_CATEGORY_LOW = -2f
        const val REQUESTED_FRAME_RATE_CATEGORY_NORMAL = -3f
        const val REQUESTED_FRAME_RATE_CATEGORY_HIGH = -4f
    }
}

internal fun uiColor(argb: Int): UIColor = UIColor(
    red = (argb shr 16 and 255) / 255.0, green = (argb shr 8 and 255) / 255.0, blue = (argb and 255) / 255.0,
    alpha = (argb ushr 24) / 255.0,
)

/** The screen is let sleep again only when no view asks for it to stay on. */
internal object KeepAwake {
    private val askers = HashSet<Any>()
    fun set(asker: Any, on: Boolean) {
        if (!(if (on) askers.add(asker) else askers.remove(asker))) return
        UIApplication.sharedApplication.idleTimerDisabled = askers.isNotEmpty()
    }
}

/** Tells its view what UIKit tells it, and lays its children out: all of it, unless they ask for less. */
internal class HostView(private val owner: View) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    override fun didMoveToWindow() {
        super.didMoveToWindow()
        owner.windowChanged()
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        (owner as? ViewGroup)?.placeChildren()
        owner.laidOut()
    }
}

open class ViewGroup(context: Context) : View(context) {
    constructor(context: Context, attrs: AttributeSet?) : this(context)

    open class LayoutParams(var width: Int, var height: Int) {
        constructor(source: LayoutParams) : this(source.width, source.height)

        companion object {
            const val MATCH_PARENT = -1
            const val FILL_PARENT = -1
            const val WRAP_CONTENT = -2
        }
    }

    open class MarginLayoutParams(width: Int, height: Int) : LayoutParams(width, height) {
        var leftMargin = 0
        var topMargin = 0
        var rightMargin = 0
        var bottomMargin = 0
        fun setMargins(left: Int, top: Int, right: Int, bottom: Int) {
            leftMargin = left
            topMargin = top
            rightMargin = right
            bottomMargin = bottom
        }
    }

    private val children = ArrayList<View>()
    val childCount: Int get() = children.size
    fun getChildAt(index: Int): View? = children.getOrNull(index)
    fun indexOfChild(child: View?): Int = children.indexOf(child)

    open fun addView(child: View) = addView(child, -1, child.layoutParams)
    open fun addView(child: View, index: Int) = addView(child, index, child.layoutParams)
    open fun addView(child: View, params: LayoutParams?) = addView(child, -1, params)
    open fun addView(child: View, width: Int, height: Int) = addView(child, -1, LayoutParams(width, height))
    open fun addView(child: View, index: Int, params: LayoutParams?) {
        check(child.parent == null) { "The specified child already has a parent. You must call removeView() on the child's parent first." }
        child.layoutParams = params ?: LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        child.parent = this
        if (index < 0 || index >= children.size) {
            children += child
            uiView.addSubview(child.uiView)
        } else {
            children.add(index, child)
            uiView.insertSubview(child.uiView, index.toLong())
        }
        uiView.setNeedsLayout()
    }

    open fun removeView(view: View?) {
        if (view == null || !children.remove(view)) return
        view.uiView.removeFromSuperview()
        view.parent = null
    }

    fun removeViewAt(index: Int) = removeView(children[index])
    open fun removeAllViews() = children.toList().forEach { removeView(it) }

    /** iOS draws a view that has changed by itself; this is only passed up for a parent that counts. */
    open fun onDescendantInvalidated(child: View, target: View) { parent?.onDescendantInvalidated(this, target) }

    internal open fun placeChildren() {
        val (w, h) = uiView.bounds.useContents { size.width to size.height }
        for (child in children) {
            val params = child.layoutParams
            val margins = params as? MarginLayoutParams
            val x = (margins?.leftMargin ?: 0) / density.toDouble()
            val y = (margins?.topMargin ?: 0) / density.toDouble()
            val roomW = w - x - (margins?.rightMargin ?: 0) / density
            val roomH = h - y - (margins?.bottomMargin ?: 0) / density
            val own by lazy { child.uiView.sizeThatFits(CGSizeMake(roomW, roomH)).useContents { width to height } }
            fun side(asked: Int?, room: Double, fits: () -> Double) = when (asked) {
                null, LayoutParams.MATCH_PARENT -> room
                LayoutParams.WRAP_CONTENT -> minOf(fits(), room)
                else -> asked / density.toDouble()
            }
            child.uiView.setFrame(CGRectMake(x, y, side(params?.width, roomW) { own.first }, side(params?.height, roomH) { own.second }))
        }
    }
}

object HapticFeedbackConstants {
    const val NO_HAPTICS = -1
    const val LONG_PRESS = 0
    const val VIRTUAL_KEY = 1
    const val KEYBOARD_TAP = 3
    const val KEYBOARD_PRESS = 3
    const val CLOCK_TICK = 4
    const val CONTEXT_CLICK = 6
    const val TEXT_HANDLE_MOVE = 9
    const val GESTURE_START = 12
    const val GESTURE_END = 13
    const val CONFIRM = 16
    const val REJECT = 17
    const val TOGGLE_ON = 21
    const val TOGGLE_OFF = 22
    const val SEGMENT_TICK = 26
    const val SEGMENT_FREQUENT_TICK = 27
    const val FLAG_IGNORE_VIEW_SETTING = 1
    const val FLAG_IGNORE_GLOBAL_SETTING = 2
}
