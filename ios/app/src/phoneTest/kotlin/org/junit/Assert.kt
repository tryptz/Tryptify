// A package where JUnit has a class: Kotlin lets a file import everything from
// a package, as from a Java class, and not from an object.
package org.junit.Assert

import kotlin.math.abs

private fun failed(message: String?): Nothing = throw AssertionError(message ?: "")

private fun format(message: String?, expected: Any?, actual: Any?): String {
    val start = if (message.isNullOrEmpty()) "" else "$message "
    val e = expected.toString()
    val a = actual.toString()
    if (e != a) return "${start}expected:<$e> but was:<$a>"
    fun kind(value: Any?, text: String) = "${if (value == null) "null" else value::class.qualifiedName}<$text>"
    return "${start}expected: ${kind(expected, e)} but was: ${kind(actual, a)}"
}

private fun differ(a: Double, b: Double, delta: Double) = a.compareTo(b) != 0 && !(abs(a - b) <= delta)
private fun differ(a: Float, b: Float, delta: Float) = a.compareTo(b) != 0 && !(abs(a - b) <= delta)

fun fail(message: String?) { failed(message) }
fun fail() { failed(null) }

fun assertTrue(message: String?, condition: Boolean) { if (!condition) failed(message) }
fun assertTrue(condition: Boolean) = assertTrue(null, condition)
fun assertFalse(message: String?, condition: Boolean) = assertTrue(message, !condition)
fun assertFalse(condition: Boolean) = assertFalse(null, condition)

fun assertEquals(message: String?, expected: Any?, actual: Any?) { if (expected != actual) failed(format(message, expected, actual)) }
fun assertEquals(expected: Any?, actual: Any?) = assertEquals(null, expected, actual)
fun assertEquals(message: String?, expected: Long, actual: Long) { if (expected != actual) failed(format(message, expected, actual)) }
fun assertEquals(expected: Long, actual: Long) = assertEquals(null, expected, actual)
fun assertEquals(message: String?, expected: Double, actual: Double, delta: Double) {
    if (differ(expected, actual, delta)) failed(format(message, expected, actual))
}
fun assertEquals(expected: Double, actual: Double, delta: Double) = assertEquals(null, expected, actual, delta)
fun assertEquals(message: String?, expected: Float, actual: Float, delta: Float) {
    if (differ(expected, actual, delta)) failed(format(message, expected, actual))
}
fun assertEquals(expected: Float, actual: Float, delta: Float) = assertEquals(null, expected, actual, delta)

private fun same(message: String?, actual: Any?): Nothing =
    failed((if (message == null) "Values should be different. " else "$message. ") + "Actual: $actual")

fun assertNotEquals(message: String?, unexpected: Any?, actual: Any?) { if (unexpected == actual) same(message, actual) }
fun assertNotEquals(unexpected: Any?, actual: Any?) = assertNotEquals(null, unexpected, actual)
fun assertNotEquals(message: String?, unexpected: Long, actual: Long) { if (unexpected == actual) same(message, actual) }
fun assertNotEquals(unexpected: Long, actual: Long) = assertNotEquals(null, unexpected, actual)
fun assertNotEquals(message: String?, unexpected: Double, actual: Double, delta: Double) {
    if (!differ(unexpected, actual, delta)) same(message, actual)
}
fun assertNotEquals(unexpected: Double, actual: Double, delta: Double) = assertNotEquals(null, unexpected, actual, delta)
fun assertNotEquals(message: String?, unexpected: Float, actual: Float, delta: Float) {
    if (!differ(unexpected, actual, delta)) same(message, actual)
}
fun assertNotEquals(unexpected: Float, actual: Float, delta: Float) = assertNotEquals(null, unexpected, actual, delta)

fun assertNull(message: String?, actual: Any?) {
    if (actual != null) failed((if (message.isNullOrEmpty()) "" else "$message ") + "expected null, but was:<$actual>")
}
fun assertNull(actual: Any?) = assertNull(null, actual)
fun assertNotNull(message: String?, actual: Any?) = assertTrue(message, actual != null)
fun assertNotNull(actual: Any?) = assertNotNull(null, actual)

fun assertSame(message: String?, expected: Any?, actual: Any?) {
    if (expected !== actual) failed((if (message == null) "" else "$message ") + "expected same:<$expected> was not:<$actual>")
}
fun assertSame(expected: Any?, actual: Any?) = assertSame(null, expected, actual)
fun assertNotSame(message: String?, unexpected: Any?, actual: Any?) {
    if (unexpected === actual) failed((if (message == null) "" else "$message ") + "expected not same")
}
fun assertNotSame(unexpected: Any?, actual: Any?) = assertNotSame(null, unexpected, actual)

