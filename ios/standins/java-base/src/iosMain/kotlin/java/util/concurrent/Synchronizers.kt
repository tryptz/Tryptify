package java.util.concurrent

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class CountDownLatch(count: Int) {
    init { require(count >= 0) { "count < 0" } }

    private val lock = ReentrantLock()
    private val zero = lock.newCondition()
    private var left = count.toLong()

    val count: Long get() = lock.withLock { left }

    fun countDown() = lock.withLock {
        if (left > 0 && --left == 0L) zero.signalAll()
    }

    fun await() = lock.withLock { while (left > 0) zero.await() }

    /** Whether it reached zero in time. */
    fun await(timeout: Long, unit: TimeUnit): Boolean = lock.withLock {
        var nanos = unit.toNanos(timeout)
        while (left > 0) {
            if (nanos <= 0) return false
            nanos = zero.awaitNanos(nanos)
        }
        true
    }
}

class Semaphore(permits: Int, @Suppress("UNUSED_PARAMETER") fair: Boolean) {
    constructor(permits: Int) : this(permits, false)

    private val lock = ReentrantLock()
    private val freed = lock.newCondition()
    private var free = permits

    fun availablePermits(): Int = lock.withLock { free }

    fun acquire() = acquire(1)
    fun acquire(permits: Int) = lock.withLock {
        while (free < permits) freed.await()
        free -= permits
    }
    fun tryAcquire(): Boolean = lock.withLock { if (free < 1) false else { free--; true } }
    fun tryAcquire(timeout: Long, unit: TimeUnit): Boolean = lock.withLock {
        var nanos = unit.toNanos(timeout)
        while (free < 1) {
            if (nanos <= 0) return false
            nanos = freed.awaitNanos(nanos)
        }
        free--
        true
    }
    fun release() = release(1)
    fun release(permits: Int) = lock.withLock {
        free += permits
        freed.signalAll()
    }
}

typealias CancellationException = kotlinx.coroutines.CancellationException

class ExecutionException(message: String?, cause: Throwable?) : Exception(message, cause) {
    constructor(cause: Throwable?) : this(cause?.toString(), cause)
}
class TimeoutException(message: String? = null) : Exception(message)
class RejectedExecutionException(message: String? = null) : RuntimeException(message)
