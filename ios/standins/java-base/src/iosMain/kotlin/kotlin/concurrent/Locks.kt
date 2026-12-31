package kotlin.concurrent

import java.util.concurrent.locks.Lock
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract

// Kotlin has these on the JVM only, and the phone's files import them by name.

public inline fun <T> Lock.withLock(action: () -> T): T {
    contract { callsInPlace(action, InvocationKind.EXACTLY_ONCE) }
    lock()
    try {
        return action()
    } finally {
        unlock()
    }
}

public fun thread(
    start: Boolean = true,
    isDaemon: Boolean = false,
    name: String? = null,
    priority: Int = -1,
    block: () -> Unit,
): tf.tryptify.jvm.Thread {
    val made = tf.tryptify.jvm.Thread { block() }
    if (isDaemon) made.isDaemon = true
    if (priority > 0) made.priority = priority
    if (name != null) made.name = name
    if (start) made.start()
    return made
}
