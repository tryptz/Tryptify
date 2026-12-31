package android.util

import android.content.res.Configuration
import platform.UIKit.UIScreen
import kotlinx.cinterop.useContents
import tf.tryptify.android.askMain
import tf.tryptify.android.currentWindow
import kotlin.math.roundToInt

/** Attributes come from Android's layout files; the app's views are made in code, with none. */
interface AttributeSet

class DisplayMetrics {
    var widthPixels: Int = 0
    var heightPixels: Int = 0
    var density: Float = 1f
    var densityDpi: Int = DENSITY_DEFAULT
    var scaledDensity: Float = 1f
    var xdpi: Float = 0f
    var ydpi: Float = 0f

    fun setTo(o: DisplayMetrics) {
        widthPixels = o.widthPixels
        heightPixels = o.heightPixels
        density = o.density
        densityDpi = o.densityDpi
        scaledDensity = o.scaledDensity
        xdpi = o.xdpi
        ydpi = o.ydpi
    }

    companion object {
        const val DENSITY_DEFAULT = 160
        const val DENSITY_LOW = 120
        const val DENSITY_MEDIUM = 160
        const val DENSITY_HIGH = 240
        const val DENSITY_XHIGH = 320
        const val DENSITY_XXHIGH = 480
        const val DENSITY_XXXHIGH = 640

        internal fun current(): DisplayMetrics = askMain {
            val screen = UIScreen.mainScreen
            val bounds = currentWindow()?.bounds ?: screen.bounds
            DisplayMetrics().also {
                it.density = screen.scale.toFloat()
                it.densityDpi = (it.density * DENSITY_DEFAULT).roundToInt()
                it.xdpi = it.densityDpi.toFloat()
                it.ydpi = it.densityDpi.toFloat()
                bounds.useContents {
                    it.widthPixels = (size.width * screen.scale).roundToInt()
                    it.heightPixels = (size.height * screen.scale).roundToInt()
                }
                it.scaledDensity = it.density * Configuration.fontScaleOf(screen.traitCollection.preferredContentSizeCategory)
            }
        }
    }
}

object TypedValue {
    const val COMPLEX_UNIT_PX = 0
    const val COMPLEX_UNIT_DIP = 1
    const val COMPLEX_UNIT_SP = 2

    fun applyDimension(unit: Int, value: Float, metrics: DisplayMetrics): Float = when (unit) {
        COMPLEX_UNIT_DIP -> value * metrics.density
        COMPLEX_UNIT_SP -> value * metrics.scaledDensity
        else -> value
    }
}

class Size(val width: Int, val height: Int) {
    override fun equals(other: Any?): Boolean = other is Size && other.width == width && other.height == height
    override fun hashCode(): Int = height xor (width shl 16 or (width ushr 16))
    override fun toString(): String = "${width}x$height"
}

class SizeF(val width: Float, val height: Float) {
    override fun equals(other: Any?): Boolean = other is SizeF && other.width == width && other.height == height
    override fun hashCode(): Int = width.toRawBits() xor height.toRawBits()
    override fun toString(): String = "${width}x$height"
}

class Rational(val numerator: Int, val denominator: Int) {
    fun toFloat(): Float = numerator.toFloat() / denominator
}

/** Recently used values up to a size. Safe from any thread; [create] runs outside its lock, as Android's does. */
open class LruCache<K : Any, V : Any>(maxSize: Int) {
    init {
        require(maxSize > 0) { "maxSize <= 0" }
    }

    private val lock = platform.Foundation.NSRecursiveLock()

    /** The least recently used first: a value read is taken out and put back at the end. */
    private val map = LinkedHashMap<K, V>()
    private var most = maxSize
    private var used = 0
    private var puts = 0
    private var hits = 0
    private var misses = 0
    private var evictions = 0

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    operator fun get(key: K): V? {
        locked {
            val value = map.remove(key)
            if (value != null) {
                map[key] = value
                hits++
                return value
            }
            misses++
        }
        val made = create(key) ?: return null
        val clash = locked {
            val old = map.remove(key)
            if (old != null) {
                map[key] = old
            } else {
                map[key] = made
                used += checkedSize(key, made)
            }
            old
        }
        if (clash != null) {
            entryRemoved(false, key, made, clash)
            return clash
        }
        trimToSize(most)
        return made
    }

    fun put(key: K, value: V): V? {
        val old = locked {
            puts++
            used += checkedSize(key, value)
            val old = map.remove(key)
            if (old != null) used -= checkedSize(key, old)
            map[key] = value
            old
        }
        if (old != null) entryRemoved(false, key, old, value)
        trimToSize(most)
        return old
    }

    fun remove(key: K): V? {
        val old = locked { map.remove(key)?.also { used -= checkedSize(key, it) } } ?: return null
        entryRemoved(false, key, old, null)
        return old
    }

    open fun trimToSize(maxSize: Int) {
        while (true) {
            val gone = locked {
                check(used >= 0 && (map.isNotEmpty() || used == 0)) { "${this::class.simpleName}.sizeOf() is reporting inconsistent results!" }
                if (used <= maxSize) return
                val first = map.entries.firstOrNull() ?: return
                val entry = first.key to first.value
                map.remove(entry.first)
                used -= checkedSize(entry.first, entry.second)
                evictions++
                entry
            }
            entryRemoved(true, gone.first, gone.second, null)
        }
    }

    open fun resize(maxSize: Int) {
        require(maxSize > 0) { "maxSize <= 0" }
        locked { most = maxSize }
        trimToSize(maxSize)
    }

    private fun checkedSize(key: K, value: V): Int = sizeOf(key, value).also { check(it >= 0) { "Negative size: $key=$value" } }

