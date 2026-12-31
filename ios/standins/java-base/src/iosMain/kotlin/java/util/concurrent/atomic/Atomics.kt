package java.util.concurrent.atomic

import kotlin.concurrent.atomics.AtomicArray
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong as NativeLong
import kotlin.concurrent.atomics.AtomicReference as NativeReference

class AtomicInteger(initialValue: Int) : Number() {
    constructor() : this(0)

    private val cell = AtomicInt(initialValue)

    fun get(): Int = cell.load()
    fun set(newValue: Int) = cell.store(newValue)
    fun lazySet(newValue: Int) = cell.store(newValue)
    fun getAndSet(newValue: Int): Int = cell.exchange(newValue)
    fun compareAndSet(expectedValue: Int, newValue: Int): Boolean = cell.compareAndSet(expectedValue, newValue)
    fun addAndGet(delta: Int): Int = cell.addAndFetch(delta)
    fun getAndAdd(delta: Int): Int = cell.fetchAndAdd(delta)
    fun incrementAndGet(): Int = cell.addAndFetch(1)
    fun decrementAndGet(): Int = cell.addAndFetch(-1)
    fun getAndIncrement(): Int = cell.fetchAndAdd(1)
    fun getAndDecrement(): Int = cell.fetchAndAdd(-1)

    fun updateAndGet(updateFunction: (Int) -> Int): Int {
        while (true) {
            val old = cell.load()
            val new = updateFunction(old)
            if (cell.compareAndSet(old, new)) return new
        }
    }
    fun getAndUpdate(updateFunction: (Int) -> Int): Int {
        while (true) {
            val old = cell.load()
            if (cell.compareAndSet(old, updateFunction(old))) return old
        }
    }
    fun accumulateAndGet(x: Int, accumulatorFunction: (Int, Int) -> Int): Int = updateAndGet { accumulatorFunction(it, x) }
    fun getAndAccumulate(x: Int, accumulatorFunction: (Int, Int) -> Int): Int = getAndUpdate { accumulatorFunction(it, x) }

    override fun toByte(): Byte = get().toByte()
    override fun toShort(): Short = get().toShort()
    override fun toInt(): Int = get().toInt()
    override fun toLong(): Long = get().toLong()
    override fun toFloat(): Float = get().toFloat()
    override fun toDouble(): Double = get().toDouble()
    override fun toString(): String = get().toString()
}

class AtomicLong(initialValue: Long) : Number() {
    constructor() : this(0L)

    private val cell = NativeLong(initialValue)

    fun get(): Long = cell.load()
    fun set(newValue: Long) = cell.store(newValue)
    fun lazySet(newValue: Long) = cell.store(newValue)
    fun getAndSet(newValue: Long): Long = cell.exchange(newValue)
    fun compareAndSet(expectedValue: Long, newValue: Long): Boolean = cell.compareAndSet(expectedValue, newValue)
    fun addAndGet(delta: Long): Long = cell.addAndFetch(delta)
    fun getAndAdd(delta: Long): Long = cell.fetchAndAdd(delta)
    fun incrementAndGet(): Long = cell.addAndFetch(1)
    fun decrementAndGet(): Long = cell.addAndFetch(-1)
    fun getAndIncrement(): Long = cell.fetchAndAdd(1)
    fun getAndDecrement(): Long = cell.fetchAndAdd(-1)

    fun updateAndGet(updateFunction: (Long) -> Long): Long {
        while (true) {
            val old = cell.load()
            val new = updateFunction(old)
            if (cell.compareAndSet(old, new)) return new
        }
    }
    fun getAndUpdate(updateFunction: (Long) -> Long): Long {
        while (true) {
            val old = cell.load()
            if (cell.compareAndSet(old, updateFunction(old))) return old
        }
    }
    fun accumulateAndGet(x: Long, accumulatorFunction: (Long, Long) -> Long): Long = updateAndGet { accumulatorFunction(it, x) }
    fun getAndAccumulate(x: Long, accumulatorFunction: (Long, Long) -> Long): Long = getAndUpdate { accumulatorFunction(it, x) }

    override fun toByte(): Byte = get().toByte()
    override fun toShort(): Short = get().toShort()
    override fun toInt(): Int = get().toInt()
    override fun toLong(): Long = get().toLong()
    override fun toFloat(): Float = get().toFloat()
    override fun toDouble(): Double = get().toDouble()
    override fun toString(): String = get().toString()
}

class AtomicBoolean(initialValue: Boolean) {
    constructor() : this(false)

    private val cell = AtomicInt(if (initialValue) 1 else 0)

