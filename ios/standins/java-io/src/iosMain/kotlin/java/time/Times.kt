package java.time

import java.io.Serializable
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.time.temporal.Temporal
import java.time.temporal.TemporalAccessor
import java.time.temporal.timeOrNull

class LocalTime private constructor(val hour: Int, val minute: Int, val second: Int, val nano: Int) : Temporal, Comparable<LocalTime>, Serializable {
    fun toSecondOfDay(): Int = hour * 3600 + minute * 60 + second
    fun toNanoOfDay(): Long = toSecondOfDay() * 1_000_000_000L + nano
    fun withHour(hour: Int): LocalTime = of(hour, minute, second, nano)
    fun withMinute(minute: Int): LocalTime = of(hour, minute, second, nano)
    fun withSecond(second: Int): LocalTime = of(hour, minute, second, nano)
    fun withNano(nano: Int): LocalTime = of(hour, minute, second, nano)

    /** Around the clock: an hour after 23:30 is 00:30. */
    fun plusNanos(nanos: Long): LocalTime = ofNanoOfDay((toNanoOfDay() + nanos % NANOS_A_DAY).mod(NANOS_A_DAY))
    fun plusSeconds(seconds: Long): LocalTime = plusNanos(seconds % DAY_SECONDS * 1_000_000_000L)
    fun plusMinutes(minutes: Long): LocalTime = plusSeconds(minutes % 1440 * 60)
    fun plusHours(hours: Long): LocalTime = plusSeconds(hours % 24 * 3600)
    fun minusSeconds(seconds: Long): LocalTime = plusSeconds(-(seconds % DAY_SECONDS))
    fun minusMinutes(minutes: Long): LocalTime = plusMinutes(-(minutes % 1440))
    fun minusHours(hours: Long): LocalTime = plusHours(-(hours % 24))
    fun truncatedTo(unit: ChronoUnit): LocalTime = when (unit) {
        ChronoUnit.HOURS -> of(hour, 0)
        ChronoUnit.MINUTES -> of(hour, minute)
        ChronoUnit.SECONDS -> of(hour, minute, second)
        ChronoUnit.MILLIS -> of(hour, minute, second, nano / 1_000_000 * 1_000_000)
        ChronoUnit.MICROS -> of(hour, minute, second, nano / 1000 * 1000)
        ChronoUnit.DAYS -> MIDNIGHT
        else -> this
    }
    fun isAfter(other: LocalTime): Boolean = this > other
    fun isBefore(other: LocalTime): Boolean = this < other
    fun atDate(date: LocalDate): LocalDateTime = LocalDateTime.of(date, this)
    fun format(formatter: DateTimeFormatter): String = formatter.format(this)

    override fun compareTo(other: LocalTime): Int = toNanoOfDay().compareTo(other.toNanoOfDay())
    override fun equals(other: Any?): Boolean = other is LocalTime && other.toNanoOfDay() == toNanoOfDay()
    override fun hashCode(): Int = toNanoOfDay().hashCode()

    /** "10:15", with the seconds and their fraction only when there are any. */
    override fun toString(): String = buildString {
        two(this, hour)
        append(':')
        two(this, minute)
        if (second > 0 || nano > 0) {
            append(':')
            two(this, second)
            fraction(this, nano)
        }
    }

