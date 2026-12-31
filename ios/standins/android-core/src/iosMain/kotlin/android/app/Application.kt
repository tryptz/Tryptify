package android.app

import android.content.ComponentCallbacks
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle

open class Application : ContextWrapper(null), ComponentCallbacks2 {
    open fun onCreate() = Unit
    open fun onTerminate() = Unit
    override fun onLowMemory() = Unit
    override fun onConfigurationChanged(newConfig: Configuration) = Unit
    override fun onTrimMemory(level: Int) { callbacks.toList().forEach { (it as? ComponentCallbacks2)?.onTrimMemory(level) } }

    private val callbacks = ArrayList<ComponentCallbacks>()
    private val watchers = ArrayList<ActivityLifecycleCallbacks>()

    fun registerComponentCallbacks(callback: ComponentCallbacks) { callbacks += callback }
    fun unregisterComponentCallbacks(callback: ComponentCallbacks) { callbacks -= callback }
    fun registerActivityLifecycleCallbacks(callback: ActivityLifecycleCallbacks) { watchers += callback }
    fun unregisterActivityLifecycleCallbacks(callback: ActivityLifecycleCallbacks) { watchers -= callback }

    internal fun tell(what: (ActivityLifecycleCallbacks) -> Unit) = watchers.toList().forEach(what)

    interface ActivityLifecycleCallbacks {
        fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?)
        fun onActivityStarted(activity: Activity)
        fun onActivityResumed(activity: Activity)
        fun onActivityPaused(activity: Activity)
        fun onActivityStopped(activity: Activity)
        fun onActivitySaveInstanceState(activity: Activity, outState: Bundle)
        fun onActivityDestroyed(activity: Activity)
    }
}

/** The one application and the one activity, and where each is in its life. Main thread. */
internal object ApplicationHost {
    /** The context under everything. */
    val root = Context()
    private var application: Application? = null
    var activity: Activity? = null
        private set

    val applicationContext: Context get() = application ?: root

    private enum class Life { CREATED, STARTED, RESUMED }

    private var life = Life.CREATED

    /** Sheets of iOS over the app: Android would have paused the activity under them. */
    private var covers = 0
    private var active = false

    fun start(make: () -> Application): Application {
        application?.let { return it }
        val made = make()
        application = made
        made.attach(root)
        made.onCreate()
        return made
    }

    fun open(make: () -> Activity, intent: Intent): Activity {
        activity?.let { return it }
        val made = make()
        activity = made
        made.attach(applicationContext)
        made.setIntent(intent)
        made.create(null)
        application?.tell { it.onActivityCreated(made, null) }
        return made
    }

    fun toStarted() {
        val it = activity ?: return
        if (life != Life.CREATED) return
        life = Life.STARTED
        it.moveToStarted()
        application?.tell { w -> w.onActivityStarted(it) }
        androidx.lifecycle.ProcessLifecycleOwner.moved(androidx.lifecycle.Lifecycle.Event.ON_START)
    }

    fun toResumed() {
        active = true
        resume()
    }

    private fun resume() {
        val it = activity ?: return
        if (!active || covers > 0 || life == Life.RESUMED) return
        toStarted()
        life = Life.RESUMED
        it.moveToResumed()
        application?.tell { w -> w.onActivityResumed(it) }
        androidx.lifecycle.ProcessLifecycleOwner.moved(androidx.lifecycle.Lifecycle.Event.ON_RESUME)
    }

    fun toPaused() {
        active = false
        pause()
    }

    private fun pause() {
        val it = activity ?: return
        if (life != Life.RESUMED) return
        life = Life.STARTED
        it.moveToPaused()
        application?.tell { w -> w.onActivityPaused(it) }
        androidx.lifecycle.ProcessLifecycleOwner.moved(androidx.lifecycle.Lifecycle.Event.ON_PAUSE)
    }

    fun toStopped() {
        val it = activity ?: return
        toPaused()
        if (life != Life.STARTED) return
        life = Life.CREATED
        it.moveToStopped()
        application?.tell { w -> w.onActivityStopped(it) }
        androidx.lifecycle.ProcessLifecycleOwner.moved(androidx.lifecycle.Lifecycle.Event.ON_STOP)
    }

    /** A picker or sheet is up. The app is told as Android tells it, which is how sign-in screens learn the listener is back. */
    fun covered() {
        covers++
        pause()
    }

    fun uncovered() {
        covers = (covers - 1).coerceAtLeast(0)
        resume()
    }

    fun trimMemory(level: Int) { application?.onTrimMemory(level) }
}
