package android.os

import java.lang.Runnable
import java.lang.Thread
import java.util.concurrent.Executor
import kotlinx.cinterop.autoreleasepool
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.NSThread
import platform.Foundation.dateWithTimeIntervalSinceNow
import tf.tryptify.android.laterOnMain
import kotlin.concurrent.Volatile
import kotlin.native.concurrent.ThreadLocal

class Message {
    var what: Int = 0
    var arg1: Int = 0
    var arg2: Int = 0
    var obj: Any? = null
    var target: Handler? = null
    var callback: Runnable? = null
    var `when`: Long = 0L
        internal set
    private var bundle: Bundle? = null

    var data: Bundle
        get() = bundle ?: Bundle().also { bundle = it }
        set(value) { bundle = value }

    fun peekData(): Bundle? = bundle
    fun sendToTarget() { target!!.sendMessage(this) }
    fun recycle() = Unit
    fun setAsynchronous(async: Boolean) = Unit
    fun copyFrom(o: Message) { what = o.what; arg1 = o.arg1; arg2 = o.arg2; obj = o.obj; bundle = o.bundle?.let { Bundle(it) } }

    companion object {
        fun obtain(): Message = Message()
        fun obtain(h: Handler?): Message = Message().also { it.target = h }
        fun obtain(h: Handler?, callback: Runnable?): Message = obtain(h).also { it.callback = callback }
        fun obtain(h: Handler?, what: Int): Message = obtain(h).also { it.what = what }
        fun obtain(h: Handler?, what: Int, obj: Any?): Message = obtain(h, what).also { it.obj = obj }
        fun obtain(h: Handler?, what: Int, arg1: Int, arg2: Int): Message = obtain(h, what).also { it.arg1 = arg1; it.arg2 = arg2 }
        fun obtain(h: Handler?, what: Int, arg1: Int, arg2: Int, obj: Any?): Message = obtain(h, what, arg1, arg2).also { it.obj = obj }
        fun obtain(orig: Message): Message = Message().also { it.copyFrom(orig); it.target = orig.target; it.callback = orig.callback }
    }
}

/**
 * Messages in the order they are due, those due together in the order they
 * were sent. [wake] is told when the first one is due sooner than before.
 */
class MessageQueue internal constructor(private val clock: () -> Long = SystemClock::uptimeMillis, private val wake: (Long) -> Unit) {
    internal val gate = NSCondition()
    private val waiting = ArrayList<Message>()
    internal var quitting = false
        private set

    val isIdle: Boolean get() = locked { waiting.isEmpty() || waiting[0].`when` > clock() }

    internal inline fun <T> locked(block: () -> T): T {
        gate.lock()
        try {
            return block()
        } finally {
            gate.unlock()
        }
    }

    /** False once the looper has quit. */
    internal fun add(message: Message, due: Long): Boolean {
        val first = locked {
            if (quitting) return false
            message.`when` = due
            var at = waiting.size
            // To the front only when asked: due 0 is before all others.
            while (at > 0 && (waiting[at - 1].`when` > due || (due == 0L && waiting[at - 1].`when` == 0L))) at--
            waiting.add(at, message)
            gate.signal()
            at == 0
        }
        if (first) wake(due)
        return true
    }

    internal fun removeIf(which: (Message) -> Boolean) { locked { waiting.removeAll(which) } }
    internal fun any(which: (Message) -> Boolean): Boolean = locked { waiting.any(which) }

    /** The next message due by [until], or null. */
    internal fun poll(until: Long): Message? = locked { if (waiting.isNotEmpty() && waiting[0].`when` <= until) waiting.removeAt(0) else null }
    internal fun nextDue(): Long? = locked { waiting.firstOrNull()?.`when` }

    /** Waits for the next message. Null: the looper has quit. */
    internal fun take(): Message? {
        gate.lock()
        try {
            while (true) {
                val next = waiting.firstOrNull()
                if (next == null) {
                    if (quitting) return null
                    gate.wait()
                    continue
                }
                val left = next.`when` - clock()
                if (left <= 0) return waiting.removeAt(0)
                // The thread's own pool would hold every one of these dates until it ends.
                autoreleasepool { gate.waitUntilDate(NSDate.dateWithTimeIntervalSinceNow(left / 1000.0)) }
            }
        } finally {
            gate.unlock()
        }
    }

