package java.util.concurrent

import java.lang.System
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.withLock
import kotlinx.cinterop.autoreleasepool
import kotlinx.coroutines.Runnable
import tf.tryptify.jvm.InterruptedException
import tf.tryptify.jvm.Thread

fun interface Callable<V> { fun call(): V }
fun interface ThreadFactory { fun newThread(r: Runnable): Thread? }
fun interface Executor { fun execute(command: Runnable) }

interface Future<V> {
    fun cancel(mayInterruptIfRunning: Boolean): Boolean
    fun isCancelled(): Boolean
    fun isDone(): Boolean
    fun get(): V
    fun get(timeout: Long, unit: TimeUnit): V
}

interface ScheduledFuture<V> : Future<V> {
    fun getDelay(unit: TimeUnit): Long
}

interface ExecutorService : Executor {
    fun shutdown()
    fun shutdownNow(): MutableList<Runnable>
    val isShutdown: Boolean
    val isTerminated: Boolean
    fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean
    fun <T> submit(task: Callable<T>): Future<T>
    fun submit(task: Runnable): Future<*>
    fun <T> invokeAll(tasks: Collection<Callable<T>>): List<Future<T>>
}

interface ScheduledExecutorService : ExecutorService {
    fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*>
    fun <V> schedule(callable: Callable<V>, delay: Long, unit: TimeUnit): ScheduledFuture<V>
    fun scheduleAtFixedRate(command: Runnable, initialDelay: Long, period: Long, unit: TimeUnit): ScheduledFuture<*>
    fun scheduleWithFixedDelay(command: Runnable, initialDelay: Long, delay: Long, unit: TimeUnit): ScheduledFuture<*>
}

/** A task whose result, or failure, can be waited for. */
open class FutureTask<V>(private val callable: Callable<V>) : Future<V>, Runnable {
    constructor(runnable: Runnable, result: V) : this(Callable { runnable.run(); result })

    private enum class Stage { NEW, DONE, FAILED, CANCELLED }

    private val lock = ReentrantLock()
    private val finished = lock.newCondition()
    private var stage = Stage.NEW
    private var result: V? = null
    private var failure: Throwable? = null
    private var runner: Thread? = null

    private fun finish(to: Stage, value: V?, error: Throwable?) {
        lock.withLock {
            if (stage != Stage.NEW) return
            stage = to
            result = value
            failure = error
            runner = null
            finished.signalAll()
        }
        done()
    }

    protected open fun done() = Unit

    override fun run() {
        if (!begin()) return
        try {
            finish(Stage.DONE, callable.call(), null)
        } catch (t: Throwable) {
            finish(Stage.FAILED, null, t)
        }
    }

    private fun begin(): Boolean = lock.withLock {
        if (stage != Stage.NEW || runner != null) return false
        runner = Thread.currentThread()
        true
    }

    /** Runs without finishing, for a task that comes round again; false once it failed or was cancelled. */
    internal fun runAndReset(): Boolean {
        if (!begin()) return false
        try {
            callable.call()
        } catch (t: Throwable) {
            finish(Stage.FAILED, null, t)
            return false
        }
        return lock.withLock {
            runner = null
            stage == Stage.NEW
        }
    }

    override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
        lock.withLock {
            if (stage != Stage.NEW) return false
            stage = Stage.CANCELLED
            if (mayInterruptIfRunning) runner?.interrupt()
            runner = null
            finished.signalAll()
        }
        done()
        return true
    }

    override fun isCancelled(): Boolean = lock.withLock { stage == Stage.CANCELLED }
    override fun isDone(): Boolean = lock.withLock { stage != Stage.NEW }

    override fun get(): V = lock.withLock {
        while (stage == Stage.NEW) finished.await()
        report()
    }

    override fun get(timeout: Long, unit: TimeUnit): V = lock.withLock {
        var nanos = unit.toNanos(timeout)
        while (stage == Stage.NEW) {
            if (nanos <= 0) throw TimeoutException()
            nanos = finished.awaitNanos(nanos)
        }
        report()
    }

    @Suppress("UNCHECKED_CAST")
    private fun report(): V = when (stage) {
        Stage.CANCELLED -> throw CancellationException("The task was cancelled")
        Stage.FAILED -> throw ExecutionException(failure)
        else -> result as V
    }
}

/**
 * Every pool of [Executors]: threads that take tasks in the order they came,
 * and those with a time when it has come.
 *
 * A thread is started for a task no idle one is there for, up to [most].
 * [core] of them stay; the others end after [idleNanos] without work.
 */
