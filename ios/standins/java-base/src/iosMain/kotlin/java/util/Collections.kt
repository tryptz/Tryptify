package java.util

import tf.tryptify.jvm.Locking
import tf.tryptify.jvm.synchronized

object Collections {
    fun <T> synchronizedCollection(c: MutableCollection<T>): MutableCollection<T> = SyncCollection(c, null)
    fun <T> synchronizedList(list: MutableList<T>): MutableList<T> = SyncList(list)
    fun <T> synchronizedSet(s: MutableSet<T>): MutableSet<T> = SyncSet(s, null)

    /** As in Java, a loop over it is only safe inside synchronized(the map). */
    fun <K, V> synchronizedMap(m: MutableMap<K, V>): MutableMap<K, V> = SyncMap(m)

    /** A set as [map] tells its keys apart: over an IdentityHashMap, a set of objects. */
    fun <E> newSetFromMap(map: MutableMap<E, Boolean>): MutableSet<E> = object : AbstractMutableSet<E>() {
        override val size: Int get() = map.size
        override fun contains(element: E): Boolean = map.containsKey(element)
        override fun add(element: E): Boolean = map.put(element, true) == null
        override fun remove(element: E): Boolean = map.remove(element) != null
        override fun clear() = map.clear()
        override fun iterator(): MutableIterator<E> = map.keys.iterator()
    }

    fun <T> emptyList(): List<T> = kotlin.collections.emptyList()
    fun <T> emptySet(): Set<T> = kotlin.collections.emptySet()
    fun <K, V> emptyMap(): Map<K, V> = kotlin.collections.emptyMap()
    fun <T> singletonList(o: T): List<T> = listOf(o)
    fun <T> singleton(o: T): Set<T> = setOf(o)
    fun <T> unmodifiableList(list: List<T>): List<T> = object : List<T> by list {
        override fun toString() = list.toString()
        override fun equals(other: Any?) = list == other
        override fun hashCode() = list.hashCode()
    }
    fun <K, V> unmodifiableMap(m: Map<K, V>): Map<K, V> = object : Map<K, V> by m {
        override fun toString() = m.toString()
        override fun equals(other: Any?) = m == other
        override fun hashCode() = m.hashCode()
    }
    fun <T : Comparable<T>> sort(list: MutableList<T>) = list.sort()
    fun <T> sort(list: MutableList<T>, c: Comparator<in T>) = list.sortWith(c)
    fun <T> reverse(list: MutableList<T>) = list.reverse()
    fun <T> swap(list: MutableList<T>, i: Int, j: Int) {
        list[i] = list.set(j, list[i])
    }
    fun <T> shuffle(list: MutableList<T>, rnd: Random) {
        for (i in list.size downTo 2) swap(list, i - 1, rnd.nextInt(i))
    }
}

private open class SyncCollection<E>(private val inner: MutableCollection<E>, mutex: Any?) : MutableCollection<E>, Locking {
    final override val mutex: Any = mutex ?: this
    override val size: Int get() = synchronized(mutex) { inner.size }
    override fun isEmpty(): Boolean = synchronized(mutex) { inner.isEmpty() }
    override fun contains(element: E): Boolean = synchronized(mutex) { inner.contains(element) }
    override fun containsAll(elements: Collection<E>): Boolean = synchronized(mutex) { inner.containsAll(elements) }
    override fun add(element: E): Boolean = synchronized(mutex) { inner.add(element) }
    override fun addAll(elements: Collection<E>): Boolean = synchronized(mutex) { inner.addAll(elements) }
    override fun remove(element: E): Boolean = synchronized(mutex) { inner.remove(element) }
    override fun removeAll(elements: Collection<E>): Boolean = synchronized(mutex) { inner.removeAll(elements) }
    override fun retainAll(elements: Collection<E>): Boolean = synchronized(mutex) { inner.retainAll(elements) }
    override fun clear() = synchronized(mutex) { inner.clear() }
    override fun iterator(): MutableIterator<E> = inner.iterator()
    override fun toString(): String = synchronized(mutex) { inner.toString() }
    override fun equals(other: Any?): Boolean = this === other || synchronized(mutex) { inner == other }
    override fun hashCode(): Int = synchronized(mutex) { inner.hashCode() }
}

private class SyncSet<E>(inner: MutableSet<E>, mutex: Any?) : SyncCollection<E>(inner, mutex), MutableSet<E>

private class SyncList<E>(private val list: MutableList<E>) : SyncCollection<E>(list, null), MutableList<E> {
    override fun get(index: Int): E = synchronized(mutex) { list[index] }
    override fun indexOf(element: E): Int = synchronized(mutex) { list.indexOf(element) }
    override fun lastIndexOf(element: E): Int = synchronized(mutex) { list.lastIndexOf(element) }
    override fun add(index: Int, element: E) = synchronized(mutex) { list.add(index, element) }
    override fun addAll(index: Int, elements: Collection<E>): Boolean = synchronized(mutex) { list.addAll(index, elements) }
    override fun set(index: Int, element: E): E = synchronized(mutex) { list.set(index, element) }
    override fun removeAt(index: Int): E = synchronized(mutex) { list.removeAt(index) }
    override fun listIterator(): MutableListIterator<E> = list.listIterator()
    override fun listIterator(index: Int): MutableListIterator<E> = list.listIterator(index)
    override fun subList(fromIndex: Int, toIndex: Int): MutableList<E> = synchronized(mutex) { list.subList(fromIndex, toIndex) }
}

private class SyncMap<K, V>(private val inner: MutableMap<K, V>) : MutableMap<K, V>, Locking {
    override val mutex: Any get() = this
    override val size: Int get() = synchronized(mutex) { inner.size }
    override fun isEmpty(): Boolean = synchronized(mutex) { inner.isEmpty() }
    override fun containsKey(key: K): Boolean = synchronized(mutex) { inner.containsKey(key) }
    override fun containsValue(value: V): Boolean = synchronized(mutex) { inner.containsValue(value) }
    override fun get(key: K): V? = synchronized(mutex) { inner[key] }
    override fun put(key: K, value: V): V? = synchronized(mutex) { inner.put(key, value) }
    override fun putAll(from: Map<out K, V>) = synchronized(mutex) { inner.putAll(from) }
    override fun remove(key: K): V? = synchronized(mutex) { inner.remove(key) }
    override fun clear() = synchronized(mutex) { inner.clear() }
    override val keys: MutableSet<K> get() = synchronized(mutex) { SyncSet(inner.keys, this) }
    override val values: MutableCollection<V> get() = synchronized(mutex) { SyncCollection(inner.values, this) }
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = synchronized(mutex) { SyncSet(inner.entries, this) }
    override fun toString(): String = synchronized(mutex) { inner.toString() }
    override fun equals(other: Any?): Boolean = this === other || synchronized(mutex) { inner == other }
    override fun hashCode(): Int = synchronized(mutex) { inner.hashCode() }
}