    companion object {
        private const val NANOS_A_DAY = 86_400_000_000_000L
        val MIDNIGHT: LocalTime = LocalTime(0, 0, 0, 0)
        val MIN: LocalTime = MIDNIGHT
        val NOON: LocalTime = LocalTime(12, 0, 0, 0)
        val MAX: LocalTime = LocalTime(23, 59, 59, 999_999_999)

        fun now(): LocalTime = now(ZoneId.systemDefault())
        fun now(zone: ZoneId): LocalTime = Instant.now().atZone(zone).toLocalTime()
        fun of(hour: Int, minute: Int): LocalTime = of(hour, minute, 0, 0)
        fun of(hour: Int, minute: Int, second: Int): LocalTime = of(hour, minute, second, 0)
        fun of(hour: Int, minute: Int, second: Int, nanoOfSecond: Int): LocalTime {
            if (hour !in 0..23) throw DateTimeException("Invalid value for HourOfDay (valid values 0 - 23): $hour")
            if (minute !in 0..59) throw DateTimeException("Invalid value for MinuteOfHour (valid values 0 - 59): $minute")
            if (second !in 0..59) throw DateTimeException("Invalid value for SecondOfMinute (valid values 0 - 59): $second")
            if (nanoOfSecond !in 0..999_999_999) throw DateTimeException("Invalid value for NanoOfSecond (valid values 0 - 999999999): $nanoOfSecond")
            return LocalTime(hour, minute, second, nanoOfSecond)
        }
        fun ofSecondOfDay(second: Long): LocalTime = ofNanoOfDay(second * 1_000_000_000L)
        fun ofNanoOfDay(nano: Long): LocalTime {
            if (nano !in 0 until NANOS_A_DAY) throw DateTimeException("Invalid value for NanoOfDay (valid values 0 - 86399999999999): $nano")
            val second = (nano / 1_000_000_000L).toInt()
            return LocalTime(second / 3600, second / 60 % 60, second % 60, (nano % 1_000_000_000L).toInt())
        }
        fun from(temporal: TemporalAccessor): LocalTime = temporal.timeOrNull()
            ?: throw DateTimeException("Unable to obtain LocalTime from TemporalAccessor: $temporal")
        fun parse(text: CharSequence): LocalTime = IsoReader(text).run { val t = time(); end(); t }
        fun parse(text: CharSequence, formatter: DateTimeFormatter): LocalTime = formatter.read(text).time
            ?: throw DateTimeParseException("Text '$text' could not be parsed: Unable to obtain LocalTime", text, 0)
    }
}

class LocalDateTime private constructor(private val date: LocalDate, private val time: LocalTime) : Temporal, Comparable<LocalDateTime>, Serializable {
    val year: Int get() = date.year
    val month: Month get() = date.month
    val monthValue: Int get() = date.monthValue
    val dayOfMonth: Int get() = date.dayOfMonth
    val dayOfWeek: DayOfWeek get() = date.dayOfWeek
    val dayOfYear: Int get() = date.dayOfYear
    val hour: Int get() = time.hour
    val minute: Int get() = time.minute
    val second: Int get() = time.second
    val nano: Int get() = time.nano

    fun toLocalDate(): LocalDate = date
    fun toLocalTime(): LocalTime = time
    internal fun localSecond(): Long = date.toEpochDay() * DAY_SECONDS + time.toSecondOfDay()
    fun toEpochSecond(offset: ZoneOffset): Long = localSecond() - offset.totalSeconds
    fun toInstant(offset: ZoneOffset): Instant = Instant.ofEpochSecond(toEpochSecond(offset), nano.toLong())
    fun atZone(zone: ZoneId): ZonedDateTime = ZonedDateTime.of(this, zone)

    fun plusSeconds(seconds: Long): LocalDateTime = ofLocalSecond(localSecond() + seconds, nano)
    fun plusMinutes(minutes: Long): LocalDateTime = plusSeconds(minutes * 60)
    fun plusHours(hours: Long): LocalDateTime = plusSeconds(hours * 3600)
    fun plusDays(days: Long): LocalDateTime = of(date.plusDays(days), time)
    fun plusWeeks(weeks: Long): LocalDateTime = of(date.plusWeeks(weeks), time)
    fun plusMonths(months: Long): LocalDateTime = of(date.plusMonths(months), time)
    fun plusYears(years: Long): LocalDateTime = of(date.plusYears(years), time)
    fun minusSeconds(seconds: Long): LocalDateTime = plusSeconds(-seconds)
    fun minusMinutes(minutes: Long): LocalDateTime = plusMinutes(-minutes)
    fun minusHours(hours: Long): LocalDateTime = plusHours(-hours)
    fun minusDays(days: Long): LocalDateTime = plusDays(-days)
    fun minusWeeks(weeks: Long): LocalDateTime = plusWeeks(-weeks)
    fun minusMonths(months: Long): LocalDateTime = plusMonths(-months)
    fun minusYears(years: Long): LocalDateTime = plusYears(-years)
    fun truncatedTo(unit: ChronoUnit): LocalDateTime = of(date, time.truncatedTo(unit))
    fun isAfter(other: LocalDateTime): Boolean = this > other
    fun isBefore(other: LocalDateTime): Boolean = this < other
    fun format(formatter: DateTimeFormatter): String = formatter.format(this)

