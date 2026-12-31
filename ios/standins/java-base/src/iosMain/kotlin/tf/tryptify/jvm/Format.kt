package tf.tryptify.jvm

import java.util.DuplicateFormatFlagsException
import java.util.FormatFlagsConversionMismatchException
import java.util.IllegalFormatCodePointException
import java.util.IllegalFormatConversionException
import java.util.IllegalFormatFlagsException
import java.util.IllegalFormatPrecisionException
import java.util.Locale
import java.util.MissingFormatArgumentException
import java.util.MissingFormatWidthException
import java.util.UnknownFormatConversionException
import kotlin.concurrent.atomics.AtomicReference
import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterDecimalStyle
import platform.Foundation.numberWithInt

// java.util.Formatter, for all the app and its strings use of it: every
// conversion but dates (%t) and hexadecimal floats (%a).

fun String.format(vararg args: Any?): String = formatJava(Locale.getDefault(), this, args)
fun String.format(locale: Locale?, vararg args: Any?): String = formatJava(locale, this, args)
fun String.Companion.format(format: String, vararg args: Any?): String = formatJava(Locale.getDefault(), format, args)
fun String.Companion.format(locale: Locale?, format: String, vararg args: Any?): String = formatJava(locale, format, args)

/** How a language writes numbers: its decimal sign, what parts the thousands, and its zero. */
class NumberSigns(val decimal: String, val grouping: String, val zero: Char) {
    companion object {
        private val plain = NumberSigns(".", ",", '0')
        private val known = AtomicReference<Map<Locale, NumberSigns>>(emptyMap())

        fun of(locale: Locale?): NumberSigns {
            if (locale == null || locale == Locale.ROOT || locale == Locale.US) return plain
            known.load()[locale]?.let { return it }
            val formatter = NSNumberFormatter()
            formatter.locale = locale.nsLocale
            formatter.numberStyle = NSNumberFormatterDecimalStyle
            val zero = formatter.stringFromNumber(NSNumber.numberWithInt(0))?.singleOrNull()
            val made = NumberSigns(formatter.decimalSeparator, formatter.groupingSeparator, zero ?: '0')
            while (true) {
                val now = known.load()
                if (known.compareAndSet(now, now + (locale to made))) return made
            }
        }
    }
}

private const val FLAGS = "-#+ 0,(<"

private class Specifier(val text: String, val flags: String, val width: Int, val precision: Int, val conversion: Char, val upper: Boolean) {
    fun has(flag: Char) = flag in flags
}

internal fun formatJava(locale: Locale?, format: String, args: Array<out Any?>): String {
    val out = StringBuilder(format.length + 16 * args.size)
    var at = 0
    var ordinary = 0
    var last = -1
    while (at < format.length) {
        val percent = format.indexOf('%', at)
        if (percent < 0) {
            out.append(format, at, format.length)
            break
        }
        out.append(format, at, percent)
        var i = percent + 1

        fun number(): Int {
            val from = i
            while (i < format.length && format[i] in '0'..'9') i++
            return if (i == from) -1 else format.substring(from, i).toIntOrNull() ?: throw UnknownFormatConversionException("%")
        }

        // An argument's number ends in "$"; without one the digits are the width.
        var index = -1
        val afterPercent = i
        if (i < format.length && format[i] in '1'..'9') {
            val n = number()
            if (i < format.length && format[i] == '$') {
                index = n
                i++
            } else {
                i = afterPercent
            }
        }
        val flagsFrom = i
        while (i < format.length && format[i] in FLAGS) i++
        val flags = format.substring(flagsFrom, i)
        for (k in flags.indices) if (flags.indexOf(flags[k], k + 1) >= 0) throw DuplicateFormatFlagsException(flags[k].toString())
        val width = number()
        var precision = -1
        if (i < format.length && format[i] == '.') {
            i++
            precision = number()
            if (precision < 0) throw UnknownFormatConversionException(".")
        }
        if (i >= format.length) throw UnknownFormatConversionException("%")
        val letter = format[i++]
        val specifier = Specifier(format.substring(percent, i), flags, width, precision, letter.lowercaseChar(), letter in 'A'..'Z')
        at = i

        when (letter) {
            'n' -> {
                out.append('\n')
                continue
            }
            '%' -> {
                if (specifier.has('-') && width < 0) throw MissingFormatWidthException(specifier.text)
                out.append(justify("%", specifier))
                continue
            }
            'b', 'B', 'h', 'H', 's', 'S', 'c', 'C', 'd', 'o', 'x', 'X', 'e', 'E', 'f', 'g', 'G' -> Unit
            else -> throw UnknownFormatConversionException(letter.toString())
        }
        val chosen = when {
            specifier.has('<') -> last
            index > 0 -> index - 1
            else -> ordinary++
        }
        if (chosen !in args.indices) throw MissingFormatArgumentException(specifier.text)
        last = chosen
        out.append(convert(locale, specifier, args[chosen]))
    }
    return out.toString()
}

