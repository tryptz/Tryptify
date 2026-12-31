package java.time

import java.io.Serializable
import java.time.format.DateTimeFormatter
import java.time.format.LocaleDates
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.Temporal
import java.time.temporal.TemporalAccessor
import java.time.temporal.dateOrNull
import java.util.Locale

enum class DayOfWeek : TemporalAccessor {
    MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY;

    /** 1 for Monday to 7 for Sunday. */
    val value: Int get() = ordinal + 1
    fun plus(days: Long): DayOfWeek = entries[(ordinal + days).mod(7)]
    fun minus(days: Long): DayOfWeek = entries[(ordinal - days).mod(7)]
    fun getDisplayName(style: TextStyle, locale: Locale): String = LocaleDates.weekday(this, style, locale)

    companion object {
        fun of(dayOfWeek: Int): DayOfWeek =
            entries.getOrNull(dayOfWeek - 1) ?: throw DateTimeException("Invalid value for DayOfWeek: $dayOfWeek")
        fun from(temporal: TemporalAccessor): DayOfWeek = temporal as? DayOfWeek ?: temporal.dateOrNull()?.dayOfWeek
            ?: throw DateTimeException("Unable to obtain DayOfWeek from TemporalAccessor: $temporal")
    }
}

enum class Month : TemporalAccessor {
    JANUARY, FEBRUARY, MARCH, APRIL, MAY, JUNE, JULY, AUGUST, SEPTEMBER, OCTOBER, NOVEMBER, DECEMBER;

    val value: Int get() = ordinal + 1
    fun plus(months: Long): Month = entries[(ordinal + months).mod(12)]
    fun minus(months: Long): Month = entries[(ordinal - months).mod(12)]
    fun length(leapYear: Boolean): Int = daysIn(if (leapYear) 2000 else 2001, value)
    fun maxLength(): Int = length(true)
    fun minLength(): Int = length(false)
    fun getDisplayName(style: TextStyle, locale: Locale): String = LocaleDates.month(this, style, locale)

    companion object {
        fun of(month: Int): Month = entries.getOrNull(month - 1) ?: throw DateTimeException("Invalid value for MonthOfYear: $month")
        fun from(temporal: TemporalAccessor): Month = temporal as? Month ?: temporal.dateOrNull()?.month
            ?: throw DateTimeException("Unable to obtain Month from TemporalAccessor: $temporal")
    }
}

class LocalDate private constructor(val year: Int, val monthValue: Int, val dayOfMonth: Int) : Temporal, Comparable<LocalDate>, Serializable {
    val month: Month get() = Month.entries[monthValue - 1]
    val dayOfWeek: DayOfWeek get() = DayOfWeek.entries[(toEpochDay() + 3).mod(7)]
    val dayOfYear: Int get() = (toEpochDay() - of(year, 1, 1).toEpochDay()).toInt() + 1
    val isLeapYear: Boolean get() = isLeap(year.toLong())
    fun lengthOfMonth(): Int = daysIn(year, monthValue)
    fun lengthOfYear(): Int = if (isLeapYear) 366 else 365

    fun withYear(year: Int): LocalDate = clipped(year.toLong(), monthValue)
    fun withMonth(month: Int): LocalDate { Month.of(month); return clipped(year.toLong(), month) }
    fun withDayOfMonth(day: Int): LocalDate = of(year, monthValue, day)
    fun withDayOfYear(day: Int): LocalDate = ofYearDay(year, day)

    /** A day the month lacks is its last: January 31 and one month is February 28. */
    private fun clipped(year: Long, month: Int): LocalDate {
        val y = yearOf(year)
        return LocalDate(y, month, minOf(dayOfMonth, daysIn(y, month)))
    }

    fun plusYears(years: Long): LocalDate = if (years == 0L) this else clipped(year + years, monthValue)
    fun plusMonths(months: Long): LocalDate {
        if (months == 0L) return this
        val count = year * 12L + (monthValue - 1) + months
        return clipped(count.floorDiv(12L), count.mod(12L).toInt() + 1)
    }
    fun plusWeeks(weeks: Long): LocalDate = plusDays(weeks * 7)
    fun plusDays(days: Long): LocalDate = if (days == 0L) this else ofEpochDay(toEpochDay() + days)
    fun minusYears(years: Long): LocalDate = plusYears(-years)
    fun minusMonths(months: Long): LocalDate = plusMonths(-months)
    fun minusWeeks(weeks: Long): LocalDate = plusWeeks(-weeks)
    fun minusDays(days: Long): LocalDate = plusDays(-days)
    fun plus(amount: Long, unit: ChronoUnit): LocalDate = when (unit) {
        ChronoUnit.DAYS -> plusDays(amount)
        ChronoUnit.WEEKS -> plusWeeks(amount)
        ChronoUnit.MONTHS -> plusMonths(amount)
        ChronoUnit.YEARS -> plusYears(amount)
        ChronoUnit.DECADES -> plusYears(amount * 10)
        ChronoUnit.CENTURIES -> plusYears(amount * 100)
        else -> throw java.time.temporal.UnsupportedTemporalTypeException("Unsupported unit: $unit")
    }
    fun minus(amount: Long, unit: ChronoUnit): LocalDate = plus(-amount, unit)
    fun until(end: Temporal, unit: ChronoUnit): Long = unit.between(this, end)

