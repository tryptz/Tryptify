package tf.tryptify.jvm

import kotlin.concurrent.atomics.AtomicInt
import kotlin.native.concurrent.ThreadLocal
import kotlin.native.identityHashCode
import kotlin.native.ref.createCleaner
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cValue
import kotlinx.cinterop.free
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import platform.darwin.os_unfair_lock_lock
import platform.darwin.os_unfair_lock_s
import platform.darwin.os_unfair_lock_trylock
import platform.darwin.os_unfair_lock_unlock
import platform.posix.PTHREAD_PRIO_INHERIT
import platform.posix.pthread_cond_broadcast
import platform.posix.pthread_cond_destroy
import platform.posix.pthread_cond_init
import platform.posix.pthread_cond_t
import platform.posix.pthread_cond_timedwait_relative_np
import platform.posix.pthread_cond_wait
import platform.posix.pthread_mutex_destroy
import platform.posix.pthread_mutex_init
import platform.posix.pthread_mutex_lock
import platform.posix.pthread_mutex_t
import platform.posix.pthread_mutex_trylock
import platform.posix.pthread_mutex_unlock
import platform.posix.pthread_mutexattr_destroy
import platform.posix.pthread_mutexattr_init
import platform.posix.pthread_mutexattr_setprotocol
import platform.posix.pthread_mutexattr_t
import platform.posix.timespec

// The floor everything that locks or waits stands on. A thread that must wait
// always waits on its own Parker, so whoever wakes or interrupts it needs no
// lock but that one.

/** The two C objects of a Parker, freed together when the Parker is collected. */
private class ParkerMemory(val mutex: CPointer<pthread_mutex_t>, val condition: CPointer<pthread_cond_t>) {
    fun free() {
        pthread_cond_destroy(condition)
        pthread_mutex_destroy(mutex)
        nativeHeap.free(condition)
        nativeHeap.free(mutex)
    }
}

/** A mutex a waiting thread lends its priority through: a UI thread behind a slow worker speeds the worker up. */
private fun newMutex(): CPointer<pthread_mutex_t> = memScoped {
    val attributes = alloc<pthread_mutexattr_t>()
    pthread_mutexattr_init(attributes.ptr)
    pthread_mutexattr_setprotocol(attributes.ptr, PTHREAD_PRIO_INHERIT)
    val mutex = nativeHeap.alloc<pthread_mutex_t>()
    pthread_mutex_init(mutex.ptr, attributes.ptr)
    pthread_mutexattr_destroy(attributes.ptr)
    mutex.ptr
}

/** One thread's place to wait: java.util.concurrent.locks.LockSupport's permit. */
internal class Parker {
    private val memory = ParkerMemory(newMutex(), nativeHeap.alloc<pthread_cond_t>().ptr.also { pthread_cond_init(it, null) })
    private var permit = false

    @Suppress("unused")
    private val cleaner = createCleaner(memory) { it.free() }

    /** Waits for [unpark], or [nanos] (below zero: for ever). May return early for no reason, as Java's does. */
    fun park(nanos: Long) {
        pthread_mutex_lock(memory.mutex)
        if (!permit) {
            if (nanos < 0) {
                pthread_cond_wait(memory.condition, memory.mutex)
            } else if (nanos > 0) {
                // Relative to a clock that no change of the time of day moves.
                val span = cValue<timespec> {
                    tv_sec = nanos / 1_000_000_000L
                    tv_nsec = nanos % 1_000_000_000L
                }
                pthread_cond_timedwait_relative_np(memory.condition, memory.mutex, span)
            }
        }
        permit = false
        pthread_mutex_unlock(memory.mutex)
    }

    fun unpark() {
        pthread_mutex_lock(memory.mutex)
        permit = true
        pthread_cond_broadcast(memory.condition)
        pthread_mutex_unlock(memory.mutex)
    }
}

private val threadTokens = AtomicInt(0)

