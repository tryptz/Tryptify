package java.util

import kotlin.native.identityHashCode
import kotlin.native.ref.WeakReference

/** A map over [K] kept in a HashMap by some stand-in for the key: its identity, or a weak hold on it. */
abstract class KeyedMap<K, V> internal constructor() : AbstractMutableMap<K, V>() {
    internal class Slot<V>(var value: V)

    internal val slots = HashMap<Any, Slot<V>>()

    internal abstract fun handle(key: K): Any
    internal abstract fun keyOf(handle: Any): K

    /** Whether the key behind [handle] is still there; false takes the entry out. */
    internal open fun lives(handle: Any): Boolean = true

    private fun purge() {
        val each = slots.keys.iterator()
        while (each.hasNext()) if (!lives(each.next())) each.remove()
    }

    override val size: Int
        get() {
            purge()
            return slots.size
        }

    override fun containsKey(key: K): Boolean = slots.containsKey(handle(key))
    override fun get(key: K): V? = slots[handle(key)]?.value
    override fun put(key: K, value: V): V? {
        purge()
        val handle = handle(key)
        val there = slots[handle]
        if (there != null) return there.value.also { _ -> there.value = value }
        slots[handle] = Slot(value)
        return null
    }
    override fun remove(key: K): V? = slots.remove(handle(key))?.value
    override fun clear() = slots.clear()

    private inner class Entry(override val key: K, private val slot: Slot<V>) : MutableMap.MutableEntry<K, V> {
        override val value: V get() = slot.value
        override fun setValue(newValue: V): V = slot.value.also { slot.value = newValue }
        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && other.key == key && other.value == value
        override fun hashCode(): Int = key.hashCode() xor value.hashCode()
        override fun toString(): String = "$key=$value"
    }

    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> = object : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
        override val size: Int get() = this@KeyedMap.size
        override fun add(element: MutableMap.MutableEntry<K, V>): Boolean = throw UnsupportedOperationException()
        override fun clear() = this@KeyedMap.clear()
        override fun iterator(): MutableIterator<MutableMap.MutableEntry<K, V>> {
            // Taken at once and held, so no key can go between hasNext and next.
            val held = ArrayList<Entry>(slots.size)
            for ((handle, slot) in slots) {
                val key = keyOf(handle)
                if (lives(handle)) held.add(Entry(key, slot))
            }
            return object : MutableIterator<MutableMap.MutableEntry<K, V>> {
                private var at = 0
                override fun hasNext() = at < held.size
                override fun next(): MutableMap.MutableEntry<K, V> = if (at < held.size) held[at++] else throw NoSuchElementException()
                override fun remove() {
                    check(at > 0)
                    this@KeyedMap.remove(held[at - 1].key)
                }
            }
        }
    }
}

/** Keys are the same only when they are one object, whatever their equals says. */
class IdentityHashMap<K, V>() : KeyedMap<K, V>() {
    constructor(@Suppress("UNUSED_PARAMETER") expectedMaxSize: Int) : this()
    constructor(m: Map<out K, V>) : this() {
        putAll(m)
    }

    private class Identity(val target: Any?) {
        override fun equals(other: Any?): Boolean = other is Identity && other.target === target
        override fun hashCode(): Int = target.identityHashCode()
    }

    override fun handle(key: K): Any = Identity(key)

    @Suppress("UNCHECKED_CAST")
    override fun keyOf(handle: Any): K = (handle as Identity).target as K
}

/** An entry goes once nothing else holds its key. */
class WeakHashMap<K, V>() : KeyedMap<K, V>() {
    constructor(@Suppress("UNUSED_PARAMETER") initialCapacity: Int) : this()

    private class Weak(target: Any?) {
        private val hash = target.hashCode()
        private val nothing = target == null
        private val reference = target?.let { WeakReference(it) }
        val lives: Boolean get() = nothing || reference?.get() != null
        val target: Any? get() = reference?.get()

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Weak || other.hash != hash) return false
            if (nothing || other.nothing) return nothing && other.nothing
            val mine = target ?: return false
            return mine == other.target
        }
        override fun hashCode(): Int = hash
    }

    override fun handle(key: K): Any = Weak(key)

    @Suppress("UNCHECKED_CAST")
    override fun keyOf(handle: Any): K = (handle as Weak).target as K
    override fun lives(handle: Any): Boolean = (handle as Weak).lives
}
