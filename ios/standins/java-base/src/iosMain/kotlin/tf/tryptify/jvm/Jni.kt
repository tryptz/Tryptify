package tf.tryptify.jvm

import kotlin.concurrent.atomics.AtomicReference
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CValuesRef
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.Pinned
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pin
import kotlinx.cinterop.plus
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.refTo
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import platform.posix.calloc
import platform.posix.free
import platform.posix.memcpy

/** Memory C++ can read and write where it is: what a direct java.nio buffer gives GetDirectBufferAddress. */
interface NativeMemory {
    val nativeAddress: COpaquePointer?
    val nativeCapacity: Long
}

private typealias FindFunction = CFunction<(CPointer<ByteVar>?) -> COpaquePointer?>
private typealias FreeFunction = CFunction<(COpaquePointer?) -> Unit>
private typealias CallFunction = CFunction<(COpaquePointer?, COpaquePointer?) -> Unit>

/**
 * Kotlin's half of an `external fun`: finds the C++ function by its JNI name
 * and calls it. ios/native has the other half, and the two shapes that cross:
 *
 *     union  TValue  { int64_t i; double d; float f; void* p; }            8 bytes
 *     struct TObject { int32_t kind; int32_t length; void* data; }         16 bytes
 *
 * An array is passed where it lies, pinned for the call, so C++ writes into
 * the caller's own array and nothing is copied. A string goes as UTF-8.
 */
object Jni {
    private const val STRING = 1
    private const val BYTES = 2
    private const val SHORTS = 3
    private const val INTS = 4
    private const val LONGS = 5
    private const val FLOATS = 6
    private const val DOUBLES = 7
    private const val BOOLEANS = 8
    private const val BUFFER = 9
    private const val OBJECTS = 10

    private const val VALUE = 8
    private const val OBJECT = 16

    private class Installed(val find: CPointer<FindFunction>, val free: CPointer<FreeFunction>)

    private val installed = AtomicReference<Installed?>(null)

    /** The functions found so far. Replaced whole when one is added, so a call reads it without a lock. */
    private val known = AtomicReference<Map<String, CPointer<CallFunction>>>(HashMap())

    /** Whether there is any C++ here: a test has none. */
    val isInstalled: Boolean get() = installed.load() != null

    /** Called once by the shell, before any native call: `tryptify_jni_find` and `tryptify_jni_free`. */
    fun install(find: COpaquePointer, free: COpaquePointer) {
        installed.store(Installed(find.reinterpret(), free.reinterpret()))
        known.store(HashMap())
    }

    private fun function(symbol: String): CPointer<CallFunction> = known.load()[symbol] ?: look(symbol)

    private fun look(symbol: String): CPointer<CallFunction> {
        val native = installed.load() ?: throw UnsatisfiedLinkError(symbol)
        val found = memScoped { native.find(symbol.cstr.ptr) } ?: throw UnsatisfiedLinkError(symbol)
        val function: CPointer<CallFunction> = found.reinterpret()
        while (true) {
            val now = known.load()
            if (known.compareAndSet(now, HashMap(now).also { it[symbol] = function })) return function
        }
    }

    /** What one call holds on to: the pinned arrays and the C memory beside the arguments. */
    private class Held {
        private var pins: ArrayList<Pinned<*>>? = null
        private var blocks: ArrayList<COpaquePointer>? = null

        fun keep(pin: Pinned<*>) { (pins ?: ArrayList<Pinned<*>>(8).also { pins = it }).add(pin) }

        fun block(bytes: Int): CPointer<ByteVar> {
            val made = calloc(1u, bytes.convert()) ?: throw OutOfMemoryError("$bytes bytes for a native call")
            (blocks ?: ArrayList<COpaquePointer>(2).also { blocks = it }).add(made)
            return made.reinterpret()
        }

        fun release() {
            pins?.let { for (i in it.indices) it[i].unpin() }
            blocks?.let { for (i in it.indices) free(it[i]) }
        }
    }

    private fun describe(at: CPointer<ByteVar>, kind: Int, length: Int, data: COpaquePointer?) {
        val header: CPointer<IntVar> = at.reinterpret()
        header[0] = kind
        header[1] = length
        (at + 8)!!.reinterpret<COpaquePointerVar>()[0] = data
    }

