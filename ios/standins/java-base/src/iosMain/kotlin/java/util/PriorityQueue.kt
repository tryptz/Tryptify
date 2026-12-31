package java.util

interface Queue<E> : MutableCollection<E> {
    /** False when it is full. */
    fun offer(e: E): Boolean
    fun poll(): E?
    fun peek(): E?
}

/** A binary heap that moves its elements exactly as Java's does, so equal ones come out in the same order. */
class PriorityQueue<E>(initialCapacity: Int, private val order: Comparator<in E>?) : AbstractMutableCollection<E>(), Queue<E> {
    constructor() : this(11, null)
    constructor(initialCapacity: Int) : this(initialCapacity, null)
    constructor(comparator: Comparator<in E>?) : this(11, comparator)
    constructor(c: Collection<E>) : this(maxOf(1, c.size), null) {
        addAll(c)
    }

    private val heap = ArrayList<E>(initialCapacity)

    fun comparator(): Comparator<in E>? = order

    @Suppress("UNCHECKED_CAST")
    private fun compare(a: E, b: E): Int = if (order != null) order.compare(a, b) else (a as Comparable<E>).compareTo(b)

    override val size: Int get() = heap.size
    override fun clear() = heap.clear()
    override fun contains(element: E): Boolean = heap.contains(element)
    override fun add(element: E): Boolean = offer(element)

    override fun offer(e: E): Boolean {
        heap.add(e)
        up(heap.size - 1, e)
        return true
    }

    override fun peek(): E? = heap.firstOrNull()

    override fun poll(): E? {
        if (heap.isEmpty()) return null
        val first = heap[0]
        val last = heap.removeAt(heap.size - 1)
        if (heap.isNotEmpty()) down(0, last)
        return first
    }

    override fun remove(element: E): Boolean {
        val at = heap.indexOf(element)
        if (at < 0) return false
        removeAt(at)
        return true
    }

    private fun removeAt(at: Int) {
        val last = heap.removeAt(heap.size - 1)
        if (at == heap.size) return
        down(at, last)
        if (heap[at] === last) up(at, last)
    }

    private fun up(from: Int, element: E) {
        var at = from
        while (at > 0) {
            val parent = (at - 1) ushr 1
            if (compare(element, heap[parent]) >= 0) break
            heap[at] = heap[parent]
            at = parent
        }
        heap[at] = element
    }

    private fun down(from: Int, element: E) {
        var at = from
        val half = heap.size ushr 1
        while (at < half) {
            var child = 2 * at + 1
            if (child + 1 < heap.size && compare(heap[child], heap[child + 1]) > 0) child++
            if (compare(element, heap[child]) <= 0) break
            heap[at] = heap[child]
            at = child
        }
        heap[at] = element
    }

    /** In no order, as in Java, over what was in it when asked for. */
    override fun iterator(): MutableIterator<E> {
        val then = heap.toList()
        return object : MutableIterator<E> {
            private var at = 0
            override fun hasNext() = at < then.size
            override fun next(): E = if (at < then.size) then[at++] else throw NoSuchElementException()
            override fun remove() {
                check(at > 0)
                val index = heap.indexOfFirst { it === then[at - 1] }
                if (index >= 0) removeAt(index)
            }
        }
    }
}
