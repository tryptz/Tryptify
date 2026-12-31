package java.util.concurrent

import java.util.Queue
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

interface BlockingQueue<E> : Queue<E> {
    fun put(e: E)
    fun take(): E
    fun offer(e: E, timeout: Long, unit: TimeUnit): Boolean
    fun poll(timeout: Long, unit: TimeUnit): E?
    fun remainingCapacity(): Int
    fun drainTo(c: MutableCollection<in E>): Int
    fun drainTo(c: MutableCollection<in E>, maxElements: Int): Int
}

/** First in, first out, up to [capacity]: Java's array and linked queues, which differ only inside. */
sealed class LockedQueue<E>(private val capacity: Int) : AbstractMutableCollection<E>(), BlockingQueue<E> {
    init { require(capacity > 0) }

    private val lock = ReentrantLock()
    private val notEmpty = lock.newCondition()
    private val notFull = lock.newCondition()
    private val items = ArrayDeque<E>()

    private fun append(e: E) {
        items.addLast(e)
        notEmpty.signal()
    }

    private fun takeFirst(): E = items.removeFirst().also { notFull.signal() }

    override val size: Int get() = lock.withLock { items.size }
    override fun remainingCapacity(): Int = lock.withLock { capacity - items.size }

    override fun add(element: E): Boolean = if (offer(element)) true else throw IllegalStateException("Queue full")
    override fun offer(e: E): Boolean = lock.withLock {
        if (items.size >= capacity) false else {
            append(e)
            true
        }
    }
    override fun offer(e: E, timeout: Long, unit: TimeUnit): Boolean = lock.withLock {
        var nanos = unit.toNanos(timeout)
        while (items.size >= capacity) {
            if (nanos <= 0) return false
            nanos = notFull.awaitNanos(nanos)
        }
        append(e)
        true
    }
    override fun put(e: E) = lock.withLock {
        while (items.size >= capacity) notFull.await()
        append(e)
    }

    override fun poll(): E? = lock.withLock { if (items.isEmpty()) null else takeFirst() }
    override fun poll(timeout: Long, unit: TimeUnit): E? = lock.withLock {
        var nanos = unit.toNanos(timeout)
        while (items.isEmpty()) {
            if (nanos <= 0) return null
            nanos = notEmpty.awaitNanos(nanos)
        }
        takeFirst()
    }
    override fun take(): E = lock.withLock {
        while (items.isEmpty()) notEmpty.await()
        takeFirst()
    }
    override fun peek(): E? = lock.withLock { items.firstOrNull() }

    override fun drainTo(c: MutableCollection<in E>): Int = drainTo(c, Int.MAX_VALUE)
    override fun drainTo(c: MutableCollection<in E>, maxElements: Int): Int = lock.withLock {
        val count = minOf(maxElements, items.size)
        repeat(count) { c.add(takeFirst()) }
        count
    }

    override fun contains(element: E): Boolean = lock.withLock { items.contains(element) }
    override fun remove(element: E): Boolean = lock.withLock { items.remove(element).also { if (it) notFull.signal() } }
    override fun clear() = lock.withLock {
        items.clear()
        notFull.signalAll()
    }

    /** Over what was in it when asked for. */
    override fun iterator(): MutableIterator<E> {
        val then = lock.withLock { items.toList() }
        return object : MutableIterator<E> {
            private var at = 0
            override fun hasNext() = at < then.size
            override fun next(): E = if (at < then.size) then[at++] else throw NoSuchElementException()
            override fun remove() {
                check(at > 0)
                this@LockedQueue.remove(then[at - 1])
            }
        }
    }
}

class ArrayBlockingQueue<E>(capacity: Int) : LockedQueue<E>(capacity)
class LinkedBlockingQueue<E>(capacity: Int) : LockedQueue<E>(capacity) {
    constructor() : this(Int.MAX_VALUE)
}

/** Never full. Its poll never waits for more than another thread's moment inside. */
class ConcurrentLinkedQueue<E> private constructor(private val inner: LinkedBlockingQueue<E>) : MutableCollection<E> by inner, Queue<E> {
    constructor() : this(LinkedBlockingQueue<E>())

    override fun offer(e: E): Boolean = inner.offer(e)
    override fun poll(): E? = inner.poll()
    override fun peek(): E? = inner.peek()
    override fun toString(): String = inner.toString()
}
