package android.util

import platform.Foundation.NSLog

/** Android's log, in iOS's own, and to whoever keeps the app's (tf.tryptify.android.LogTap). */
object Log {
    const val VERBOSE = 2
    const val DEBUG = 3
    const val INFO = 4
    const val WARN = 5
    const val ERROR = 6
    const val ASSERT = 7

    fun v(tag: String?, msg: String?): Int = println(VERBOSE, tag, msg)
    fun v(tag: String?, msg: String?, tr: Throwable?): Int = println(VERBOSE, tag, msg, tr)
    fun d(tag: String?, msg: String?): Int = println(DEBUG, tag, msg)
    fun d(tag: String?, msg: String?, tr: Throwable?): Int = println(DEBUG, tag, msg, tr)
    fun i(tag: String?, msg: String?): Int = println(INFO, tag, msg)
    fun i(tag: String?, msg: String?, tr: Throwable?): Int = println(INFO, tag, msg, tr)
    fun w(tag: String?, msg: String?): Int = println(WARN, tag, msg)
    fun w(tag: String?, msg: String?, tr: Throwable?): Int = println(WARN, tag, msg, tr)
    fun w(tag: String?, tr: Throwable?): Int = println(WARN, tag, null, tr)
    fun e(tag: String?, msg: String?): Int = println(ERROR, tag, msg)
    fun e(tag: String?, msg: String?, tr: Throwable?): Int = println(ERROR, tag, msg, tr)
    fun wtf(tag: String?, msg: String?): Int = println(ASSERT, tag, msg)
    fun wtf(tag: String?, tr: Throwable): Int = println(ASSERT, tag, null, tr)
    fun wtf(tag: String?, msg: String?, tr: Throwable?): Int = println(ASSERT, tag, msg, tr)

    /** As a phone out of the box: information and up. */
    fun isLoggable(tag: String?, level: Int): Boolean = level >= INFO

    fun getStackTraceString(tr: Throwable?): String = tr?.stackTraceToString().orEmpty()

    fun println(priority: Int, tag: String?, msg: String?): Int = println(priority, tag, msg, null)

    private fun println(priority: Int, tag: String?, msg: String?, tr: Throwable?): Int {
        val text = when {
            tr == null -> msg ?: "null"
            msg.isNullOrEmpty() -> getStackTraceString(tr).trimEnd()
            else -> msg + "\n" + getStackTraceString(tr).trimEnd()
        }
        val level = "??VDIWEF".getOrElse(priority) { '?' }
        // A % of the line's own is not one of the format's.
        if (priority >= INFO || tf.tryptify.android.LogTap.echoDebug) NSLog("$level/${tag.orEmpty()}: $text".replace("%", "%%"))
        tf.tryptify.android.LogTap.put(priority, tag.orEmpty(), text)
        return text.length
    }
}
