import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import platform.posix.calloc
import platform.posix.free
import tf.tryptify.jvm.*

// The C half played by Kotlin, to the letter of the contract in Jni.kt.

private fun argument(args: COpaquePointer, i: Int): CPointer<ByteVar> = (args.reinterpret<ByteVar>() + i * 8)!!
private fun objectAt(args: COpaquePointer, i: Int): CPointer<ByteVar>? =
    argument(args, i).reinterpret<COpaquePointerVar>()[0]?.reinterpret()
private fun dataOf(body: CPointer<ByteVar>): COpaquePointer = (body + 8)!!.reinterpret<COpaquePointerVar>()[0]!!
private fun lengthOf(body: CPointer<ByteVar>): Int = body.reinterpret<IntVar>()[1]

/** int(int[], float, boolean, long): adds one to each of the array, and returns the lot. */
private fun sum(args: COpaquePointer?, result: COpaquePointer?) {
    val body = objectAt(args!!, 0)!!
    val values = dataOf(body).reinterpret<IntVar>()
    var sum = argument(args, 1).reinterpret<FloatVar>()[0].toLong()
    sum += argument(args, 2).reinterpret<LongVar>()[0] + argument(args, 3).reinterpret<LongVar>()[0]
    for (i in 0 until lengthOf(body)) {
        sum += values[i]
        values[i] = values[i] + 1
    }
    result!!.reinterpret<LongVar>()[0] = sum
}

/** String(String): the same text back; null for null. */
private fun echo(args: COpaquePointer?, result: COpaquePointer?) {
    val body = objectAt(args!!, 0) ?: return
    val length = lengthOf(body)
    val made = calloc(1u, (16 + length + 1).convert())!!.reinterpret<ByteVar>()
    val copy = (made + 16)!!
    val from = dataOf(body).reinterpret<ByteVar>()
    for (i in 0 until length) copy[i] = from[i]
    made.reinterpret<IntVar>()[0] = 1
    made.reinterpret<IntVar>()[1] = length
    (made + 8)!!.reinterpret<COpaquePointerVar>()[0] = copy
    result!!.reinterpret<COpaquePointerVar>()[0] = made
}

class JniTest {
    private fun install() = Jni.install(
        staticCFunction { name: CPointer<ByteVar>? ->
            val found: COpaquePointer? = when (name!!.toKString()) {
                "sum" -> staticCFunction(::sum)
                "echo" -> staticCFunction(::echo)
                else -> null
            }
            found
        },
        staticCFunction { body: COpaquePointer? -> free(body) },
    )

    @Test
    fun arraysAreWrittenWhereTheyLie() {
        install()
        val values = intArrayOf(1, 2, 3)
        assertEquals(6 + 2 + 1 - 5, Jni.callInt("sum", arrayOf<Any?>(values, 2f, true, -5L)))
        assertContentEquals(intArrayOf(2, 3, 4), values)
        assertEquals(0L, Jni.callLong("sum", arrayOf<Any?>(IntArray(0), 0f, false, 0L)))
    }

    @Test
    fun strings() {
        install()
        assertEquals("野 é 🎵", Jni.callString("echo", arrayOf<Any?>("野 é 🎵")))
        assertEquals("", Jni.callStringOrNull("echo", arrayOf<Any?>("")))
        assertNull(Jni.callStringOrNull("echo", arrayOf<Any?>(null)))
        assertFailsWith<NullPointerException> { Jni.callString("echo", arrayOf<Any?>(null)) }
    }

    @Test
    fun aFunctionThatIsNotThere() {
        install()
        assertEquals("nowhere", assertFailsWith<UnsatisfiedLinkError> { Jni.callUnit("nowhere", arrayOf<Any?>()) }.message)
    }
}
