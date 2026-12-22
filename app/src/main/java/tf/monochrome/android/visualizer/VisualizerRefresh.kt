package tf.monochrome.android.visualizer

import android.os.Build
import android.view.View

/**
 * TextureView is composited into the activity window. Vote on the view as
 * well as the producer surface so the window sees motion even without touch.
 * Never pin a display mode, run a timer, or change another screen's vote.
 */
internal fun View.requestVisualizerRefresh(active: Boolean, visible: Boolean): Float {
    val hz = visualizerRefresh(active, visible, isAttachedToWindow) {
        display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f
    }
    if (Build.VERSION.SDK_INT >= 35) {
        val vote = if (hz > 0f) hz else View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
        if (requestedFrameRate != vote) requestedFrameRate = vote
    }
    return hz
}

internal inline fun visualizerRefresh(
    active: Boolean,
    visible: Boolean,
    attached: Boolean,
    maximumHz: () -> Float,
): Float = if (active && visible && attached) maximumHz() else 0f