    override fun compareTo(other: LocalDateTime): Int = compareValuesBy(this, other, { it.date }, { it.time })
    override fun equals(other: Any?): Boolean = other is LocalDateTime && other.date == date && other.time == time
    override fun hashCode(): Int = date.hashCode() xor time.hashCode()
    override fun toString(): String = "${date}T$time"

    companion object {
        internal fun ofLocalSecond(second: Long, nano: Int): LocalDateTime {
            val s = second.mod(DAY_SECONDS).toInt()
            return LocalDateTime(LocalDate.ofEpochDay(second.floorDiv(DAY_SECONDS)), LocalTime.of(s / 3600, s / 60 % 60, s % 60, nano))
        }

        fun now(): LocalDateTime = now(ZoneId.systemDefault())
        fun now(zone: ZoneId): LocalDateTime = Instant.now().atZone(zone).toLocalDateTime()
        fun of(date: LocalDate, time: LocalTime): LocalDateTime = LocalDateTime(date, time)
        fun of(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0, nano: Int = 0): LocalDateTime =
            LocalDateTime(LocalDate.of(year, month, day), LocalTime.of(hour, minute, second, nano))
        fun ofInstant(instant: Instant, zone: ZoneId): LocalDateTime = instant.atZone(zone).toLocalDateTime()
        fun ofEpochSecond(epochSecond: Long, nano: Int, offset: ZoneOffset): LocalDateTime =
            ofLocalSecond(epochSecond + offset.totalSeconds, nano)
        fun parse(text: CharSequence): LocalDateTime = IsoReader(text).run {
            val d = date()
            if (!take('T') && !take('t')) fail()
            val t = time()
            end()
            LocalDateTime(d, t)
        }
        fun parse(text: CharSequence, formatter: DateTimeFormatter): LocalDateTime = formatter.read(text).let {
            val d = it.date
            val t = it.time
            if (d == null || t == null) throw DateTimeParseException("Text '$text' could not be parsed: Unable to obtain LocalDateTime", text, 0)
            LocalDateTime(d, t)
        }
    }
}

class Instant private constructor(val epochSecond: Long, val nano: Int) : Temporal, Comparable<Instant>, Serializable {
    fun toEpochMilli(): Long {
        // Before 1970 a second counts back and its fraction forward.
        return if (epochSecond < 0 && nano > 0) {
            exact((epochSecond + 1), 1000) + (nano / 1_000_000 - 1000)
        } else {
            exact(epochSecond, 1000) + nano / 1_000_000
        }
    }
    private fun exact(a: Long, b: Long): Long {
        val r = a * b
        if (a != 0L && r / a != b) throw ArithmeticException("long overflow")
        return r
    }

    fun plusSeconds(seconds: Long): Instant = plus(seconds, 0)
    fun plusMillis(millis: Long): Instant = plus(millis / 1000, millis % 1000 * 1_000_000)
    fun plusNanos(nanos: Long): Instant = plus(0, nanos)
    fun minusSeconds(seconds: Long): Instant = plus(-seconds, 0)
    fun minusMillis(millis: Long): Instant = plus(-(millis / 1000), -(millis % 1000) * 1_000_000)
    fun plus(duration: Duration): Instant = plus(duration.seconds, duration.nano.toLong())
    fun minus(duration: Duration): Instant = plus(duration.negated())
    fun plus(amount: Long, unit: ChronoUnit): Instant = plus(Duration.of(amount, unit))
    fun minus(amount: Long, unit: ChronoUnit): Instant = minus(Duration.of(amount, unit))
    private fun plus(seconds: Long, nanos: Long): Instant {
        if (seconds == 0L && nanos == 0L) return this
        val sum = epochSecond + seconds
        if ((epochSecond xor sum) and (seconds xor sum) < 0) throw ArithmeticException("long overflow")
        return ofEpochSecond(sum, nano + nanos)
    }
    fun truncatedTo(unit: ChronoUnit): Instant {
        val at = LocalDateTime.ofEpochSecond(epochSecond, nano, ZoneOffset.UTC).truncatedTo(unit)
        return at.toInstant(ZoneOffset.UTC)
    }
    fun until(end: Temporal, unit: ChronoUnit): Long = unit.between(this, end)
    fun atZone(zone: ZoneId): ZonedDateTime = ZonedDateTime.ofInstant(this, zone)
    fun isAfter(other: Instant): Boolean = this > other
    fun isBefore(other: Instant): Boolean = this < other