    /** Writes the TObject for [value] at [at]. */
    private fun describe(held: Held, at: CPointer<ByteVar>, value: Any) {
        // An empty array has no first element to take the address of; JNI gives C++ a pointer all the same.
        when (value) {
            is FloatArray -> describe(at, FLOATS, value.size, if (value.isEmpty()) at else value.pin().also(held::keep).addressOf(0))
            is ByteArray -> describe(at, BYTES, value.size, if (value.isEmpty()) at else value.pin().also(held::keep).addressOf(0))
            is IntArray -> describe(at, INTS, value.size, if (value.isEmpty()) at else value.pin().also(held::keep).addressOf(0))
            is ShortArray -> describe(at, SHORTS, value.size, if (value.isEmpty()) at else value.pin().also(held::keep).addressOf(0))
            is LongArray -> describe(at, LONGS, value.size, if (value.isEmpty()) at else value.pin().also(held::keep).addressOf(0))
            is DoubleArray -> describe(at, DOUBLES, value.size, if (value.isEmpty()) at else value.pin().also(held::keep).addressOf(0))
            is NativeMemory -> describe(at, BUFFER, value.nativeCapacity.toInt(), value.nativeAddress)
            is String -> {
                val bytes = value.encodeToByteArray()
                val copy = held.block(bytes.size + 1)
                if (bytes.isNotEmpty()) bytes.usePinned { memcpy(copy, it.addressOf(0), bytes.size.convert()) }
                describe(at, STRING, bytes.size, copy)
            }
            is BooleanArray -> {
                // Kotlin has no address for a BooleanArray's elements: this one is copied, and copied back after the call.
                val copy = held.block(maxOf(1, value.size))
                for (i in value.indices) copy[i] = if (value[i]) 1 else 0
                describe(at, BOOLEANS, value.size, copy)
            }
            is Array<*> -> {
                val pointers = held.block(maxOf(1, value.size) * VALUE).reinterpret<COpaquePointerVar>()
                val bodies = held.block(maxOf(1, value.size) * OBJECT)
                for (i in value.indices) {
                    val element = value[i] ?: continue
                    val body = (bodies + i * OBJECT)!!
                    describe(held, body, element)
                    pointers[i] = body
                }
                describe(at, OBJECTS, value.size, pointers)
            }
            else -> throw IllegalArgumentException("a ${value::class.simpleName} cannot be passed to C++")
        }
    }

    /** Makes the call and hands the result's 8 bytes to [read]. */
    private inline fun <R> call(symbol: String, args: Array<Any?>, read: (CPointer<ByteVar>) -> R): R {
        val function = function(symbol)
        val held = Held()
        try {
            // One block: the values, a TObject for each, and the result.
            val block = held.block(args.size * (VALUE + OBJECT) + VALUE)
            val objects = (block + args.size * VALUE)!!
            val result = (objects + args.size * OBJECT)!!
            var booleans = false
            for (i in args.indices) {
                val at = (block + i * VALUE)!!
                when (val value = args[i]) {
                    null -> {} // calloc's zero is NULL
                    is Int -> at.reinterpret<LongVar>()[0] = value.toLong()
                    is Long -> at.reinterpret<LongVar>()[0] = value
                    is Float -> at.reinterpret<FloatVar>()[0] = value
                    is Double -> at.reinterpret<DoubleVar>()[0] = value
                    is Boolean -> at.reinterpret<LongVar>()[0] = if (value) 1L else 0L
                    is Short -> at.reinterpret<LongVar>()[0] = value.toLong()
                    is Byte -> at.reinterpret<LongVar>()[0] = value.toLong()
                    is Char -> at.reinterpret<LongVar>()[0] = value.code.toLong()
                    else -> {
                        val body = (objects + i * OBJECT)!!
                        describe(held, body, value)
                        at.reinterpret<COpaquePointerVar>()[0] = body
                        if (value is BooleanArray) booleans = true
                    }
                }
            }
            function(block, result)
            if (booleans) copyBack(args, objects)
            return read(result)
        } finally {
            held.release()
        }
    }

    private fun copyBack(args: Array<Any?>, objects: CPointer<ByteVar>) {
        for (i in args.indices) {
            val value = args[i] as? BooleanArray ?: continue
            val data = (objects + i * OBJECT + 8)!!.reinterpret<COpaquePointerVar>()[0]!!.reinterpret<ByteVar>()
            for (j in value.indices) value[j] = data[j].toInt() != 0
        }
    }

    private class Returned(val kind: Int, val length: Int, val data: COpaquePointer?)

    /** The object the call returned, read by [read] and given back to C, or null. */
    private inline fun <R : Any> callObject(symbol: String, args: Array<Any?>, kind: Int, read: (Returned) -> R): R? =
        call(symbol, args) { result ->
            val body = result.reinterpret<COpaquePointerVar>()[0] ?: return@call null
            try {
                val header = body.reinterpret<IntVar>()
                val returned = Returned(header[0], header[1], (body.reinterpret<ByteVar>() + 8)!!.reinterpret<COpaquePointerVar>()[0])
                check(returned.kind == kind) { "$symbol returned an object of kind ${returned.kind}, not $kind" }
                read(returned)
            } finally {
                installed.load()!!.free(body)
            }
        }

