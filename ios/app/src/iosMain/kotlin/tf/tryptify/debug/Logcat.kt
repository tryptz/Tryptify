package tf.tryptify.debug

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import platform.posix.getpid
import tf.tryptify.android.LogTap

/** The app's own log lines as `logcat -v threadtime` prints them, from the start of the app on. */
fun logcat(): Flow<String> = flow {
    // The app must never wait for its log: what comes faster than it is read is let go.
    val lines = Channel<LogTap.Line>(4_000, BufferOverflow.DROP_OLDEST)
    val stop = LogTap.listen { lines.trySend(it) }
    try {
        val clock = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
        val pid = getpid()
        for (line in lines) {
            val head = "${clock.format(Date(line.timeMs))} ${pid.toString().padStart(5)} ${line.threadId.toString().padStart(5)} ${letter(line.priority)} ${line.tag}: "
            // logcat gives each line of a message a head of its own.
            for (part in line.message.lineSequence()) emit(head + part)
        }
    } finally {
        stop()
    }
}

private fun letter(priority: Int): Char = when (priority) {
    Log.VERBOSE -> 'V'
    Log.DEBUG -> 'D'
    Log.INFO -> 'I'
    Log.WARN -> 'W'
    Log.ERROR -> 'E'
    else -> 'F'
}