fun <T : Throwable> assertThrows(message: String?, expected: java.lang.Class<T>, runnable: () -> Unit): T {
    val start = if (message == null) "" else "$message: "
    try {
        runnable()
    } catch (e: Throwable) {
        if (expected.isInstance(e)) return expected.cast(e)!!
        throw AssertionError("${start}unexpected exception type thrown; expected:<${expected.name}> but was:<${e::class.qualifiedName}>", e)
    }
    failed("${start}expected ${expected.name} to be thrown, but nothing was thrown")
}
fun <T : Throwable> assertThrows(expected: java.lang.Class<T>, runnable: () -> Unit): T = assertThrows(null, expected, runnable)

private fun <A> arrays(message: String?, expected: A?, actual: A?, size: (A) -> Int, at: (A, Int) -> Any?, equal: (A, A, Int) -> Boolean) {
    if (expected === actual) return
    val start = if (message == null) "" else "$message: "
    if (expected == null) failed(start + "expected array was null")
    if (actual == null) failed(start + "actual array was null")
    val sizes = if (size(expected) == size(actual)) "" else "array lengths differed, expected.length=${size(expected)} actual.length=${size(actual)}; "
    for (i in 0 until minOf(size(expected), size(actual))) {
        if (!equal(expected, actual, i)) {
            failed("$start${sizes}arrays first differed at element [$i]; " + format(null, at(expected, i), at(actual, i)))
        }
    }
    if (sizes.isNotEmpty()) failed(start + sizes)
}

fun assertArrayEquals(message: String?, expecteds: ByteArray?, actuals: ByteArray?) =
    arrays(message, expecteds, actuals, { it.size }, { a, i -> a[i] }, { a, b, i -> a[i] == b[i] })
fun assertArrayEquals(expecteds: ByteArray?, actuals: ByteArray?) = assertArrayEquals(null, expecteds, actuals)
fun assertArrayEquals(message: String?, expecteds: ShortArray?, actuals: ShortArray?) =
    arrays(message, expecteds, actuals, { it.size }, { a, i -> a[i] }, { a, b, i -> a[i] == b[i] })
fun assertArrayEquals(expecteds: ShortArray?, actuals: ShortArray?) = assertArrayEquals(null, expecteds, actuals)
fun assertArrayEquals(message: String?, expecteds: IntArray?, actuals: IntArray?) =
    arrays(message, expecteds, actuals, { it.size }, { a, i -> a[i] }, { a, b, i -> a[i] == b[i] })
fun assertArrayEquals(expecteds: IntArray?, actuals: IntArray?) = assertArrayEquals(null, expecteds, actuals)
fun assertArrayEquals(message: String?, expecteds: LongArray?, actuals: LongArray?) =
    arrays(message, expecteds, actuals, { it.size }, { a, i -> a[i] }, { a, b, i -> a[i] == b[i] })
fun assertArrayEquals(expecteds: LongArray?, actuals: LongArray?) = assertArrayEquals(null, expecteds, actuals)
fun assertArrayEquals(message: String?, expecteds: BooleanArray?, actuals: BooleanArray?) =
    arrays(message, expecteds, actuals, { it.size }, { a, i -> a[i] }, { a, b, i -> a[i] == b[i] })
fun assertArrayEquals(expecteds: BooleanArray?, actuals: BooleanArray?) = assertArrayEquals(null, expecteds, actuals)
fun assertArrayEquals(message: String?, expecteds: CharArray?, actuals: CharArray?) =
    arrays(message, expecteds, actuals, { it.size }, { a, i -> a[i] }, { a, b, i -> a[i] == b[i] })
fun assertArrayEquals(expecteds: CharArray?, actuals: CharArray?) = assertArrayEquals(null, expecteds, actuals)
fun assertArrayEquals(message: String?, expecteds: FloatArray?, actuals: FloatArray?, delta: Float) =
    arrays(message, expecteds, actuals, { it.size }, { a, i -> a[i] }, { a, b, i -> !differ(a[i], b[i], delta) })
fun assertArrayEquals(expecteds: FloatArray?, actuals: FloatArray?, delta: Float) = assertArrayEquals(null, expecteds, actuals, delta)
fun assertArrayEquals(message: String?, expecteds: DoubleArray?, actuals: DoubleArray?, delta: Double) =
    arrays(message, expecteds, actuals, { it.size }, { a, i -> a[i] }, { a, b, i -> !differ(a[i], b[i], delta) })
fun assertArrayEquals(expecteds: DoubleArray?, actuals: DoubleArray?, delta: Double) = assertArrayEquals(null, expecteds, actuals, delta)
fun assertArrayEquals(message: String?, expecteds: Array<out Any?>?, actuals: Array<out Any?>?) =
    arrays(message, expecteds, actuals, { it.size }, { a, i -> a[i] }, { a, b, i -> arrayOf(a[i]).contentDeepEquals(arrayOf(b[i])) })
fun assertArrayEquals(expecteds: Array<out Any?>?, actuals: Array<out Any?>?) = assertArrayEquals(null, expecteds, actuals)