private fun justify(text: String, spec: Specifier): String = when {
    text.length >= spec.width -> text
    spec.has('-') -> text.padEnd(spec.width)
    else -> text.padStart(spec.width)
}

private fun convert(locale: Locale?, spec: Specifier, arg: Any?): String {
    if ((spec.has('-') || spec.has('0')) && spec.width < 0) throw MissingFormatWidthException(spec.text)
    val text = when (spec.conversion) {
        's' -> {
            if (spec.has('#')) throw FormatFlagsConversionMismatchException("#", 's')
            cut(arg.toString(), spec)
        }
        'b' -> cut(if (arg is Boolean) arg.toString() else (arg != null).toString(), spec)
        'h' -> cut(if (arg == null) "null" else java.lang.Integer.toHexString(arg.hashCode()), spec)
        'c' -> character(arg, spec)
        'd', 'o', 'x' -> if (arg == null) cut("null", spec) else integer(locale, spec, arg)
        else -> if (arg == null) cut("null", spec) else floating(locale, spec, arg)
    }
    return justify(if (spec.upper) (if (locale == null) text.uppercase() else text.uppercase(locale)) else text, spec)
}

private fun cut(text: String, spec: Specifier): String =
    if (spec.precision >= 0 && spec.precision < text.length) text.substring(0, spec.precision) else text

private fun typeName(arg: Any): String = when (arg) {
    is Int -> "java.lang.Integer"
    is Char -> "java.lang.Character"
    is Long, is Short, is Byte, is Float, is Double, is Boolean, is String -> "java.lang.${arg::class.simpleName}"
    else -> arg::class.qualifiedName ?: arg::class.simpleName ?: "?"
}

private fun character(arg: Any?, spec: Specifier): String {
    if (spec.precision >= 0) throw IllegalFormatPrecisionException(spec.precision)
    val point = when (arg) {
        null -> return "null"
        is Char -> return arg.toString()
        is Byte -> arg.toInt()
        is Short -> arg.toInt()
        is Int -> arg
        else -> throw IllegalFormatConversionException('c', typeName(arg))
    }
    if (!Character.isValidCodePoint(point)) throw IllegalFormatCodePointException(point)
    return Character.toChars(point).concatToString()
}

private fun checkNumberFlags(spec: Specifier) {
    if ((spec.has('+') && spec.has(' ')) || (spec.has('-') && spec.has('0'))) throw IllegalFormatFlagsException(spec.flags)
}

/** Java's order: the sign, then the number brought to width by zeros, then the closing bracket. */
private fun signed(negative: Boolean, magnitude: String, spec: Specifier, zero: Char): String {
    val before = when {
        negative -> if (spec.has('(')) "(" else "-"
        spec.has('+') -> "+"
        spec.has(' ') -> " "
        else -> ""
    }
    val after = if (negative && spec.has('(')) ")" else ""
    val padded = if (spec.has('0')) magnitude.padStart(spec.width - before.length - after.length, zero) else magnitude
    return before + padded + after
}

