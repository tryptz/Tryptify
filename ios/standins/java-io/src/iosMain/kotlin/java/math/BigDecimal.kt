package java.math

enum class RoundingMode { UP, DOWN, CEILING, FLOOR, HALF_UP, HALF_DOWN, HALF_EVEN, UNNECESSARY }

class MathContext(val precision: Int, val roundingMode: RoundingMode = RoundingMode.HALF_UP) {
    init { require(precision >= 0) { "Digits < 0" } }

    companion object {
        val UNLIMITED = MathContext(0)
        val DECIMAL32 = MathContext(7, RoundingMode.HALF_EVEN)
        val DECIMAL64 = MathContext(16, RoundingMode.HALF_EVEN)
        val DECIMAL128 = MathContext(34, RoundingMode.HALF_EVEN)
    }
}

/**
 * A decimal number to the last digit, for writing one down: [digits] with the
 * point [scale] places from their end. It is made, rounded, compared and
 * written; the app does no sums with it.
 */
class BigDecimal private constructor(private val negative: Boolean, private val digits: String, private val scale: Int) :
    Number(), Comparable<BigDecimal> {

    /** Exactly the double's value, every digit of it. */
    constructor(value: Double) : this(exact(value))
    constructor(value: Int) : this(value < 0, value.toString().removePrefix("-"), 0)
    constructor(value: Long) : this(value < 0, value.toString().removePrefix("-"), 0)
    constructor(value: String) : this(read(value))
    private constructor(o: BigDecimal) : this(o.negative, o.digits, o.scale)

    fun scale(): Int = scale
    fun precision(): Int = digits.length
    fun signum(): Int = if (digits == "0") 0 else if (negative) -1 else 1
    fun abs(): BigDecimal = BigDecimal(false, digits, scale)
    fun negate(): BigDecimal = BigDecimal(!negative && digits != "0", digits, scale)

    fun round(mc: MathContext): BigDecimal =
        if (mc.precision == 0 || digits.length <= mc.precision) this else dropped(digits.length - mc.precision, mc.roundingMode, mc.precision)

    fun setScale(newScale: Int): BigDecimal = setScale(newScale, RoundingMode.UNNECESSARY)
    fun setScale(newScale: Int, mode: RoundingMode): BigDecimal = when {
        newScale == scale -> this
        newScale > scale -> BigDecimal(negative, if (digits == "0") "0" else digits + "0".repeat(newScale - scale), newScale)
        else -> dropped(scale - newScale, mode, 0)
    }

    /** Without its last [count] digits; at most [precision] of them left when that is not 0. */
    private fun dropped(count: Int, mode: RoundingMode, precision: Int): BigDecimal {
        val padded = digits.padStart(count + 1, '0')
        val kept = padded.substring(0, padded.length - count).trimStart('0').ifEmpty { "0" }
        val gone = padded.substring(padded.length - count)
        val half = gone[0].compareTo('5').let { if (it != 0) it else if (gone.drop(1).any { d -> d != '0' }) 1 else 0 }
        val any = gone.any { it != '0' }
        val up = any && when (mode) {
            RoundingMode.UP -> true
            RoundingMode.DOWN -> false
            RoundingMode.CEILING -> !negative
            RoundingMode.FLOOR -> negative
            RoundingMode.HALF_UP -> half >= 0
            RoundingMode.HALF_DOWN -> half > 0
            RoundingMode.HALF_EVEN -> half > 0 || half == 0 && (kept.last() - '0') % 2 == 1
            RoundingMode.UNNECESSARY -> throw ArithmeticException("Rounding necessary")
        }
        val out = if (up) plusOne(kept) else kept
        val made = BigDecimal(negative && out != "0", out, scale - count)
        // 9.99 rounded to two digits is 10., one digit too many.
        return if (precision in 1 until out.length) made.dropped(1, mode, precision) else made
    }

    fun stripTrailingZeros(): BigDecimal {
        if (digits == "0") return BigDecimal(false, "0", 0)
        val plain = digits.trimEnd('0')
        return if (plain.length == digits.length) this else BigDecimal(negative, plain, scale - (digits.length - plain.length))
    }

    fun toPlainString(): String = buildString {
        if (negative) append('-')
        when {
            scale <= 0 -> { append(digits); if (digits != "0") append("0".repeat(-scale)) }
            digits.length > scale -> append(digits, 0, digits.length - scale).append('.').append(digits, digits.length - scale, digits.length)
            else -> append("0.").append("0".repeat(scale - digits.length)).append(digits)
        }
    }

    /** With an exponent when the number is very small, or its last digits are not known. */
    override fun toString(): String {
        val exponent = digits.length - 1L - scale
        if (scale == 0 || scale > 0 && exponent >= -6) return toPlainString()
        return buildString {
            if (negative) append('-')
            append(digits[0])
            if (digits.length > 1) append('.').append(digits, 1, digits.length)
            if (exponent != 0L) append('E').append(if (exponent > 0) "+" else "").append(exponent)
        }
    }

    override fun toDouble(): Double = toString().toDouble()
    override fun toFloat(): Float = toString().toFloat()
    override fun toLong(): Long = setScale(0, RoundingMode.DOWN).toPlainString().toLong()
    override fun toInt(): Int = toLong().toInt()
    override fun toShort(): Short = toInt().toShort()
    override fun toByte(): Byte = toInt().toByte()

    override fun compareTo(other: BigDecimal): Int {
        if (signum() != other.signum()) return signum() - other.signum()
        val most = maxOf(scale, other.scale)
        val a = setScale(most).digits
        val b = other.setScale(most).digits
        val c = if (a.length != b.length) a.length - b.length else a.compareTo(b)
        return if (negative) -c else c
    }
    override fun equals(other: Any?): Boolean =
        other is BigDecimal && other.negative == negative && other.digits == digits && other.scale == scale
    override fun hashCode(): Int = digits.hashCode() * 31 + scale

    companion object {
        val ZERO = BigDecimal(0)
        val ONE = BigDecimal(1)
        val TEN = BigDecimal(10)
        fun valueOf(value: Long): BigDecimal = BigDecimal(value)

        /** The shortest text that reads as the double, not all its digits. */
        fun valueOf(value: Double): BigDecimal = BigDecimal(value.toString())

        private fun plusOne(digits: String): String {
            val d = digits.toCharArray()
            var i = d.lastIndex
            while (i >= 0 && d[i] == '9') d[i--] = '0'
            if (i < 0) return "1" + d.concatToString()
            d[i]++
            return d.concatToString()
        }

        private fun read(text: String): BigDecimal {
            val e = text.indexOfFirst { it == 'e' || it == 'E' }
            val exponent = if (e >= 0) text.substring(e + 1).removePrefix("+").toInt() else 0
            val body = if (e >= 0) text.substring(0, e) else text
            val negative = body.startsWith("-")
            val number = body.removePrefix("-").removePrefix("+")
            val point = number.indexOf('.')
            val all = number.replaceFirst(".", "")
            if (all.isEmpty() || !all.all { it in '0'..'9' }) throw NumberFormatException("not a number: $text")
            val digits = all.trimStart('0').ifEmpty { "0" }
            return BigDecimal(negative && digits != "0", digits, (if (point >= 0) number.length - point - 1 else 0) - exponent)
        }

        private fun exact(value: Double): BigDecimal {
            if (value.isNaN() || value.isInfinite()) throw NumberFormatException("Infinite or NaN")
            val bits = value.toRawBits()
            var exponent = ((bits ushr 52) and 0x7FF).toInt()
            var significand = bits and 0xFFFFFFFFFFFFFL
            if (exponent == 0) exponent = 1 else significand = significand or (1L shl 52)
            if (significand == 0L) return BigDecimal(false, "0", 0)
            exponent -= 1075
            while (significand and 1L == 0L) { significand = significand shr 1; exponent++ }
            // m * 2^e, or m * 5^-e with the point moved -e places: whole numbers either way.
            val n = Whole(significand)
            if (exponent >= 0) repeat(exponent) { n.times(2) } else repeat(-exponent) { n.times(5) }
            return BigDecimal(value < 0, n.toString(), maxOf(0, -exponent))
        }
    }

    /** A whole number of any length, nine digits to a cell, the least first. */
    private class Whole(start: Long) {
        private val cells = ArrayList<Int>()
        init {
            var left = start
            while (left > 0) { cells.add((left % BASE).toInt()); left /= BASE }
        }
        fun times(by: Int) {
            var carry = 0L
            for (i in cells.indices) {
                val v = cells[i].toLong() * by + carry
                cells[i] = (v % BASE).toInt()
                carry = v / BASE
            }
            if (carry > 0) cells.add(carry.toInt())
        }
        override fun toString(): String = buildString {
            append(cells.last())
            for (i in cells.size - 2 downTo 0) append(cells[i].toString().padStart(9, '0'))
        }
        private companion object { const val BASE = 1_000_000_000L }
    }
}
