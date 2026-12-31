package androidx.core.splashscreen

import android.app.Activity
import android.view.Choreographer
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.animateWithDuration
import platform.UIKit.colorNamed

/** iOS's launch screen, kept over the app until it has something to show. */
class SplashScreen private constructor(private val activity: Activity) {
    fun interface KeepOnScreenCondition {
        fun shouldKeepOnScreen(): Boolean
    }

    private var keep = KeepOnScreenCondition { false }
    fun setKeepOnScreenCondition(condition: KeepOnScreenCondition) { keep = condition }

    private fun cover() {
        val under = activity.window.decorView.uiView
        val cover = UIView(frame = under.bounds)
        // The same as Info.plist's UILaunchScreen: nothing is seen to change.
        cover.backgroundColor = UIColor.colorNamed("LaunchBackground") ?: UIColor.blackColor
        cover.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        cover.userInteractionEnabled = false
        cover.layer.zPosition = 1000.0
        under.addSubview(cover)
        Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
            private var frames = 0

            override fun doFrame(frameTimeNanos: Long) {
                // At least until the first picture is there under it.
                if (++frames < 3 || keep.shouldKeepOnScreen()) return Choreographer.getInstance().postFrameCallback(this)
                UIView.animateWithDuration(0.2, animations = { cover.alpha = 0.0 }) { _ -> cover.removeFromSuperview() }
            }
        })
    }

    companion object {
        fun Activity.installSplashScreen(): SplashScreen = SplashScreen(this).also { it.cover() }
    }
}