    internal fun quit(safely: Boolean) = locked {
        quitting = true
        val now = clock()
        if (safely) waiting.removeAll { it.`when` > now } else waiting.clear()
        gate.broadcast()
    }
}

class Looper private constructor(private val own: Thread?, main: Boolean) {
    val thread: Thread get() = own ?: error("the main thread is iOS's own")

    val queue: MessageQueue = if (main) MessageQueue { due -> plan(due) } else MessageQueue { }

    val isCurrentThread: Boolean get() = myLooper() === this

    fun quit() {
        check(this !== mainLooper) { "Main thread not allowed to quit." }
        queue.quit(safely = false)
    }

    fun quitSafely() {
        check(this !== mainLooper) { "Main thread not allowed to quit." }
        queue.quit(safely = true)
    }

    /** When the main thread is next to look, so that it is asked once for a time and not once a message. */
    private var planned = Long.MAX_VALUE

    private fun plan(due: Long) {
        val sooner = queue.locked { (due < planned).also { if (it) planned = due } }
        if (sooner) laterOnMain(due - SystemClock.uptimeMillis()) { drainMain(due) }
    }

    /** What is due now, and no more: what these send comes after the screen has had its turn. */
    private fun drainMain(asked: Long) {
        // One planned before a sooner one took its place; that one plans again what is left.
        if (!queue.locked { (planned == asked).also { if (it) planned = Long.MAX_VALUE } }) return
        val now = SystemClock.uptimeMillis()
        while (true) {
            val message = queue.poll(now) ?: break
            message.target?.dispatchMessage(message)
        }
        queue.nextDue()?.let { plan(it) }
    }

    companion object {
        private val mainLooper = Looper(null, main = true)

        fun getMainLooper(): Looper = mainLooper
        fun myLooper(): Looper? = if (NSThread.isMainThread) mainLooper else Current.looper
        fun myQueue(): MessageQueue = myLooper()!!.queue

        fun prepare() {
            check(myLooper() == null) { "Only one Looper may be created per thread" }
            Current.looper = Looper(Thread.currentThread(), main = false)
        }

        fun loop() {
            val me = checkNotNull(Current.looper) { "No Looper; Looper.prepare() wasn't called on this thread." }
            while (true) {
                val message = me.queue.take() ?: return
                autoreleasepool { message.target?.dispatchMessage(message) }
            }
        }
    }
}

@ThreadLocal
private object Current {
    var looper: Looper? = null
}

open class Handler(val looper: Looper, private val callback: Callback? = null) {
    @Deprecated("Name the looper")
    constructor() : this(Looper.myLooper() ?: throw RuntimeException("Can't create handler inside thread that has not called Looper.prepare()"))

    @Deprecated("Name the looper")
    constructor(callback: Callback?) : this(
        Looper.myLooper() ?: throw RuntimeException("Can't create handler inside thread that has not called Looper.prepare()"), callback,
    )

    fun interface Callback {
        fun handleMessage(msg: Message): Boolean
    }

    open fun handleMessage(msg: Message) = Unit

    open fun dispatchMessage(msg: Message) {
        val run = msg.callback
        if (run != null) return run.run()
        if (callback?.handleMessage(msg) == true) return
        handleMessage(msg)
    }

    fun post(r: Runnable): Boolean = sendMessageDelayed(wrap(r, null), 0)
    fun postDelayed(r: Runnable, delayMillis: Long): Boolean = sendMessageDelayed(wrap(r, null), delayMillis)
    fun postDelayed(r: Runnable, token: Any?, delayMillis: Long): Boolean = sendMessageDelayed(wrap(r, token), delayMillis)
    fun postAtTime(r: Runnable, uptimeMillis: Long): Boolean = sendMessageAtTime(wrap(r, null), uptimeMillis)
    fun postAtTime(r: Runnable, token: Any?, uptimeMillis: Long): Boolean = sendMessageAtTime(wrap(r, token), uptimeMillis)
    fun postAtFrontOfQueue(r: Runnable): Boolean = sendMessageAtFrontOfQueue(wrap(r, null))

