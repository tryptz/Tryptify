package tf.tryptify.jvm

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.native.concurrent.ThreadLocal
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.staticCFunction
import kotlinx.coroutines.Runnable
import platform.posix.PTHREAD_CREATE_DETACHED
import platform.posix.QOS_CLASS_DEFAULT
import platform.posix.QOS_CLASS_USER_INITIATED
import platform.posix.QOS_CLASS_USER_INTERACTIVE
import platform.posix.QOS_CLASS_UTILITY
import platform.posix.pthread_attr_destroy
import platform.posix.pthread_attr_init
import platform.posix.pthread_attr_setdetachstate
import platform.posix.pthread_attr_setstacksize
import platform.posix.pthread_attr_t
import platform.posix.pthread_create
import platform.posix.pthread_main_np
import platform.posix.pthread_set_qos_class_self_np
import platform.posix.pthread_setname_np
import platform.posix.pthread_tVar
import platform.posix.sched_yield

/** java.lang.Thread: a thread of the system's, with Java's name, priority and interrupts. */
open class Thread private constructor(
    private val target: Runnable?,
    name: String?,
    /** Whether this only stands for a thread the system, or another library, started. */
    private val adopted: Boolean,
) : Runnable {
    constructor() : this(null, null, false)
    constructor(target: Runnable?) : this(target, null, false)
    constructor(target: Runnable?, name: String) : this(target, name, false)
    constructor(name: String) : this(null, name, false)

    fun interface UncaughtExceptionHandler {
        fun uncaughtException(t: Thread, e: Throwable)
    }

    enum class State { NEW, RUNNABLE, BLOCKED, WAITING, TIMED_WAITING, TERMINATED }

    val id: Long = ids.addAndFetch(1L)
    fun threadId(): Long = id

    @Volatile
    var name: String = name ?: "Thread-${numbers.addAndFetch(1) - 1}"
        set(value) {
            field = value
            if (current === this) pthread_setname_np(value.forSystem())
        }

    /** 1 to 10. It takes effect when the thread starts, or at once when the thread sets its own. */
    @Volatile
    var priority: Int = NORM_PRIORITY
        set(value) {
            require(value in MIN_PRIORITY..MAX_PRIORITY)
            field = value
            if (current === this) applyPriority()
        }

    /** Kept for its reader only: no thread keeps an iPhone app alive. */
    @Volatile
    var isDaemon: Boolean = false

    @Volatile
    var uncaughtExceptionHandler: UncaughtExceptionHandler? = null

    private val interruptFlag = AtomicInt(0)
    val isInterrupted: Boolean get() = interruptFlag.load() != 0

    /** NEW 0, started 1, ended 2. */
    private val stage = AtomicInt(if (adopted) 1 else 0)
    val isAlive: Boolean get() = stage.load() == 1
    val state: State
        get() = when (stage.load()) {
            0 -> State.NEW
            1 -> State.RUNNABLE
            else -> State.TERMINATED
        }

    internal val parker = Parker()
    private val ending = Monitor()
    private val joining = WaitQueue()

    override fun run() {
        target?.run()
    }

    open fun start() {
        if (!stage.compareAndSet(0, 1)) throw java.lang.IllegalThreadStateException()
        val self = StableRef.create(this)
        val error = memScoped {
            val attributes = alloc<pthread_attr_t>()
            pthread_attr_init(attributes.ptr)
            pthread_attr_setdetachstate(attributes.ptr, PTHREAD_CREATE_DETACHED)
            // The system's own 512 KB is half of what a thread has on Android.
            pthread_attr_setstacksize(attributes.ptr, STACK_BYTES)
            val handle = alloc<pthread_tVar>()
            val result = pthread_create(
                handle.ptr,
                attributes.ptr,
                staticCFunction { argument ->
                    val ref = argument!!.asStableRef<Thread>()
                    val thread = ref.get()
                    ref.dispose()
                    thread.live()
                    null
                },
                self.asCPointer(),
            )
            pthread_attr_destroy(attributes.ptr)
            result
        }
        if (error != 0) {
            self.dispose()
            stage.store(0)
            // What Android throws: "pthread_create failed".
            throw OutOfMemoryError("pthread_create failed: $error")
        }
    }

    private fun live() {
        current = this
        pthread_setname_np(name.forSystem())
        applyPriority()
        try {
            autoreleasepool { run() }
        } catch (t: Throwable) {
            dispatchUncaught(this, t)
        } finally {
            ending.enter()
            stage.store(2)
            joining.wakeAll()
            ending.exit()
        }
    }

    private fun applyPriority() {
        val qos = when {
            priority < NORM_PRIORITY -> QOS_CLASS_UTILITY
            priority == NORM_PRIORITY -> QOS_CLASS_DEFAULT
            priority < 9 -> QOS_CLASS_USER_INITIATED
            else -> QOS_CLASS_USER_INTERACTIVE
        }
        pthread_set_qos_class_self_np(qos, 0)
    }

    fun interrupt() {
        interruptFlag.store(1)
        parker.unpark()
    }

    fun join() = join(0L)

    /** Waits for the thread to end, [millis] at most (0: as long as it takes). */
    fun join(millis: Long) {
        require(millis >= 0) { "timeout value is negative" }
        val deadline = if (millis == 0L) 0L else System.nanoTime() + millis * 1_000_000L
        ending.enter()
        try {
            while (isAlive) {
                val left = if (millis == 0L) -1L else deadline - System.nanoTime()
                if (millis != 0L && left <= 0L) return
                ending.await(joining, left)
            }
        } finally {
            ending.exit()
        }
    }

    override fun toString(): String = "Thread[$name,$priority,main]"

    @ThreadLocal
    private object Own {
        var thread: Thread? = null
    }

    companion object {
        const val MIN_PRIORITY = 1
        const val NORM_PRIORITY = 5
        const val MAX_PRIORITY = 10

        private const val STACK_BYTES: ULong = 2_097_152uL
        private val ids = AtomicLong(0L)
        private val numbers = AtomicInt(0)

        private var current: Thread?
            get() = Own.thread
            set(value) { Own.thread = value }

        fun currentThread(): Thread {
            current?.let { return it }
            // The main thread, or one of the system's or the coroutines'.
            val made = Thread(null, if (pthread_main_np() == 1) "main" else null, true)
            current = made
            return made
        }

        /** Whether the calling thread was interrupted; asking clears it. */
        fun interrupted(): Boolean {
            val thread = currentThread()
            return thread.interruptFlag.load() != 0 && thread.interruptFlag.exchange(0) != 0
        }

        fun sleep(millis: Long) = sleep(millis, 0)

        fun sleep(millis: Long, nanos: Int) {
            require(millis >= 0) { "timeout value is negative" }
            if (interrupted()) throw InterruptedException()
            val deadline = System.nanoTime() + millis * 1_000_000L + nanos
            val parker = currentThread().parker
            while (true) {
                val left = deadline - System.nanoTime()
                if (left <= 0) return
                parker.park(left)
                if (interrupted()) throw InterruptedException()
            }
        }

        fun `yield`() {
            sched_yield()
        }

        /** What Android has from the start: a handler that ends the app. */
        private val ending = UncaughtExceptionHandler { _, e -> terminateWithUnhandledException(e) }
        private val handler = AtomicReference<UncaughtExceptionHandler?>(ending)

        fun getDefaultUncaughtExceptionHandler(): UncaughtExceptionHandler? = handler.load()

        /**
         * Also asked for what no thread of ours ran: an exception out of a
         * coroutine, or out of a callback of the system's.
         */
        fun setDefaultUncaughtExceptionHandler(eh: UncaughtExceptionHandler?) {
            handler.store(eh)
            setUnhandledExceptionHook { throwable -> dispatchUncaught(currentThread(), throwable) }
        }

        internal fun dispatchUncaught(thread: Thread, throwable: Throwable) {
            val chosen = thread.uncaughtExceptionHandler ?: handler.load() ?: ending
            chosen.uncaughtException(thread, throwable)
        }
    }
}

/** The system keeps 63 bytes of a thread's name. */
private fun String.forSystem(): String = if (length <= 20) this else take(63).filter { it.code < 0x80 }

typealias Runnable = kotlinx.coroutines.Runnable
