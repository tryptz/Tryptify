package java.time.format

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.IsoReader
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.TemporalAccessor
import java.time.temporal.UnsupportedTemporalTypeException
import java.time.temporal.dateOrNull
import java.time.temporal.timeOrNull
import java.time.two
import java.util.Locale

class DateTimeParseException(message: String, data: CharSequence, val errorIndex: Int, cause: Throwable? = null) :
    DateTimeException(message, cause) {
    val parsedString: String = data.toString()
}

enum class FormatStyle { FULL, LONG, MEDIUM, SHORT }

enum class TextStyle {
    FULL, FULL_STANDALONE, SHORT, SHORT_STANDALONE, NARROW, NARROW_STANDALONE;

    val isStandalone: Boolean get() = ordinal and 1 == 1
    fun asStandalone(): TextStyle = entries[ordinal or 1]
    fun asNormal(): TextStyle = entries[ordinal and 1.inv()]
}

/** What a text turned out to hold. */
internal class Read(
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val offset: ZoneOffset? = null,
    val zone: ZoneId? = null,
)

/**
 * The ISO and RFC 1123 forms are written here, the same in every language.
 * Patterns and a locale's own styles are iOS's to write ([LocaleDates]), from
 * the same CLDR data Android has.
 */
class DateTimeFormatter private constructor(private val form: Form, val locale: Locale?, val zone: ZoneId?) {
    internal sealed class Form {
        class Fixed(val name: String, val write: (TemporalAccessor) -> String, val read: (CharSequence) -> Read) : Form()
        class Pattern(val pattern: String) : Form()
        class Styles(val date: FormatStyle?, val time: FormatStyle?) : Form()
    }

    fun withLocale(locale: Locale): DateTimeFormatter = DateTimeFormatter(form, locale, zone)
    fun withZone(zone: ZoneId): DateTimeFormatter = DateTimeFormatter(form, locale, zone)

    fun format(temporal: TemporalAccessor): String {
        val at = when {
            zone == null -> temporal
            temporal is Instant -> temporal.atZone(zone)
            temporal is ZonedDateTime -> temporal.withZoneSameInstant(zone)
            else -> temporal
        }
        if (at is Instant && form !is Form.Fixed) throw UnsupportedTemporalTypeException("Unsupported field: YearOfEra")
        return when (form) {
            is Form.Fixed -> form.write(at)
            is Form.Pattern -> LocaleDates.format(at, form.pattern, locale ?: Locale.getDefault())
            is Form.Styles -> {
                if (form.date != null) date(at)
                if (form.time != null) time(at)
                LocaleDates.format(at, form.date, form.time, locale ?: Locale.getDefault())
            }
        }
    }

    fun parse(text: CharSequence): TemporalAccessor {
        val r = read(text)
        return when {
            r.date != null && r.time != null && (r.zone ?: r.offset) != null -> ZonedDateTime.parse(text, this)
            r.date != null && r.time != null -> LocalDateTime.of(r.date, r.time)
            else -> r.date ?: r.time ?: throw DateTimeParseException("Text '$text' could not be parsed", text, 0)
        }
    }

    internal fun read(text: CharSequence): Read {
        val r = when (form) {
            is Form.Fixed -> form.read(text)
            is Form.Pattern -> LocaleDates.read(text, form.pattern, locale ?: Locale.getDefault())
            is Form.Styles -> LocaleDates.read(text, form.date, form.time, locale ?: Locale.getDefault())
        }
        return if (zone != null && r.zone == null && r.offset == null) Read(r.date, r.time, null, zone) else r
    }

    override fun toString(): String = when (form) {
        is Form.Fixed -> form.name
        is Form.Pattern -> form.pattern
        is Form.Styles -> "Localized(${form.date},${form.time})"
    }

