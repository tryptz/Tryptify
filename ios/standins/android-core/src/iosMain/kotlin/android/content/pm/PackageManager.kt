package android.content.pm

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import platform.Foundation.NSBundle

class ApplicationInfo {
    var packageName: String = ""
    var flags: Int = 0
    var targetSdkVersion: Int = 36

    companion object {
        const val FLAG_DEBUGGABLE = 2
    }
}

/** A certificate that signed the app. Apple signs an iPhone app; it has none of its own to show. */
class Signature(private val bytes: ByteArray) {
    fun toByteArray(): ByteArray = bytes.copyOf()
}

class SigningInfo internal constructor(val apkContentsSigners: Array<Signature>) {
    val signingCertificateHistory: Array<Signature> get() = apkContentsSigners
    fun hasMultipleSigners(): Boolean = false
}

class PackageInfo {
    var packageName: String = ""
    var versionName: String? = null
    var versionCode: Int = 0
    var longVersionCode: Long = 0
    var signatures: Array<Signature>? = null
    var signingInfo: SigningInfo? = null
    var applicationInfo: ApplicationInfo? = null
}

class PackageManager private constructor() {
    open class NameNotFoundException(name: String? = null) : Exception(name)

    fun getPackageInfo(packageName: String, flags: Int): PackageInfo {
        val bundle = NSBundle.mainBundle
        if (packageName != bundle.bundleIdentifier) throw NameNotFoundException(packageName)
        fun entry(key: String) = bundle.objectForInfoDictionaryKey(key) as? String
        return PackageInfo().also {
            it.packageName = packageName
            it.versionName = entry("CFBundleShortVersionString")
            it.longVersionCode = entry("CFBundleVersion")?.toLongOrNull() ?: 0
            it.versionCode = it.longVersionCode.toInt()
            it.applicationInfo = ApplicationInfo().also { app -> app.packageName = packageName }
        }
    }

    /** Opens the app itself; no other app can be opened by its name on an iPhone. */
    fun getLaunchIntentForPackage(packageName: String): Intent? {
        if (packageName != NSBundle.mainBundle.bundleIdentifier) return null
        return Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun checkPermission(permission: String, packageName: String): Int = tf.tryptify.android.Permissions.check(permission)

    fun hasSystemFeature(featureName: String): Boolean = featureName in features

    internal fun resolveActivity(intent: Intent): ComponentName? =
        if (tf.tryptify.android.IntentLauncher.canStart(intent)) ComponentName("ios", intent.action ?: "") else null

    fun canOpen(uri: Uri): Boolean = tf.tryptify.android.IntentLauncher.canOpen(uri)

    companion object {
        const val PERMISSION_GRANTED = 0
        const val PERMISSION_DENIED = -1
        const val GET_SIGNATURES = 0x40
        const val GET_SIGNING_CERTIFICATES = 0x08000000
        const val GET_META_DATA = 0x80
        const val MATCH_DEFAULT_ONLY = 0x10000
        const val FEATURE_AUDIO_LOW_LATENCY = "android.hardware.audio.low_latency"
        const val FEATURE_BLUETOOTH = "android.hardware.bluetooth"
        const val FEATURE_USB_HOST = "android.hardware.usb.host"

        private val features = setOf(FEATURE_AUDIO_LOW_LATENCY, FEATURE_BLUETOOTH)

        internal val shared = PackageManager()
    }
}

open class ServiceInfo {
    companion object {
        const val FOREGROUND_SERVICE_TYPE_MANIFEST = -1
        const val FOREGROUND_SERVICE_TYPE_NONE = 0
        const val FOREGROUND_SERVICE_TYPE_DATA_SYNC = 1
        const val FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK = 2
        const val FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE = 16
        const val FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION = 32
        const val FOREGROUND_SERVICE_TYPE_SPECIAL_USE = 1 shl 30
        const val FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING = 1 shl 13
    }
}

open class ActivityInfo {
    companion object {
        const val SCREEN_ORIENTATION_UNSPECIFIED = -1
        const val SCREEN_ORIENTATION_LANDSCAPE = 0
        const val SCREEN_ORIENTATION_PORTRAIT = 1
        const val SCREEN_ORIENTATION_USER = 2
        const val SCREEN_ORIENTATION_SENSOR = 4
        const val SCREEN_ORIENTATION_NOSENSOR = 5
        const val SCREEN_ORIENTATION_SENSOR_LANDSCAPE = 6
        const val SCREEN_ORIENTATION_SENSOR_PORTRAIT = 7
        const val SCREEN_ORIENTATION_REVERSE_LANDSCAPE = 8
        const val SCREEN_ORIENTATION_REVERSE_PORTRAIT = 9
        const val SCREEN_ORIENTATION_FULL_SENSOR = 10
        const val SCREEN_ORIENTATION_USER_LANDSCAPE = 11
        const val SCREEN_ORIENTATION_USER_PORTRAIT = 12
        const val SCREEN_ORIENTATION_FULL_USER = 13
        const val SCREEN_ORIENTATION_LOCKED = 14
        const val CONFIG_ORIENTATION = 0x80
        const val CONFIG_SCREEN_SIZE = 0x400
    }
}
