package java.util.concurrent

import kotlin.concurrent.atomics.AtomicReference

/** A list whose readers never wait: a change makes a new list, and a loop goes on over the one it began with. */
class CopyOnWriteArrayList<E>() : AbstractMutableList<E>() {
    constructor(c: Collection<E>) : this() {
        now.store(c.toList())
    }

    private val now = AtomicReference<List<E>>(emptyList())

    private inline fun <R> change(step: (MutableList<E>) -> R): R {
        while (true) {
            val old = now.load()
            val new = ArrayList<E>(old.size + 1)
            new.addAll(old)
            val result = step(new)
            if (now.compareAndSet(old, new)) return result
        }
    }

    override val size: Int get() = now.load().size
    override fun get(index: Int): E = now.load()[index]
    override fun contains(element: E): Boolean = now.load().contains(element)
    override fun indexOf(element: E): Int = now.load().indexOf(element)
    override fun add(element: E): Boolean = change { it.add(element) }
    override fun add(index: Int, element: E) = change { it.add(index, element) }
    override fun addAll(elements: Collection<E>): Boolean = change { it.addAll(elements) }
    override fun set(index: Int, element: E): E = change { it.set(index, element) }
    override fun removeAt(index: Int): E = change { it.removeAt(index) }
    override fun remove(element: E): Boolean = change { it.remove(element) }
    override fun removeAll(elements: Collection<E>): Boolean = change { it.removeAll(elements) }
    override fun retainAll(elements: Collection<E>): Boolean = change { it.retainAll(elements) }
    override fun clear() = now.store(emptyList())
    fun addIfAbsent(e: E): Boolean = change { if (it.contains(e)) false else it.add(e) }
    override fun toString(): String = now.load().toString()

    override fun iterator(): MutableIterator<E> = fixed(now.load().iterator())
    override fun listIterator(): MutableListIterator<E> = listIterator(0)
    override fun listIterator(index: Int): MutableListIterator<E> {
        val each = now.load().listIterator(index)
        return object : MutableListIterator<E>, ListIterator<E> by each {
            override fun hasNext() = each.hasNext()
            override fun next(): E = each.next()
            override fun remove() = throw UnsupportedOperationException()
            override fun set(element: E) = throw UnsupportedOperationException()
            override fun add(element: E) = throw UnsupportedOperationException()
        }
    }
}

/** An iterator that, like Java's here, refuses to take anything out. */
private fun <E> fixed(each: Iterator<E>): MutableIterator<E> = object : MutableIterator<E> {
    override fun hasNext() = each.hasNext()
    override fun next(): E = each.next()
    override fun remove() = throw UnsupportedOperationException()
}

class CopyOnWriteArraySet<E>() : AbstractMutableSet<E>() {
    constructor(c: Collection<E>) : this() {
        addAll(c)
    }

    private val list = CopyOnWriteArrayList<E>()

    override val size: Int get() = list.size
    override fun contains(element: E): Boolean = list.contains(element)
    override fun add(element: E): Boolean = list.addIfAbsent(element)
    override fun remove(element: E): Boolean = list.remove(element)
    override fun removeAll(elements: Collection<E>): Boolean = list.removeAll(elements)
    override fun retainAll(elements: Collection<E>): Boolean = list.retainAll(elements)
    override fun clear() = list.clear()
    override fun iterator(): MutableIterator<E> = list.iterator()
}