class ThreadPoolExecutor internal constructor(
    private val core: Int,
    private val most: Int,
    private val idleNanos: Long,
    private val factory: ThreadFactory,
) : ScheduledExecutorService {
    private inner class Timed<V>(callable: Callable<V>, @Volatile var due: Long, private val every: Long, private val fixedRate: Boolean) :
        FutureTask<V>(callable), ScheduledFuture<V> {
        val order = orders++
        val repeats: Boolean get() = every != 0L

        override fun getDelay(unit: TimeUnit): Long = unit.convert(due - System.nanoTime(), TimeUnit.NANOSECONDS)

        override fun run() {
            if (every == 0L) return super.run()
            if (!runAndReset()) return
            due = if (fixedRate) due + every else System.nanoTime() + every
            lock.withLock { if (!closing) arrange(this) }
        }

        override fun done() {
            // Ended by itself, it is in no list; the list is asked for either way.
            lock.withLock { timed.remove(this) }
        }
    }

    private val lock = ReentrantLock()
    private val work = lock.newCondition()
    private val ended = lock.newCondition()
    private val ready = ArrayDeque<Runnable>()

    /** Soonest first. */
    private val timed = ArrayList<Timed<*>>()
    private var orders = 0L
    private val threads = ArrayList<Thread>()
    private var idle = 0
    private var closing = false

    override val isShutdown: Boolean get() = lock.withLock { closing }
    override val isTerminated: Boolean get() = lock.withLock { closing && threads.isEmpty() }

    override fun execute(command: Runnable) {
        lock.withLock {
            if (closing) throw RejectedExecutionException("the pool is shut down")
            ready.addLast(command)
            staff()
        }
    }

    /** One more thread when the ones there have enough to do, or a wake-up for an idle one. */
    private fun staff() {
        // Fewer idle than tasks: a task may be waiting for another's result, so it is not left in the line.
        if (idle < ready.size && threads.size < most) {
            val thread = factory.newThread(Runnable { serve() }) ?: throw RejectedExecutionException("no thread")
            threads.add(thread)
            thread.start()
        } else {
            work.signal()
        }
    }

    private fun serve() {
        val me = Thread.currentThread()
        try {
            while (true) {
                val task = next() ?: return
                try {
                    // iOS hands out objects that are let go only when the pool around them drains.
                    autoreleasepool { task.run() }
                } catch (t: Throwable) {
                    Thread.dispatchUncaught(me, t)
                }
                // An interrupt was for the task that is over.
                if (!isShutdown) Thread.interrupted()
            }
        } finally {
            lock.withLock {
                threads.remove(me)
                if (closing && threads.isEmpty()) ended.signalAll()
            }
        }
    }

    /** The next task, waited for; null when the thread is to end. */
    private fun next(): Runnable? = lock.withLock {
        var left = idleNanos
        while (true) {
            ready.removeFirstOrNull()?.let { return it }
            val soonest = timed.firstOrNull()
            val wait = if (soonest == null) Long.MAX_VALUE else soonest.due - System.nanoTime()
            if (soonest != null && wait <= 0) {
                timed.removeAt(0)
                // Someone else watches the next one, if there is one.
                if (timed.isNotEmpty()) work.signal()
                return soonest
            }
            if (closing && soonest == null) return null
            val spare = threads.size > core
            if (spare && left <= 0) return null
            idle++
            try {
                if (spare) {
                    val before = System.nanoTime()
                    work.awaitNanos(minOf(left, wait))
                    left -= System.nanoTime() - before
                } else if (soonest != null) {
                    work.awaitNanos(wait)
                } else {
                    work.await()
                }
            } catch (_: InterruptedException) {
                // shutdownNow, or a stray one: look again.
            } finally {
                idle--
            }
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    private fun arrange(task: Timed<*>) {
        var at = timed.size
        while (at > 0 && (timed[at - 1].due > task.due || (timed[at - 1].due == task.due && timed[at - 1].order > task.order))) at--
        timed.add(at, task)
        if (idle > 0) {
            work.signalAll()
        } else if (threads.size < core) {
            val thread = factory.newThread(Runnable { serve() }) ?: throw RejectedExecutionException("no thread")
            threads.add(thread)
            thread.start()
        }
    }

    private fun <V> plan(callable: Callable<V>, delay: Long, every: Long, fixedRate: Boolean, unit: TimeUnit): ScheduledFuture<V> =
        lock.withLock {
            if (closing) throw RejectedExecutionException("the pool is shut down")
            Timed(callable, System.nanoTime() + unit.toNanos(maxOf(0L, delay)), unit.toNanos(every), fixedRate).also { arrange(it) }
        }

    override fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*> =
        plan(Callable { command.run() }, delay, 0L, false, unit)
    override fun <V> schedule(callable: Callable<V>, delay: Long, unit: TimeUnit): ScheduledFuture<V> =
        plan(callable, delay, 0L, false, unit)
    override fun scheduleAtFixedRate(command: Runnable, initialDelay: Long, period: Long, unit: TimeUnit): ScheduledFuture<*> {
        require(period > 0)
        return plan(Callable { command.run() }, initialDelay, period, true, unit)
    }
    override fun scheduleWithFixedDelay(command: Runnable, initialDelay: Long, delay: Long, unit: TimeUnit): ScheduledFuture<*> {
        require(delay > 0)
        return plan(Callable { command.run() }, initialDelay, delay, false, unit)
    }

    override fun <T> submit(task: Callable<T>): Future<T> = FutureTask(task).also { execute(it) }
    override fun submit(task: Runnable): Future<*> = FutureTask<Unit>(task, Unit).also { execute(it) }
    override fun <T> invokeAll(tasks: Collection<Callable<T>>): List<Future<T>> {
        val futures = tasks.map { submit(it) }
        for (future in futures) {
            try {
                future.get()
            } catch (_: ExecutionException) {
                // The caller's to find, in the future itself.
            } catch (_: CancellationException) {
            }
        }
        return futures
    }

    /** What was given to it is still done; what comes round again is not, as with Java's defaults. */
    override fun shutdown() {
        val dropped = lock.withLock {
            closing = true
            work.signalAll()
            if (threads.isEmpty()) ended.signalAll()
            timed.filter { it.repeats }
        }
        // Each takes itself off the list, and whoever waits for it hears.
        for (task in dropped) task.cancel(false)
    }

    override fun shutdownNow(): MutableList<Runnable> = lock.withLock {
        closing = true
        val left = ArrayList<Runnable>(ready)
        left.addAll(timed)
        ready.clear()
        timed.clear()
        for (thread in threads) thread.interrupt()
        work.signalAll()
        if (threads.isEmpty()) ended.signalAll()
        left
    }

    override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = lock.withLock {
        var nanos = unit.toNanos(timeout)
        while (!(closing && threads.isEmpty())) {
            if (nanos <= 0) return false
            nanos = ended.awaitNanos(nanos)
        }
        true
    }
}

object Executors {
    private val pools = AtomicInt(0)

    fun defaultThreadFactory(): ThreadFactory {
        val pool = pools.addAndFetch(1)
        val threads = AtomicInt(0)
        return ThreadFactory { Thread(it, "pool-$pool-thread-${threads.addAndFetch(1)}") }
    }

    private const val FOR_EVER = Long.MAX_VALUE
    private const val MINUTE = 60_000_000_000L

    fun newSingleThreadExecutor(): ExecutorService = newFixedThreadPool(1)
    fun newSingleThreadExecutor(threadFactory: ThreadFactory): ExecutorService = newFixedThreadPool(1, threadFactory)
    fun newFixedThreadPool(nThreads: Int): ExecutorService = newFixedThreadPool(nThreads, defaultThreadFactory())
    fun newFixedThreadPool(nThreads: Int, threadFactory: ThreadFactory): ExecutorService {
        require(nThreads > 0)
        return ThreadPoolExecutor(nThreads, nThreads, FOR_EVER, threadFactory)
    }
    fun newCachedThreadPool(): ExecutorService = newCachedThreadPool(defaultThreadFactory())
    fun newCachedThreadPool(threadFactory: ThreadFactory): ExecutorService =
        ThreadPoolExecutor(0, Int.MAX_VALUE, MINUTE, threadFactory)
    fun newSingleThreadScheduledExecutor(): ScheduledExecutorService = newScheduledThreadPool(1)
    fun newSingleThreadScheduledExecutor(threadFactory: ThreadFactory): ScheduledExecutorService = newScheduledThreadPool(1, threadFactory)
    fun newScheduledThreadPool(corePoolSize: Int): ScheduledExecutorService = newScheduledThreadPool(corePoolSize, defaultThreadFactory())
    fun newScheduledThreadPool(corePoolSize: Int, threadFactory: ThreadFactory): ScheduledExecutorService =
        maxOf(1, corePoolSize).let { ThreadPoolExecutor(it, it, FOR_EVER, threadFactory) }
}
