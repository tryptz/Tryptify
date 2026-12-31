package java.text

import java.util.Currency
import java.util.Locale
import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterCurrencyStyle
import platform.Foundation.NSNumberFormatterDecimalStyle
import platform.Foundation.NSNumberFormatterPercentStyle
import platform.Foundation.NSNumberFormatterRoundHalfEven
import platform.Foundation.numberWithDouble
import platform.Foundation.numberWithLongLong
import tf.tryptify.io.Lock

/** Rounds half to even, as the JDK's does. Safe from several threads, which the JDK's is not. */
open class NumberFormat internal constructor(locale: Locale, setUp: (NSNumberFormatter) -> Unit) {
    private val lock = Lock()
    private val formatter = NSNumberFormatter().also {
        it.locale = locale.nsLocale
        setUp(it)
        it.roundingMode = NSNumberFormatterRoundHalfEven
    }

    private inline fun change(block: (NSNumberFormatter) -> Unit) = lock.with { block(formatter) }

    // Each of the two digits' limits moves the other out of its way.
    var maximumFractionDigits: Int
        get() = formatter.maximumFractionDigits.toInt()
        set(value) = change {
            val n = maxOf(0, value).toULong()
            if (it.minimumFractionDigits > n) it.minimumFractionDigits = n
            it.maximumFractionDigits = n
        }
    var minimumFractionDigits: Int
        get() = formatter.minimumFractionDigits.toInt()
        set(value) = change {
            val n = maxOf(0, value).toULong()
            if (it.maximumFractionDigits < n) it.maximumFractionDigits = n
            it.minimumFractionDigits = n
        }
    var maximumIntegerDigits: Int
        get() = formatter.maximumIntegerDigits.toInt()
        set(value) = change { it.maximumIntegerDigits = maxOf(0, value).toULong() }
    var minimumIntegerDigits: Int
        get() = formatter.minimumIntegerDigits.toInt()
        set(value) = change { it.minimumIntegerDigits = maxOf(0, value).toULong() }
    var isGroupingUsed: Boolean
        get() = formatter.usesGroupingSeparator
        set(value) = change { it.usesGroupingSeparator = value }

    /** The digits after the point stay as they were, as with the JDK. */
    var currency: Currency
        get() = Currency.getInstance(formatter.currencyCode)
        set(value) = change {
            val least = it.minimumFractionDigits
            val most = it.maximumFractionDigits
            it.currencyCode = value.currencyCode
            it.currencySymbol = value.symbol
            it.minimumFractionDigits = least
            it.maximumFractionDigits = most
        }

    fun format(number: Long): String = text(NSNumber.numberWithLongLong(number))
    fun format(number: Double): String = text(NSNumber.numberWithDouble(number))
    fun format(number: Any): String = when (number) {
        is Double -> format(number)
        is Float -> format(number.toDouble())
        is Number -> format(number.toLong())
        else -> throw IllegalArgumentException("Cannot format given Object as a Number")
    }
    private fun text(number: NSNumber): String = lock.with { formatter.stringFromNumber(number) } ?: number.stringValue

    /** A whole number is a Long, as the JDK gives it. */
    fun parse(source: String): Number {
        val number = lock.with { formatter.numberFromString(source) } ?: throw ParseException("Unparseable number: \"$source\"", 0)
        val d = number.doubleValue
        return if (d == kotlin.math.floor(d) && kotlin.math.abs(d) < 9e15) number.longLongValue else d
    }

    companion object {
        fun getInstance(locale: Locale = Locale.getDefault()): NumberFormat = getNumberInstance(locale)
        fun getNumberInstance(locale: Locale = Locale.getDefault()): NumberFormat = NumberFormat(locale) {
            it.numberStyle = NSNumberFormatterDecimalStyle
            it.maximumFractionDigits = 3u
        }
        fun getIntegerInstance(locale: Locale = Locale.getDefault()): NumberFormat = NumberFormat(locale) {
            it.numberStyle = NSNumberFormatterDecimalStyle
            it.maximumFractionDigits = 0u
        }
        fun getPercentInstance(locale: Locale = Locale.getDefault()): NumberFormat = NumberFormat(locale) {
            it.numberStyle = NSNumberFormatterPercentStyle
            it.maximumFractionDigits = 0u
        }
        fun getCurrencyInstance(locale: Locale = Locale.getDefault()): NumberFormat = NumberFormat(locale) {
            it.numberStyle = NSNumberFormatterCurrencyStyle
        }
    }
}

/** The point, the comma and the digits [DecimalFormat] writes with. */
class DecimalFormatSymbols(locale: Locale = Locale.getDefault()) {
    internal val locale = locale
    private val formatter = NSNumberFormatter().also {
        it.locale = locale.nsLocale
        it.numberStyle = NSNumberFormatterDecimalStyle
    }
    var decimalSeparator: Char = formatter.decimalSeparator.firstOrNull() ?: '.'
    var groupingSeparator: Char = formatter.groupingSeparator.firstOrNull() ?: ','
    var minusSign: Char = formatter.minusSign.lastOrNull() ?: '-'
    var percent: Char = formatter.percentSymbol.firstOrNull() ?: '%'

    companion object {
        fun getInstance(locale: Locale = Locale.getDefault()): DecimalFormatSymbols = DecimalFormatSymbols(locale)
    }
}

/** A pattern such as "0.##" or "#,##0.00", which iOS reads by the same rules (Unicode TR 35). */
class DecimalFormat(private val pattern: String, symbols: DecimalFormatSymbols = DecimalFormatSymbols()) : NumberFormat(
    symbols.locale,
    {
        it.numberStyle = NSNumberFormatterDecimalStyle
        val parts = pattern.split(';')
        it.positiveFormat = parts[0]
        it.negativeFormat = parts.getOrNull(1) ?: ("-" + parts[0])
        it.decimalSeparator = symbols.decimalSeparator.toString()
        it.groupingSeparator = symbols.groupingSeparator.toString()
    },
) {
    fun toPattern(): String = pattern
}