/** [digits] ("1234.5") as [locale] writes it: its own digits, its decimal sign and, when asked, its thousands. */
private fun localized(digits: String, signs: NumberSigns, grouped: Boolean): String {
    val point = digits.indexOf('.').let { if (it < 0) digits.length else it }
    if (!grouped && point == digits.length && signs.zero == '0') return digits
    return buildString(digits.length + 8) {
        for (i in digits.indices) {
            when (val c = digits[i]) {
                '.' -> append(signs.decimal)
                in '0'..'9' -> append(signs.zero + (c - '0'))
                else -> append(c)
            }
            if (grouped && i < point - 1 && (point - 1 - i) % 3 == 0) append(signs.grouping)
        }
    }
}

private fun integer(locale: Locale?, spec: Specifier, arg: Any): String {
    checkNumberFlags(spec)
    if (spec.precision >= 0) throw IllegalFormatPrecisionException(spec.precision)
    val value = when (arg) {
        is Int -> arg.toLong()
        is Long -> arg
        is Short -> arg.toLong()
        is Byte -> arg.toLong()
        else -> throw IllegalFormatConversionException(spec.conversion, typeName(arg))
    }
    if (spec.conversion == 'd') {
        if (spec.has('#')) throw FormatFlagsConversionMismatchException("#", 'd')
        val signs = NumberSigns.of(locale)
        // The smallest Long has no positive of its own: read as unsigned, it is right.
        val magnitude = (if (value < 0) (-value).toULong() else value.toULong()).toString()
        return signed(value < 0, localized(magnitude, signs, spec.has(',')), spec, signs.zero)
    }
    for (flag in "(+ ,") if (spec.has(flag)) throw FormatFlagsConversionMismatchException(flag.toString(), spec.conversion)
    // Hexadecimal shows the bits of the type it was given: a Byte's two digits, not a Long's sixteen.
    val bits = when (arg) {
        is Byte -> value and 0xFF
        is Short -> value and 0xFFFF
        is Int -> value and 0xFFFFFFFFL
        else -> value
    }.toULong()
    val lead = if (!spec.has('#')) "" else if (spec.conversion == 'x') "0x" else "0"
    val digits = bits.toString(if (spec.conversion == 'x') 16 else 8)
    return lead + if (spec.has('0')) digits.padStart(spec.width - lead.length, '0') else digits
}

private fun floating(locale: Locale?, spec: Specifier, arg: Any): String {
    checkNumberFlags(spec)
    val value = when (arg) {
        is Double -> arg
        is Float -> arg.toDouble()
        is java.math.BigDecimal -> {
            if (spec.conversion != 'f') arg.toDouble() else {
                val signs = NumberSigns.of(locale)
                val places = if (spec.precision < 0) 6 else spec.precision
                val text = arg.setScale(places, java.math.RoundingMode.HALF_UP).toPlainString()
                return signed(text.startsWith('-'), localized(text.removePrefix("-"), signs, spec.has(',')), spec, signs.zero)
            }
        }
        else -> throw IllegalFormatConversionException(spec.conversion, typeName(arg))
    }
    if (value.isNaN()) return "NaN"
    val negative = value.toRawBits() < 0
    if (value.isInfinite()) {
        return when {
            negative -> if (spec.has('(')) "(Infinity)" else "-Infinity"
            spec.has('+') -> "+Infinity"
            spec.has(' ') -> " Infinity"
            else -> "Infinity"
        }
    }
    val signs = NumberSigns.of(locale)
    val decimal = ShortDecimal.of(kotlin.math.abs(value))
    val magnitude = when (spec.conversion) {
        'f' -> {
            val text = decimal.plain(if (spec.precision < 0) 6 else spec.precision)
            localized(if (spec.has('#') && spec.precision == 0) "$text." else text, signs, spec.has(','))
        }
        'e' -> {
            if (spec.has(',')) throw FormatFlagsConversionMismatchException(",", 'e')
            scientific(decimal, if (spec.precision < 0) 6 else spec.precision, signs)
        }
        else -> {
            if (spec.has('#')) throw FormatFlagsConversionMismatchException("#", 'g')
            val precision = if (spec.precision < 0) 6 else if (spec.precision == 0) 1 else spec.precision
            if (value == 0.0) {
                localized(decimal.plain(precision - 1), signs, spec.has(','))
            } else {
                val rounded = decimal.rounded(precision)
                // 0.0001 and up, short of 10^precision, is written out.
                if (rounded.exponent >= -4 && rounded.exponent < precision) {
                    localized(rounded.plain(precision - 1 - rounded.exponent), signs, spec.has(','))
                } else {
                    scientific(rounded, precision - 1, signs)
                }
            }
        }
    }
    return signed(negative, magnitude, spec, signs.zero)
}

