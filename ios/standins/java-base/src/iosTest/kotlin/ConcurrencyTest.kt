import java.util.Collections
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicReferenceArray
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import tf.tryptify.jvm.*

class ConcurrencyTest {
    private fun together(count: Int, work: (Int) -> Unit) {
        val threads = List(count) { i -> Thread { work(i) } }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
    }

    @Test
    fun synchronizedLetsOneThreadIn() {
        val lock = Any()
        var count = 0
        together(8) { repeat(5_000) { synchronized(lock) { count++ } } }
        assertEquals(40_000, count)
    }

    @Test
    fun synchronizedCanBeTakenAgainAndLeftEarly() {
        val lock = Any()
        fun early(): Int = synchronized(lock) { synchronized(lock) { return 7 } }
        assertEquals(7, early())
        assertFailsWith<IllegalStateException> { synchronized(lock) { throw IllegalStateException() } }
        // Free again: another thread gets it.
        val got = AtomicBoolean()
        together(1) { synchronized(lock) { got.set(true) } }
        assertTrue(got.get())
    }

    /** Locks shared between objects would deadlock here: each thread holds its own and wants the next. */
    @Test
    fun everyObjectHasALockOfItsOwn() {
        val locks = List(500) { Any() }
        val inside = CountDownLatch(500)
        val held = List(500) { i -> Thread { synchronized(locks[i]) { inside.countDown(); inside.await() } } }
        held.forEach { it.start() }
        assertTrue(inside.await(20, TimeUnit.SECONDS))
        held.forEach { it.join() }
    }

    @Test
    fun waitAndNotify() {
        val lock = Object()
        var ready = false
        val seen = AtomicBoolean()
        val waiter = Thread {
            synchronized(lock) {
                while (!ready) lock.wait()
                seen.set(true)
            }
        }
        waiter.start()
        Thread.sleep(20)
        synchronized(lock) {
            ready = true
            lock.notifyAll()
        }
        waiter.join(5_000)
        assertTrue(seen.get())
        assertFailsWith<IllegalMonitorStateException> { lock.notify() }
        val start = System.nanoTime()
        synchronized(lock) { synchronized(lock) { lock.wait(30) } }
        assertTrue(System.nanoTime() - start >= 29_000_000L)
    }

    @Test
    fun interruptEndsAWaitASleepAndAPark() {
        val lock = Object()
        for (wait in listOf<() -> Unit>({ synchronized(lock) { lock.wait() } }, { Thread.sleep(60_000) }, { LinkedBlockingQueue<Int>().take() })) {
            val caught = AtomicBoolean()
            val thread = Thread {
                try {
                    wait()
                } catch (_: InterruptedException) {
                    caught.set(!Thread.currentThread().isInterrupted)
                }
            }
            thread.start()
            Thread.sleep(20)
            thread.interrupt()
            thread.join(5_000)
            assertTrue(caught.get())
        }
        val parked = Thread { LockSupport.park() }
        parked.start()
        Thread.sleep(20)
        parked.interrupt()
        parked.join(5_000)
        assertFalse(parked.isAlive)
    }

