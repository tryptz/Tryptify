package android.view.inputmethod

import android.view.View
import platform.UIKit.endEditing
import tf.tryptify.android.askMain
import tf.tryptify.android.currentWindow

class InputMethodManager internal constructor() {
    fun hideSoftInputFromWindow(windowToken: Any?, flags: Int): Boolean = askMain { currentWindow()?.endEditing(true) ?: false }
    fun showSoftInput(view: View, flags: Int): Boolean = askMain { view.uiView.becomeFirstResponder() }

    companion object {
        const val SHOW_IMPLICIT = 1
        const val HIDE_IMPLICIT_ONLY = 1
    }
}