    fun atStartOfDay(): LocalDateTime = LocalDateTime.of(this, LocalTime.MIDNIGHT)

    /** The day's first moment there is: where a clock change skips midnight, the moment it lands on. */
    fun atStartOfDay(zone: ZoneId): ZonedDateTime = ZonedDateTime.startOf(this, zone)
    fun atTime(hour: Int, minute: Int, second: Int = 0): LocalDateTime = LocalDateTime.of(this, LocalTime.of(hour, minute, second))
    fun atTime(time: LocalTime): LocalDateTime = LocalDateTime.of(this, time)

    fun toEpochDay(): Long {
        val y = year.toLong()
        val m = monthValue.toLong()
        var total = 365 * y
        total += if (y >= 0) (y + 3) / 4 - (y + 99) / 100 + (y + 399) / 400 else -(y / -4 - y / -100 + y / -400)
        total += (367 * m - 362) / 12
        total += dayOfMonth - 1
        if (m > 2) {
            total--
            if (!isLeapYear) total--
        }
        return total - 719528
    }

    fun isAfter(other: LocalDate): Boolean = this > other
    fun isBefore(other: LocalDate): Boolean = this < other
    fun isEqual(other: LocalDate): Boolean = this == other
    fun format(formatter: DateTimeFormatter): String = formatter.format(this)

    override fun compareTo(other: LocalDate): Int = compareValuesBy(this, other, { it.year }, { it.monthValue }, { it.dayOfMonth })
    override fun equals(other: Any?): Boolean =
        other is LocalDate && other.year == year && other.monthValue == monthValue && other.dayOfMonth == dayOfMonth
    override fun hashCode(): Int = (year and -0x800) xor ((year shl 11) + (monthValue shl 6) + dayOfMonth)
    override fun toString(): String = buildString {
        yearText(this, year)
        append('-')
        two(this, monthValue)
        append('-')
        two(this, dayOfMonth)
    }

    companion object {
        val MIN: LocalDate = LocalDate(-999_999_999, 1, 1)
        val MAX: LocalDate = LocalDate(999_999_999, 12, 31)
        val EPOCH: LocalDate = LocalDate(1970, 1, 1)

        internal fun yearOf(year: Long): Int {
            if (year !in -999_999_999L..999_999_999L) {
                throw DateTimeException("Invalid value for Year (valid values -999999999 - 999999999): $year")
            }
            return year.toInt()
        }

        internal fun yearText(out: StringBuilder, year: Int) {
            val digits = (if (year < 0) -year else year).toString().padStart(4, '0')
            if (year < 0) out.append('-') else if (year > 9999) out.append('+')
            out.append(digits)
        }

        fun now(): LocalDate = now(ZoneId.systemDefault())
        fun now(zone: ZoneId): LocalDate = Instant.now().atZone(zone).toLocalDate()

        fun of(year: Int, month: Int, dayOfMonth: Int): LocalDate {
            yearOf(year.toLong())
            if (month !in 1..12) throw DateTimeException("Invalid value for MonthOfYear (valid values 1 - 12): $month")
            if (dayOfMonth !in 1..31) throw DateTimeException("Invalid value for DayOfMonth (valid values 1 - 28/31): $dayOfMonth")
            if (dayOfMonth > daysIn(year, month)) {
                throw DateTimeException(
                    if (dayOfMonth == 29) "Invalid date 'February 29' as '$year' is not a leap year"
                    else "Invalid date '${Month.of(month)} $dayOfMonth'",
                )
            }
            return LocalDate(year, month, dayOfMonth)
        }
        fun of(year: Int, month: Month, dayOfMonth: Int): LocalDate = of(year, month.value, dayOfMonth)

        fun ofYearDay(year: Int, dayOfYear: Int): LocalDate {
            if (dayOfYear !in 1..(if (isLeap(year.toLong())) 366 else 365)) throw DateTimeException("Invalid date 'DayOfYear $dayOfYear' in $year")
            return of(year, 1, 1).plusDays(dayOfYear - 1L)
        }

        fun ofEpochDay(epochDay: Long): LocalDate {
            if (epochDay !in -365243219162L..365241780471L) throw DateTimeException("Invalid value for EpochDay: $epochDay")
            // Counted from March 1 of year 0, so that a leap day is a year's last.
            var zeroDay = epochDay + 719528 - 60
            var adjust = 0L
            if (zeroDay < 0) {
                val cycles = (zeroDay + 1) / 146097 - 1
                adjust = cycles * 400
                zeroDay -= cycles * 146097
            }
            var yearEst = (400 * zeroDay + 591) / 146097
            var dayEst = zeroDay - (365 * yearEst + yearEst / 4 - yearEst / 100 + yearEst / 400)
            if (dayEst < 0) {
                yearEst--
                dayEst = zeroDay - (365 * yearEst + yearEst / 4 - yearEst / 100 + yearEst / 400)
            }
            yearEst += adjust
            val marchDay = dayEst.toInt()
            val marchMonth = (marchDay * 5 + 2) / 153
            val month = (marchMonth + 2) % 12 + 1
            val day = marchDay - (marchMonth * 306 + 5) / 10 + 1
            return LocalDate(yearOf(yearEst + marchMonth / 10), month, day)
        }

        fun from(temporal: TemporalAccessor): LocalDate = temporal.takeIf { it !is YearMonth }?.dateOrNull()
            ?: throw DateTimeException("Unable to obtain LocalDate from TemporalAccessor: $temporal")

        /** "2026-12-31". */
        fun parse(text: CharSequence): LocalDate = IsoReader(text).run { val d = date(); end(); d }
        fun parse(text: CharSequence, formatter: DateTimeFormatter): LocalDate = formatter.read(text).date
            ?: throw java.time.format.DateTimeParseException("Text '$text' could not be parsed: Unable to obtain LocalDate", text, 0)
    }
}

