package java.util.concurrent

import java.util.TreeMap
import java.util.SortedMap
import kotlin.concurrent.Volatile
import tf.tryptify.jvm.Monitor

interface ConcurrentMap<K, V> : MutableMap<K, V> {
    fun putIfAbsent(key: K, value: V): V?
    fun remove(key: K, value: V): Boolean
    fun replace(key: K, value: V): V?
    fun replace(key: K, oldValue: V, newValue: V): Boolean
    fun getOrDefault(key: K, defaultValue: V): V = get(key) ?: defaultValue

    // Each is one step to every other thread: the map's part for the key is
    // locked while the function runs, so it must be short.
    fun computeIfAbsent(key: K, mappingFunction: (K) -> V?): V?
    fun computeIfPresent(key: K, remappingFunction: (K, V) -> V?): V?
    fun compute(key: K, remappingFunction: (K, V?) -> V?): V?
    fun merge(key: K, value: V, remappingFunction: (V, V) -> V?): V?
}

/** What both concurrent maps make of one locked step. */
abstract class LockedMap<K, V> internal constructor() : AbstractMutableMap<K, V>(), ConcurrentMap<K, V> {
    internal abstract fun <R> locked(key: K, step: () -> R): R

    private fun give(key: K, value: V?): V? {
        if (value == null) remove(key) else put(key, value)
        return value
    }

    override fun putIfAbsent(key: K, value: V): V? = locked(key) { get(key).also { if (it == null) put(key, value) } }
    override fun remove(key: K, value: V): Boolean = locked(key) { (get(key) == value).also { if (it) remove(key) } }
    override fun replace(key: K, value: V): V? = locked(key) { get(key).also { if (it != null) put(key, value) } }
    override fun replace(key: K, oldValue: V, newValue: V): Boolean =
        locked(key) { (get(key) == oldValue).also { if (it) put(key, newValue) } }
    override fun computeIfAbsent(key: K, mappingFunction: (K) -> V?): V? =
        get(key) ?: locked(key) { get(key) ?: mappingFunction(key)?.also { put(key, it) } }
    override fun computeIfPresent(key: K, remappingFunction: (K, V) -> V?): V? =
        locked(key) { get(key)?.let { give(key, remappingFunction(key, it)) } }
    override fun compute(key: K, remappingFunction: (K, V?) -> V?): V? =
        locked(key) { give(key, remappingFunction(key, get(key))) }
    override fun merge(key: K, value: V, remappingFunction: (V, V) -> V?): V? =
        locked(key) { give(key, get(key).let { if (it == null) value else remappingFunction(it, value) }) }

    /** Every entry as it is now. */
    internal abstract fun snapshot(): List<Map.Entry<K, V>>

    private inner class Entry(override val key: K, now: V) : MutableMap.MutableEntry<K, V> {
        override var value: V = now
            private set
        override fun setValue(newValue: V): V {
            val was = value
            value = newValue
            put(key, newValue)
            return was
        }
        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && other.key == key && other.value == value
        override fun hashCode(): Int = key.hashCode() xor value.hashCode()
        override fun toString(): String = "$key=$value"
    }

    /** A loop over these never fails for a change made meanwhile; it may not see it. */
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> = object : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
        override val size: Int get() = this@LockedMap.size
        override fun add(element: MutableMap.MutableEntry<K, V>): Boolean = throw UnsupportedOperationException()
        override fun clear() = this@LockedMap.clear()
        override fun contains(element: MutableMap.MutableEntry<K, V>): Boolean = this@LockedMap[element.key] == element.value
        override fun iterator() = object : MutableIterator<MutableMap.MutableEntry<K, V>> {
            private val held = snapshot()
            private var at = 0
            override fun hasNext() = at < held.size
            override fun next(): MutableMap.MutableEntry<K, V> =
                if (at < held.size) held[at++].let { Entry(it.key, it.value) } else throw NoSuchElementException()
            override fun remove() {
                check(at > 0)
                this@LockedMap.remove(held[at - 1].key)
            }
        }
    }
}

/**
 * java.util.concurrent.ConcurrentHashMap: sixteen plain maps, each with a lock
 * held only for the one look or change.
 */
