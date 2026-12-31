package tf.tryptify.jvm

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.Pinned
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pin
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.value

/**
 * The least of tf.tryptify.jvm.Jni that the shell's own test app needs: it is
 * compiled only where standins/java-base has no Jni.kt yet (ios/app's
 * build.gradle.kts), so the chain can be proven without the rest.
 */
object Jni {
    private var find: CPointer<CFunction<(CPointer<ByteVar>?) -> CPointer<CFunction<(COpaquePointer?, COpaquePointer?) -> Unit>>?>>? = null
    private var free: CPointer<CFunction<(COpaquePointer?) -> Unit>>? = null

    fun install(find: COpaquePointer, free: COpaquePointer) {
        this.find = find.reinterpret()
        this.free = free.reinterpret()
    }

    fun callUnit(symbol: String, args: Array<Any?>) { call(symbol, args) { } }
    fun callLong(symbol: String, args: Array<Any?>): Long = call(symbol, args) { it.pointed.value }
    fun callInt(symbol: String, args: Array<Any?>): Int = callLong(symbol, args).toInt()
    fun callBoolean(symbol: String, args: Array<Any?>): Boolean = callLong(symbol, args) != 0L
    fun callStringOrNull(symbol: String, args: Array<Any?>): String? = call(symbol, args) { ret ->
        val result = ret.reinterpret<COpaquePointerVar>().pointed.value ?: return@call null
        val length = result.reinterpret<IntVar>()[1]
        val data = (result.reinterpret<COpaquePointerVar>() + 1)!!.pointed.value!!
        data.readBytes(length).decodeToString().also { free!!(result) }
    }

    private fun <T> call(symbol: String, args: Array<Any?>, result: (CPointer<LongVar>) -> T): T = memScoped {
        val function = find?.invoke(symbol.cstr.ptr) ?: error("no native function $symbol")
        val pinned = ArrayList<Pinned<*>>()
        try {
            val values = allocArray<LongVar>(maxOf(args.size, 1))
            args.forEachIndexed { i, arg ->
                values[i] = when (arg) {
                    null -> 0L
                    is Boolean -> if (arg) 1L else 0L
                    is Int -> arg.toLong()
                    is Long -> arg
                    is Float -> arg.toRawBits().toLong()
                    is FloatArray -> objectOf(6, arg.size, arg.pin().also(pinned::add).takeIf { arg.isNotEmpty() }?.addressOf(0))
                    is ByteArray -> objectOf(2, arg.size, arg.pin().also(pinned::add).takeIf { arg.isNotEmpty() }?.addressOf(0))
                    is String -> arg.encodeToByteArray().let { objectOf(1, it.size, arg.cstr.ptr) }
                    else -> error("an argument of ${arg::class}")
                }
            }
            val ret = alloc<LongVar>()
            function(values, ret.ptr)
            result(ret.ptr)
        } finally {
            pinned.forEach { it.unpin() }
        }
    }

    private fun MemScope.objectOf(kind: Int, length: Int, data: COpaquePointer?): Long {
        val it = alloc(16, 8).reinterpret<IntVar>().ptr
        it[0] = kind
        it[1] = length
        (it.reinterpret<COpaquePointerVar>() + 1)!!.pointed.value = data
        return it.rawValue.toLong()
    }
}
