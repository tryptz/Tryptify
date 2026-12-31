package android.app

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import java.lang.Runnable
import tf.tryptify.android.IosHost
import tf.tryptify.android.onMain

open class Activity : ContextWrapper(null) {
    private var given: Intent = Intent()
    val intent: Intent get() = given
    fun setIntent(newIntent: Intent?) { given = newIntent ?: Intent() }

    val window: Window by lazy { Window(this) }
    val application: Application get() = applicationContext as Application
    val componentName: ComponentName get() = ComponentName(packageName, this::class.qualifiedName ?: "")
    val referrer: android.net.Uri? get() = null

    var isFinishing: Boolean = false
        private set
    val isDestroyed: Boolean get() = false
    val isChangingConfigurations: Boolean get() = false
    val isInMultiWindowMode: Boolean get() = false
    val isInPictureInPictureMode: Boolean get() = false

    /** An [android.content.pm.ActivityInfo] orientation; the phone turns when one is asked for. */
    var requestedOrientation: Int
        get() = IosHost.orientation
        set(value) { IosHost.orientation = value }

    /** The keys steer the phone's volume on iOS, always. */
    var volumeControlStream: Int = 3

    // Made and moved by the host; the app's own class overrides what it needs.
    protected open fun onCreate(savedInstanceState: Bundle?) = Unit
    protected open fun onStart() = Unit
    protected open fun onResume() = Unit
    protected open fun onPostResume() = Unit
    protected open fun onPause() = Unit
    protected open fun onStop() = Unit
    protected open fun onDestroy() = Unit
    protected open fun onSaveInstanceState(outState: Bundle) = Unit
    protected open fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) = Unit
    open fun onNewIntent(intent: Intent) = Unit
    open fun onConfigurationChanged(newConfig: Configuration) = Unit
    open fun onWindowFocusChanged(hasFocus: Boolean) = Unit
    open fun onUserLeaveHint() = Unit
    open fun onLowMemory() = Unit

    internal open fun create(savedInstanceState: Bundle?) = onCreate(savedInstanceState)
    internal open fun moveToStarted() = onStart()
    internal open fun moveToResumed() { onResume(); onPostResume(); onWindowFocusChanged(true) }
    internal open fun moveToPaused() { onPause(); onWindowFocusChanged(false) }
    internal open fun moveToStopped() = onStop()

    open fun setContentView(view: View?) { view?.let { setContentView(it, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) } }
    open fun setContentView(view: View?, params: ViewGroup.LayoutParams?) {
        val decor = window.decorView as ViewGroup
        decor.removeAllViews()
        if (view != null) decor.addView(view, params ?: ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Touches and keys reach the views from iOS itself; these are only here to be overridden and called on. */
    open fun dispatchTouchEvent(ev: MotionEvent): Boolean = false
    open fun dispatchKeyEvent(event: KeyEvent): Boolean = false

    fun runOnUiThread(action: Runnable) = onMain { action.run() }

    /** Lays the app's screens out anew, with what they had saved: after a change of language. */
    open fun recreate() = ScreenGeneration.next()

    /** An iPhone app does not close itself: it goes when the listener leaves it. */
    open fun finish() { isFinishing = true }
    fun finishAndRemoveTask() = finish()
    fun moveTaskToBack(nonRoot: Boolean): Boolean = false
    fun setResult(resultCode: Int) = Unit
    fun setResult(resultCode: Int, data: Intent?) = Unit

    open fun startActivityForResult(intent: Intent, requestCode: Int) {
        startActivity(intent)
    }

    fun requestPermissions(permissions: Array<String>, requestCode: Int) =
        tf.tryptify.android.Permissions.request(permissions.toList()) { }

    fun shouldShowRequestPermissionRationale(permission: String): Boolean =
        tf.tryptify.android.Permissions.canAskAgain(permission)

    fun setShowWhenLocked(showWhenLocked: Boolean) = Unit
    fun setTurnScreenOn(turnScreenOn: Boolean) = Unit

    companion object {
        const val RESULT_OK = -1
        const val RESULT_CANCELED = 0
        const val RESULT_FIRST_USER = 1
    }
}

/** Told when the screens are to be laid out anew ([Activity.recreate]). */
internal object ScreenGeneration {
    private val listeners = ArrayList<() -> Unit>()
    fun listen(block: () -> Unit): () -> Unit {
        listeners += block
        return { listeners -= block }
    }

    fun next() = onMain { listeners.toList().forEach { it() } }
}
