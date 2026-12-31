package java.text

import java.util.Date
import java.util.Locale
import java.util.TimeZone
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterFullStyle
import platform.Foundation.NSDateFormatterLongStyle
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import tf.tryptify.io.Lock

class ParseException(message: String?, val errorOffset: Int) : Exception(message)

/** Safe from several threads, which the JDK's is not. */
open class DateFormat internal constructor(locale: Locale, setUp: (NSDateFormatter) -> Unit) {
    private val lock = Lock()
    internal val formatter = NSDateFormatter().also {
        it.locale = locale.nsLocale
        it.calendar = NSCalendar(NSCalendarIdentifierGregorian).also { c -> c.locale = locale.nsLocale }
        setUp(it)
    }

    var timeZone: TimeZone = TimeZone.getDefault()
        set(value) = lock.with {
            field = value
            formatter.timeZone = value.nsTimeZone
        }
    var isLenient: Boolean = true
        set(value) = lock.with {
            field = value
            formatter.lenient = value
        }

    init { formatter.timeZone = timeZone.nsTimeZone }

    fun format(date: Date): String = lock.with { formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(date.time / 1000.0)) }

    /** A Date or milliseconds, as the JDK's Format takes. */
    fun format(value: Any): String = when (value) {
        is Date -> format(value)
        is Number -> format(Date(value.toLong()))
        else -> throw IllegalArgumentException("Cannot format given Object as a Date")
    }

    fun parse(source: String): Date {
        val found = lock.with { formatter.dateFromString(source) } ?: throw ParseException("Unparseable date: \"$source\"", 0)
        return Date(kotlin.math.round(found.timeIntervalSince1970 * 1000).toLong())
    }

    companion object {
        const val FULL = 0
        const val LONG = 1
        const val MEDIUM = 2
        const val SHORT = 3
        const val DEFAULT = MEDIUM

        private fun style(style: Int) = when (style) {
            FULL -> NSDateFormatterFullStyle
            LONG -> NSDateFormatterLongStyle
            MEDIUM -> NSDateFormatterMediumStyle
            SHORT -> NSDateFormatterShortStyle
            else -> throw IllegalArgumentException("Illegal date style $style")
        }

        fun getInstance(): DateFormat = getDateTimeInstance(SHORT, SHORT)
        fun getDateInstance(style: Int = DEFAULT, locale: Locale = Locale.getDefault()): DateFormat =
            DateFormat(locale) { it.dateStyle = style(style); it.timeStyle = NSDateFormatterNoStyle }
        fun getTimeInstance(style: Int = DEFAULT, locale: Locale = Locale.getDefault()): DateFormat =
            DateFormat(locale) { it.dateStyle = NSDateFormatterNoStyle; it.timeStyle = style(style) }
        fun getDateTimeInstance(dateStyle: Int = DEFAULT, timeStyle: Int = DEFAULT, locale: Locale = Locale.getDefault()): DateFormat =
            DateFormat(locale) { it.dateStyle = style(dateStyle); it.timeStyle = style(timeStyle) }
    }
}

class SimpleDateFormat(private val pattern: String, locale: Locale = Locale.getDefault()) : DateFormat(locale, { it.dateFormat = pattern }) {
    fun toPattern(): String = pattern
}
