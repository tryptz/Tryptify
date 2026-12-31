package tf.tryptify.jvm

import java.util.SortedMap
import java.util.SortedSet
import java.util.TreeMap
import java.util.TreeSet

// The default methods of java.util.Map and what kotlin.collections has on the
// JVM only.

/** A map whose own lock makes several steps one ([java.util.Collections.synchronizedMap]). */
internal interface Locking {
    val mutex: Any
}

private inline fun <R> Any.asOneStep(block: () -> R): R =
    if (this is Locking) synchronized(mutex) { block() } else block()

fun <K, V> Map<out K, V>.getOrDefault(key: K, defaultValue: V): V {
    @Suppress("UNCHECKED_CAST")
    val map = this as Map<K, V>
    val value = map[key]
    @Suppress("UNCHECKED_CAST")
    return if (value != null || map.containsKey(key)) value as V else defaultValue
}

fun <K, V> MutableMap<K, V>.putIfAbsent(key: K, value: V): V? = asOneStep {
    this[key] ?: run {
        put(key, value)
        null
    }
}

/** [value], or with one there what [remap] makes of the two; null from it takes the entry out. */
fun <K, V : Any> MutableMap<K, V>.merge(key: K, value: V, remap: (V, V) -> V?): V? = asOneStep {
    val old = this[key]
    val new = if (old == null) value else remap(old, value)
    if (new == null) remove(key) else put(key, new)
    new
}

fun <K, V : Any> MutableMap<K, V>.computeIfAbsent(key: K, mapping: (K) -> V?): V? = asOneStep {
    this[key] ?: mapping(key)?.also { put(key, it) }
}

fun <K, V : Any> MutableMap<K, V>.computeIfPresent(key: K, remap: (K, V) -> V?): V? = asOneStep {
    val old = this[key] ?: return@asOneStep null
    val new = remap(key, old)
    if (new == null) remove(key) else put(key, new)
    new
}

fun <K, V : Any> MutableMap<K, V>.compute(key: K, remap: (K, V?) -> V?): V? = asOneStep {
    val new = remap(key, this[key])
    if (new == null) remove(key) else put(key, new)
    new
}

fun <E> MutableCollection<E>.removeIf(filter: (E) -> Boolean): Boolean {
    var removed = false
    val each = iterator()
    while (each.hasNext()) {
        if (filter(each.next())) {
            each.remove()
            removed = true
        }
    }
    return removed
}

/** One value for a key even when two threads ask at once: the first to be stored is what both get. */
inline fun <K, V : Any> java.util.concurrent.ConcurrentMap<K, V>.getOrPut(key: K, defaultValue: () -> V): V =
    this[key] ?: defaultValue().let { made -> putIfAbsent(key, made) ?: made }

fun <K : Comparable<K>, V> Map<out K, V>.toSortedMap(): SortedMap<K, V> = TreeMap(this)
fun <K, V> Map<out K, V>.toSortedMap(comparator: Comparator<in K>): SortedMap<K, V> =
    TreeMap<K, V>(comparator).also { it.putAll(this) }
fun <K : Comparable<K>, V> sortedMapOf(vararg pairs: Pair<K, V>): SortedMap<K, V> = TreeMap<K, V>().also { it.putAll(pairs) }
fun <K, V> sortedMapOf(comparator: Comparator<in K>, vararg pairs: Pair<K, V>): SortedMap<K, V> =
    TreeMap<K, V>(comparator).also { it.putAll(pairs) }

fun <T : Comparable<T>> Iterable<T>.toSortedSet(): SortedSet<T> = TreeSet<T>().also { it.addAll(this) }
fun <T> Iterable<T>.toSortedSet(comparator: Comparator<in T>): SortedSet<T> = TreeSet<T>(comparator).also { it.addAll(this) }
fun <T : Comparable<T>> sortedSetOf(vararg elements: T): SortedSet<T> = TreeSet<T>().also { it.addAll(elements) }

/** Shuffled as Java's own Random shuffles: the same seed, the same order as on the phone. */
fun <T> MutableList<T>.shuffle(random: java.util.Random) = java.util.Collections.shuffle(this, random)
fun <T> Iterable<T>.shuffled(random: java.util.Random): List<T> = toMutableList().also { it.shuffle(random) }
