package java.util

interface SortedMap<K, V> : MutableMap<K, V> {
    fun comparator(): Comparator<in K>?
    fun firstKey(): K
    fun lastKey(): K
}

interface NavigableMap<K, V> : SortedMap<K, V> {
    fun firstEntry(): Map.Entry<K, V>?
    fun lastEntry(): Map.Entry<K, V>?
    fun pollFirstEntry(): Map.Entry<K, V>?
    fun pollLastEntry(): Map.Entry<K, V>?
    fun lowerEntry(key: K): Map.Entry<K, V>?
    fun floorEntry(key: K): Map.Entry<K, V>?
    fun ceilingEntry(key: K): Map.Entry<K, V>?
    fun higherEntry(key: K): Map.Entry<K, V>?
    fun lowerKey(key: K): K? = lowerEntry(key)?.key
    fun floorKey(key: K): K? = floorEntry(key)?.key
    fun ceilingKey(key: K): K? = ceilingEntry(key)?.key
    fun higherKey(key: K): K? = higherEntry(key)?.key
}

/**
 * java.util.TreeMap, kept as a sorted list and not a tree: a look-up is as
 * quick, and an insertion into the few thousand entries the app has is a
 * short move of memory.
 */
open class TreeMap<K, V>(private val order: Comparator<in K>?) : AbstractMutableMap<K, V>(), NavigableMap<K, V> {
    constructor() : this(null as Comparator<in K>?)
    constructor(m: Map<out K, V>) : this(null as Comparator<in K>?) {
        for ((key, value) in m) put(key, value)
    }

    private inner class Node(override val key: K, override var value: V) : MutableMap.MutableEntry<K, V> {
        override fun setValue(newValue: V): V = value.also { value = newValue }
        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && other.key == key && other.value == value
        override fun hashCode(): Int = key.hashCode() xor value.hashCode()
        override fun toString(): String = "$key=$value"
    }

    private val nodes = ArrayList<Node>()
    private var changes = 0

    @Suppress("UNCHECKED_CAST")
    private fun compare(a: K, b: K): Int = if (order != null) order.compare(a, b) else (a as Comparable<K>).compareTo(b)

    /** Where [key] is, or -(where it would go) - 1. */
    private fun find(key: K): Int {
        var low = 0
        var high = nodes.size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val side = compare(nodes[middle].key, key)
            if (side < 0) low = middle + 1 else if (side > 0) high = middle - 1 else return middle
        }
        return -(low + 1)
    }

    override fun comparator(): Comparator<in K>? = order
    override val size: Int get() = nodes.size
    override fun containsKey(key: K): Boolean = find(key) >= 0
    override fun get(key: K): V? = find(key).let { if (it < 0) null else nodes[it].value }

    override fun put(key: K, value: V): V? {
        val at = find(key)
        if (at >= 0) return nodes[at].setValue(value)
        // The first key is compared with itself, so a key that cannot be compared is refused as in Java.
        if (nodes.isEmpty()) compare(key, key)
        nodes.add(-(at + 1), Node(key, value))
        changes++
        return null
    }

    override fun remove(key: K): V? {
        val at = find(key)
        if (at < 0) return null
        changes++
        return nodes.removeAt(at).value
    }

    override fun clear() {
        nodes.clear()
        changes++
    }

    override fun firstKey(): K = nodes.first().key
    override fun lastKey(): K = nodes.last().key
    override fun firstEntry(): Map.Entry<K, V>? = nodes.firstOrNull()
    override fun lastEntry(): Map.Entry<K, V>? = nodes.lastOrNull()
    override fun pollFirstEntry(): Map.Entry<K, V>? = if (nodes.isEmpty()) null else nodes.removeAt(0).also { changes++ }
    override fun pollLastEntry(): Map.Entry<K, V>? = if (nodes.isEmpty()) null else nodes.removeAt(nodes.size - 1).also { changes++ }
    override fun lowerEntry(key: K): Map.Entry<K, V>? = find(key).let { nodes.getOrNull(if (it >= 0) it - 1 else -it - 2) }
    override fun floorEntry(key: K): Map.Entry<K, V>? = find(key).let { nodes.getOrNull(if (it >= 0) it else -it - 2) }
    override fun ceilingEntry(key: K): Map.Entry<K, V>? = find(key).let { nodes.getOrNull(if (it >= 0) it else -it - 1) }
    override fun higherEntry(key: K): Map.Entry<K, V>? = find(key).let { nodes.getOrNull(if (it >= 0) it + 1 else -it - 1) }

    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> = object : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
        override val size: Int get() = nodes.size
        override fun add(element: MutableMap.MutableEntry<K, V>): Boolean = throw UnsupportedOperationException()
        override fun clear() = this@TreeMap.clear()
        override fun iterator() = object : MutableIterator<MutableMap.MutableEntry<K, V>> {
            private var next = 0
            private var given = false
            private var expected = changes

            override fun hasNext(): Boolean = next < nodes.size
            override fun next(): MutableMap.MutableEntry<K, V> {
                if (changes != expected) throw ConcurrentModificationException()
                if (next >= nodes.size) throw NoSuchElementException()
                given = true
                return nodes[next++]
            }
            override fun remove() {
                check(given)
                if (changes != expected) throw ConcurrentModificationException()
                nodes.removeAt(--next)
                given = false
                expected = ++changes
            }
        }
    }
}

interface SortedSet<E> : MutableSet<E> {
    fun comparator(): Comparator<in E>?
    fun first(): E
    fun last(): E
}

open class TreeSet<E>(comparator: Comparator<in E>?) : AbstractMutableSet<E>(), SortedSet<E> {
    constructor() : this(null as Comparator<in E>?)
    constructor(c: Collection<E>) : this(null as Comparator<in E>?) {
        addAll(c)
    }

    private val map = TreeMap<E, Unit>(comparator)

    override fun comparator(): Comparator<in E>? = map.comparator()
    override val size: Int get() = map.size
    override fun add(element: E): Boolean = map.put(element, Unit) == null
    override fun remove(element: E): Boolean = map.remove(element) != null
    override fun contains(element: E): Boolean = map.containsKey(element)
    override fun clear() = map.clear()
    override fun first(): E = map.firstKey()
    override fun last(): E = map.lastKey()
    fun lower(e: E): E? = map.lowerKey(e)
    fun floor(e: E): E? = map.floorKey(e)
    fun ceiling(e: E): E? = map.ceilingKey(e)
    fun higher(e: E): E? = map.higherKey(e)
    fun pollFirst(): E? = map.pollFirstEntry()?.key
    fun pollLast(): E? = map.pollLastEntry()?.key
    override fun iterator(): MutableIterator<E> {
        val each = map.entries.iterator()
        return object : MutableIterator<E> {
            override fun hasNext() = each.hasNext()
            override fun next(): E = each.next().key
            override fun remove() = each.remove()
        }
    }
}
