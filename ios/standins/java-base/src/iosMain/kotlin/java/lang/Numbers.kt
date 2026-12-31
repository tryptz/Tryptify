package java.lang

// The static side of Java's number classes. Only Integer is a name of its own
// in the phone's files; the others are written out (java.lang.Float), as the
// plain names are Kotlin's.

object Integer {
    const val MAX_VALUE: Int = Int.MAX_VALUE
    const val MIN_VALUE: Int = Int.MIN_VALUE
    fun bitCount(i: Int): Int = i.countOneBits()
    fun reverseBytes(i: Int): Int =
        (i shl 24) or ((i and 0xFF00) shl 8) or ((i ushr 8) and 0xFF00) or (i ushr 24)
    fun numberOfLeadingZeros(i: Int): Int = i.countLeadingZeroBits()
    fun numberOfTrailingZeros(i: Int): Int = i.countTrailingZeroBits()
    fun highestOneBit(i: Int): Int = i.takeHighestOneBit()
    fun lowestOneBit(i: Int): Int = i.takeLowestOneBit()
    fun rotateLeft(i: Int, distance: Int): Int = i.rotateLeft(distance)
    fun rotateRight(i: Int, distance: Int): Int = i.rotateRight(distance)
    fun toHexString(i: Int): String = i.toUInt().toString(16)
    fun toOctalString(i: Int): String = i.toUInt().toString(8)
    fun toBinaryString(i: Int): String = i.toUInt().toString(2)
    fun toString(i: Int): String = i.toString()
    fun toString(i: Int, radix: Int): String = i.toString(radix)
    fun parseInt(s: String): Int = s.toInt()
    fun parseInt(s: String, radix: Int): Int = s.toInt(radix)
    fun valueOf(i: Int): Int = i
    fun valueOf(s: String): Int = s.toInt()
    fun compare(x: Int, y: Int): Int = x.compareTo(y)
    fun toUnsignedLong(x: Int): kotlin.Long = x.toLong() and 0xFFFFFFFFL
    fun signum(i: Int): Int = if (i > 0) 1 else if (i < 0) -1 else 0
}

object Long {
    fun bitCount(i: kotlin.Long): Int = i.countOneBits()
    fun reverseBytes(i: kotlin.Long): kotlin.Long =
        (Integer.reverseBytes(i.toInt()).toLong() shl 32) or Integer.toUnsignedLong(Integer.reverseBytes((i ushr 32).toInt()))
    fun numberOfLeadingZeros(i: kotlin.Long): Int = i.countLeadingZeroBits()
    fun numberOfTrailingZeros(i: kotlin.Long): Int = i.countTrailingZeroBits()
    fun toHexString(i: kotlin.Long): String = i.toULong().toString(16)
    fun toBinaryString(i: kotlin.Long): String = i.toULong().toString(2)
    fun toString(i: kotlin.Long): String = i.toString()
    fun parseLong(s: String): kotlin.Long = s.toLong()
    fun compare(x: kotlin.Long, y: kotlin.Long): Int = x.compareTo(y)
}

object Short {
    fun reverseBytes(i: kotlin.Short): kotlin.Short =
        (((i.toInt() and 0xFF) shl 8) or ((i.toInt() ushr 8) and 0xFF)).toShort()
    fun toUnsignedInt(x: kotlin.Short): Int = x.toInt() and 0xFFFF
    fun parseShort(s: String): kotlin.Short = s.toShort()
}

object Byte {
    fun toUnsignedInt(x: kotlin.Byte): Int = x.toInt() and 0xFF
}

object Float {
    fun intBitsToFloat(bits: Int): kotlin.Float = kotlin.Float.fromBits(bits)
    fun floatToIntBits(value: kotlin.Float): Int = value.toBits()
    fun floatToRawIntBits(value: kotlin.Float): Int = value.toRawBits()
    fun parseFloat(s: String): kotlin.Float = s.toFloat()
    fun compare(a: kotlin.Float, b: kotlin.Float): Int = a.compareTo(b)
    fun isNaN(v: kotlin.Float): kotlin.Boolean = v.isNaN()
    fun isFinite(f: kotlin.Float): kotlin.Boolean = f.isFinite()
}

object Double {
    fun longBitsToDouble(bits: kotlin.Long): kotlin.Double = kotlin.Double.fromBits(bits)
    fun doubleToLongBits(value: kotlin.Double): kotlin.Long = value.toBits()
    fun doubleToRawLongBits(value: kotlin.Double): kotlin.Long = value.toRawBits()
    fun parseDouble(s: String): kotlin.Double = s.toDouble()
    fun compare(a: kotlin.Double, b: kotlin.Double): Int = a.compareTo(b)
    fun isNaN(v: kotlin.Double): kotlin.Boolean = v.isNaN()
    fun isFinite(d: kotlin.Double): kotlin.Boolean = d.isFinite()
}

object Boolean {
    fun parseBoolean(s: String?): kotlin.Boolean = s.equals("true", ignoreCase = true)
}
