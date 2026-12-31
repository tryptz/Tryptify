package android.os

import java.io.File
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSThread
import platform.Foundation.lowPowerModeEnabled
import platform.UIKit.UIDevice
import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle
import platform.posix.CLOCK_UPTIME_RAW
import platform.posix.CLOCK_MONOTONIC_RAW
import platform.posix.clock_gettime_nsec_np
import platform.posix.pthread_set_qos_class_self_np
import platform.posix.QOS_CLASS_BACKGROUND
import platform.posix.QOS_CLASS_DEFAULT
import platform.posix.QOS_CLASS_USER_INITIATED
import platform.posix.QOS_CLASS_USER_INTERACTIVE
import platform.posix.QOS_CLASS_UTILITY
import platform.posix.getpid
import platform.posix.getuid
import platform.posix.uname
import platform.posix.utsname
import tf.tryptify.android.AppLocales
import tf.tryptify.android.BackgroundTime
import tf.tryptify.android.StoragePaths
import tf.tryptify.android.askMain
import tf.tryptify.android.laterOnMain
import tf.tryptify.android.onMain
import java.util.Locale

/** What this phone is. SDK_INT is the Android whose ways the stand-ins follow: 14. */
object Build {
    private val machine: String by lazy {
        (NSProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] as? String) ?: memScoped {
            val names = alloc<utsname>()
            uname(names.ptr)
            names.machine.toKString()
        }
    }

    const val MANUFACTURER = "Apple"
    const val BRAND = "Apple"
    /** Apple's own name for the model, such as "iPhone18,1". */
    val MODEL: String get() = machine
    val DEVICE: String get() = machine
    val PRODUCT: String get() = machine
    val HARDWARE: String get() = machine
    val BOARD: String get() = machine
    val DISPLAY: String get() = "iOS ${VERSION.system}"
    val FINGERPRINT: String get() = "Apple/$machine/iOS ${VERSION.system}"
    const val ID = "iOS"
    const val TYPE = "user"
    const val TAGS = "release-keys"
    val SUPPORTED_ABIS: Array<String> = arrayOf("arm64-v8a")
    val SUPPORTED_64_BIT_ABIS: Array<String> = arrayOf("arm64-v8a")

    object VERSION {
        internal val system: String by lazy { UIDevice.currentDevice.systemVersion }
        const val SDK_INT = 34
        val RELEASE: String get() = "iOS $system"
        const val CODENAME = "REL"
        val INCREMENTAL: String get() = system
        const val SECURITY_PATCH = ""
    }

    object VERSION_CODES {
        const val BASE = 1
        const val LOLLIPOP = 21
        const val M = 23
        const val N = 24
        const val N_MR1 = 25
        const val O = 26
        const val O_MR1 = 27
        const val P = 28
        const val Q = 29
        const val R = 30
        const val S = 31
        const val S_V2 = 32
        const val TIRAMISU = 33
        const val UPSIDE_DOWN_CAKE = 34
        const val VANILLA_ICE_CREAM = 35
        const val BAKLAVA = 36
    }
}

object SystemClock {
    /** Since the phone started, without its sleep. UIKit stamps its touches with the same clock. */
    fun uptimeMillis(): Long = (clock_gettime_nsec_np(CLOCK_UPTIME_RAW.toUInt()) / 1_000_000uL).toLong()
    fun uptimeNanos(): Long = clock_gettime_nsec_np(CLOCK_UPTIME_RAW.toUInt()).toLong()

    /** Since the phone started, its sleep included. */
    fun elapsedRealtime(): Long = (clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()) / 1_000_000uL).toLong()
    fun elapsedRealtimeNanos(): Long = clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()).toLong()
    fun currentThreadTimeMillis(): Long =
        (clock_gettime_nsec_np(platform.posix.CLOCK_THREAD_CPUTIME_ID.toUInt()) / 1_000_000uL).toLong()

    fun sleep(ms: Long) = NSThread.sleepForTimeInterval(ms / 1000.0)
}

object Process {
    const val THREAD_PRIORITY_DEFAULT = 0
    const val THREAD_PRIORITY_LOWEST = 19
    const val THREAD_PRIORITY_BACKGROUND = 10
    const val THREAD_PRIORITY_FOREGROUND = -2
    const val THREAD_PRIORITY_DISPLAY = -4
    const val THREAD_PRIORITY_URGENT_DISPLAY = -8
    const val THREAD_PRIORITY_VIDEO = -10
    const val THREAD_PRIORITY_AUDIO = -16
    const val THREAD_PRIORITY_URGENT_AUDIO = -19
    const val THREAD_PRIORITY_MORE_FAVORABLE = -1
    const val THREAD_PRIORITY_LESS_FAVORABLE = 1