@ThreadLocal
private var ownToken = 0

/** A number of the calling thread's own, never 0. Cheaper to ask for than Thread.currentThread(). */
internal fun threadToken(): Int {
    if (ownToken == 0) ownToken = threadTokens.addAndFetchOne()
    return ownToken
}

private fun AtomicInt.addAndFetchOne(): Int = addAndFetch(1)

/** One thread waiting on a [Monitor]. */
private class Waiter(val thread: Thread) {
    @kotlin.concurrent.Volatile
    var signalled = false
}

/** Threads waiting on a [Monitor], first come first woken. Only touched with the monitor held. */
internal class WaitQueue {
    private val waiting = ArrayDeque<Any>()

    fun isEmpty(): Boolean = waiting.isEmpty()
    val size: Int get() = waiting.size

    fun wakeOne() {
        val first = waiting.removeFirstOrNull() as Waiter? ?: return
        first.signalled = true
        first.thread.parker.unpark()
    }

    fun wakeAll() {
        while (waiting.isNotEmpty()) wakeOne()
    }

    fun add(waiter: Any) { waiting.addLast(waiter) }
    fun remove(waiter: Any) { waiting.remove(waiter) }
}

private class MutexMemory(val mutex: CPointer<pthread_mutex_t>) {
    fun free() {
        pthread_mutex_destroy(mutex)
        nativeHeap.free(mutex)
    }
}

/** A lock its owner can take again: what `synchronized` and ReentrantLock are made of. */
internal class Monitor {
    private val memory = MutexMemory(newMutex())

    @Suppress("unused")
    private val cleaner = createCleaner(memory) { it.free() }

    // The owner's token, 0 for nobody. Only the owner can read its own token
    // here, so asking "is it me" needs no lock.
    @kotlin.concurrent.Volatile
    private var owner = 0
    private var holds = 0

    val heldByMe: Boolean get() = owner == threadToken()
    val isHeld: Boolean get() = owner != 0
    val holdCount: Int get() = if (heldByMe) holds else 0

    fun enter() {
        val me = threadToken()
        if (owner == me) {
            holds++
            return
        }
        pthread_mutex_lock(memory.mutex)
        owner = me
        holds = 1
    }

    fun tryEnter(): Boolean {
        val me = threadToken()
        if (owner == me) {
            holds++
            return true
        }
        if (pthread_mutex_trylock(memory.mutex) != 0) return false
        owner = me
        holds = 1
        return true
    }

    fun exit() {
        if (!heldByMe) throw java.lang.IllegalMonitorStateException("current thread is not owner")
        if (--holds == 0) {
            owner = 0
            pthread_mutex_unlock(memory.mutex)
        }
    }

    /**
     * Lets go of the lock, however often it is held, until [queue] is woken,
     * [nanos] have gone (below zero: never) or the thread is interrupted, and
     * takes it back. The nanoseconds left, 0 or less when the time ran out.
     */
    fun await(queue: WaitQueue, nanos: Long, interruptible: Boolean = true): Long {
        if (!heldByMe) throw java.lang.IllegalMonitorStateException("current thread is not owner")
        val thread = Thread.currentThread()
        if (interruptible && Thread.interrupted()) throw InterruptedException()
        val waiter = Waiter(thread)
        queue.add(waiter)
        val held = holds
        holds = 0
        owner = 0
        pthread_mutex_unlock(memory.mutex)

        val deadline = if (nanos < 0) 0L else System.nanoTime() + nanos
        var left = nanos
        var interrupted = false
        while (!waiter.signalled) {
            if (interruptible && Thread.interrupted()) {
                interrupted = true
                break
            }
            if (nanos >= 0) {
                left = deadline - System.nanoTime()
                if (left <= 0) break
            }
            thread.parker.park(left)
        }

        pthread_mutex_lock(memory.mutex)
        owner = threadToken()
        holds = held
        if (!waiter.signalled) {
            queue.remove(waiter)
            if (interrupted) throw InterruptedException()
        } else if (interrupted) {
            // Woken and interrupted at once: the wake-up counts, the interrupt stays to be seen.
            thread.interrupt()
        }
        return if (nanos < 0) Long.MAX_VALUE else deadline - System.nanoTime()
    }
}

