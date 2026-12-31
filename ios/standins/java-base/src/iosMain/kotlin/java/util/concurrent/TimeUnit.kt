package java.util.concurrent

/** Conversions round towards zero and stop at the largest Long, as Java's do. */
enum class TimeUnit(private val nanos: Long) {
    NANOSECONDS(1L),
    MICROSECONDS(1_000L),
    MILLISECONDS(1_000_000L),
    SECONDS(1_000_000_000L),
    MINUTES(60_000_000_000L),
    HOURS(3_600_000_000_000L),
    DAYS(86_400_000_000_000L);

    fun convert(sourceDuration: Long, sourceUnit: TimeUnit): Long {
        if (sourceUnit.nanos < nanos) return sourceDuration / (nanos / sourceUnit.nanos)
        val factor = sourceUnit.nanos / nanos
        val most = Long.MAX_VALUE / factor
        return if (sourceDuration > most) Long.MAX_VALUE else if (sourceDuration < -most) Long.MIN_VALUE else sourceDuration * factor
    }

    fun toNanos(duration: Long): Long = NANOSECONDS.convert(duration, this)
    fun toMicros(duration: Long): Long = MICROSECONDS.convert(duration, this)
    fun toMillis(duration: Long): Long = MILLISECONDS.convert(duration, this)
    fun toSeconds(duration: Long): Long = SECONDS.convert(duration, this)
    fun toMinutes(duration: Long): Long = MINUTES.convert(duration, this)
    fun toHours(duration: Long): Long = HOURS.convert(duration, this)
    fun toDays(duration: Long): Long = DAYS.convert(duration, this)

    fun sleep(timeout: Long) {
        if (timeout > 0) toNanos(timeout).let { tf.tryptify.jvm.Thread.sleep(it / 1_000_000L, (it % 1_000_000L).toInt()) }
    }
}