class ConcurrentHashMap<K, V>(@Suppress("UNUSED_PARAMETER") initialCapacity: Int) : LockedMap<K, V>() {
    constructor() : this(16)
    constructor(initialCapacity: Int, @Suppress("UNUSED_PARAMETER") loadFactor: Float) : this(initialCapacity)
    constructor(initialCapacity: Int, @Suppress("UNUSED_PARAMETER") loadFactor: Float, @Suppress("UNUSED_PARAMETER") concurrencyLevel: Int) :
        this(initialCapacity)
    constructor(m: Map<out K, V>) : this(m.size) {
        putAll(m)
    }

    private class Part<K, V> {
        val lock = Monitor()
        val map = HashMap<K, V>()

        inline fun <R> use(step: (HashMap<K, V>) -> R): R {
            lock.enter()
            try {
                return step(map)
            } finally {
                lock.exit()
            }
        }
    }

    private val parts = Array(PARTS) { Part<K, V>() }

    private fun part(key: K): Part<K, V> = key.hashCode().let { parts[(it xor (it ushr 16) xor (it ushr 4)) and (PARTS - 1)] }

    override fun <R> locked(key: K, step: () -> R): R = part(key).use { step() }

    override val size: Int get() = parts.sumOf { part -> part.use { it.size } }
    override fun isEmpty(): Boolean = parts.all { part -> part.use { it.isEmpty() } }
    override fun containsKey(key: K): Boolean = part(key).use { it.containsKey(key) }
    override fun containsValue(value: V): Boolean = parts.any { part -> part.use { it.containsValue(value) } }
    override fun get(key: K): V? = part(key).use { it[key] }
    override fun put(key: K, value: V): V? = part(key).use { it.put(key, value) }
    override fun remove(key: K): V? = part(key).use { it.remove(key) }
    override fun clear() = parts.forEach { part -> part.use { it.clear() } }

    override fun snapshot(): List<Map.Entry<K, V>> {
        val all = ArrayList<Map.Entry<K, V>>()
        for (part in parts) part.use { map -> for ((key, value) in map) all.add(Held(key, value)) }
        return all
    }

    private class Held<K, V>(override val key: K, override val value: V) : Map.Entry<K, V>

    companion object {
        private const val PARTS = 16

        /** A set as safe to share as the map it is made of. */
        fun <T> newKeySet(): MutableSet<T> = java.util.Collections.newSetFromMap(ConcurrentHashMap<T, Boolean>())
    }
}

/** Sorted, and copied at every change: the app writes a handful of entries and reads them once. */
class ConcurrentSkipListMap<K, V>(private val order: Comparator<in K>?) : LockedMap<K, V>(), SortedMap<K, V> {
    constructor() : this(null)

    private val lock = Monitor()

    @Volatile
    private var now = TreeMap<K, V>(order)

    override fun <R> locked(key: K, step: () -> R): R {
        lock.enter()
        try {
            return step()
        } finally {
            lock.exit()
        }
    }

    private fun <R> change(step: (TreeMap<K, V>) -> R): R {
        lock.enter()
        try {
            val next = TreeMap<K, V>(order)
            next.putAll(now)
            val result = step(next)
            now = next
            return result
        } finally {
            lock.exit()
        }
    }

    override val size: Int get() = now.size
    override fun containsKey(key: K): Boolean = now.containsKey(key)
    override fun get(key: K): V? = now[key]
    override fun put(key: K, value: V): V? = change { it.put(key, value) }
    override fun remove(key: K): V? = change { it.remove(key) }
    override fun clear() = change { it.clear() }
    override fun comparator(): Comparator<in K>? = order
    override fun firstKey(): K = now.firstKey()
    override fun lastKey(): K = now.lastKey()
    fun firstEntry(): Map.Entry<K, V>? = now.firstEntry()
    fun lastEntry(): Map.Entry<K, V>? = now.lastEntry()
    fun floorEntry(key: K): Map.Entry<K, V>? = now.floorEntry(key)
    fun ceilingEntry(key: K): Map.Entry<K, V>? = now.ceilingEntry(key)
    override fun snapshot(): List<Map.Entry<K, V>> = now.entries.toList()
}