    fun myPid(): Int = getpid()
    fun myUid(): Int = getuid().toInt()
    fun myTid(): Int = getpid()

    /** iOS has no numbers for a thread, only how much its work matters. */
    fun setThreadPriority(priority: Int) {
        val kind = when {
            priority <= THREAD_PRIORITY_DISPLAY -> QOS_CLASS_USER_INTERACTIVE
            priority < 0 -> QOS_CLASS_USER_INITIATED
            priority == 0 -> QOS_CLASS_DEFAULT
            priority < 15 -> QOS_CLASS_UTILITY
            else -> QOS_CLASS_BACKGROUND
        }
        pthread_set_qos_class_self_np(kind, 0)
    }

    fun setThreadPriority(tid: Int, priority: Int) = setThreadPriority(priority)

    /** An app may not end itself on iOS: Apple takes it for a crash. */
    fun killProcess(pid: Int) = Unit
}

class PowerManager internal constructor() {
    /** Holds the app awake in the background for as long as iOS allows, which is well under a minute with nothing playing. */
    inner class WakeLock internal constructor(private val tag: String) {
        private var holds = 0
        private var counted = true
        private var hold: BackgroundTime.Hold? = null
        private var turn = 0

        val isHeld: Boolean get() = holds > 0
        fun setReferenceCounted(value: Boolean) { counted = value }

        fun acquire() {
            if (counted) holds++ else holds = 1
            if (hold == null) hold = BackgroundTime.hold(tag)
        }

        fun acquire(timeout: Long) {
            acquire()
            val mine = ++turn
            laterOnMain(timeout) { if (mine == turn && isHeld) release() }
        }

        fun release() {
            if (holds == 0) throw RuntimeException("WakeLock under-locked $tag")
            if (counted) holds-- else holds = 0
            if (holds == 0) {
                turn++
                hold?.release()
                hold = null
            }
        }
    }

    fun newWakeLock(levelAndFlags: Int, tag: String): WakeLock = WakeLock(tag)
    val isPowerSaveMode: Boolean get() = NSProcessInfo.processInfo.lowPowerModeEnabled
    val isInteractive: Boolean get() = tf.tryptify.android.IosHost.isForeground
    fun isIgnoringBatteryOptimizations(packageName: String): Boolean = true

    companion object {
        const val PARTIAL_WAKE_LOCK = 1
        const val ON_AFTER_RELEASE = 0x20000000
    }
}

open class VibrationEffect internal constructor(internal val strength: Double) : Parcelable {
    companion object {
        const val DEFAULT_AMPLITUDE = -1
        const val EFFECT_CLICK = 0
        const val EFFECT_DOUBLE_CLICK = 1
        const val EFFECT_TICK = 2
        const val EFFECT_HEAVY_CLICK = 5

        fun createOneShot(milliseconds: Long, amplitude: Int): VibrationEffect =
            VibrationEffect(if (amplitude < 0) 0.7 else amplitude / 255.0)

        fun createWaveform(timings: LongArray, repeat: Int): VibrationEffect = VibrationEffect(0.7)
        fun createPredefined(effectId: Int): VibrationEffect = VibrationEffect(
            when (effectId) { EFFECT_TICK -> 0.4; EFFECT_HEAVY_CLICK -> 1.0; else -> 0.7 },
        )
    }
}

/** A tap of the Taptic Engine. iOS gives an app taps, not lengths. */
open class Vibrator internal constructor() {
    fun hasVibrator(): Boolean = askMain { UIDevice.currentDevice.model.startsWith("iPhone") }
    fun hasAmplitudeControl(): Boolean = true
    fun cancel() = Unit
    fun vibrate(milliseconds: Long) = vibrate(VibrationEffect.createOneShot(milliseconds, VibrationEffect.DEFAULT_AMPLITUDE))
    fun vibrate(vibe: VibrationEffect) = onMain {
        val generator = UIImpactFeedbackGenerator(style = UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium)
        generator.impactOccurredWithIntensity(vibe.strength.coerceIn(0.0, 1.0))
    }
}

class VibratorManager internal constructor(val defaultVibrator: Vibrator)

object Environment {
    const val DIRECTORY_MUSIC = "Music"
    const val DIRECTORY_PODCASTS = "Podcasts"
    const val DIRECTORY_RINGTONES = "Ringtones"
    const val DIRECTORY_PICTURES = "Pictures"
    const val DIRECTORY_MOVIES = "Movies"
    const val DIRECTORY_DOWNLOADS = "Download"
    const val DIRECTORY_DCIM = "DCIM"
    const val DIRECTORY_DOCUMENTS = "Documents"

    const val MEDIA_MOUNTED = "mounted"
    const val MEDIA_MOUNTED_READ_ONLY = "mounted_ro"
    const val MEDIA_UNMOUNTED = "unmounted"
    const val MEDIA_UNKNOWN = "unknown"

