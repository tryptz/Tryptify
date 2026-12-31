package java.time.format

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZonedDateTime
import java.time.temporal.TemporalAccessor
import java.time.temporal.WeekFields
import java.time.temporal.dateOrNull
import java.time.temporal.timeOrNull
import java.util.Locale
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterFullStyle
import platform.Foundation.NSDateFormatterLongStyle
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.timeZoneForSecondsFromGMT
import platform.Foundation.timeZoneWithName
import tf.tryptify.io.Lock

/**
 * The names and forms of dates in a language, from iOS, which has the same
 * CLDR data as Android. A formatter takes long to make, so the last ones are
 * kept; one is used by one thread at a time, under the lock.
 */
internal object LocaleDates {
    private val lock = Lock()
    private val kept = LinkedHashMap<String, NSDateFormatter>()

    private fun <T> with(key: String, locale: Locale, setUp: (NSDateFormatter) -> Unit, use: (NSDateFormatter) -> T): T = lock.with {
        val name = locale.toLanguageTag() + "|" + key
        val formatter = kept[name] ?: NSDateFormatter().also {
            it.locale = locale.nsLocale
            // A phone set to another calendar still has java.time's one.
            it.calendar = NSCalendar(NSCalendarIdentifierGregorian).also { c -> c.locale = locale.nsLocale }
            setUp(it)
            if (kept.size >= 24) kept.remove(kept.keys.first())
            kept[name] = it
        }
        use(formatter)
    }

    fun check(pattern: String) {
        var quoted = false
        for (c in pattern) {
            if (c == '\'') quoted = !quoted
            if (!quoted && (c == '{' || c == '}' || c == '#')) throw IllegalArgumentException("Pattern includes reserved character: '$c'")
        }
        if (quoted) throw IllegalArgumentException("Pattern ends with an incomplete string literal: $pattern")
    }

    private fun styleOf(style: FormatStyle?) = when (style) {
        FormatStyle.FULL -> NSDateFormatterFullStyle
        FormatStyle.LONG -> NSDateFormatterLongStyle
        FormatStyle.MEDIUM -> NSDateFormatterMediumStyle
        FormatStyle.SHORT -> NSDateFormatterShortStyle
        null -> NSDateFormatterNoStyle
    }

    private fun write(formatter: NSDateFormatter, t: TemporalAccessor): String {
        // One with a zone is a moment in it; one without is its own clock, read as UTC.
        if (t is ZonedDateTime) {
            val zone = t.zone
            formatter.timeZone = NSTimeZone.timeZoneWithName(zone.id) ?: NSTimeZone.timeZoneForSecondsFromGMT(t.offset.totalSeconds.toLong())
            return formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(t.toEpochSecond() + t.nano / 1e9))
        }
        val date = t.dateOrNull() ?: when (t) {
            is DayOfWeek -> LocalDate.of(2024, 1, t.value)
            is Month -> LocalDate.of(2024, t, 1)
            else -> LocalDate.EPOCH
        }
        val time = t.timeOrNull() ?: LocalTime.MIDNIGHT
        formatter.timeZone = NSTimeZone.timeZoneForSecondsFromGMT(0)
        return formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(LocalDateTime.of(date, time).localSecond() + time.nano / 1e9))
    }

    fun format(t: TemporalAccessor, pattern: String, locale: Locale): String =
        with("p$pattern", locale, { it.dateFormat = pattern }) { write(it, t) }

    fun format(t: TemporalAccessor, date: FormatStyle?, time: FormatStyle?, locale: Locale): String =
        with("s$date,$time", locale, { it.dateStyle = styleOf(date); it.timeStyle = styleOf(time) }) { write(it, t) }

    private fun read(formatter: NSDateFormatter, text: CharSequence, hasDate: Boolean, hasTime: Boolean): Read {
        formatter.timeZone = NSTimeZone.timeZoneForSecondsFromGMT(0)
        formatter.lenient = false
        val found = formatter.dateFromString(text.toString())
            ?: throw DateTimeParseException("Text '$text' could not be parsed at index 0", text, 0)
        val at = found.timeIntervalSince1970
        val second = kotlin.math.floor(at)
        val nano = ((at - second) * 1000).let { kotlin.math.round(it).toInt() }.coerceIn(0, 999) * 1_000_000
        val local = LocalDateTime.ofLocalSecond(second.toLong(), nano)
        return Read(if (hasDate) local.toLocalDate() else null, if (hasTime) local.toLocalTime() else null)
    }

    fun read(text: CharSequence, pattern: String, locale: Locale): Read {
        val letters = pattern.split('\'').filterIndexed { i, _ -> i % 2 == 0 }.joinToString("")
        return with("r$pattern", locale, { it.dateFormat = pattern }) { f ->
            read(f, text, letters.any { it in "yuMLdD" }, letters.any { it in "HhkKms" })
        }
    }

    fun read(text: CharSequence, date: FormatStyle?, time: FormatStyle?, locale: Locale): Read =
        with("rs$date,$time", locale, { it.dateStyle = styleOf(date); it.timeStyle = styleOf(time) }) { read(it, text, date != null, time != null) }

    private fun <T> names(locale: Locale, use: (NSDateFormatter) -> T): T = with("names", locale, {}, use)

    fun weekday(day: DayOfWeek, style: TextStyle, locale: Locale): String = names(locale) { f ->
        val all = when (style) {
            TextStyle.FULL -> f.weekdaySymbols
            TextStyle.FULL_STANDALONE -> f.standaloneWeekdaySymbols
            TextStyle.SHORT -> f.shortWeekdaySymbols
            TextStyle.SHORT_STANDALONE -> f.shortStandaloneWeekdaySymbols
            TextStyle.NARROW -> f.veryShortWeekdaySymbols
            TextStyle.NARROW_STANDALONE -> f.veryShortStandaloneWeekdaySymbols
        }
        // iOS counts from Sunday.
        all?.getOrNull(day.value % 7) as? String ?: day.value.toString()
    }

    fun month(month: Month, style: TextStyle, locale: Locale): String = names(locale) { f ->
        val all = when (style) {
            TextStyle.FULL -> f.monthSymbols
            TextStyle.FULL_STANDALONE -> f.standaloneMonthSymbols
            TextStyle.SHORT -> f.shortMonthSymbols
            TextStyle.SHORT_STANDALONE -> f.shortStandaloneMonthSymbols
            TextStyle.NARROW -> f.veryShortMonthSymbols
            TextStyle.NARROW_STANDALONE -> f.veryShortStandaloneMonthSymbols
        }
        all?.getOrNull(month.value - 1) as? String ?: month.value.toString()
    }

    fun week(locale: Locale): WeekFields {
        val calendar = NSCalendar(NSCalendarIdentifierGregorian)
        calendar.locale = locale.nsLocale
        val first = DayOfWeek.of((calendar.firstWeekday.toInt() + 5) % 7 + 1)
        return WeekFields.of(first, calendar.minimumDaysInFirstWeek.toInt().coerceIn(1, 7))
    }
}
