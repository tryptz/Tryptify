package java.lang

import kotlin.concurrent.atomics.AtomicReference
import kotlin.native.identityHashCode
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlinx.cinterop.toKString
import platform.Foundation.NSProcessInfo
import platform.posix._CLOCK_REALTIME
import platform.posix._CLOCK_UPTIME_RAW
import platform.posix.clock_gettime_nsec_np

object System {
    fun currentTimeMillis(): kotlin.Long = (clock_gettime_nsec_np(_CLOCK_REALTIME) / 1_000_000uL).toLong()

    /** Stands still while the phone sleeps, as Android's does. */
    fun nanoTime(): kotlin.Long = clock_gettime_nsec_np(_CLOCK_UPTIME_RAW).toLong()

    // copyInto copies as if through a copy, so a part can be moved within its own array.
    fun arraycopy(src: FloatArray, srcPos: Int, dest: FloatArray, destPos: Int, length: Int) {
        check(length); src.copyInto(dest, destPos, srcPos, srcPos + length)
    }
    fun arraycopy(src: DoubleArray, srcPos: Int, dest: DoubleArray, destPos: Int, length: Int) {
        check(length); src.copyInto(dest, destPos, srcPos, srcPos + length)
    }
    fun arraycopy(src: ByteArray, srcPos: Int, dest: ByteArray, destPos: Int, length: Int) {
        check(length); src.copyInto(dest, destPos, srcPos, srcPos + length)
    }
    fun arraycopy(src: ShortArray, srcPos: Int, dest: ShortArray, destPos: Int, length: Int) {
        check(length); src.copyInto(dest, destPos, srcPos, srcPos + length)
    }
    fun arraycopy(src: IntArray, srcPos: Int, dest: IntArray, destPos: Int, length: Int) {
        check(length); src.copyInto(dest, destPos, srcPos, srcPos + length)
    }
    fun arraycopy(src: LongArray, srcPos: Int, dest: LongArray, destPos: Int, length: Int) {
        check(length); src.copyInto(dest, destPos, srcPos, srcPos + length)
    }
    fun arraycopy(src: BooleanArray, srcPos: Int, dest: BooleanArray, destPos: Int, length: Int) {
        check(length); src.copyInto(dest, destPos, srcPos, srcPos + length)
    }
    fun arraycopy(src: CharArray, srcPos: Int, dest: CharArray, destPos: Int, length: Int) {
        check(length); src.copyInto(dest, destPos, srcPos, srcPos + length)
    }
    @Suppress("UNCHECKED_CAST")
    fun arraycopy(src: Array<*>, srcPos: Int, dest: Array<*>, destPos: Int, length: Int) {
        check(length); (src as Array<Any?>).copyInto(dest as Array<Any?>, destPos, srcPos, srcPos + length)
    }

    private fun check(length: Int) {
        if (length < 0) throw ArrayIndexOutOfBoundsException("arraycopy: length $length is negative")
    }

    fun identityHashCode(x: Any?): Int = x.identityHashCode()

    private val properties = AtomicReference(
        mapOf(
            "line.separator" to "\n",
            "file.separator" to "/",
            "path.separator" to ":",
            "os.name" to "iOS",
            "os.arch" to "aarch64",
            "java.vendor" to "Tryptify",
        ),
    )

    fun getProperty(key: String): String? = when (key) {
        "java.io.tmpdir" -> properties.load()[key] ?: platform.Foundation.NSTemporaryDirectory()
        "os.version" -> properties.load()[key] ?: NSProcessInfo.processInfo.operatingSystemVersionString
        else -> properties.load()[key]
    }
    fun getProperty(key: String, def: String?): String? = getProperty(key) ?: def

    fun setProperty(key: String, value: String): String? {
        while (true) {
            val now = properties.load()
            if (properties.compareAndSet(now, now + (key to value))) return now[key]
        }
    }

    fun getenv(name: String): String? = platform.posix.getenv(name)?.toKString()
    fun lineSeparator(): String = "\n"

    /** The app's C++ is linked into the app: there is nothing to load. A test has none of it, as on the JVM. */
    fun loadLibrary(libname: String) {
        if (!tf.tryptify.jvm.Jni.isInstalled) throw UnsatisfiedLinkError("no $libname in this program")
    }

    @OptIn(NativeRuntimeApi::class)
    fun gc() = GC.schedule()

    fun exit(status: Int): Nothing = kotlin.system.exitProcess(status)
}

class Runtime private constructor() {
    fun availableProcessors(): Int = NSProcessInfo.processInfo.activeProcessorCount.toInt().coerceAtLeast(1)
    fun maxMemory(): kotlin.Long = NSProcessInfo.processInfo.physicalMemory.toLong()
    fun gc() = System.gc()

    companion object {
        private val only = Runtime()
        fun getRuntime(): Runtime = only
    }
}
