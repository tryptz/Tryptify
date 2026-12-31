package tf.tryptify.jvm

import java.util.Locale
import java.util.stream.IntStream
import platform.Foundation.NSString
import platform.Foundation.lowercaseStringWithLocale
import platform.Foundation.uppercaseStringWithLocale

// java.lang.String's own functions, and the kotlin.text ones Native does not
// have. The forms that take a Charset are in java-io, beside Charset; those
// here read and write UTF-8, the JVM's default on Android.

fun String.toByteArray(): ByteArray = encodeToByteArray()

/** Broken UTF-8 becomes U+FFFD, as with Java's constructor. */
fun String(bytes: ByteArray): String = bytes.decodeToString()
fun String(bytes: ByteArray, offset: Int, length: Int): String = bytes.decodeToString(offset, offset + length)
fun String(chars: CharArray): String = chars.concatToString()
fun String(chars: CharArray, offset: Int, length: Int): String = chars.concatToString(offset, offset + length)
fun String(codePoints: IntArray, offset: Int, length: Int): String = buildString {
    for (i in offset until offset + length) append(Character.toChars(codePoints[i]).concatToString())
}
fun String(builder: StringBuilder): String = builder.toString()

fun String.codePointAt(index: Int): Int = Character.codePointAt(this, index)
fun StringBuilder.codePointAt(index: Int): Int = Character.codePointAt(this, index)

private fun CharSequence.pointBefore(index: Int): Int {
    if (index < 1 || index > length) throw IndexOutOfBoundsException("index $index, length $length")
    val last = this[index - 1]
    if (last.isLowSurrogate() && index >= 2 && this[index - 2].isHighSurrogate()) return Character.toCodePoint(this[index - 2], last)
    return last.code
}
fun String.codePointBefore(index: Int): Int = pointBefore(index)
fun StringBuilder.codePointBefore(index: Int): Int = pointBefore(index)

fun String.codePointCount(beginIndex: Int, endIndex: Int): Int {
    if (beginIndex < 0 || endIndex > length || beginIndex > endIndex) throw IndexOutOfBoundsException("$beginIndex..$endIndex, length $length")
    var count = endIndex - beginIndex
    var i = beginIndex
    while (i < endIndex - 1) {
        if (this[i].isHighSurrogate() && this[i + 1].isLowSurrogate()) {
            count--
            i++
        }
        i++
    }
    return count
}

fun String.offsetByCodePoints(index: Int, codePointOffset: Int): Int {
    if (index < 0 || index > length) throw IndexOutOfBoundsException("index $index, length $length")
    var at = index
    repeat(kotlin.math.abs(codePointOffset)) {
        if (codePointOffset > 0) {
            if (at >= length) throw IndexOutOfBoundsException()
            at += Character.charCount(codePointAt(at))
        } else {
            if (at <= 0) throw IndexOutOfBoundsException()
            at -= Character.charCount(pointBefore(at))
        }
    }
    return at
}

fun CharSequence.codePoints(): IntStream {
    val found = IntArray(length)
    var count = 0
    var i = 0
    while (i < length) {
        val point = Character.codePointAt(this, i)
        found[count++] = point
        i += Character.charCount(point)
    }
    return IntStream.of(*found.copyOf(count))
}
fun CharSequence.chars(): IntStream = IntStream.of(*IntArray(length) { this[it].code })

fun StringBuilder.appendCodePoint(codePoint: Int): StringBuilder = append(Character.toChars(codePoint).concatToString())
fun StringBuilder.setCharAt(index: Int, value: Char) { this[index] = value }
fun StringBuilder.deleteCharAt(index: Int): StringBuilder = deleteAt(index)
fun StringBuilder.delete(start: Int, end: Int): StringBuilder = deleteRange(start, minOf(end, length))
fun StringBuilder.replace(start: Int, end: Int, value: String): StringBuilder = setRange(start, minOf(end, length), value)

/** The languages whose letters do not change case as everyone else's do. */
private val Locale.ownCases: Boolean get() = language == "tr" || language == "az" || language == "lt" || language == "el"

@Suppress("CAST_NEVER_SUCCEEDS")
fun String.uppercase(locale: Locale): String =
    if (locale.ownCases) (this as NSString).uppercaseStringWithLocale(locale.nsLocale) else uppercase()

@Suppress("CAST_NEVER_SUCCEEDS")
fun String.lowercase(locale: Locale): String =
    if (locale.ownCases) (this as NSString).lowercaseStringWithLocale(locale.nsLocale) else lowercase()

fun Char.uppercase(locale: Locale): String = toString().uppercase(locale)
fun Char.lowercase(locale: Locale): String = toString().lowercase(locale)

fun Char.titlecase(locale: Locale): String {
    val upper = uppercase(locale)
    // "ß" is "SS" in capitals and "Ss" at the head of a word; "ŉ" keeps its mark.
    if (upper.length > 1) return if (this == '\u0149') upper else upper[0] + upper.substring(1).lowercase()
    return if (upper != uppercase()) upper else titlecase()
}
