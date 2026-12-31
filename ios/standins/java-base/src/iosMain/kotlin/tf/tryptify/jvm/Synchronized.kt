package tf.tryptify.jvm

import kotlin.contracts.InvocationKind
import kotlin.contracts.contract

/** Kotlin's synchronized, over a lock of [lock]'s own that its owner can take again (see [ObjectMonitors]). */
public inline fun <R> synchronized(lock: Any, block: () -> R): R {
    contract { callsInPlace(block, InvocationKind.EXACTLY_ONCE) }
    val held = ObjectMonitors.enter(lock)
    try {
        return block()
    } finally {
        ObjectMonitors.exit(held)
    }
}

/** Object.wait for any object; [timeoutMillis] 0 waits until woken. The lock must be held. */
internal fun waitOn(target: Any, timeoutMillis: Long) {
    require(timeoutMillis >= 0) { "timeout value is negative" }
    val held = ObjectMonitors.held(target)
    val nanos = if (timeoutMillis == 0L) -1L else java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    held.monitor.await(held.queue, nanos)
}

internal fun notifyOne(target: Any) = ObjectMonitors.held(target).queue.wakeOne()

internal fun notifyEveryone(target: Any) = ObjectMonitors.held(target).queue.wakeAll()
