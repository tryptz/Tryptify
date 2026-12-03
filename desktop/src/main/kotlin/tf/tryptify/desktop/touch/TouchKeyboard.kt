package tf.tryptify.desktop.touch

import java.util.concurrent.Executors
import javax.swing.Timer

/**
 * Brings up Windows' touch keyboard when a finger taps into a text field.
 *
 * Windows shows that keyboard by itself only for windows whose text fields
 * it can see (its own controls, a browser); a Compose window is one drawing
 * to it, so a tablet with no keyboard attached could not type in the search
 * bar at all. The app asks instead, the way Windows documents for a desktop
 * window (`IInputPane2::TryShow`). Whether the keyboard comes is still
 * Windows' call: with a hardware keyboard attached and "show the touch
 * keyboard when there's no keyboard attached" at its default, it declines,
 * which is what the listener set.
 *
 * Rules:
 * - Only a touch shows it. A mouse click into a field means there is a
 *   mouse, and almost always a keyboard.
 * - It is hidden again only if the app showed it, when the field it was
 *   shown for no longer has the keyboard.
 */
internal class TouchKeyboard(private val call: (hwnd: Long, show: Boolean) -> Int) {

    enum class Action { Show, Hide, Nothing }

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tryptify-touch-keyboard").apply { isDaemon = true }
    }

    // Event thread only.
    private var shownFor: WinTouch.Target? = null
    private var watch: Timer? = null
    private var complained = false

    /** Event thread: the last finger of a gesture has lifted on [target]. */
    fun afterTouch(target: WinTouch.Target) {
        if (!enabled) return
        // The tap gives the field the keyboard a moment after the scene has
        // seen the lift: focus moves in a coroutine of Compose's.
        Timer(SETTLE_MILLIS) { evaluate(target, touched = true) }.apply {
            isRepeats = false
            start()
        }
    }

    /** Event thread: [target]'s window is going. */
    fun forget(target: WinTouch.Target) {
        if (shownFor === target) hide(target)
    }

    private fun evaluate(target: WinTouch.Target, touched: Boolean) {
        when (decide(target.access.textInputActive, touched, shownFor === target)) {
            Action.Show -> show(target)
            Action.Hide -> hide(target)
            Action.Nothing -> Unit
        }
    }

    private fun show(target: WinTouch.Target) {
        shownFor = target
        val hwnd = target.hwnd
        worker.execute { report(runCatching { call(hwnd, true) }.getOrDefault(E_FAIL)) }
        if (watch == null) {
            watch = Timer(WATCH_MILLIS) { shownFor?.let { evaluate(it, touched = false) } }.apply { start() }
        }
    }

    private fun hide(target: WinTouch.Target) {
        shownFor = null
        watch?.stop()
        watch = null
        val hwnd = target.hwnd
        worker.execute { runCatching { call(hwnd, false) } }
    }

    private fun report(hresult: Int) {
        // 0 shown, 1 Windows declined: both fine. Anything else, once.
        if (hresult >= 0 || complained) return
        complained = true
        WinTouch.log("the touch keyboard could not be asked for (0x${Integer.toHexString(hresult)})")
    }

    companion object {
        private const val SETTLE_MILLIS = 120
        private const val WATCH_MILLIS = 400
        private const val E_FAIL = -0x7FFFBFFB // 0x80004005

        val enabled: Boolean get() = System.getProperty("tryptify.touchKeyboard") != "off"

        /**
         * What to do, given whether a text field has the keyboard, whether
         * this is right after a touch, and whether the app's request is
         * what has the touch keyboard up.
         */
        fun decide(textInputActive: Boolean, touched: Boolean, shownByUs: Boolean): Action = when {
            textInputActive && touched -> Action.Show
            !textInputActive && shownByUs -> Action.Hide
            else -> Action.Nothing
        }
    }
}
