package java.time

import java.io.Serializable
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.time.temporal.Temporal
import java.time.temporal.TemporalAccessor

abstract class ZoneId internal constructor() : Serializable {
    abstract val id: String

    /** Seconds ahead of UTC at a moment. */
    internal abstract fun offsetAt(epochSecond: Long): Int

    override fun equals(other: Any?): Boolean = other is ZoneId && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id

    companion object {
        /** The phone's zone now: it is asked again each time, for a phone that travels. */
        fun systemDefault(): ZoneId = Region(SystemZone.current())

        fun of(zoneId: String): ZoneId {
            if (zoneId == "Z" || zoneId.startsWith("+") || zoneId.startsWith("-")) return ZoneOffset.of(zoneId)
            for (prefix in listOf("UTC", "GMT", "UT")) {
                if (zoneId == prefix) return Fixed(zoneId, 0)
                if (zoneId.startsWith("$prefix+") || zoneId.startsWith("$prefix-")) {
                    val offset = ZoneOffset.of(zoneId.substring(prefix.length))
                    return Fixed(if (offset.totalSeconds == 0) prefix else prefix + offset.id, offset.totalSeconds)
                }
            }
            return Region(SystemZone.named(zoneId) ?: throw DateTimeException("Unknown time-zone ID: $zoneId"))
        }
    }

    private class Region(private val zone: SystemZone) : ZoneId() {
        override val id: String get() = zone.id
        override fun offsetAt(epochSecond: Long): Int = zone.offsetAt(epochSecond)
    }

    private class Fixed(override val id: String, private val offset: Int) : ZoneId() {
        override fun offsetAt(epochSecond: Long): Int = offset
    }
}

class ZoneOffset private constructor(val totalSeconds: Int) : ZoneId(), Comparable<ZoneOffset>, TemporalAccessor {
    override val id: String = if (totalSeconds == 0) "Z" else buildString {
        val s = if (totalSeconds < 0) -totalSeconds else totalSeconds
        append(if (totalSeconds < 0) '-' else '+')
        two(this, s / 3600)
        append(':')
        two(this, s / 60 % 60)
        if (s % 60 != 0) { append(':'); two(this, s % 60) }
    }
    override fun offsetAt(epochSecond: Long): Int = totalSeconds
    override fun compareTo(other: ZoneOffset): Int = other.totalSeconds - totalSeconds

    companion object {
        val UTC: ZoneOffset = ZoneOffset(0)
        val MIN: ZoneOffset = ZoneOffset(-18 * 3600)
        val MAX: ZoneOffset = ZoneOffset(18 * 3600)

        fun ofTotalSeconds(totalSeconds: Int): ZoneOffset {
            if (totalSeconds !in -64800..64800) throw DateTimeException("Zone offset not in valid range: -18:00 to +18:00")
            return if (totalSeconds == 0) UTC else ZoneOffset(totalSeconds)
        }
        fun ofHours(hours: Int): ZoneOffset = ofTotalSeconds(hours * 3600)
        fun ofHoursMinutes(hours: Int, minutes: Int): ZoneOffset = ofTotalSeconds(hours * 3600 + minutes * 60)

        /** "Z", "+1", "+01", "+01:00", "+0100", "+01:00:00" or "+010000". */
        fun of(offsetId: String): ZoneOffset {
            if (offsetId == "Z") return UTC
            fun bad(): Nothing = throw DateTimeException("Invalid ID for ZoneOffset, invalid format: $offsetId")
            if (offsetId.isEmpty() || offsetId[0] != '+' && offsetId[0] != '-') bad()
            val body = offsetId.substring(1)
            val parts = when {
                ':' in body -> body.split(':').also { p -> if (p.size !in 2..3 || p.any { it.length != 2 }) bad() }
                body.length == 1 -> listOf("0$body")
                body.length in setOf(2, 4, 6) -> body.chunked(2)
                else -> bad()
            }.map { p -> if (p.all { it in '0'..'9' }) p.toInt() else bad() }
            if (parts.drop(1).any { it > 59 }) throw DateTimeException("Zone offset minutes or seconds not in valid range: $offsetId")
            val total = parts[0] * 3600 + parts.getOrElse(1) { 0 } * 60 + parts.getOrElse(2) { 0 }
            return ofTotalSeconds(if (offsetId[0] == '-') -total else total)
        }
    }
}