/** A few very short locks, for the inside of this module only: nothing that waits may run under one. */
internal class BriefLocks(count: Int) {
    private val memory: CPointer<os_unfair_lock_s> = nativeHeap.allocArray(count) { _os_unfair_lock_opaque = 0u }

    @Suppress("unused")
    private val cleaner = createCleaner(memory) { nativeHeap.free(it) }

    fun lock(index: Int) = os_unfair_lock_lock(memory[index].ptr)
    fun tryLock(index: Int): Boolean = os_unfair_lock_trylock(memory[index].ptr)
    fun unlock(index: Int) = os_unfair_lock_unlock(memory[index].ptr)
}

/** An object's lock while someone holds it or waits for it. */
@PublishedApi
internal class ObjectMonitor {
    var target: Any? = null
    var users = 0
    var next: ObjectMonitor? = null
    val monitor = Monitor()
    val queue = WaitQueue()
}

/**
 * Any object as a lock. Java keeps a lock in every object; here the locks in
 * use are in a table by object, and each is really that object's alone, so
 * two objects never share one (a shared one could deadlock).
 */
@PublishedApi
internal object ObjectMonitors {
    private const val SHELVES = 64
    private val guards = BriefLocks(SHELVES)
    private val inUse = arrayOfNulls<ObjectMonitor>(SHELVES)
    private val spare = arrayOfNulls<ObjectMonitor>(SHELVES)

    private fun shelfOf(target: Any): Int {
        val hash = target.identityHashCode()
        return (hash xor (hash ushr 6) xor (hash ushr 13)) and (SHELVES - 1)
    }

    @PublishedApi
    internal fun enter(target: Any): ObjectMonitor {
        val shelf = shelfOf(target)
        guards.lock(shelf)
        var found = inUse[shelf]
        while (found != null && found.target !== target) found = found.next
        if (found == null) {
            found = spare[shelf]
            if (found != null) {
                spare[shelf] = found.next
            } else {
                // Not under the guard: making one allocates.
                guards.unlock(shelf)
                val made = ObjectMonitor()
                guards.lock(shelf)
                found = inUse[shelf]
                while (found != null && found.target !== target) found = found.next
                if (found == null) {
                    found = made
                } else {
                    found.users++
                    guards.unlock(shelf)
                    found.monitor.enter()
                    return found
                }
            }
            found.target = target
            found.next = inUse[shelf]
            inUse[shelf] = found
        }
        found.users++
        guards.unlock(shelf)
        found.monitor.enter()
        return found
    }

    @PublishedApi
    internal fun exit(held: ObjectMonitor) {
        val shelf = shelfOf(held.target!!)
        held.monitor.exit()
        guards.lock(shelf)
        if (--held.users == 0) {
            var before: ObjectMonitor? = null
            var at = inUse[shelf]
            while (at !== held) {
                before = at
                at = at!!.next
            }
            if (before == null) inUse[shelf] = held.next else before.next = held.next
            held.target = null
            held.next = spare[shelf]
            spare[shelf] = held
        }
        guards.unlock(shelf)
    }

    /** The lock of [target], which the calling thread must hold. */
    internal fun held(target: Any): ObjectMonitor {
        val shelf = shelfOf(target)
        guards.lock(shelf)
        var found = inUse[shelf]
        while (found != null && found.target !== target) found = found.next
        guards.unlock(shelf)
        if (found == null || !found.monitor.heldByMe) throw java.lang.IllegalMonitorStateException("current thread is not owner")
        return found
    }
}
