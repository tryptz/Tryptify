package android.content

import android.app.ApplicationHost
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executor
import platform.Foundation.NSBundle
import tf.tryptify.android.MainExecutor
import tf.tryptify.android.StoragePaths
import tf.tryptify.android.SystemServices
import tf.tryptify.jvm.*

/**
 * There is one real context, the application's. This class is it: every
 * [ContextWrapper] (the activity, a service) passes on to it.
 */
open class Context {
    open val applicationContext: Context get() = ApplicationHost.applicationContext
    open val packageName: String get() = appId
    open val packageManager: PackageManager get() = PackageManager.shared
    open val contentResolver: ContentResolver get() = ContentResolver.shared
    open val resources: Resources get() = Resources.app
    open val assets: AssetManager get() = AssetManager.shared
    open val theme: Resources.Theme get() = Resources.app.theme
    open val mainLooper: Looper get() = Looper.getMainLooper()
    open val mainExecutor: Executor get() = MainExecutor

    // --- Folders. Application Support is the app's own, saved with the phone's
    // backup; Documents is what the listener sees in Files. By the names of
    // StoragePaths, which stay the same after an update.

    open val dataDir: File get() = File(StoragePaths.DATA)
    open val filesDir: File get() = made(File(StoragePaths.DATA, "files"))
    open val noBackupFilesDir: File
        get() {
            StoragePaths.appFolder("no_backup", backedUp = false)
            return File(StoragePaths.DATA, "no_backup")
        }

    /** Made again when it is gone, as on Android: "Clear cache" deletes it. */
    open val cacheDir: File get() = made(File(StoragePaths.CACHE))
    open val codeCacheDir: File get() = made(File(StoragePaths.CACHE, "code_cache"))
    open val externalCacheDir: File? get() = made(File(StoragePaths.CACHE, "external"))

    open fun getExternalFilesDir(type: String?): File? =
        made(File(StoragePaths.PRIMARY).let { if (type.isNullOrEmpty()) it else File(it, type) })

    open fun getExternalFilesDirs(type: String?): Array<File> = listOfNotNull(getExternalFilesDir(type)).toTypedArray()

    open fun getDir(name: String, mode: Int): File = made(File(dataDir, "app_$name"))
    open fun getFileStreamPath(name: String): File = File(filesDir, name)
    open fun getDatabasePath(name: String): File =
        if (name.startsWith("/")) File(name) else File(made(File(StoragePaths.DATA, "databases")), name)

    open fun deleteDatabase(name: String): Boolean {
        val file = getDatabasePath(name)
        for (tail in listOf("-wal", "-shm", "-journal")) File(file.path + tail).delete()
        return file.delete()
    }

    open fun deleteFile(name: String): Boolean = getFileStreamPath(name).delete()

    private fun made(folder: File): File = folder.also { it.mkdirs() }

    // --- Words and looks

    fun getString(resId: Int): String = resources.getString(resId)
    fun getString(resId: Int, vararg formatArgs: Any?): String = resources.getString(resId, *formatArgs)
    fun getText(resId: Int): CharSequence = resources.getText(resId)
    fun getColor(id: Int): Int = resources.getColor(id, theme)

    // --- Settings kept by name

    open fun getSharedPreferences(name: String, mode: Int): SharedPreferences = PreferenceFiles.open(name)
    open fun deleteSharedPreferences(name: String): Boolean = PreferenceFiles.delete(name)

    // --- Services of the system

    open fun getSystemService(name: String): Any? = SystemServices.byName(name)

    /** Not null, as the phone's code takes it. A service that no layer has registered is a fault of the app's wiring. */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> getSystemService(serviceClass: Class<T>): T =
        SystemServices.byClass(serviceClass.name) as T? ?: error("No system service ${serviceClass.name}")

    open fun checkSelfPermission(permission: String): Int = tf.tryptify.android.Permissions.check(permission)

    // --- Starting things

    open fun startActivity(intent: Intent) = startActivity(intent, null)
    open fun startActivity(intent: Intent, options: Bundle?) = tf.tryptify.android.IntentLauncher.start(this, intent)
    open fun startService(service: Intent): ComponentName? = android.app.ServiceHost.start(service)
    open fun startForegroundService(service: Intent): ComponentName? = android.app.ServiceHost.start(service)
    open fun stopService(service: Intent): Boolean = android.app.ServiceHost.stop(service)
    open fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean =
        android.app.ServiceHost.bind(service, conn)

    open fun unbindService(conn: ServiceConnection) = android.app.ServiceHost.unbind(conn)

