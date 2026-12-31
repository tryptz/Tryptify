package android.app

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import kotlin.reflect.KClass
import tf.tryptify.android.BackgroundTime
import tf.tryptify.android.onMain

abstract class Service : ContextWrapper(null) {
    internal var lastStart = 0
    internal var hold: BackgroundTime.Hold? = null

    open fun onCreate() = Unit
    open fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    abstract fun onBind(intent: Intent?): IBinder?
    open fun onUnbind(intent: Intent?): Boolean = false
    open fun onRebind(intent: Intent?) = Unit
    open fun onDestroy() = Unit
    open fun onTaskRemoved(rootIntent: Intent?) = Unit
    open fun onTimeout(startId: Int) = Unit
    open fun onTimeout(startId: Int, fgsType: Int) = Unit
    open fun onTrimMemory(level: Int) = Unit
    open fun onLowMemory() = Unit

    val application: Application get() = applicationContext as Application

    fun stopSelf() = ServiceHost.stop(this, null)
    fun stopSelf(startId: Int) = ServiceHost.stop(this, startId)
    fun stopSelfResult(startId: Int): Boolean = (startId == lastStart).also { ServiceHost.stop(this, startId) }

    /** Holds the app awake in the background for as long as iOS allows. There is no notification to go with it. */
    fun startForeground(id: Int, notification: Notification) = startForeground(id, notification, 0)
    fun startForeground(id: Int, notification: Notification, foregroundServiceType: Int) {
        if (hold == null) hold = BackgroundTime.hold(this::class.simpleName ?: "service")
    }

    fun stopForeground(removeNotification: Boolean) = stopForeground(if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
    fun stopForeground(notificationBehavior: Int) {
        hold?.release()
        hold = null
    }

    companion object {
        const val START_STICKY_COMPATIBILITY = 0
        const val START_STICKY = 1
        const val START_NOT_STICKY = 2
        const val START_REDELIVER_INTENT = 3
        const val START_FLAG_REDELIVERY = 1
        const val START_FLAG_RETRY = 2
        const val STOP_FOREGROUND_REMOVE = 1
        const val STOP_FOREGROUND_DETACH = 2
    }
}

/**
 * The app's services, made by the factories the app's wiring gives: Android
 * makes them by name from the manifest, which nothing here can. All of their
 * life is on the main thread, as on Android.
 */
object ServiceHost {
    private val factories = HashMap<String, () -> Service>()
    private val running = HashMap<String, Service>()
    private val started = HashSet<String>()
    private val bound = ArrayList<Pair<ServiceConnection, String>>()

    fun <T : Service> register(type: KClass<T>, make: () -> T) { factories[type.qualifiedName!!] = make }
    inline fun <reified T : Service> register(noinline make: () -> T) = register(T::class, make)

    /** The service of that class, made if it is not running. Null: no factory for it. Main thread. */
    fun obtain(className: String): Service? {
        running[className]?.let { return it }
        val make = factories[className] ?: return null
        val service = make()
        running[className] = service
        service.attach(ApplicationHost.applicationContext)
        service.onCreate()
        return service
    }

    internal fun start(intent: Intent): ComponentName? {
        val name = intent.component ?: return null
        if (name.className !in factories) {
            Log.w("ServiceHost", "no factory for ${name.className}")
            return null
        }
        onMain {
            val service = obtain(name.className) ?: return@onMain
            started += name.className
            service.onStartCommand(intent, 0, ++service.lastStart)
        }
        return name
    }

    internal fun stop(intent: Intent): Boolean {
        val name = intent.component?.className ?: return false
        val service = running[name] ?: return false
        stop(service, null)
        return true
    }

    /** [startId]: only if nothing has been started since. */
    internal fun stop(service: Service, startId: Int?) = onMain {
        if (startId != null && startId != service.lastStart) return@onMain
        val name = running.entries.firstOrNull { it.value === service }?.key ?: return@onMain
        started -= name
        endIfUnused(name)
    }

    internal fun bind(intent: Intent, connection: ServiceConnection): Boolean {
        val name = intent.component ?: return false
        if (name.className !in factories) return false
        onMain {
            val service = obtain(name.className) ?: return@onMain
            bound += connection to name.className
            val binder = service.onBind(intent)
            if (binder != null) connection.onServiceConnected(name, binder) else connection.onNullBinding(name)
        }
        return true
    }

    internal fun unbind(connection: ServiceConnection) = onMain {
        val names = bound.filter { it.first === connection }.map { it.second }
        bound.removeAll { it.first === connection }
        for (name in names) {
            if (bound.none { it.second == name }) running[name]?.onUnbind(null)
            endIfUnused(name)
        }
    }

    private fun endIfUnused(name: String) {
        if (name in started || bound.any { it.second == name }) return
        val service = running.remove(name) ?: return
        service.onDestroy()
        service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
    }

    /** The listener swiped the app away, as far as iOS tells. */
    internal fun taskRemoved() = running.values.toList().forEach { it.onTaskRemoved(null) }
}