    protected open fun sizeOf(key: K, value: V): Int = 1
    protected open fun create(key: K): V? = null
    protected open fun entryRemoved(evicted: Boolean, key: K, oldValue: V, newValue: V?) = Unit

    fun evictAll() = trimToSize(-1)
    fun size(): Int = locked { used }
    fun maxSize(): Int = locked { most }
    fun putCount(): Int = locked { puts }
    fun hitCount(): Int = locked { hits }
    fun missCount(): Int = locked { misses }
    fun evictionCount(): Int = locked { evictions }
    fun snapshot(): Map<K, V> = locked { LinkedHashMap(map) }
}

/** android.util's own, not java.util's: it reads both alphabets' padding loosely and breaks lines at 76. */
object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8
    const val NO_CLOSE = 16

    private const val PLAIN = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val SAFE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun encodeToString(input: ByteArray, flags: Int): String = encodeToString(input, 0, input.size, flags)
    fun encodeToString(input: ByteArray, offset: Int, len: Int, flags: Int): String {
        val letters = if (flags and URL_SAFE != 0) SAFE else PLAIN
        val end = if (flags and CRLF != 0) "\r\n" else "\n"
        val out = StringBuilder(len * 4 / 3 + 8)
        var column = 0
        var i = offset
        val last = offset + len
        while (i < last) {
            val left = minOf(3, last - i)
            val bits = (input[i].toInt() and 255 shl 16) or
                (if (left > 1) input[i + 1].toInt() and 255 shl 8 else 0) or (if (left > 2) input[i + 2].toInt() and 255 else 0)
            out.append(letters[bits shr 18]).append(letters[bits shr 12 and 63])
            if (left > 1) out.append(letters[bits shr 6 and 63]) else if (flags and NO_PADDING == 0) out.append('=')
            if (left > 2) out.append(letters[bits and 63]) else if (flags and NO_PADDING == 0) out.append('=')
            i += left
            column += 4
            if (flags and NO_WRAP == 0 && (column == 76 || i >= last)) {
                out.append(end)
                column = 0
            }
        }
        return out.toString()
    }

    fun encode(input: ByteArray, flags: Int): ByteArray = encodeToString(input, flags).encodeToByteArray()
    fun decode(str: String, flags: Int): ByteArray = decode(str.encodeToByteArray(), flags)

    /** Characters of neither alphabet are passed over; padding that is there must be right, and what is there must be whole. */
    fun decode(input: ByteArray, flags: Int): ByteArray {
        val out = ByteArray(input.size * 3 / 4 + 3)
        var size = 0
        var bits = 0
        var count = 0
        var pads = 0
        for (b in input) {
            val c = b.toInt().toChar()
            if (c == '=') {
                if (count < 2 || ++pads > 4 - count) throw IllegalArgumentException("bad base-64")
                continue
            }
            val value = when (c) {
                in 'A'..'Z' -> c - 'A'
                in 'a'..'z' -> c - 'a' + 26
                in '0'..'9' -> c - '0' + 52
                '+' -> if (flags and URL_SAFE == 0) 62 else -1
                '/' -> if (flags and URL_SAFE == 0) 63 else -1
                '-' -> if (flags and URL_SAFE != 0) 62 else -1
                '_' -> if (flags and URL_SAFE != 0) 63 else -1
                else -> -1
            }
            if (value < 0) continue
            if (pads > 0) throw IllegalArgumentException("bad base-64")
            bits = bits shl 6 or value
            if (++count == 4) {
                out[size++] = (bits shr 16).toByte()
                out[size++] = (bits shr 8).toByte()
                out[size++] = bits.toByte()
                bits = 0
                count = 0
            }
        }
        if (pads in 1 until 4 - count) throw IllegalArgumentException("bad base-64")
        when (count) {
            1 -> throw IllegalArgumentException("bad base-64")
            2 -> out[size++] = (bits shr 4).toByte()
            3 -> {
                out[size++] = (bits shr 10).toByte()
                out[size++] = (bits shr 2).toByte()
            }
        }
        return out.copyOf(size)
    }
}

class SparseArray<E>(initialCapacity: Int = 10) {
    private val map = HashMap<Int, E>()
    private var sorted: IntArray? = null
    private fun keys(): IntArray = sorted ?: map.keys.toIntArray().also { it.sort(); sorted = it }

    operator fun get(key: Int): E? = map[key]
    fun get(key: Int, valueIfKeyNotFound: E): E = map[key] ?: valueIfKeyNotFound
    fun put(key: Int, value: E) { if (key !in map) sorted = null; map[key] = value }
    operator fun set(key: Int, value: E) = put(key, value)
    fun append(key: Int, value: E) = put(key, value)
    fun remove(key: Int) { if (key in map) sorted = null; map.remove(key) }
    fun delete(key: Int) = remove(key)
    fun clear() { map.clear(); sorted = null }
    fun size(): Int = map.size
    fun keyAt(index: Int): Int = keys()[index]
    @Suppress("UNCHECKED_CAST")
    fun valueAt(index: Int): E = map[keys()[index]] as E
    fun indexOfKey(key: Int): Int = keys().asList().binarySearch(key)
    operator fun contains(key: Int): Boolean = key in map
}

/** Android's small map: here a plain one, which keeps the order things were put in. */
class ArrayMap<K, V>() : AbstractMutableMap<K, V>() {
    constructor(capacity: Int) : this()

    private val map = LinkedHashMap<K, V>()
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = map.entries
    override fun put(key: K, value: V): V? = map.put(key, value)
    override fun get(key: K): V? = map[key]
    override fun containsKey(key: K): Boolean = map.containsKey(key)
    override fun remove(key: K): V? = map.remove(key)
    fun keyAt(index: Int): K = map.keys.elementAt(index)
    fun valueAt(index: Int): V = map.values.elementAt(index)
}

