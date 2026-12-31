package androidx.core.view

import android.view.View
import android.view.Window
import tf.tryptify.android.IosHost

object WindowCompat {
    fun getInsetsController(window: Window, view: View): WindowInsetsControllerCompat = WindowInsetsControllerCompat(window, view)
    fun setDecorFitsSystemWindows(window: Window, decorFitsSystemWindows: Boolean) = Unit
}

/** iOS's status bar and home line, which go and come together. */
class WindowInsetsControllerCompat(window: Window, view: View) {
    var systemBarsBehavior: Int = BEHAVIOR_DEFAULT

    /** Dark icons, for something light behind them. */
    var isAppearanceLightStatusBars: Boolean
        get() = IosHost.statusBarDark
        set(value) { IosHost.statusBarDark = value }

    /** The home line picks its own shade. */
    var isAppearanceLightNavigationBars: Boolean = false

    fun hide(types: Int) { if (types and WindowInsetsCompat.Type.statusBars() != 0) IosHost.statusBarHidden = true }
    fun show(types: Int) { if (types and WindowInsetsCompat.Type.statusBars() != 0) IosHost.statusBarHidden = false }

    companion object {
        const val BEHAVIOR_DEFAULT = 1
        const val BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE = 2
    }
}

class WindowInsetsCompat private constructor() {
    object Type {
        fun statusBars(): Int = 1
        fun navigationBars(): Int = 2
        fun captionBar(): Int = 4
        fun ime(): Int = 8
        fun displayCutout(): Int = 128
        fun systemBars(): Int = statusBars() or navigationBars() or captionBar()
    }
}