class ZonedDateTime private constructor(private val local: LocalDateTime, val offset: ZoneOffset, val zone: ZoneId) :
    Temporal, Comparable<ZonedDateTime>, Serializable {
    val year: Int get() = local.year
    val month: Month get() = local.month
    val monthValue: Int get() = local.monthValue
    val dayOfMonth: Int get() = local.dayOfMonth
    val dayOfWeek: DayOfWeek get() = local.dayOfWeek
    val dayOfYear: Int get() = local.dayOfYear
    val hour: Int get() = local.hour
    val minute: Int get() = local.minute
    val second: Int get() = local.second
    val nano: Int get() = local.nano

    fun toLocalDate(): LocalDate = local.toLocalDate()
    fun toLocalTime(): LocalTime = local.toLocalTime()
    fun toLocalDateTime(): LocalDateTime = local
    fun toEpochSecond(): Long = local.toEpochSecond(offset)
    fun toInstant(): Instant = local.toInstant(offset)
    fun withZoneSameInstant(zone: ZoneId): ZonedDateTime = ofInstant(toInstant(), zone)
    fun withZoneSameLocal(zone: ZoneId): ZonedDateTime = of(local, zone)

    // Days and longer keep the clock's time; hours and shorter are time gone by.
    fun plusDays(days: Long): ZonedDateTime = of(local.plusDays(days), zone)
    fun plusWeeks(weeks: Long): ZonedDateTime = of(local.plusWeeks(weeks), zone)
    fun plusMonths(months: Long): ZonedDateTime = of(local.plusMonths(months), zone)
    fun plusYears(years: Long): ZonedDateTime = of(local.plusYears(years), zone)
    fun minusDays(days: Long): ZonedDateTime = plusDays(-days)
    fun minusWeeks(weeks: Long): ZonedDateTime = plusWeeks(-weeks)
    fun minusMonths(months: Long): ZonedDateTime = plusMonths(-months)
    fun minusYears(years: Long): ZonedDateTime = plusYears(-years)
    fun plusSeconds(seconds: Long): ZonedDateTime = ofInstant(toInstant().plusSeconds(seconds), zone)
    fun plusMinutes(minutes: Long): ZonedDateTime = plusSeconds(minutes * 60)
    fun plusHours(hours: Long): ZonedDateTime = plusSeconds(hours * 3600)
    fun minusSeconds(seconds: Long): ZonedDateTime = plusSeconds(-seconds)
    fun minusMinutes(minutes: Long): ZonedDateTime = plusMinutes(-minutes)
    fun minusHours(hours: Long): ZonedDateTime = plusHours(-hours)
    fun truncatedTo(unit: ChronoUnit): ZonedDateTime = of(local.truncatedTo(unit), zone)
    fun isAfter(other: ZonedDateTime): Boolean = toInstant() > other.toInstant()
    fun isBefore(other: ZonedDateTime): Boolean = toInstant() < other.toInstant()
    fun format(formatter: DateTimeFormatter): String = formatter.format(this)

    override fun compareTo(other: ZonedDateTime): Int = compareValuesBy(this, other, { it.toInstant() }, { it.local }, { it.zone.id })
    override fun equals(other: Any?): Boolean = other is ZonedDateTime && other.local == local && other.offset == offset && other.zone == zone
    override fun hashCode(): Int = local.hashCode() xor offset.hashCode() xor zone.hashCode().rotateLeft(3)
    override fun toString(): String = local.toString() + offset + if (zone !== offset && zone != offset) "[$zone]" else ""

    companion object {
        fun now(): ZonedDateTime = now(ZoneId.systemDefault())
        fun now(zone: ZoneId): ZonedDateTime = ofInstant(Instant.now(), zone)
        fun ofInstant(instant: Instant, zone: ZoneId): ZonedDateTime {
            val offset = ZoneOffset.ofTotalSeconds(zone.offsetAt(instant.epochSecond))
            return ZonedDateTime(LocalDateTime.ofEpochSecond(instant.epochSecond, instant.nano, offset), offset, zone)
        }
        fun of(date: LocalDate, time: LocalTime, zone: ZoneId): ZonedDateTime = of(LocalDateTime.of(date, time), zone)
        fun of(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, nano: Int, zone: ZoneId): ZonedDateTime =
            of(LocalDateTime.of(year, month, day, hour, minute, second, nano), zone)

        /**
         * A time that comes twice is the first of the two. One a clock change
         * skips is as much later as the clock went forward.
         */
        fun of(local: LocalDateTime, zone: ZoneId): ZonedDateTime {
            val second = local.localSecond()
            val before = zone.offsetAt(second - DAY_SECONDS - zone.offsetAt(second))
            val after = zone.offsetAt(second + DAY_SECONDS - zone.offsetAt(second))
            for (offset in intArrayOf(before, after)) {
                if (zone.offsetAt(second - offset) == offset) return ZonedDateTime(local, ZoneOffset.ofTotalSeconds(offset), zone)
            }
            return ofInstant(Instant.ofEpochSecond(second - before, local.nano.toLong()), zone)
        }

        internal fun startOf(date: LocalDate, zone: ZoneId): ZonedDateTime {
            val midnight = date.atStartOfDay()
            val there = of(midnight, zone)
            if (there.toLocalDateTime() == midnight) return there
            // Skipped: the first moment after the change, which is where the offset changes.
            var low = there.toEpochSecond() - DAY_SECONDS
            var high = there.toEpochSecond()
            val new = zone.offsetAt(high)
            while (high - low > 1) {
                val mid = low + (high - low) / 2
                if (zone.offsetAt(mid) == new) high = mid else low = mid
            }
            return ofInstant(Instant.ofEpochSecond(high), zone)
        }

        fun from(temporal: TemporalAccessor): ZonedDateTime = temporal as? ZonedDateTime
            ?: throw DateTimeException("Unable to obtain ZonedDateTime from TemporalAccessor: $temporal")

        fun parse(text: CharSequence): ZonedDateTime = parse(text, DateTimeFormatter.ISO_ZONED_DATE_TIME)
        fun parse(text: CharSequence, formatter: DateTimeFormatter): ZonedDateTime {
            val read = formatter.read(text)
            val date = read.date
            val time = read.time
            val offset = read.offset
            val zone = read.zone ?: offset
            if (date == null || time == null || zone == null) {
                throw DateTimeParseException("Text '$text' could not be parsed: Unable to obtain ZonedDateTime", text, 0)
            }
            val local = LocalDateTime.of(date, time)
            return if (offset != null) ofInstant(local.toInstant(offset), zone) else of(local, zone)
        }
    }
}