    private fun Boolean.asInt() = if (this) 1 else 0
    fun get(): Boolean = cell.load() != 0
    fun set(newValue: Boolean) = cell.store(newValue.asInt())
    fun lazySet(newValue: Boolean) = cell.store(newValue.asInt())
    fun getAndSet(newValue: Boolean): Boolean = cell.exchange(newValue.asInt()) != 0
    fun compareAndSet(expectedValue: Boolean, newValue: Boolean): Boolean =
        cell.compareAndSet(expectedValue.asInt(), newValue.asInt())
    override fun toString(): String = get().toString()
}

/** Compares objects by identity, as Java does. */
class AtomicReference<V>(initialValue: V) {
    /** Holds null, which Java does not ask V about. */
    @Suppress("UNCHECKED_CAST")
    constructor() : this(null as V)

    private val cell = NativeReference(initialValue)

    fun get(): V = cell.load()
    fun set(newValue: V) = cell.store(newValue)
    fun lazySet(newValue: V) = cell.store(newValue)
    fun getAndSet(newValue: V): V = cell.exchange(newValue)
    fun compareAndSet(expectedValue: V, newValue: V): Boolean = cell.compareAndSet(expectedValue, newValue)

    fun updateAndGet(updateFunction: (V) -> V): V {
        while (true) {
            val old = cell.load()
            val new = updateFunction(old)
            if (cell.compareAndSet(old, new)) return new
        }
    }
    fun getAndUpdate(updateFunction: (V) -> V): V {
        while (true) {
            val old = cell.load()
            if (cell.compareAndSet(old, updateFunction(old))) return old
        }
    }
    override fun toString(): String = get().toString()
}

class AtomicIntegerArray(length: Int) {
    private val cells = kotlin.concurrent.atomics.AtomicIntArray(length)
    fun length(): Int = cells.size
    fun get(i: Int): Int = cells.loadAt(i)
    fun set(i: Int, newValue: Int) = cells.storeAt(i, newValue)
    fun lazySet(i: Int, newValue: Int) = cells.storeAt(i, newValue)
    fun getAndSet(i: Int, newValue: Int): Int = cells.exchangeAt(i, newValue)
    fun compareAndSet(i: Int, expectedValue: Int, newValue: Int): Boolean = cells.compareAndSetAt(i, expectedValue, newValue)
    fun addAndGet(i: Int, delta: Int): Int = cells.addAndFetchAt(i, delta)
    fun getAndAdd(i: Int, delta: Int): Int = cells.fetchAndAddAt(i, delta)
    fun incrementAndGet(i: Int): Int = cells.addAndFetchAt(i, 1)
    fun decrementAndGet(i: Int): Int = cells.addAndFetchAt(i, -1)
    fun getAndIncrement(i: Int): Int = cells.fetchAndAddAt(i, 1)
    override fun toString(): String = (0 until length()).map(::get).toString()
}

class AtomicLongArray(length: Int) {
    private val cells = kotlin.concurrent.atomics.AtomicLongArray(length)
    fun length(): Int = cells.size
    fun get(i: Int): Long = cells.loadAt(i)
    fun set(i: Int, newValue: Long) = cells.storeAt(i, newValue)
    fun lazySet(i: Int, newValue: Long) = cells.storeAt(i, newValue)
    fun getAndSet(i: Int, newValue: Long): Long = cells.exchangeAt(i, newValue)
    fun compareAndSet(i: Int, expectedValue: Long, newValue: Long): Boolean = cells.compareAndSetAt(i, expectedValue, newValue)
    fun addAndGet(i: Int, delta: Long): Long = cells.addAndFetchAt(i, delta)
    fun getAndAdd(i: Int, delta: Long): Long = cells.fetchAndAddAt(i, delta)
    fun incrementAndGet(i: Int): Long = cells.addAndFetchAt(i, 1)
    fun decrementAndGet(i: Int): Long = cells.addAndFetchAt(i, -1)
    fun getAndIncrement(i: Int): Long = cells.fetchAndAddAt(i, 1)
    override fun toString(): String = (0 until length()).map(::get).toString()
}

/** Every place starts as null. */
@Suppress("UNCHECKED_CAST")
class AtomicReferenceArray<E>(length: Int) {
    private val cells = AtomicArray(arrayOfNulls<Any?>(length))
    fun length(): Int = cells.size
    fun get(i: Int): E = cells.loadAt(i) as E
    fun set(i: Int, newValue: E) = cells.storeAt(i, newValue)
    fun lazySet(i: Int, newValue: E) = cells.storeAt(i, newValue)
    fun getAndSet(i: Int, newValue: E): E = cells.exchangeAt(i, newValue) as E
    fun compareAndSet(i: Int, expectedValue: E, newValue: E): Boolean = cells.compareAndSetAt(i, expectedValue, newValue)
    override fun toString(): String = (0 until length()).map(::get).toString()
}
