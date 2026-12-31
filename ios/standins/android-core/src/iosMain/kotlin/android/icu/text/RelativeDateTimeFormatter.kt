package android.icu.text

import android.icu.util.ULocale
import platform.Foundation.NSDateComponents
import platform.Foundation.NSLocale
import platform.Foundation.NSRelativeDateTimeFormatter
import platform.Foundation.NSRelativeDateTimeFormatterStyleNamed
import platform.Foundation.NSRelativeDateTimeFormatterStyleNumeric
import platform.Foundation.NSRelativeDateTimeFormatterUnitsStyleAbbreviated
import platform.Foundation.NSRelativeDateTimeFormatterUnitsStyleFull
import platform.Foundation.NSRelativeDateTimeFormatterUnitsStyleShort
import platform.Foundation.NSFormattingContextBeginningOfSentence
import platform.Foundation.NSFormattingContextMiddleOfSentence
import platform.Foundation.NSFormattingContextStandalone
import kotlin.math.roundToLong

enum class DisplayContext {
    CAPITALIZATION_NONE, CAPITALIZATION_FOR_MIDDLE_OF_SENTENCE, CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE, CAPITALIZATION_FOR_STANDALONE
}

/** "5 min. ago", "now": iOS reads the same table (CLDR) as Android. */
class RelativeDateTimeFormatter private constructor(locale: ULocale, style: Style, context: DisplayContext) {
    enum class Style { LONG, SHORT, NARROW }
    enum class RelativeUnit { SECONDS, MINUTES, HOURS, DAYS, WEEKS, MONTHS, YEARS }
    enum class AbsoluteUnit { DAY, WEEK, MONTH, YEAR, NOW }
    enum class Direction { LAST_2, LAST, THIS, NEXT, NEXT_2, PLAIN }

    private val formatter = NSRelativeDateTimeFormatter().also {
        it.locale = NSLocale(localeIdentifier = locale.toLanguageTag())
        it.unitsStyle = when (style) {
            Style.LONG -> NSRelativeDateTimeFormatterUnitsStyleFull
            Style.SHORT -> NSRelativeDateTimeFormatterUnitsStyleShort
            Style.NARROW -> NSRelativeDateTimeFormatterUnitsStyleAbbreviated
        }
        it.formattingContext = when (context) {
            DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE -> NSFormattingContextBeginningOfSentence
            DisplayContext.CAPITALIZATION_FOR_STANDALONE -> NSFormattingContextStandalone
            else -> NSFormattingContextMiddleOfSentence
        }
    }

    /** [direction] LAST is ago, NEXT is to come. */
    fun format(quantity: Double, direction: Direction, unit: RelativeUnit): String {
        require(direction == Direction.LAST || direction == Direction.NEXT) { "direction must be NEXT or LAST" }
        val n = quantity.roundToLong() * if (direction == Direction.LAST) -1 else 1
        formatter.dateTimeStyle = NSRelativeDateTimeFormatterStyleNumeric
        return formatter.localizedStringFromDateComponents(parts(unit, n))
    }

    fun format(direction: Direction, unit: AbsoluteUnit): String {
        formatter.dateTimeStyle = NSRelativeDateTimeFormatterStyleNamed
        val n = when (direction) {
            Direction.LAST_2 -> -2L
            Direction.LAST -> -1L
            Direction.NEXT -> 1L
            Direction.NEXT_2 -> 2L
            Direction.THIS, Direction.PLAIN -> 0L
        }
        return formatter.localizedStringFromDateComponents(
            when (unit) {
                AbsoluteUnit.NOW -> parts(RelativeUnit.SECONDS, 0)
                AbsoluteUnit.DAY -> parts(RelativeUnit.DAYS, n)
                AbsoluteUnit.WEEK -> parts(RelativeUnit.WEEKS, n)
                AbsoluteUnit.MONTH -> parts(RelativeUnit.MONTHS, n)
                AbsoluteUnit.YEAR -> parts(RelativeUnit.YEARS, n)
            },
        )
    }

    private fun parts(unit: RelativeUnit, n: Long) = NSDateComponents().also {
        when (unit) {
            RelativeUnit.SECONDS -> it.second = n
            RelativeUnit.MINUTES -> it.minute = n
            RelativeUnit.HOURS -> it.hour = n
            RelativeUnit.DAYS -> it.day = n
            RelativeUnit.WEEKS -> it.weekOfMonth = n
            RelativeUnit.MONTHS -> it.month = n
            RelativeUnit.YEARS -> it.year = n
        }
    }

    companion object {
        /** [nf] null: the locale's own numbers, which are the only ones here. */
        fun getInstance(locale: ULocale, nf: Any?, style: Style, capitalizationContext: DisplayContext): RelativeDateTimeFormatter =
            RelativeDateTimeFormatter(locale, style, capitalizationContext)

        fun getInstance(locale: ULocale): RelativeDateTimeFormatter =
            RelativeDateTimeFormatter(locale, Style.LONG, DisplayContext.CAPITALIZATION_NONE)
    }
}