    companion object {
        private fun date(t: TemporalAccessor) = t.dateOrNull() ?: throw UnsupportedTemporalTypeException("Unsupported field: Year")
        private fun time(t: TemporalAccessor) = t.timeOrNull() ?: throw UnsupportedTemporalTypeException("Unsupported field: HourOfDay")
        private fun offset(t: TemporalAccessor) = (t as? ZonedDateTime)?.offset ?: throw UnsupportedTemporalTypeException("Unsupported field: OffsetSeconds")

        private fun fixed(name: String, write: (TemporalAccessor) -> String, read: (CharSequence) -> Read) =
            DateTimeFormatter(Form.Fixed(name, write, read), null, null)

        /** ISO_LOCAL_TIME writes the seconds even when there are none, and only as many digits as it needs after them. */
        private fun timeText(t: LocalTime): String = buildString {
            two(this, t.hour)
            append(':')
            two(this, t.minute)
            append(':')
            two(this, t.second)
            if (t.nano > 0) append('.').append(t.nano.toString().padStart(9, '0').trimEnd('0'))
        }

        val ISO_LOCAL_DATE: DateTimeFormatter =
            fixed("ISO_LOCAL_DATE", { date(it).toString() }) { text -> IsoReader(text).run { val d = date(); end(); Read(d) } }
        val ISO_DATE: DateTimeFormatter get() = ISO_LOCAL_DATE
        val ISO_LOCAL_TIME: DateTimeFormatter =
            fixed("ISO_LOCAL_TIME", { timeText(time(it)) }) { text -> IsoReader(text).run { val t = time(); end(); Read(time = t) } }
        val ISO_LOCAL_DATE_TIME: DateTimeFormatter = fixed(
            "ISO_LOCAL_DATE_TIME",
            { "${date(it)}T${timeText(time(it))}" },
            { text -> LocalDateTime.parse(text).let { Read(it.toLocalDate(), it.toLocalTime()) } },
        )
        val ISO_OFFSET_DATE_TIME: DateTimeFormatter = fixed(
            "ISO_OFFSET_DATE_TIME",
            { "${date(it)}T${timeText(time(it))}${offset(it)}" },
            { text -> zoned(text, region = false) },
        )
        val ISO_ZONED_DATE_TIME: DateTimeFormatter = fixed(
            "ISO_ZONED_DATE_TIME",
            { "${date(it)}T${timeText(time(it))}${offset(it)}" + if ((it as ZonedDateTime).zone != it.offset) "[${it.zone}]" else "" },
            { text -> zoned(text, region = true) },
        )
        val ISO_DATE_TIME: DateTimeFormatter get() = ISO_ZONED_DATE_TIME
        val ISO_INSTANT: DateTimeFormatter = fixed("ISO_INSTANT", { Instant.from(it).toString() }) { text ->
            val at = LocalDateTime.ofInstant(Instant.parse(text), ZoneOffset.UTC)
            Read(at.toLocalDate(), at.toLocalTime(), ZoneOffset.UTC)
        }

        private fun zoned(text: CharSequence, region: Boolean): Read = IsoReader(text).run {
            val d = date()
            if (!take('T') && !take('t')) fail()
            val t = time()
            val o = offset()
            var zone: ZoneId? = null
            if (region && take('[')) {
                val from = at
                while (at < text.length && text[at] != ']') at++
                val name = text.subSequence(from, at).toString()
                need(']')
                zone = checked { ZoneId.of(name) }
            }
            end()
            Read(d, t, o, zone)
        }

        private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

        /** "Tue, 3 Jun 2008 11:05:30 GMT", the date of an HTTP header. */
        val RFC_1123_DATE_TIME: DateTimeFormatter = fixed(
            "RFC_1123_DATE_TIME",
            { t ->
                buildString {
                    val d = date(t)
                    val at = time(t)
                    append(DAYS[d.dayOfWeek.ordinal]).append(", ").append(d.dayOfMonth).append(' ')
                    append(MONTHS[d.monthValue - 1]).append(' ').append(d.year.toString().padStart(4, '0')).append(' ')
                    two(this, at.hour)
                    append(':')
                    two(this, at.minute)
                    append(':')
                    two(this, at.second)
                    append(' ')
                    val o = offset(t)
                    append(if (o.totalSeconds == 0) "GMT" else o.id.replace(":", "").take(5))
                }
            },
            ::rfc1123,
        )

        private val RFC = Regex(
            "(?:(Mon|Tue|Wed|Thu|Fri|Sat|Sun), )?(\\d{1,2}) (${MONTHS.joinToString("|")}) (\\d{4}) (\\d{2}):(\\d{2})(?::(\\d{2}))? (?:(GMT)|([+-])(\\d{2})(\\d{2}))",
            RegexOption.IGNORE_CASE,
        )

        private fun rfc1123(text: CharSequence): Read {
            val g = RFC.matchEntire(text)?.groups ?: throw DateTimeParseException("Text '$text' could not be parsed at index 0", text, 0)
            fun number(i: Int) = g[i]?.value?.toInt() ?: 0
            val month = MONTHS.indexOfFirst { it.equals(g[3]!!.value, ignoreCase = true) } + 1
            return try {
                val date = LocalDate.of(number(4), month, number(2))
                g[1]?.value?.let { day ->
                    if (!DAYS[date.dayOfWeek.ordinal].equals(day, ignoreCase = true)) {
                        throw DateTimeException("Conflict found: Field DayOfWeek ${date.dayOfWeek} differs from $day")
                    }
                }
                val offset = if (g[8] != null) 0 else (number(10) * 3600 + number(11) * 60) * (if (g[9]!!.value == "-") -1 else 1)
                Read(date, LocalTime.of(number(5), number(6), number(7)), ZoneOffset.ofTotalSeconds(offset))
            } catch (e: DateTimeException) {
                throw DateTimeParseException("Text '$text' could not be parsed: ${e.message}", text, 0, e)
            }
        }

        fun ofPattern(pattern: String): DateTimeFormatter = ofPattern(pattern, Locale.getDefault())
        fun ofPattern(pattern: String, locale: Locale): DateTimeFormatter {
            LocaleDates.check(pattern)
            return DateTimeFormatter(Form.Pattern(pattern), locale, null)
        }
        fun ofLocalizedDate(dateStyle: FormatStyle): DateTimeFormatter = DateTimeFormatter(Form.Styles(dateStyle, null), null, null)
        fun ofLocalizedTime(timeStyle: FormatStyle): DateTimeFormatter = DateTimeFormatter(Form.Styles(null, timeStyle), null, null)
        fun ofLocalizedDateTime(dateTimeStyle: FormatStyle): DateTimeFormatter = ofLocalizedDateTime(dateTimeStyle, dateTimeStyle)
        fun ofLocalizedDateTime(dateStyle: FormatStyle, timeStyle: FormatStyle): DateTimeFormatter =
            DateTimeFormatter(Form.Styles(dateStyle, timeStyle), null, null)
    }
}
