package androidx.media3.exoplayer.upstream

/** The room a player gives its songs to load into. */
interface Allocator {
    val targetBufferBytes: Int
    val maxBufferUs: Long
}

class DefaultAllocator(override val targetBufferBytes: Int, override val maxBufferUs: Long) : Allocator

/** When a failed load is worth another try, by Media3's own rules. */
interface LoadErrorHandlingPolicy {
    /** C.TIME_UNSET: do not try again. */
    fun getRetryDelayMsFor(exception: Exception, errorCount: Int): Long
    fun getMinimumLoadableRetryCount(dataType: Int): Int
}

open class DefaultLoadErrorHandlingPolicy : LoadErrorHandlingPolicy {
    override fun getRetryDelayMsFor(exception: Exception, errorCount: Int): Long {
        val hopeless = exception is androidx.media3.common.ParserException ||
            exception is java.io.FileNotFoundException ||
            exception is java.io.InterruptedIOException ||
            exception !is java.io.IOException
        return if (hopeless) androidx.media3.common.C.TIME_UNSET else minOf((errorCount - 1) * 1000L, 5000L)
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = 3
}