    private fun wrap(r: Runnable, token: Any?) = Message().also { it.callback = r; it.obj = token }

    fun sendMessage(msg: Message): Boolean = sendMessageDelayed(msg, 0)
    fun sendMessageDelayed(msg: Message, delayMillis: Long): Boolean =
        sendMessageAtTime(msg, SystemClock.uptimeMillis() + delayMillis.coerceAtLeast(0))

    open fun sendMessageAtTime(msg: Message, uptimeMillis: Long): Boolean {
        msg.target = this
        // 0 means the front of the queue; no time asked for is that early.
        return looper.queue.add(msg, uptimeMillis.coerceAtLeast(1))
    }

    fun sendMessageAtFrontOfQueue(msg: Message): Boolean {
        msg.target = this
        return looper.queue.add(msg, 0)
    }

    fun sendEmptyMessage(what: Int): Boolean = sendMessage(obtainMessage(what))
    fun sendEmptyMessageDelayed(what: Int, delayMillis: Long): Boolean = sendMessageDelayed(obtainMessage(what), delayMillis)
    fun sendEmptyMessageAtTime(what: Int, uptimeMillis: Long): Boolean = sendMessageAtTime(obtainMessage(what), uptimeMillis)

    fun obtainMessage(): Message = Message.obtain(this)
    fun obtainMessage(what: Int): Message = Message.obtain(this, what)
    fun obtainMessage(what: Int, obj: Any?): Message = Message.obtain(this, what, obj)
    fun obtainMessage(what: Int, arg1: Int, arg2: Int): Message = Message.obtain(this, what, arg1, arg2)
    fun obtainMessage(what: Int, arg1: Int, arg2: Int, obj: Any?): Message = Message.obtain(this, what, arg1, arg2, obj)

    fun removeCallbacks(r: Runnable) = looper.queue.removeIf { it.target === this && it.callback === r }
    fun removeCallbacks(r: Runnable, token: Any?) =
        looper.queue.removeIf { it.target === this && it.callback === r && (token == null || it.obj === token) }

    fun removeMessages(what: Int) = looper.queue.removeIf { it.target === this && it.callback == null && it.what == what }
    fun removeMessages(what: Int, obj: Any?) =
        looper.queue.removeIf { it.target === this && it.callback == null && it.what == what && (obj == null || it.obj === obj) }

    /** A null token takes away everything this handler sent. */
    fun removeCallbacksAndMessages(token: Any?) =
        looper.queue.removeIf { it.target === this && (token == null || it.obj === token) }

    fun hasMessages(what: Int): Boolean = looper.queue.any { it.target === this && it.callback == null && it.what == what }
    fun hasMessages(what: Int, obj: Any?): Boolean =
        looper.queue.any { it.target === this && it.callback == null && it.what == what && (obj == null || it.obj === obj) }

    fun hasCallbacks(r: Runnable): Boolean = looper.queue.any { it.target === this && it.callback === r }

    companion object {
        fun createAsync(looper: Looper): Handler = Handler(looper)
        fun createAsync(looper: Looper, callback: Callback): Handler = Handler(looper, callback)
    }
}

open class HandlerThread(name: String, private val asked: Int = Process.THREAD_PRIORITY_DEFAULT) : Thread(name) {
    private val ready = NSCondition()

    @Volatile
    private var made: Looper? = null

    protected open fun onLooperPrepared() = Unit

    override fun run() {
        Looper.prepare()
        ready.lock()
        made = Looper.myLooper()
        ready.broadcast()
        ready.unlock()
        Process.setThreadPriority(asked)
        onLooperPrepared()
        Looper.loop()
    }

    /** Waits for the thread to be up. Null before start() and after it has ended. */
    val looper: Looper
        get() {
            made?.let { return it }
            ready.lock()
            try {
                while (made == null) ready.wait()
            } finally {
                ready.unlock()
            }
            return made!!
        }

    fun quit(): Boolean = made?.quit() != null
    fun quitSafely(): Boolean = made?.quitSafely() != null
}

/** An executor over a handler's thread. */
class HandlerExecutor(private val handler: Handler) : Executor {
    override fun execute(command: Runnable) { handler.post(command) }
}
