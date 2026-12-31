package tf.tryptify.media.player

import kotlinx.cinterop.autoreleasepool
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.NSQualityOfServiceUserInteractive
import platform.Foundation.NSThread
import platform.Foundation.dateWithTimeIntervalSinceNow
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * A thread that does what it is told in order, and calls [tick] between: as
 * often as the last tick asked for, or not at all until something is posted.
 */
internal class PlaybackThread(
    private val name: String,
    /** Milliseconds to the next one, or [NEVER]. */
    private val tick: () -> Long,
) {
    private val lock = NSCondition()
    private val queue = ArrayDeque<() -> Unit>()
    private var quitting = false
    @Volatile private var thread: NSThread? = null

    fun start() {
        val made = NSThread { run() }
        made.name = name
        made.qualityOfService = NSQualityOfServiceUserInteractive
        // The decoders and the DSP run on it, and they are used to Android's megabyte.
        made.stackSize = 2uL * 1024uL * 1024uL
        thread = made
        made.start()
    }

    /** False when the thread has been told to go. */
    fun post(block: () -> Unit): Boolean {
        lock.lock()
        val taken = !quitting
        if (taken) {
            queue.addLast(block)
            lock.signal()
        }
        lock.unlock()
        return taken
    }

    /** What is queued is still done; nothing after it is taken. */
    fun quit() {
        lock.lock()
        quitting = true
        lock.signal()
        lock.unlock()
    }

    fun isCurrent(): Boolean = NSThread.currentThread === thread || NSThread.currentThread == thread

    private fun run() {
        var due: TimeSource.Monotonic.ValueTimeMark? = null
        while (true) {
            var next: (() -> Unit)? = null
            var stop = false
            lock.lock()
            while (queue.isEmpty() && !quitting) {
                val at = due
                if (at == null) {
                    lock.wait()
                } else {
                    val left = -at.elapsedNow().inWholeMicroseconds
                    if (left <= 0) break
                    // A pool of its own: this thread's would hold every one of these dates until it ends.
                    autoreleasepool { lock.waitUntilDate(NSDate.dateWithTimeIntervalSinceNow(left / 1_000_000.0)) }
                }
            }
            if (queue.isNotEmpty()) next = queue.removeFirst() else stop = quitting
            lock.unlock()
            if (stop) return
            autoreleasepool {
                if (next != null) {
                    next()
                    // A command changes what is to be done: look at once.
                    due = TimeSource.Monotonic.markNow()
                } else {
                    val started = TimeSource.Monotonic.markNow()
                    val delayMs = tick()
                    due = if (delayMs == NEVER) null else started + delayMs.milliseconds
                }
            }
        }
    }

    companion object {
        const val NEVER = -1L
    }
}
