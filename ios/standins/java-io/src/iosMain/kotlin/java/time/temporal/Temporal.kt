package java.time.temporal

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

class UnsupportedTemporalTypeException(message: String) : DateTimeException(message)

/** A date, a time or both. What each has is what a formatter can write of it. */
interface TemporalAccessor

interface Temporal : TemporalAccessor

internal fun TemporalAccessor.dateOrNull(): LocalDate? = when (this) {
    is LocalDate -> this
    is LocalDateTime -> toLocalDate()
    is ZonedDateTime -> toLocalDate()
    is YearMonth -> atDay(1)
    else -> null
}

internal fun TemporalAccessor.timeOrNull(): LocalTime? = when (this) {
    is LocalTime -> this
    is LocalDateTime -> toLocalTime()
    is ZonedDateTime -> toLocalTime()
    else -> null
}

internal fun TemporalAccessor.zoneOrNull(): ZoneId? = (this as? ZonedDateTime)?.zone

interface TemporalUnit {
    fun between(from: Temporal, to: Temporal): Long
}

enum class ChronoUnit(private val label: String, private val nanos: Long) : TemporalUnit {
    NANOS("Nanos", 1),
    MICROS("Micros", 1_000),
    MILLIS("Millis", 1_000_000),
    SECONDS("Seconds", 1_000_000_000),
    MINUTES("Minutes", 60_000_000_000),
    HOURS("Hours", 3_600_000_000_000),
    HALF_DAYS("HalfDays", 43_200_000_000_000),
    DAYS("Days", 86_400_000_000_000),
    WEEKS("Weeks", 0),
    MONTHS("Months", 0),
    YEARS("Years", 0),
    DECADES("Decades", 0),
    CENTURIES("Centuries", 0);

    val isDateBased: Boolean get() = this >= DAYS
    val isTimeBased: Boolean get() = this < DAYS

    /** Whole units from [from] to [to], negative when [to] is the earlier. */
    override fun between(from: Temporal, to: Temporal): Long {
        if (from is ZonedDateTime) {
            val other = to as? ZonedDateTime ?: throw DateTimeException("Unable to obtain ZonedDateTime from $to")
            // Days are the calendar's, hours are the clock's that never jumps.
            return if (isDateBased) between(from.toLocalDateTime(), other.withZoneSameInstant(from.zone).toLocalDateTime())
            else between(from.toInstant(), other.toInstant())
        }
        val fromInstant = from as? Instant
        if (fromInstant != null) {
            val other = to as? Instant ?: (to as? ZonedDateTime)?.toInstant() ?: throw DateTimeException("Unable to obtain Instant from $to")
            if (this > DAYS) throw UnsupportedTemporalTypeException("Unsupported unit: $label")
            return span(other.epochSecond - fromInstant.epochSecond, other.nano - fromInstant.nano)
        }
        if (from is YearMonth) {
            val other = YearMonth.from(to)
            return months(from.prolepticMonth(), other.prolepticMonth(), 0)
        }
        val a = from.dateOrNull()
        val b = to.dateOrNull()
        val ta = from.timeOrNull()
        val tb = to.timeOrNull()
        if (a == null) {
            if (isDateBased) throw UnsupportedTemporalTypeException("Unsupported unit: $label")
            val end = tb ?: throw DateTimeException("Unable to obtain LocalTime from $to")
            return (end.toNanoOfDay() - ta!!.toNanoOfDay()) / nanos
        }
        val end = b ?: throw DateTimeException("Unable to obtain LocalDate from $to")
        if (ta == null) {
            if (isTimeBased) throw UnsupportedTemporalTypeException("Unsupported unit: $label")
            return dates(a, end)
        }
        val endTime = tb ?: throw DateTimeException("Unable to obtain LocalDateTime from $to")
        if (isTimeBased) {
            val nanoDiff = endTime.toNanoOfDay() - ta.toNanoOfDay()
            return span((end.toEpochDay() - a.toEpochDay()) * 86400 + nanoDiff.floorDiv(1_000_000_000L), nanoDiff.mod(1_000_000_000L).toInt())
        }
        // A last day that is not whole is none.
        val last = when {
            end > a && endTime < ta -> end.minusDays(1)
            end < a && endTime > ta -> end.plusDays(1)
            else -> end
        }
        return dates(a, last)
    }

    private fun dates(a: LocalDate, b: LocalDate): Long = when (this) {
        DAYS -> b.toEpochDay() - a.toEpochDay()
        WEEKS -> (b.toEpochDay() - a.toEpochDay()) / 7
        else -> months(a.year * 12L + a.monthValue - 1, b.year * 12L + b.monthValue - 1, b.dayOfMonth - a.dayOfMonth)
    }

    private fun months(a: Long, b: Long, dayDiff: Int): Long {
        val whole = ((b - a) * 32 + dayDiff) / 32
        return when (this) {
            MONTHS -> whole
            YEARS -> whole / 12
            DECADES -> whole / 120
            CENTURIES -> whole / 1200
            else -> throw UnsupportedTemporalTypeException("Unsupported unit: $label")
        }
    }

    /** Whole units in a span of seconds and nanoseconds, toward zero, without running out of a Long. */
    private fun span(seconds: Long, nano: Int): Long {
        var s = seconds
        var n = nano.toLong()
        if (s > 0 && n < 0) { s--; n += 1_000_000_000 } else if (s < 0 && n > 0) { s++; n -= 1_000_000_000 }
        return if (nanos >= 1_000_000_000) s / (nanos / 1_000_000_000) else s * (1_000_000_000 / nanos) + n / nanos
    }

    override fun toString(): String = label
}

/** Where a locale's week starts, and how many of its days its first week needs. */
class WeekFields private constructor(val firstDayOfWeek: DayOfWeek, val minimalDaysInFirstWeek: Int) {
    override fun toString(): String = "WeekFields[$firstDayOfWeek,$minimalDaysInFirstWeek]"

    companion object {
        val ISO = WeekFields(DayOfWeek.MONDAY, 4)
        val SUNDAY_START = WeekFields(DayOfWeek.SUNDAY, 1)
        fun of(firstDayOfWeek: DayOfWeek, minimalDaysInFirstWeek: Int) = WeekFields(firstDayOfWeek, minimalDaysInFirstWeek)
        fun of(locale: java.util.Locale): WeekFields = java.time.format.LocaleDates.week(locale)
    }
}
