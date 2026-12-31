package tf.tryptify.media.output

import java.util.concurrent.locks.ReentrantLock

internal inline fun <T> ReentrantLock.held(block: () -> T): T {
    lock()
    try {
        return block()
    } finally {
        unlock()
    }
}