    /** The app's Documents folder, which the listener sees in Files. */
    fun getExternalStorageDirectory(): File = File(StoragePaths.PRIMARY)
    fun getExternalStoragePublicDirectory(type: String?): File = File(getExternalStorageDirectory(), type ?: "")
    fun getExternalStorageState(): String = MEDIA_MOUNTED

    /** A picked folder iOS does not let the app into just now is a card taken out: its songs are kept. */
    fun getExternalStorageState(path: File): String =
        if (StoragePaths.isMounted(path.path)) MEDIA_MOUNTED else MEDIA_UNMOUNTED

    fun getDataDirectory(): File = File(StoragePaths.applicationSupport)
    fun isExternalStorageManager(): Boolean = false
    fun isExternalStorageEmulated(): Boolean = true
    fun isExternalStorageRemovable(): Boolean = false
}

class StatFs(path: String) {
    private val file = File(path)

    init {
        require(file.exists()) { "Invalid path: $path" }
    }

    val availableBytes: Long get() = file.usableSpace
    val freeBytes: Long get() = file.freeSpace
    val totalBytes: Long get() = file.totalSpace
    val blockSizeLong: Long get() = 4096
    val availableBlocksLong: Long get() = availableBytes / blockSizeLong
    val blockCountLong: Long get() = totalBytes / blockSizeLong
}

/** Android's checks on what the main thread does. iOS has none to switch on. */
object StrictMode {
    class ThreadPolicy {
        class Builder {
            fun detectAll() = this
            fun permitAll() = this
            fun penaltyLog() = this
            fun build() = ThreadPolicy()
        }
    }

    class VmPolicy {
        class Builder {
            fun detectAll() = this
            fun penaltyLog() = this
            fun build() = VmPolicy()
        }
    }

    fun setThreadPolicy(policy: ThreadPolicy) = Unit
    fun setVmPolicy(policy: VmPolicy) = Unit
    fun allowThreadDiskReads(): ThreadPolicy = ThreadPolicy()
    fun allowThreadDiskWrites(): ThreadPolicy = ThreadPolicy()
    fun noteSlowCall(name: String) = Unit
}

/** Marks for Android's own trace viewer. */
object Trace {
    fun beginSection(sectionName: String) = Unit
    fun endSection() = Unit
    fun isEnabled(): Boolean = false
}

object Debug {
    fun isDebuggerConnected(): Boolean = false
    fun getNativeHeapAllocatedSize(): Long = 0L
}

class OperationCanceledException(message: String? = null) : RuntimeException(message)

class CancellationSignal {
    private val gate = platform.Foundation.NSLock()
    private var cancelled = false
    private var listener: OnCancelListener? = null

    fun interface OnCancelListener {
        fun onCancel()
    }

    val isCanceled: Boolean get() { gate.lock(); return cancelled.also { gate.unlock() } }
    fun throwIfCanceled() { if (isCanceled) throw OperationCanceledException() }

    fun cancel() {
        gate.lock()
        val tell = if (cancelled) null else listener
        cancelled = true
        gate.unlock()
        tell?.onCancel()
    }

    fun setOnCancelListener(listener: OnCancelListener?) {
        gate.lock()
        this.listener = listener
        val now = cancelled
        gate.unlock()
        if (now) listener?.onCancel()
    }
}

class LocaleList(vararg list: Locale) : Parcelable {
    private val list: List<Locale> = list.distinct()

    /** Past the end Android gives null, which the phone's code never meets: here it is the app's language. */
    operator fun get(index: Int): Locale = list.getOrNull(index) ?: Locale.getDefault()
    fun size(): Int = list.size
    val isEmpty: Boolean get() = list.isEmpty()
    fun indexOf(locale: Locale): Int = list.indexOf(locale)
    fun toLanguageTags(): String = list.joinToString(",") { it.toLanguageTag() }
    override fun equals(other: Any?): Boolean = other is LocaleList && other.list == list
    override fun hashCode(): Int = list.hashCode()
    override fun toString(): String = list.toString()

    companion object {
        private val none = LocaleList()
        fun getEmptyLocaleList(): LocaleList = none
        fun forLanguageTags(list: String?): LocaleList =
            if (list.isNullOrEmpty()) none else LocaleList(*list.split(',').map { Locale.forLanguageTag(it.trim()) }.toTypedArray())

        /** The app's language first, then the phone's own list. */
        fun getDefault(): LocaleList = LocaleList(*(listOf(Locale.getDefault()) + AppLocales.phone()).toTypedArray())
        fun getAdjustedDefault(): LocaleList = getDefault()
    }
}

class UserHandle internal constructor() : Parcelable {
    companion object {
        fun myUserId(): Int = 0
    }
}
