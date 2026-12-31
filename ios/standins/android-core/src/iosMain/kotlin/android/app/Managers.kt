package android.app

import android.content.ComponentName
import android.os.LocaleList
import android.os.Parcelable
import java.io.InputStream
import java.util.concurrent.Executor
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.invoke
import kotlinx.cinterop.reinterpret
import platform.posix.RTLD_DEFAULT
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIApplication
import platform.posix.dlsym
import tf.tryptify.android.AppLocales
import tf.tryptify.android.askMain

/** Why the app last ended. iOS tells an app nothing it could read here at once, so there are none. */
class ApplicationExitInfo internal constructor(
    val reason: Int,
    val status: Int,
    val timestamp: Long,
    val description: String?,
    private val trace: InputStream?,
) : Parcelable {
    val pid: Int get() = 0
    val processName: String get() = "Tryptify"
    val importance: Int get() = 0
    val traceInputStream: InputStream? get() = trace

    companion object {
        const val REASON_UNKNOWN = 0
        const val REASON_EXIT_SELF = 1
        const val REASON_SIGNALED = 2
        const val REASON_LOW_MEMORY = 3
        const val REASON_CRASH = 4
        const val REASON_CRASH_NATIVE = 5
        const val REASON_ANR = 6
        const val REASON_INITIALIZATION_FAILURE = 7
        const val REASON_PERMISSION_CHANGE = 8
        const val REASON_EXCESSIVE_RESOURCE_USAGE = 9
        const val REASON_USER_REQUESTED = 10
        const val REASON_USER_STOPPED = 11
        const val REASON_DEPENDENCY_DIED = 12
        const val REASON_OTHER = 13
    }
}

class ActivityManager internal constructor() {
    class MemoryInfo : Parcelable {
        /** What iOS would still give this app: the limit is the app's own, not the phone's. */
        var availMem: Long = 0
        var totalMem: Long = 0
        var threshold: Long = 0
        var lowMemory: Boolean = false
    }

    class RunningAppProcessInfo {
        var importance: Int = IMPORTANCE_FOREGROUND

        companion object {
            const val IMPORTANCE_FOREGROUND = 100
            const val IMPORTANCE_FOREGROUND_SERVICE = 125
            const val IMPORTANCE_CACHED = 400
        }
    }

    fun getMemoryInfo(outInfo: MemoryInfo) {
        outInfo.totalMem = NSProcessInfo.processInfo.physicalMemory.toLong()
        val left = left?.invoke()?.toLong() ?: 0L
        // 0 on the simulator, which sets no limit.
        outInfo.availMem = if (left > 0) left else outInfo.totalMem / 2
        outInfo.threshold = 100L * 1024 * 1024
        outInfo.lowMemory = outInfo.availMem < outInfo.threshold
    }

    /** os_proc_available_memory: iOS has it, but Kotlin's list of iOS's functions does not. */
    private val left by lazy { dlsym(RTLD_DEFAULT, "os_proc_available_memory")?.reinterpret<CFunction<() -> ULong>>() }

    val isLowRamDevice: Boolean get() = false

    /** In megabytes, for caches sized by it: half of what iOS lets the app take, so the C++ has room too. */
    val memoryClass: Int get() = (MemoryInfo().also { getMemoryInfo(it) }.availMem / 2 / (1024 * 1024)).toInt().coerceIn(128, 1024)
    val largeMemoryClass: Int get() = memoryClass

    fun getHistoricalProcessExitReasons(packageName: String?, pid: Int, maxNum: Int): List<ApplicationExitInfo> = emptyList()

    companion object {
        fun getMyMemoryState(outState: RunningAppProcessInfo) {
            outState.importance = if (tf.tryptify.android.IosHost.isForeground) RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            else RunningAppProcessInfo.IMPORTANCE_CACHED
        }
    }
}

/** The language picked for this app alone. */
class LocaleManager internal constructor() {
    var applicationLocales: LocaleList
        get() = LocaleList.forLanguageTags(AppLocales.picked)
        set(value) = AppLocales.pick(value.toLanguageTags())

    val systemLocales: LocaleList get() = LocaleList(*AppLocales.phone().toTypedArray())
}

class KeyguardManager internal constructor() {
    val isKeyguardLocked: Boolean get() = isDeviceLocked
    val isDeviceLocked: Boolean get() = askMain { !UIApplication.sharedApplication.isProtectedDataAvailable() }
    val isDeviceSecure: Boolean get() = true
}

/** Quick Settings tiles are Android's: asked to add one, it answers that it cannot. */
class StatusBarManager internal constructor() {
    fun requestAddTileService(
        tileServiceComponentName: ComponentName,
        tileLabel: CharSequence,
        icon: Any?,
        resultExecutor: Executor,
        resultCallback: (Int) -> Unit,
    ) = resultExecutor.execute { resultCallback(TILE_ADD_REQUEST_ERROR_APP_NOT_IN_FOREGROUND) }

    companion object {
        const val TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED = 0
        const val TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED = 1
        const val TILE_ADD_REQUEST_RESULT_TILE_ADDED = 2
        const val TILE_ADD_REQUEST_ERROR_APP_NOT_IN_FOREGROUND = 1004
    }
}
