package java.util.concurrent.locks

import java.lang.System
import java.util.concurrent.TimeUnit
import tf.tryptify.jvm.InterruptedException
import tf.tryptify.jvm.Monitor
import tf.tryptify.jvm.Thread
import tf.tryptify.jvm.WaitQueue

interface Lock {
    fun lock()
    fun lockInterruptibly()
    fun tryLock(): Boolean
    fun tryLock(time: Long, unit: TimeUnit): Boolean
    fun unlock()
    fun newCondition(): Condition
}

interface Condition {
    fun await()
    fun await(time: Long, unit: TimeUnit): Boolean
    /** The nanoseconds left, 0 or less when they ran out. */
    fun awaitNanos(nanosTimeout: Long): Long
    fun awaitUninterruptibly()
    fun signal()
    fun signalAll()
}

class ReentrantLock(val isFair: Boolean) : Lock {
    constructor() : this(false)

    private val monitor = Monitor()

    val isLocked: Boolean get() = monitor.isHeld
    val isHeldByCurrentThread: Boolean get() = monitor.heldByMe
    val holdCount: Int get() = monitor.holdCount

    override fun lock() = monitor.enter()

    /** Interrupted before it asks, it gives up; once it waits for the lock itself, it has it first. */
    override fun lockInterruptibly() {
        if (Thread.interrupted()) throw InterruptedException()
        monitor.enter()
    }

    override fun tryLock(): Boolean = monitor.tryEnter()

    override fun tryLock(time: Long, unit: TimeUnit): Boolean {
        if (Thread.interrupted()) throw InterruptedException()
        if (monitor.tryEnter()) return true
        val deadline = System.nanoTime() + unit.toNanos(time)
        while (true) {
            val left = deadline - System.nanoTime()
            if (left <= 0) return false
            LockSupport.parkNanos(minOf(left, 500_000L))
            if (Thread.interrupted()) throw InterruptedException()
            if (monitor.tryEnter()) return true
        }
    }

    override fun unlock() = monitor.exit()

    override fun newCondition(): Condition = object : Condition {
        private val queue = WaitQueue()

        override fun await() { monitor.await(queue, -1L) }
        override fun await(time: Long, unit: TimeUnit): Boolean = awaitNanos(unit.toNanos(time)) > 0
        override fun awaitNanos(nanosTimeout: Long): Long = monitor.await(queue, maxOf(0L, nanosTimeout))
        override fun awaitUninterruptibly() { monitor.await(queue, -1L, interruptible = false) }
        override fun signal() {
            owned()
            queue.wakeOne()
        }
        override fun signalAll() {
            owned()
            queue.wakeAll()
        }
        private fun owned() {
            if (!monitor.heldByMe) throw java.lang.IllegalMonitorStateException()
        }
    }
}

object LockSupport {
    /** Returns at once when the thread is interrupted or was unparked before. */
    fun park() {
        val thread = Thread.currentThread()
        if (!thread.isInterrupted) thread.parker.park(-1L)
    }

    fun parkNanos(nanos: Long) {
        val thread = Thread.currentThread()
        if (nanos > 0 && !thread.isInterrupted) thread.parker.park(nanos)
    }

    fun parkNanos(@Suppress("UNUSED_PARAMETER") blocker: Any?, nanos: Long) = parkNanos(nanos)

    fun unpark(thread: Thread?) {
        thread?.parker?.unpark()
    }
}
