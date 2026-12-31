package java.math

enum class RoundingMode { UP, DOWN, CEILING, FLOOR, HALF_UP, HALF_DOWN, HALF_EVEN, UNNECESSARY }

class MathContext(val precision: Int, val roundingMode: RoundingMode) {
    constructor(setPrecision: Int) : this(setPrecision, RoundingMode.HALF_UP)

    companion object {
        val UNLIMITED = MathContext(0, RoundingMode.HALF_UP)
        val DECIMAL128 = MathContext(34, RoundingMode.HALF_EVEN)
        val DECIMAL32 = MathContext(7, RoundingMode.HALF_EVEN)
        val DECIMAL64 = MathContext(16, RoundingMode.HALF_EVEN)
    }
}

/**
 * A decimal number kept digit by digit: [digits] times ten to -[scale]. For
 * writing numbers out exactly; it does no arithmetic, as the app asks for none.
 */
class BigDecimal private constructor(private val negative: Boolean, private val digits: String, private val scale: Int) :
    Number(), Comparable<BigDecimal> {
    private constructor(parts: Triple<Boolean, String, Int>) : this(parts.first, parts.second, parts.third)

    constructor(value: String) : this(read(value))
    constructor(value: Int) : this(read(value.toString()))
    constructor(value: Long) : this(read(value.toString()))

    /** Exactly the Double, all its binary digits: 0.1 is 0.1000000000000000055511151231257827... */
    constructor(value: Double) : this(exact(value))

    fun scale(): Int = scale
    fun precision(): Int = digits.length
    fun signum(): Int = if (digits == "0") 0 else if (negative) -1 else 1
    fun negate(): BigDecimal = BigDecimal(!negative && digits != "0", digits, scale)
    fun abs(): BigDecimal = BigDecimal(false, digits, scale)

    fun round(mc: MathContext): BigDecimal {
        val drop = digits.length - mc.precision
        if (mc.precision == 0 || drop <= 0) return this
        val rounded = drop(drop, mc.roundingMode)
        // 9.99 to two digits is 10.0: a digit more, to take off again.
        return if (rounded.digits.length > mc.precision) rounded.round(mc) else rounded
    }

    fun setScale(newScale: Int, roundingMode: RoundingMode = RoundingMode.UNNECESSARY): BigDecimal = when {
        newScale == scale -> this
        newScale > scale -> BigDecimal(negative, if (digits == "0") "0" else digits + "0".repeat(newScale - scale), newScale)
        else -> drop(scale - newScale, roundingMode)
    }

    /** Without the last [count] digits, rounded. */
    private fun drop(count: Int, mode: RoundingMode): BigDecimal {
        val padded = digits.padStart(count + 1, '0')
        val kept = padded.substring(0, padded.length - count)
        val lost = padded.substring(padded.length - count)
        val exact = lost.all { it == '0' }
        val half = lost[0].compareTo('5').let { if (it != 0) it else if (lost.drop(1).all { c -> c == '0' }) 0 else 1 }
        val up = !exact && when (mode) {
            RoundingMode.UP -> true
            RoundingMode.DOWN -> false
            RoundingMode.CEILING -> !negative
            RoundingMode.FLOOR -> negative
            RoundingMode.HALF_UP -> half >= 0
            RoundingMode.HALF_DOWN -> half > 0
            RoundingMode.HALF_EVEN -> half > 0 || (half == 0 && (kept.last() - '0') % 2 == 1)
            RoundingMode.UNNECESSARY -> throw ArithmeticException("Rounding necessary")
        }
        val result = trimmed(if (up) increment(kept) else kept)
        return BigDecimal(negative && result != "0", result, scale - count)
    }

    fun stripTrailingZeros(): BigDecimal {
        if (digits == "0") return BigDecimal(false, "0", 0)
        val kept = digits.trimEnd('0')
        return BigDecimal(negative, kept, scale - (digits.length - kept.length))
    }

    fun toPlainString(): String {
        val text = when {
            scale <= 0 -> if (digits == "0") "0" else digits + "0".repeat(-scale)
            digits.length > scale -> digits.substring(0, digits.length - scale) + "." + digits.substring(digits.length - scale)
            else -> "0." + digits.padStart(scale, '0')
        }
        return if (negative) "-$text" else text
    }

    /** Java's: written out, unless it is very small or was scaled up; then with an exponent. */
    override fun toString(): String {
        val exponent = digits.length - 1L - scale
        if (scale >= 0 && exponent >= -6) return toPlainString()
        val mantissa = if (digits.length > 1) digits.substring(0, 1) + "." + digits.substring(1) else digits
        return (if (negative) "-" else "") + mantissa + if (exponent == 0L) "" else "E" + (if (exponent > 0) "+" else "") + exponent
    }

    override fun toDouble(): Double = "${if (negative) "-" else ""}${digits}E${-scale}".toDouble()
    override fun toFloat(): Float = "${if (negative) "-" else ""}${digits}E${-scale}".toFloat()
    override fun toLong(): Long = setScale(0, RoundingMode.DOWN).toPlainString().toLongOrNull() ?: toDouble().toLong()
    override fun toInt(): Int = toLong().toInt()
    override fun toShort(): Short = toInt().toShort()
    override fun toByte(): Byte = toInt().toByte()

    override fun compareTo(other: BigDecimal): Int {
        if (signum() != other.signum()) return signum().compareTo(other.signum())
        val common = maxOf(scale, other.scale)
        val mine = setScale(common).digits
        val theirs = other.setScale(common).digits
        val size = if (mine.length != theirs.length) mine.length.compareTo(theirs.length) else mine.compareTo(theirs)
        return if (negative) -size else size
    }

    /** As in Java, 2.0 and 2.00 are not equal, though neither is the greater. */
    override fun equals(other: Any?): Boolean =
        other is BigDecimal && other.negative == negative && other.digits == digits && other.scale == scale
    override fun hashCode(): Int = (digits.hashCode() * 31 + scale) * 31 + negative.hashCode()

    companion object {
        val ZERO = BigDecimal(0)
        val ONE = BigDecimal(1)
        val TEN = BigDecimal(10)

        fun valueOf(value: Double): BigDecimal = BigDecimal(value.toString())
        fun valueOf(value: Long): BigDecimal = BigDecimal(value)

        private fun trimmed(digits: String): String = digits.trimStart('0').ifEmpty { "0" }

        private fun increment(digits: String): String {
            val out = digits.toCharArray()
            var i = out.size - 1
            while (i >= 0 && out[i] == '9') out[i--] = '0'
            if (i < 0) return "1" + out.concatToString()
            out[i] = out[i] + 1
            return out.concatToString()
        }

        private fun read(text: String): Triple<Boolean, String, Int> {
            fun bad(): Nothing = throw NumberFormatException("not a number: $text")
            val mark = text.indexOfAny(charArrayOf('E', 'e'))
            val power = if (mark < 0) 0 else text.substring(mark + 1).removePrefix("+").toIntOrNull() ?: bad()
            var number = if (mark < 0) text else text.substring(0, mark)
            val negative = number.startsWith('-')
            if (negative || number.startsWith('+')) number = number.substring(1)
            val point = number.indexOf('.')
            val digits = if (point < 0) number else number.removeRange(point, point + 1)
            if (digits.isEmpty() || digits.any { it !in '0'..'9' }) bad()
            val kept = trimmed(digits)
            return Triple(negative && kept != "0", kept, (if (point < 0) 0 else number.length - point - 1) - power)
        }

        private fun exact(value: Double): Triple<Boolean, String, Int> {
            if (value.isNaN() || value.isInfinite()) throw NumberFormatException("Infinite or NaN")
            if (value == 0.0) return Triple(false, "0", 0)
            val bits = value.toRawBits()
            val field = ((bits ushr 52) and 0x7FF).toInt()
            var mantissa = bits and 0xFFFFFFFFFFFFFL
            if (field != 0) mantissa = mantissa or (1L shl 52)
            var power = (if (field == 0) 1 else field) - 1075
            val even = mantissa.countTrailingZeroBits()
            mantissa = mantissa shr even
            power += even
            // m * 2^p, and for p below zero m * 5^-p moved -p places.
            val parts = ArrayList<Int>()
            var rest = mantissa
            while (rest != 0L) {
                parts.add((rest % BILLION).toInt())
                rest /= BILLION
            }
            repeat(kotlin.math.abs(power)) {
                val factor = if (power > 0) 2L else 5L
                var carry = 0L
                for (i in parts.indices) {
                    val product = parts[i] * factor + carry
                    parts[i] = (product % BILLION).toInt()
                    carry = product / BILLION
                }
                if (carry != 0L) parts.add(carry.toInt())
            }
            val digits = buildString {
                append(parts.last())
                for (i in parts.size - 2 downTo 0) append(parts[i].toString().padStart(9, '0'))
            }
            return Triple(bits < 0, digits, if (power < 0) -power else 0)
        }

        private const val BILLION = 1_000_000_000L
    }
}