    override fun compareTo(other: Instant): Int {
        val c = epochSecond.compareTo(other.epochSecond)
        return if (c != 0) c else nano - other.nano
    }
    override fun equals(other: Any?): Boolean = other is Instant && other.epochSecond == epochSecond && other.nano == nano
    override fun hashCode(): Int = epochSecond.hashCode() + 51 * nano

    /** "2026-12-31T10:15:30.123Z": always with seconds. */
    override fun toString(): String = buildString {
        val day = epochSecond.floorDiv(DAY_SECONDS)
        val s = epochSecond.mod(DAY_SECONDS).toInt()
        // The first and last instants are in years a LocalDate does not have.
        val cycles = day.floorDiv(146097L)
        val date = LocalDate.ofEpochDay(day.mod(146097L))
        LocalDate.yearText(this, (date.year + cycles * 400).toInt())
        append('-')
        two(this, date.monthValue)
        append('-')
        two(this, date.dayOfMonth)
        append('T')
        two(this, s / 3600)
        append(':')
        two(this, s / 60 % 60)
        append(':')
        two(this, s % 60)
        fraction(this, nano)
        append('Z')
    }

    companion object {
        private const val FIRST = -31557014167219200L
        private const val LAST = 31556889864403199L
        val EPOCH: Instant = Instant(0, 0)
        val MIN: Instant = Instant(FIRST, 0)
        val MAX: Instant = Instant(LAST, 999_999_999)

        fun now(): Instant = kotlin.time.Clock.System.now().let { Instant(it.epochSeconds, it.nanosecondsOfSecond) }
        fun ofEpochMilli(epochMilli: Long): Instant = Instant(epochMilli.floorDiv(1000L), epochMilli.mod(1000L).toInt() * 1_000_000)
        fun ofEpochSecond(epochSecond: Long): Instant = ofEpochSecond(epochSecond, 0)
        fun ofEpochSecond(epochSecond: Long, nanoAdjustment: Long): Instant {
            val second = epochSecond + nanoAdjustment.floorDiv(1_000_000_000L)
            if (second !in FIRST..LAST) throw DateTimeException("Instant exceeds minimum or maximum instant")
            return Instant(second, nanoAdjustment.mod(1_000_000_000L).toInt())
        }
        fun from(temporal: TemporalAccessor): Instant = temporal as? Instant ?: (temporal as? ZonedDateTime)?.toInstant()
            ?: throw DateTimeException("Unable to obtain Instant from TemporalAccessor: $temporal")

        /** "2026-12-31T10:15:30Z", or with an offset such as "+00:00", as Android and the JDK take it. */
        fun parse(text: CharSequence): Instant = IsoReader(text).run {
            var date = date()
            if (!take('T') && !take('t')) fail()
            // "24:00:00" is the next day's start, and a leap second is the one before it.
            val from = at
            val hour = digits(2)
            need(':')
            val minute = digits(2)
            need(':')
            var second = digits(2)
            at = from
            val s = text.toString()
            val time = when {
                hour == 24 && minute == 0 && second == 0 -> {
                    date = date.plusDays(1)
                    IsoReader(s.substring(0, from) + "00" + s.substring(from + 2), from).also { r -> r.time(); at = r.at }.let { LocalTime.MIDNIGHT }
                }
                hour == 23 && minute == 59 && second == 60 -> {
                    second = 59
                    IsoReader(s.substring(0, from + 6) + "59" + s.substring(from + 8), from).let { r -> val t = r.time(); at = r.at; t }
                }
                else -> time()
            }
            val offset = offset()
            end()
            LocalDateTime.of(date, time).toInstant(offset)
        }
    }
}