private fun scientific(decimal: ShortDecimal, places: Int, signs: NumberSigns): String {
    val rounded = decimal.rounded(places + 1)
    val digits = rounded.digits.padEnd(places + 1, '0')
    val mantissa = if (places == 0) digits else digits.substring(0, 1) + "." + digits.substring(1)
    val exponent = if (rounded.isZero) 0 else rounded.exponent
    val sign = if (exponent < 0) "-" else "+"
    val size = kotlin.math.abs(exponent).toString().padStart(2, '0')
    return localized(mantissa, signs, false) + "e" + sign + localized(size, signs, false)
}

/**
 * A number as the shortest decimal that reads back as it, d.ddd times ten to
 * [exponent]. Java rounds that text, half up, and not the number behind it:
 * 0.15 to one place is 0.2 though the Double is a hair below 0.15.
 */
class ShortDecimal private constructor(val digits: String, val exponent: Int) {
    val isZero: Boolean get() = digits.all { it == '0' }

    /** To [count] digits in all, half up. */
    fun rounded(count: Int): ShortDecimal {
        if (count >= digits.length) return this
        if (count < 0) return ShortDecimal("0", 0)
        if (count == 0) return if (digits[0] >= '5') ShortDecimal("1", exponent + 1) else ShortDecimal("0", 0)
        if (digits[count] < '5') return ShortDecimal(digits.substring(0, count), exponent)
        val kept = digits.substring(0, count).toCharArray()
        var i = count - 1
        while (i >= 0 && kept[i] == '9') kept[i--] = '0'
        if (i < 0) return ShortDecimal("1" + kept.concatToString(0, count - 1), exponent + 1)
        kept[i] = kept[i] + 1
        return ShortDecimal(kept.concatToString(), exponent)
    }

    /** Written out with [places] decimals, half up: "12.50". */
    fun plain(places: Int): String {
        val r = rounded(exponent + 1 + places)
        if (r.isZero) return if (places == 0) "0" else "0." + "0".repeat(places)
        val whole = if (r.exponent < 0) "0" else r.digits.take(r.exponent + 1).padEnd(r.exponent + 1, '0')
        if (places == 0) return whole
        val fraction = if (r.exponent < 0) "0".repeat(-r.exponent - 1) + r.digits else r.digits.drop(r.exponent + 1)
        return whole + "." + fraction.padEnd(places, '0').take(places)
    }

    companion object {
        /** [value] is finite and not below zero. */
        fun of(value: Double): ShortDecimal {
            if (value == 0.0) return ShortDecimal("0", 0)
            // Kotlin's own text for a Double: "123.45" or "1.2345E-10".
            val text = value.toString()
            val mark = text.indexOfAny(charArrayOf('E', 'e'))
            val mantissa = if (mark < 0) text else text.substring(0, mark)
            val power = if (mark < 0) 0 else text.substring(mark + 1).toInt()
            val point = mantissa.indexOf('.').let { if (it < 0) mantissa.length else it }
            val all = mantissa.substring(0, point) + mantissa.substring(minOf(point + 1, mantissa.length))
            val first = all.indexOfFirst { it != '0' }
            return ShortDecimal(all.substring(first).trimEnd('0'), point - 1 - first + power)
        }
    }
}