    fun callUnit(symbol: String, args: Array<Any?>) = call(symbol, args) { }
    fun callInt(symbol: String, args: Array<Any?>): Int = call(symbol, args) { it.reinterpret<LongVar>()[0].toInt() }
    fun callLong(symbol: String, args: Array<Any?>): Long = call(symbol, args) { it.reinterpret<LongVar>()[0] }
    fun callFloat(symbol: String, args: Array<Any?>): Float = call(symbol, args) { it.reinterpret<FloatVar>()[0] }
    fun callDouble(symbol: String, args: Array<Any?>): Double = call(symbol, args) { it.reinterpret<DoubleVar>()[0] }
    fun callBoolean(symbol: String, args: Array<Any?>): Boolean = call(symbol, args) { it.reinterpret<LongVar>()[0] != 0L }

    private fun Returned.string(): String = data?.readBytes(length)?.decodeToString() ?: ""

    private inline fun <A> Returned.into(array: A, bytesEach: Int, address: (A) -> CValuesRef<*>): A {
        val from = data
        if (length > 0 && from != null) memcpy(address(array), from, (length.toLong() * bytesEach).convert())
        return array
    }

    fun callStringOrNull(symbol: String, args: Array<Any?>): String? = callObject(symbol, args, STRING) { it.string() }
    fun callByteArrayOrNull(symbol: String, args: Array<Any?>): ByteArray? =
        callObject(symbol, args, BYTES) { r -> r.into(ByteArray(r.length), 1) { it.refTo(0) } }
    fun callShortArrayOrNull(symbol: String, args: Array<Any?>): ShortArray? =
        callObject(symbol, args, SHORTS) { r -> r.into(ShortArray(r.length), 2) { it.refTo(0) } }
    fun callIntArrayOrNull(symbol: String, args: Array<Any?>): IntArray? =
        callObject(symbol, args, INTS) { r -> r.into(IntArray(r.length), 4) { it.refTo(0) } }
    fun callLongArrayOrNull(symbol: String, args: Array<Any?>): LongArray? =
        callObject(symbol, args, LONGS) { r -> r.into(LongArray(r.length), 8) { it.refTo(0) } }
    fun callFloatArrayOrNull(symbol: String, args: Array<Any?>): FloatArray? =
        callObject(symbol, args, FLOATS) { r -> r.into(FloatArray(r.length), 4) { it.refTo(0) } }
    fun callDoubleArrayOrNull(symbol: String, args: Array<Any?>): DoubleArray? =
        callObject(symbol, args, DOUBLES) { r -> r.into(DoubleArray(r.length), 8) { it.refTo(0) } }
    fun callBooleanArrayOrNull(symbol: String, args: Array<Any?>): BooleanArray? =
        callObject(symbol, args, BOOLEANS) { r ->
            val from = r.data?.reinterpret<ByteVar>()
            BooleanArray(r.length) { from!![it].toInt() != 0 }
        }

    // A function declared to return an object that returns NULL is a crash on
    // the phone too, at the first use of it.
    private fun <T : Any> T?.orCrash(symbol: String): T = this ?: throw NullPointerException("$symbol returned null")

    fun callString(symbol: String, args: Array<Any?>): String = callStringOrNull(symbol, args).orCrash(symbol)
    fun callByteArray(symbol: String, args: Array<Any?>): ByteArray = callByteArrayOrNull(symbol, args).orCrash(symbol)
    fun callShortArray(symbol: String, args: Array<Any?>): ShortArray = callShortArrayOrNull(symbol, args).orCrash(symbol)
    fun callIntArray(symbol: String, args: Array<Any?>): IntArray = callIntArrayOrNull(symbol, args).orCrash(symbol)
    fun callLongArray(symbol: String, args: Array<Any?>): LongArray = callLongArrayOrNull(symbol, args).orCrash(symbol)
    fun callFloatArray(symbol: String, args: Array<Any?>): FloatArray = callFloatArrayOrNull(symbol, args).orCrash(symbol)
    fun callDoubleArray(symbol: String, args: Array<Any?>): DoubleArray = callDoubleArrayOrNull(symbol, args).orCrash(symbol)
    fun callBooleanArray(symbol: String, args: Array<Any?>): BooleanArray = callBooleanArrayOrNull(symbol, args).orCrash(symbol)
}