    @Test
    fun threadsHaveNamesAndHandlers() {
        val name = AtomicReference("")
        val caught = AtomicReference<Throwable?>(null)
        val thread = Thread({
            name.set(Thread.currentThread().name)
            throw IllegalStateException("on purpose")
        }, "a name")
        thread.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, e -> caught.set(e) }
        thread.priority = Thread.MIN_PRIORITY
        thread.start()
        thread.join()
        assertEquals("a name", name.get())
        assertEquals("on purpose", caught.get()?.message)
        assertEquals(Thread.State.TERMINATED, thread.state)
        assertFailsWith<IllegalArgumentException> { thread.start() }
        assertSame(Thread.currentThread(), Thread.currentThread())
        LockSupport.unpark(Thread.currentThread())
        LockSupport.park()
    }

    @Test
    fun locksAndConditions() {
        val lock = ReentrantLock()
        val changed = lock.newCondition()
        lock.withLock {
            assertTrue(lock.isHeldByCurrentThread)
            lock.withLock { assertEquals(2, lock.holdCount) }
            assertTrue(changed.awaitNanos(5_000_000L) <= 0)
            assertEquals(1, lock.holdCount)
            together(1) { assertFalse(lock.tryLock()) }
        }
        assertFalse(lock.isLocked)
        assertFailsWith<IllegalMonitorStateException> { lock.unlock() }
        assertFailsWith<IllegalMonitorStateException> { changed.signal() }
    }

    @Test
    fun atomics() {
        val count = AtomicInteger()
        together(6) { repeat(1_000) { count.incrementAndGet() } }
        assertEquals(6_000, count.get())
        assertEquals(6_000, count.getAndSet(1))
        assertTrue(count.compareAndSet(1, 5))
        assertFalse(count.compareAndSet(1, 6))
        assertEquals(10, count.updateAndGet { it * 2 })
        assertEquals(10, count.getAndUpdate { it + 1 })
        val flag = AtomicBoolean()
        assertFalse(flag.getAndSet(true))
        assertFalse(flag.compareAndSet(false, true))
        val places = AtomicReferenceArray<String?>(2)
        assertNull(places.get(1))
        places.set(1, "a")
        assertEquals("a", places.get(1))
    }

    @Test
    fun concurrentMaps() {
        val map = ConcurrentHashMap<Int, Int>()
        together(6) { t -> repeat(2_000) { map.merge(it, 1, Int::plus); map[-t - 1] = t } }
        assertEquals(2_006, map.size)
        assertTrue((0 until 2_000).all { map[it] == 6 })
        for (key in map.keys) if (key < 0) map.remove(key)
        assertEquals(2_000, map.size)
        val made = AtomicInteger()
        val answers = ConcurrentHashMap.newKeySet<Int>()
        together(6) { answers += map.getOrPut(5_000) { made.incrementAndGet() + it } }
        assertEquals(1, answers.size)
        map.entries.removeAll { it.key > 10 }
        assertEquals((0..10).toSet(), map.keys.toSet())
        assertEquals(6, map.computeIfAbsent(3) { 1 })
        assertNull(map.computeIfPresent(3) { _, _ -> null })
        assertFalse(3 in map)

        val sorted = ConcurrentSkipListMap<Int, String>()
        together(4) { t -> repeat(50) { sorted[it * 4 + t] = "$t" } }
        assertEquals((0 until 200).toList(), sorted.keys.toList())

        val set = CopyOnWriteArraySet<String>()
        set.add("a")
        set.add("b")
        for (one in set) set.remove(one)
        assertTrue(set.isEmpty())

        val shared = Collections.synchronizedMap(HashMap<String, Int>())
        together(4) { repeat(1_000) { shared.merge("k", 1, Int::plus) } }
        assertEquals(4_000, shared["k"])
    }

    @Test
    fun queues() {
        val slots = ArrayBlockingQueue<Int>(2)
        assertTrue(slots.offer(1))
        assertTrue(slots.offer(2))
        assertFalse(slots.offer(3))
        assertEquals(1, slots.poll())
        assertNull(LinkedBlockingQueue<Int>().poll(5, TimeUnit.MILLISECONDS))
        val queue = LinkedBlockingQueue<Int>(4)
        var sum = 0
        val reader = Thread { repeat(1_000) { sum += queue.take() } }
        reader.start()
        repeat(1_000) { queue.put(1) }
        reader.join()
        assertEquals(1_000, sum)
    }

    @Test
    fun executors() {
        val order = Collections.synchronizedList(ArrayList<Int>())
        val single = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "single") }
        repeat(100) { i -> single.execute { order.add(i) } }
        assertEquals("single", single.submit(java.util.concurrent.Callable { Thread.currentThread().name }).get())
        val failed = single.submit(java.util.concurrent.Callable<Int> { throw IllegalStateException("no") })
        assertEquals("no", assertFailsWith<ExecutionException> { failed.get() }.cause?.message)
        val slow = single.submit(java.util.concurrent.Callable { Thread.sleep(60_000) })
        assertFailsWith<TimeoutException> { slow.get(5, TimeUnit.MILLISECONDS) }
        assertTrue(slow.cancel(true))
        assertFailsWith<CancellationException> { slow.get() }
        single.shutdown()
        assertTrue(single.awaitTermination(5, TimeUnit.SECONDS))
        assertEquals((0 until 100).toList(), order.toList())
        assertFailsWith<RejectedExecutionException> { single.execute { } }
    }

    @Test
    fun aCachedPoolLeavesNoTaskWaiting() {
        val pool = Executors.newCachedThreadPool()
        val all = CountDownLatch(20)
        repeat(20) { pool.execute { all.countDown(); all.await() } }
        assertTrue(all.await(10, TimeUnit.SECONDS))
        pool.shutdown()
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
    }

    @Test
    fun shutdownCancelsWhatComesRoundAgain() {
        val timer = Executors.newScheduledThreadPool(1)
        val beat = timer.scheduleAtFixedRate({ }, 60, 60, TimeUnit.SECONDS)
        timer.shutdown()
        assertTrue(beat.isCancelled())
        assertTrue(timer.awaitTermination(5, TimeUnit.SECONDS))
    }

    @Test
    fun scheduling() {
        val timer = Executors.newSingleThreadScheduledExecutor()
        val order = Collections.synchronizedList(ArrayList<String>())
        val both = CountDownLatch(2)
        timer.schedule({ order.add("late"); both.countDown() }, 60, TimeUnit.MILLISECONDS)
        timer.schedule({ order.add("soon"); both.countDown() }, 10, TimeUnit.MILLISECONDS)
        assertTrue(both.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("soon", "late"), order.toList())
        val beats = CountDownLatch(4)
        val beat = timer.scheduleAtFixedRate({ beats.countDown() }, 0, 5, TimeUnit.MILLISECONDS)
        assertTrue(beats.await(5, TimeUnit.SECONDS))
        assertTrue(beat.cancel(false))
        timer.shutdown()
        assertTrue(timer.awaitTermination(5, TimeUnit.SECONDS))
    }

    @Test
    fun coroutinesOnExecutors() = runBlocking {
        val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "mine") }.asCoroutineDispatcher()
        assertEquals("mine", withContext(dispatcher) { delay(5); Thread.currentThread().name })
        dispatcher.close()

        val interrupted = AtomicBoolean()
        val started = CountDownLatch(1)
        val job = launch(Dispatchers.IO) {
            runInterruptible {
                started.countDown()
                try {
                    Thread.sleep(60_000)
                } catch (e: InterruptedException) {
                    interrupted.set(true)
                    throw e
                }
            }
        }
        withContext(Dispatchers.IO) { started.await() }
        job.cancelAndJoin()
        assertTrue(interrupted.get())
    }
}
