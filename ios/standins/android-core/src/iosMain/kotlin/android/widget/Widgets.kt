package android.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.NSTextAlignmentCenter
import platform.UIKit.UIAccessibilityAnnouncementNotification
import platform.UIKit.UIAccessibilityPostNotification
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIFontTextStyleSubheadline
import platform.UIKit.UILabel
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleLeftMargin
import platform.UIKit.UIViewAutoresizingFlexibleRightMargin
import platform.UIKit.UIViewAutoresizingFlexibleTopMargin
import platform.UIKit.animateWithDuration
import kotlinx.cinterop.useContents
import tf.tryptify.android.currentWindow
import tf.tryptify.android.laterOnMain
import tf.tryptify.android.onMain

open class FrameLayout(context: Context) : ViewGroup(context) {
    constructor(context: Context, attrs: AttributeSet?) : this(context)

    open class LayoutParams(width: Int, height: Int, var gravity: Int = -1) : MarginLayoutParams(width, height) {
        companion object {
            const val MATCH_PARENT = -1
            const val WRAP_CONTENT = -2
        }
    }
}

/** A line of text that shows itself for a moment near the bottom, over everything, and lets touches through. */
class Toast(private val context: Context) {
    private var text: String = ""
    var duration: Int = LENGTH_SHORT
    val view: View? get() = null

    fun setText(s: CharSequence?) { text = s?.toString().orEmpty() }
    fun setText(resId: Int) { text = context.getString(resId) }
    fun setGravity(gravity: Int, xOffset: Int, yOffset: Int) = Unit
    fun show() = Shown.put(this, text, if (duration == LENGTH_LONG) 3_500 else 2_000)
    fun cancel() = Shown.take(this)

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1

        fun makeText(context: Context, text: CharSequence?, duration: Int): Toast = Toast(context).also {
            it.setText(text)
            it.duration = duration
        }

        fun makeText(context: Context, resId: Int, duration: Int): Toast = makeText(context, context.getString(resId), duration)
    }

    /** One at a time, each after the last, as Android shows an app's. */
    private object Shown {
        private class Line(val toast: Toast, val text: String, val forMs: Long)

        private val queue = ArrayList<Line>()
        private var up: UIView? = null
        private var turn = 0

        fun put(toast: Toast, text: String, forMs: Long) = onMain {
            if (text.isBlank()) return@onMain
            queue.removeAll { it.toast === toast }
            // A run of them says the last, not each for two seconds.
            while (queue.size >= 3) queue.removeAt(1)
            queue += Line(toast, text, forMs)
            if (up == null) next()
        }

        fun take(toast: Toast) = onMain {
            if (queue.firstOrNull()?.toast === toast) hide() else queue.removeAll { it.toast === toast }
        }

        private fun next() {
            val line = queue.firstOrNull() ?: return
            val window = currentWindow() ?: return queue.clear()
            val (width, height) = window.bounds.useContents { size.width to size.height }
            val label = UILabel()
            label.text = line.text
            label.numberOfLines = 4
            label.textAlignment = NSTextAlignmentCenter
            label.textColor = UIColor.whiteColor
            label.font = UIFont.preferredFontForTextStyle(UIFontTextStyleSubheadline)
            val most = minOf(width - 64.0, 420.0)
            val (w, h) = label.sizeThatFits(CGSizeMake(most - 32.0, 200.0)).useContents { this.width to this.height }
            val pillW = minOf(w + 32.0, most)
            val pillH = h + 20.0
            val bottom = window.safeAreaInsets.useContents { this.bottom }
            // Clear of the tab bar and the mini player.
            val pill = UIView(frame = CGRectMake((width - pillW) / 2, height - bottom - 96.0 - pillH, pillW, pillH))
            pill.backgroundColor = UIColor(white = 0.12, alpha = 0.94)
            pill.layer.cornerRadius = minOf(pillH / 2, 20.0)
            pill.userInteractionEnabled = false
            pill.autoresizingMask = UIViewAutoresizingFlexibleTopMargin or UIViewAutoresizingFlexibleLeftMargin or UIViewAutoresizingFlexibleRightMargin
            label.setFrame(CGRectMake(16.0, 10.0, pillW - 32.0, h))
            pill.addSubview(label)
            pill.alpha = 0.0
            window.addSubview(pill)
            up = pill
            UIView.animateWithDuration(0.2) { pill.alpha = 1.0 }
            UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, line.text)
            val mine = ++turn
            laterOnMain(line.forMs) { if (mine == turn) hide() }
        }

        private fun hide() {
            turn++
            val gone = up ?: return
            queue.removeFirstOrNull()
            UIView.animateWithDuration(0.2, animations = { gone.alpha = 0.0 }) { _ ->
                gone.removeFromSuperview()
                if (up === gone) up = null
                if (up == null) next()
            }
        }
    }
}
