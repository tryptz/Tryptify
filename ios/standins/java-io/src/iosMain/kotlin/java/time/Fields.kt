package java.time

import java.time.format.DateTimeParseException

open class DateTimeException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

internal const val DAY_SECONDS = 86400L

internal fun isLeap(year: Long): Boolean = year and 3 == 0L && (year % 100 != 0L || year % 400 == 0L)

internal fun daysIn(year: Int, month: Int): Int = when (month) {
    2 -> if (isLeap(year.toLong())) 29 else 28
    4, 6, 9, 11 -> 30
    else -> 31
}

internal fun two(out: StringBuilder, n: Int) { if (n < 10) out.append('0'); out.append(n) }

/** ".123", ".123456" or ".123456789": as few groups of three as hold it. */
internal fun fraction(out: StringBuilder, nano: Int) {
    if (nano == 0) return
    out.append('.')
    val nine = nano.toString().padStart(9, '0')
    out.append(if (nano % 1_000_000 == 0) nine.substring(0, 3) else if (nano % 1000 == 0) nine.substring(0, 6) else nine)
}

/** Reads the ISO forms piece by piece; anything else is a [DateTimeParseException] at its place. */
internal class IsoReader(private val text: CharSequence, var at: Int = 0) {
    fun fail(index: Int = at): Nothing = throw DateTimeParseException("Text '$text' could not be parsed at index $index", text, index)
    fun peek(): Char = if (at < text.length) text[at] else '\u0000'
    fun take(c: Char): Boolean { if (peek() != c || at >= text.length) return false; at++; return true }
    fun need(c: Char) { if (!take(c)) fail() }
    fun digits(count: Int): Int {
        val from = at
        var n = 0
        repeat(count) {
            val c = peek()
            if (c !in '0'..'9') fail(from)
            n = n * 10 + (c - '0')
            at++
        }
        return n
    }
    fun end() { if (at != text.length) throw DateTimeParseException("Text '$text' could not be parsed, unparsed text found at index $at", text, at) }

    fun year(): Int {
        val from = at
        val sign = when { take('-') -> -1; take('+') -> 1; else -> 0 }
        var n = 0L
        var count = 0
        while (peek() in '0'..'9' && count < 10) { n = n * 10 + (peek() - '0'); at++; count++ }
        // Four digits, or a sign and more.
        if (count < 4 || sign == 0 && count > 4 || sign == 1 && count == 4 || n > 999_999_999) fail(from)
        return if (sign < 0) -n.toInt() else n.toInt()
    }

    fun date(): LocalDate {
        val year = year()
        need('-')
        val month = digits(2)
        need('-')
        val day = digits(2)
        return checked { LocalDate.of(year, month, day) }
    }

    fun time(): LocalTime {
        val hour = digits(2)
        need(':')
        val minute = digits(2)
        var second = 0
        var nano = 0
        if (take(':')) {
            second = digits(2)
            if (take('.')) {
                var count = 0
                while (peek() in '0'..'9' && count < 9) { nano = nano * 10 + (peek() - '0'); at++; count++ }
                repeat(9 - count) { nano *= 10 }
            }
        }
        return checked { LocalTime.of(hour, minute, second, nano) }
    }

    /** "Z", "+01:00" or "+01:00:30". */
    fun offset(): ZoneOffset {
        if (take('Z') || take('z')) return ZoneOffset.UTC
        val from = at
        val sign = if (take('+')) 1 else if (take('-')) -1 else fail()
        val hours = digits(2)
        need(':')
        val minutes = digits(2)
        val seconds = if (take(':')) digits(2) else 0
        if (minutes > 59 || seconds > 59) fail(from)
        return checked { ZoneOffset.ofTotalSeconds(sign * (hours * 3600 + minutes * 60 + seconds)) }
    }

    inline fun <T> checked(make: () -> T): T = try {
        make()
    } catch (e: DateTimeParseException) {
        throw e
    } catch (e: DateTimeException) {
        throw DateTimeParseException("Text '$text' could not be parsed: ${e.message}", text, 0, e)
    }
}