class YearMonth private constructor(val year: Int, val monthValue: Int) : Temporal, Comparable<YearMonth>, Serializable {
    val month: Month get() = Month.entries[monthValue - 1]
    val isLeapYear: Boolean get() = isLeap(year.toLong())
    fun lengthOfMonth(): Int = daysIn(year, monthValue)
    fun lengthOfYear(): Int = if (isLeapYear) 366 else 365
    fun atDay(dayOfMonth: Int): LocalDate = LocalDate.of(year, monthValue, dayOfMonth)
    fun atEndOfMonth(): LocalDate = atDay(lengthOfMonth())
    internal fun prolepticMonth(): Long = year * 12L + monthValue - 1

    fun plusMonths(months: Long): YearMonth {
        val count = prolepticMonth() + months
        return YearMonth(LocalDate.yearOf(count.floorDiv(12L)), count.mod(12L).toInt() + 1)
    }
    fun minusMonths(months: Long): YearMonth = plusMonths(-months)
    fun plusYears(years: Long): YearMonth = plusMonths(years * 12)
    fun minusYears(years: Long): YearMonth = plusYears(-years)
    fun isBefore(other: YearMonth): Boolean = this < other
    fun isAfter(other: YearMonth): Boolean = this > other
    fun format(formatter: DateTimeFormatter): String = formatter.format(this)

    override fun compareTo(other: YearMonth): Int = prolepticMonth().compareTo(other.prolepticMonth())
    override fun equals(other: Any?): Boolean = other is YearMonth && other.year == year && other.monthValue == monthValue
    override fun hashCode(): Int = year xor (monthValue shl 27)
    override fun toString(): String = buildString { LocalDate.yearText(this, year); append('-'); two(this, monthValue) }

    companion object {
        fun now(): YearMonth = from(LocalDate.now())
        fun now(zone: ZoneId): YearMonth = from(LocalDate.now(zone))
        fun of(year: Int, month: Int): YearMonth { Month.of(month); return YearMonth(LocalDate.yearOf(year.toLong()), month) }
        fun of(year: Int, month: Month): YearMonth = of(year, month.value)
        fun from(temporal: TemporalAccessor): YearMonth = temporal as? YearMonth
            ?: temporal.dateOrNull()?.let { YearMonth(it.year, it.monthValue) }
            ?: throw DateTimeException("Unable to obtain YearMonth from TemporalAccessor: $temporal")
        fun parse(text: CharSequence): YearMonth = IsoReader(text).run {
            val y = year()
            need('-')
            val m = digits(2)
            end()
            checked { of(y, m) }
        }
    }
}

class Year private constructor(val value: Int) : Temporal, Comparable<Year>, Serializable {
    val isLeap: Boolean get() = isLeap(value.toLong())
    fun length(): Int = if (isLeap) 366 else 365
    fun atDay(dayOfYear: Int): LocalDate = LocalDate.ofYearDay(value, dayOfYear)
    fun plusYears(years: Long): Year = Year(LocalDate.yearOf(value + years))
    fun minusYears(years: Long): Year = plusYears(-years)
    override fun compareTo(other: Year): Int = value.compareTo(other.value)
    override fun equals(other: Any?): Boolean = other is Year && other.value == value
    override fun hashCode(): Int = value
    override fun toString(): String = value.toString()

    companion object {
        fun now(): Year = Year(LocalDate.now().year)
        fun now(zone: ZoneId): Year = Year(LocalDate.now(zone).year)
        fun of(isoYear: Int): Year = Year(LocalDate.yearOf(isoYear.toLong()))
        fun isLeap(year: Long): Boolean = java.time.isLeap(year)
        fun parse(text: CharSequence): Year = IsoReader(text).run { val y = year(); end(); of(y) }
    }
}
