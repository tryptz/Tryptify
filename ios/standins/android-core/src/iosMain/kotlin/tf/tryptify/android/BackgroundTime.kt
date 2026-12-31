package tf.tryptify.android

import android.util.Log
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskInvalid

/**
 * Time to finish what is under way once the app is out of sight: about half a
 * minute, all that iOS gives. While music plays the app is not stopped at all.
 */
object BackgroundTime {
    class Hold internal constructor(internal val tag: String) {
        internal var held = true
        fun release() = onMain {
            if (held) {
                held = false
                holds.remove(this)
                if (holds.isEmpty()) end()
            }
        }
    }

    private val holds = ArrayList<Hold>()
    private var task = UIBackgroundTaskInvalid
    private var listening = false

    fun hold(tag: String): Hold {
        val made = Hold(tag)
        onMain {
            if (!made.held) return@onMain
            holds += made
            begin()
            if (!listening) {
                listening = true
                // Used up in the background once, it is asked for anew.
                IosHost.onForeground { if (holds.isNotEmpty()) begin() }
            }
        }
        return made
    }

    private fun begin() {
        if (task != UIBackgroundTaskInvalid) return
        task = UIApplication.sharedApplication.beginBackgroundTaskWithName("Tryptify") {
            // Not handed back in time, iOS ends the app.
            Log.i("BackgroundTime", "used up with ${holds.map { it.tag }} still going")
            end()
        }
    }

    private fun end() {
        if (task == UIBackgroundTaskInvalid) return
        val ended = task
        task = UIBackgroundTaskInvalid
        UIApplication.sharedApplication.endBackgroundTask(ended)
    }
}
