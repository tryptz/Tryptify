package android.view

import kotlinx.cinterop.ObjCAction
import platform.Foundation.NSRunLoop
import platform.Foundation.NSRunLoopCommonModes
import platform.Foundation.NSSelectorFromString
import platform.QuartzCore.CADisplayLink
import platform.QuartzCore.CAFrameRateRangeMake
import platform.darwin.NSObject
import tf.tryptify.android.onMain

/** The display's tick, on the main thread. Its clock is uptime, as UIKit's and Android's are. */
class Choreographer private constructor() {
    fun interface FrameCallback {
        fun doFrame(frameTimeNanos: Long)
    }

    private class Waiting(val callback: FrameCallback, val due: Long)

    private var waiting = ArrayList<Waiting>()
    private var link: CADisplayLink? = null
    private val target = Target()

    fun postFrameCallback(callback: FrameCallback) = postFrameCallbackDelayed(callback, 0)

    fun postFrameCallbackDelayed(callback: FrameCallback, delayMillis: Long) = onMain {
        waiting += Waiting(callback, if (delayMillis <= 0) 0 else android.os.SystemClock.uptimeNanos() + delayMillis * 1_000_000)
        run()
    }

    fun removeFrameCallback(callback: FrameCallback) = onMain {
        waiting.removeAll { it.callback === callback }
    }

    private fun run() {
        val link = link ?: CADisplayLink.displayLinkWithTarget(target, NSSelectorFromString("tick:")).also {
            val most = Display.main.refreshRate
            // Without this a 120 Hz iPhone ticks 60 times.
            if (most > 60f) it.preferredFrameRateRange = CAFrameRateRangeMake(60f, most, most)
            it.addToRunLoop(NSRunLoop.mainRunLoop, NSRunLoopCommonModes)
            link = it
        }
        link.paused = false
    }

    private fun tick(link: CADisplayLink) {
        val time = (link.timestamp * 1e9).toLong()
        val now = waiting
        // Those posted from here on are for the next frame.
        waiting = ArrayList()
        for (one in now) {
            if (one.due > time) waiting += one else one.callback.doFrame(time)
        }
        if (waiting.isEmpty()) link.paused = true
    }

    private inner class Target : NSObject() {
        @ObjCAction
        fun tick(link: CADisplayLink) = this@Choreographer.tick(link)
    }

    companion object {
        private val main by lazy { Choreographer() }

        /** The main thread's, whoever asks. */
        fun getInstance(): Choreographer = main
    }
}
