package tf.tryptify.android

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.LocaleManager
import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.ClipboardManager
import android.content.Context
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.Vibrator
import android.os.VibratorManager
import android.os.storage.StorageManager
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import java.lang.Runnable
import java.util.concurrent.Executor
import kotlin.reflect.KClass
import platform.Foundation.NSRecursiveLock
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * What Context.getSystemService gives. A layer above this one adds its own
 * at start (the player's: [register] "audio", AudioManager::class).
 */
object SystemServices {
    private class Entry(val make: () -> Any) {
        var made: Any? = null
    }

    private val lock = NSRecursiveLock()
    private val names = HashMap<String, Entry>()
    private val classes = HashMap<String, Entry>()

    init {
        add(Context.ACTIVITY_SERVICE, ActivityManager::class) { ActivityManager() }
        add(Context.NOTIFICATION_SERVICE, NotificationManager::class) { NotificationManager() }
        add(Context.CLIPBOARD_SERVICE, ClipboardManager::class) { ClipboardManager() }
        add(Context.CONNECTIVITY_SERVICE, ConnectivityManager::class) { ConnectivityManager() }
        add(Context.WIFI_SERVICE, WifiManager::class) { WifiManager() }
        add(Context.POWER_SERVICE, PowerManager::class) { PowerManager() }
        add(Context.VIBRATOR_SERVICE, Vibrator::class) { Vibrator() }
        add("vibrator_manager", VibratorManager::class) { VibratorManager(Vibrator()) }
        add(Context.STORAGE_SERVICE, StorageManager::class) { StorageManager() }
        add(Context.SENSOR_SERVICE, SensorManager::class) { SensorManager() }
        add(Context.LOCALE_SERVICE, LocaleManager::class) { LocaleManager() }
        add(Context.KEYGUARD_SERVICE, KeyguardManager::class) { KeyguardManager() }
        add("statusbar", StatusBarManager::class) { StatusBarManager() }
        add(Context.WINDOW_SERVICE, WindowManager::class) { WindowManager() }
        add(Context.INPUT_METHOD_SERVICE, InputMethodManager::class) { InputMethodManager() }
    }

    private fun add(name: String, type: KClass<*>, make: () -> Any) {
        val entry = Entry(make)
        names[name] = entry
        classes[type.qualifiedName!!] = entry
    }

    /** Made once, the first time it is asked for. */
    fun <T : Any> register(name: String, type: KClass<T>, make: () -> T) = locked { add(name, type, make) }

    internal fun byName(name: String): Any? = locked { names[name]?.let(::get) }
    internal fun byClass(name: String): Any? = locked { classes[name]?.let(::get) }

    private fun get(entry: Entry): Any = entry.made ?: entry.make().also { entry.made = it }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}

/** Always after what the main thread has on hand, as Android's. */
internal object MainExecutor : Executor {
    override fun execute(command: Runnable) = dispatch_async(dispatch_get_main_queue()) { command.run() }
}
