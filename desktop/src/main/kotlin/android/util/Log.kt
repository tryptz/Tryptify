package android.util

/**
 * Android's `Log`, for the shared code that logs with it: a line on the
 * standard error stream, in logcat's shape. Like the original, every call
 * answers with a number nobody reads.
 */
object Log {
    @JvmStatic fun v(tag: String, msg: String): Int = 0

    @JvmStatic fun d(tag: String, msg: String): Int = line('D', tag, msg, null)

    @JvmStatic fun i(tag: String, msg: String): Int = line('I', tag, msg, null)

    @JvmStatic fun w(tag: String, msg: String): Int = line('W', tag, msg, null)

    @JvmStatic fun w(tag: String, msg: String, error: Throwable?): Int = line('W', tag, msg, error)

    @JvmStatic fun e(tag: String, msg: String): Int = line('E', tag, msg, null)

    @JvmStatic fun e(tag: String, msg: String, error: Throwable?): Int = line('E', tag, msg, error)

    /** Where the lines go; a test may put its own here. */
    @Volatile
    var sink: (String) -> Unit = { System.err.println(it) }

    private fun line(level: Char, tag: String, msg: String, error: Throwable?): Int {
        val text = if (error == null) "$level/$tag: $msg" else "$level/$tag: $msg: $error"
        runCatching { sink(text) }
        return text.length
    }
}
