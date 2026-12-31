package tf.tryptify.jvm

/**
 * java.util.LinkedHashMap, in the place of Kotlin's own in the phone's files:
 * Kotlin/Native's can neither be extended nor keep the order of use, and the
 * app's caches are made by doing both.
 */
open class LinkedHashMap<K, V>(
    initialCapacity: Int,
    @Suppress("UNUSED_PARAMETER") loadFactor: Float,
    /** Whether reading an entry makes it the newest, for a cache of what was used last. */
    private val accessOrder: Boolean,
) : AbstractMutableMap<K, V>() {
    constructor() : this(16, 0.75f, false)
    constructor(initialCapacity: Int) : this(initialCapacity, 0.75f, false)
    constructor(initialCapacity: Int, loadFactor: Float) : this(initialCapacity, loadFactor, false)
    constructor(original: Map<out K, V>) : this(original.size, 0.75f, false) {
        for ((key, value) in original) store(key, value)
    }

    private inner class Node(override val key: K, override var value: V) : MutableMap.MutableEntry<K, V> {
        var before: Node? = null
        var after: Node? = null

        override fun setValue(newValue: V): V = value.also { value = newValue }
        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && other.key == key && other.value == value
        override fun hashCode(): Int = key.hashCode() xor value.hashCode()
        override fun toString(): String = "$key=$value"
    }

    private val nodes = HashMap<K, Node>(initialCapacity)
    private var oldest: Node? = null
    private var newest: Node? = null
    private var changes = 0

    private fun link(node: Node) {
        node.before = newest
        node.after = null
        if (newest == null) oldest = node else newest!!.after = node
        newest = node
    }

    private fun unlink(node: Node) {
        val before = node.before
        val after = node.after
        if (before == null) oldest = after else before.after = after
        if (after == null) newest = before else after.before = before
        node.before = null
        node.after = null
    }

    private fun used(node: Node) {
        if (!accessOrder || newest === node) return
        unlink(node)
        link(node)
        changes++
    }

    private fun store(key: K, value: V): V? {
        val there = nodes[key]
        if (there != null) {
            val was = there.setValue(value)
            used(there)
            return was
        }
        val node = Node(key, value)
        nodes[key] = node
        link(node)
        changes++
        return null
    }

    override val size: Int get() = nodes.size
    override fun isEmpty(): Boolean = nodes.isEmpty()
    override fun containsKey(key: K): Boolean = nodes.containsKey(key)
    override fun containsValue(value: V): Boolean {
        var node = oldest
        while (node != null) {
            if (node.value == value) return true
            node = node.after
        }
        return false
    }

    override fun get(key: K): V? {
        val node = nodes[key] ?: return null
        used(node)
        return node.value
    }

    override fun put(key: K, value: V): V? {
        val before = nodes.size
        val was = store(key, value)
        if (nodes.size > before) {
            val eldest: MutableMap.MutableEntry<K, V> = oldest!!
            if (removeEldestEntry(eldest) || removeEldestEntry(eldest as MutableMap.MutableEntry<K, V>?)) remove(eldest.key)
        }
        return was
    }

    override fun remove(key: K): V? {
        val node = nodes.remove(key) ?: return null
        unlink(node)
        changes++
        return node.value
    }

    override fun clear() {
        if (nodes.isEmpty()) return
        nodes.clear()
        oldest = null
        newest = null
        changes++
    }

    // Java's parameter fits an override with or without the "?", and the app
    // writes both: hence two, each asked.
    /** Whether the oldest entry goes, asked after each new one. */
    protected open fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = false
    protected open fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = false

    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> = Entries()

    private inner class Entries : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
        override val size: Int get() = this@LinkedHashMap.size
        override fun add(element: MutableMap.MutableEntry<K, V>): Boolean = throw UnsupportedOperationException()
        override fun clear() = this@LinkedHashMap.clear()
        override fun contains(element: MutableMap.MutableEntry<K, V>): Boolean = nodes[element.key]?.equals(element) == true
        override fun remove(element: MutableMap.MutableEntry<K, V>): Boolean {
            if (!contains(element)) return false
            this@LinkedHashMap.remove(element.key)
            return true
        }

        override fun iterator() = object : MutableIterator<MutableMap.MutableEntry<K, V>> {
            private var following = oldest
            private var given: Node? = null
            private var expected = changes

            override fun hasNext(): Boolean = following != null
            override fun next(): MutableMap.MutableEntry<K, V> {
                if (changes != expected) throw ConcurrentModificationException()
                val node = following ?: throw NoSuchElementException()
                following = node.after
                given = node
                return node
            }
            override fun remove() {
                val node = given ?: throw IllegalStateException()
                if (changes != expected) throw ConcurrentModificationException()
                this@LinkedHashMap.remove(node.key)
                given = null
                expected = changes
            }
        }
    }
}
