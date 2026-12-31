package tf.tryptify.io

import kotlin.concurrent.AtomicLong
import kotlinx.cinterop.toLong
import platform.posix.pthread_self
import platform.posix.sched_yield
import platform.posix.usleep

/**
 * A lock a thread may take again while it holds it, as `synchronized` is. The
 * streams that Java makes safe for several threads hold one each, and there
 * are many of them, nearly all used by one thread: so it is one number, with
 * no system object to make and free. A thread that must wait sleeps between
 * looks, a millisecond at the most.
 */
internal class Lock {
    private val owner = AtomicLong(0)
    private var depth = 0

    fun lock() {
        val me = pthread_self().toLong()
        if (owner.value == me) {
            depth++
            return
        }
        var looks = 0
        while (!owner.compareAndSet(0, me)) {
            looks++
            if (looks < 32) sched_yield() else usleep(minOf(1000, looks * 4).toUInt())
        }
        depth = 1
    }

    fun unlock() {
        if (--depth == 0) owner.value = 0
    }

    inline fun <R> with(block: () -> R): R {
        lock()
        try {
            return block()
        } finally {
            unlock()
        }
    }
}