    open fun sendBroadcast(intent: Intent) = Broadcasts.send(this, intent)
    open fun sendBroadcast(intent: Intent, receiverPermission: String?) = Broadcasts.send(this, intent)
    open fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter): Intent? = Broadcasts.register(receiver, filter, null)
    open fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter, flags: Int): Intent? =
        Broadcasts.register(receiver, filter, null)

    open fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter, broadcastPermission: String?, scheduler: Handler?): Intent? =
        Broadcasts.register(receiver, filter, scheduler)

    open fun unregisterReceiver(receiver: BroadcastReceiver) = Broadcasts.unregister(receiver)

    /** Every reader may read: the app is alone in its container. */
    open fun grantUriPermission(toPackage: String?, uri: Uri?, modeFlags: Int) = Unit
    open fun revokeUriPermission(uri: Uri?, modeFlags: Int) = Unit

    open fun createConfigurationContext(overrideConfiguration: Configuration): Context =
        ConfiguredContext(this, overrideConfiguration)

    companion object {
        const val MODE_PRIVATE = 0
        const val MODE_APPEND = 0x8000
        const val MODE_MULTI_PROCESS = 4

        const val BIND_AUTO_CREATE = 1
        const val RECEIVER_EXPORTED = 2
        const val RECEIVER_NOT_EXPORTED = 4

        const val ACTIVITY_SERVICE = "activity"
        const val ALARM_SERVICE = "alarm"
        const val AUDIO_SERVICE = "audio"
        const val BLUETOOTH_SERVICE = "bluetooth"
        const val CLIPBOARD_SERVICE = "clipboard"
        const val CONNECTIVITY_SERVICE = "connectivity"
        const val DISPLAY_SERVICE = "display"
        const val DOWNLOAD_SERVICE = "download"
        const val INPUT_METHOD_SERVICE = "input_method"
        const val KEYGUARD_SERVICE = "keyguard"
        const val LOCALE_SERVICE = "locale"
        const val MEDIA_PROJECTION_SERVICE = "media_projection"
        const val MEDIA_SESSION_SERVICE = "media_session"
        const val NOTIFICATION_SERVICE = "notification"
        const val POWER_SERVICE = "power"
        const val SENSOR_SERVICE = "sensor"
        const val STORAGE_SERVICE = "storage"
        const val USB_SERVICE = "usb"
        const val VIBRATOR_SERVICE = "vibrator"
        const val WIFI_SERVICE = "wifi"
        const val WINDOW_SERVICE = "window"

        private val appId: String by lazy { NSBundle.mainBundle.bundleIdentifier ?: "tf.monotrypt.android" }
    }
}

open class ContextWrapper(base: Context?) : Context() {
    private var wrapped: Context? = base

    val baseContext: Context get() = wrapped ?: ApplicationHost.root

    protected open fun attachBaseContext(base: Context) {
        check(wrapped == null) { "Base context already set" }
        wrapped = base
    }

    /** The system's own call, which an app's class may not make public. */
    internal fun attach(base: Context) {
        if (wrapped == null) attachBaseContext(base)
    }

    override val applicationContext: Context get() = baseContext.applicationContext
    override val resources: Resources get() = baseContext.resources
    override val packageManager: PackageManager get() = baseContext.packageManager
    override val contentResolver: ContentResolver get() = baseContext.contentResolver
    override val packageName: String get() = baseContext.packageName
    override fun getSystemService(name: String): Any? = baseContext.getSystemService(name)
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = baseContext.getSharedPreferences(name, mode)
}

private class ConfiguredContext(base: Context, configuration: Configuration) : ContextWrapper(base) {
    private val own = Resources(configuration)
    override val resources: Resources get() = own
}

/** How much memory the system would like back. */
interface ComponentCallbacks {
    fun onConfigurationChanged(newConfig: Configuration)
    fun onLowMemory()
}

interface ComponentCallbacks2 : ComponentCallbacks {
    fun onTrimMemory(level: Int)

    companion object {
        const val TRIM_MEMORY_RUNNING_MODERATE = 5
        const val TRIM_MEMORY_RUNNING_LOW = 10
        const val TRIM_MEMORY_RUNNING_CRITICAL = 15
        const val TRIM_MEMORY_UI_HIDDEN = 20
        const val TRIM_MEMORY_BACKGROUND = 40
        const val TRIM_MEMORY_MODERATE = 60
        const val TRIM_MEMORY_COMPLETE = 80
    }
}

interface ServiceConnection {
    fun onServiceConnected(name: ComponentName?, service: android.os.IBinder?)
    fun onServiceDisconnected(name: ComponentName?)
    fun onBindingDied(name: ComponentName?) {}
    fun onNullBinding(name: ComponentName?) {}
}

open class ActivityNotFoundException(message: String? = null) : RuntimeException(message)
