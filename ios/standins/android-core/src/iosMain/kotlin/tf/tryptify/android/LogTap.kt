package tf.tryptify.android

import platform.Foundation.NSDate
import platform.Foundation.NSLock
import platform.Foundation.timeIntervalSince1970
import platform.posix.pthread_mach_thread_np
import platform.posix.pthread_self
import kotlin.concurrent.Volatile

/**
 * The app's log lines as they are written. On Android the app's log screen
 * reads logcat; an iPhone app cannot read iOS's log back live, so it listens
 * here instead.
 */
object LogTap {
    class Line(val timeMs: Long, val threadId: Int, val priority: Int, val tag: String, val message: String)

    private const val KEPT = 2_000
    private val lock = NSLock()
    private val recent = ArrayDeque<Line>()

    @Volatile
    private var listeners: List<(Line) -> Unit> = emptyList()

    /** Debug and verbose lines in Xcode's console too. */
    @Volatile
    var echoDebug: Boolean = false

    /** The lines so far, then each new one, on the thread that wrote it: be quick, and write no log line. */
    fun listen(listener: (Line) -> Unit): () -> Unit {
        val sofar: List<Line>
        lock.lock()
        sofar = recent.toList()
        listeners = listeners + listener
        lock.unlock()
        sofar.forEach(listener)
        return {
            lock.lock()
            listeners = listeners - listener
            lock.unlock()
        }
    }

    internal fun put(priority: Int, tag: String, message: String) {
        val line = Line(
            (NSDate().timeIntervalSince1970 * 1000).toLong(), pthread_mach_thread_np(pthread_self()).toInt(), priority, tag, message,
        )
        lock.lock()
        recent.addLast(line)
        if (recent.size > KEPT) recent.removeFirst()
        val told = listeners
        lock.unlock()
        told.forEach { it(line) }
    }
}