class Duration private constructor(val seconds: Long, val nano: Int) : Comparable<Duration>, Serializable {
    fun toMillis(): Long = if (seconds < 0 && nano > 0) (seconds + 1) * 1000 + (nano / 1_000_000 - 1000) else seconds * 1000 + nano / 1_000_000
    fun toNanos(): Long = seconds * 1_000_000_000L + nano
    fun toSeconds(): Long = seconds
    fun toMinutes(): Long = seconds / 60
    fun toHours(): Long = seconds / 3600
    fun toDays(): Long = seconds / DAY_SECONDS
    fun toMinutesPart(): Int = (toMinutes() % 60).toInt()
    fun toHoursPart(): Int = (toHours() % 24).toInt()
    fun toSecondsPart(): Int = (seconds % 60).toInt()
    val isNegative: Boolean get() = seconds < 0
    val isZero: Boolean get() = seconds == 0L && nano == 0
    fun plus(other: Duration): Duration = of(seconds + other.seconds, nano.toLong() + other.nano)
    fun minus(other: Duration): Duration = plus(other.negated())
    fun negated(): Duration = of(-seconds, -nano.toLong())
    fun abs(): Duration = if (isNegative) negated() else this
    fun multipliedBy(times: Long): Duration = of(seconds * times, nano * times)
    fun plusSeconds(s: Long): Duration = of(seconds + s, nano.toLong())
    fun plusMillis(ms: Long): Duration = plus(ofMillis(ms))
    fun plusMinutes(m: Long): Duration = plusSeconds(m * 60)

    override fun compareTo(other: Duration): Int = compareValuesBy(this, other, { it.seconds }, { it.nano })
    override fun equals(other: Any?): Boolean = other is Duration && other.seconds == seconds && other.nano == nano
    override fun hashCode(): Int = seconds.hashCode() + 51 * nano
    override fun toString(): String {
        if (isZero) return "PT0S"
        val whole = if (seconds < 0 && nano > 0) seconds + 1 else seconds
        val hours = whole / 3600
        val minutes = (whole % 3600 / 60).toInt()
        val secs = (whole % 60).toInt()
        return buildString {
            append("PT")
            if (hours != 0L) append(hours).append('H')
            if (minutes != 0) append(minutes).append('M')
            if (secs == 0 && nano == 0 && length > 2) return@buildString
            if (seconds < 0 && nano > 0 && secs == 0) append("-0") else append(secs)
            if (nano > 0) append('.').append((if (seconds < 0) 1_000_000_000 - nano else nano).toString().padStart(9, '0').trimEnd('0'))
            append('S')
        }
    }

    companion object {
        val ZERO: Duration = Duration(0, 0)
        private fun of(seconds: Long, nanos: Long): Duration =
            Duration(seconds + nanos.floorDiv(1_000_000_000L), nanos.mod(1_000_000_000L).toInt())
        fun ofDays(days: Long): Duration = Duration(days * DAY_SECONDS, 0)
        fun ofHours(hours: Long): Duration = Duration(hours * 3600, 0)
        fun ofMinutes(minutes: Long): Duration = Duration(minutes * 60, 0)
        fun ofSeconds(seconds: Long): Duration = Duration(seconds, 0)
        fun ofMillis(millis: Long): Duration = of(millis.floorDiv(1000L), millis.mod(1000L) * 1_000_000)
        fun ofNanos(nanos: Long): Duration = of(0, nanos)
        fun of(amount: Long, unit: ChronoUnit): Duration = when (unit) {
            ChronoUnit.NANOS -> ofNanos(amount)
            ChronoUnit.MICROS -> of(amount.floorDiv(1_000_000L), amount.mod(1_000_000L) * 1000)
            ChronoUnit.MILLIS -> ofMillis(amount)
            ChronoUnit.SECONDS -> ofSeconds(amount)
            ChronoUnit.MINUTES -> ofMinutes(amount)
            ChronoUnit.HOURS -> ofHours(amount)
            ChronoUnit.HALF_DAYS -> ofHours(amount * 12)
            ChronoUnit.DAYS -> ofDays(amount)
            else -> throw java.time.temporal.UnsupportedTemporalTypeException("Unit must not have an estimated duration")
        }
        fun between(start: Temporal, end: Temporal): Duration {
            if (start is Instant && end is Instant) return of(end.epochSecond - start.epochSecond, end.nano.toLong() - start.nano)
            return ofNanos(ChronoUnit.NANOS.between(start, end))
        }
    }
}
