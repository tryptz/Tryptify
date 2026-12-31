package com.google.common.util.concurrent

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSinceNow
import tf.tryptify.jvm.*

/** A result to come that says when it has. */
interface ListenableFuture<V> : Future<V> {
    fun addListener(listener: Runnable, executor: Executor)
}

abstract class AbstractFuture<V> protected constructor() : ListenableFuture<V> {
    private val lock = NSCondition()
    private var state = WAITING
    private var value: Any? = null
    private var failure: Throwable? = null
    private var waiting: ArrayList<Pair<Runnable, Executor>>? = ArrayList()

    /** Following another future: no result of its own will be taken any more. */
    private var following: ListenableFuture<out V>? = null

    override fun addListener(listener: Runnable, executor: Executor) {
        lock.lock()
        val list = waiting
        list?.add(listener to executor)
        lock.unlock()
        if (list == null) executor.execute(listener)
    }

    override fun isDone(): Boolean = locked { state != WAITING }
    override fun isCancelled(): Boolean = locked { state == CANCELLED }

    override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
        val source = locked { following }
        val done = finish(CANCELLED, null, null, true)
        if (done) source?.cancel(mayInterruptIfRunning)
        return done
    }

    override fun get(): V {
        lock.lock()
        while (state == WAITING) lock.wait()
        lock.unlock()
        return result()
    }

    override fun get(timeout: Long, unit: TimeUnit): V {
        val until = NSDate.dateWithTimeIntervalSinceNow(unit.toMillis(timeout) / 1000.0)
        lock.lock()
        var inTime = true
        while (state == WAITING && inTime) inTime = lock.waitUntilDate(until)
        val done = state != WAITING
        lock.unlock()
        if (!done) throw TimeoutException("Waited $timeout $unit")
        return result()
    }

    @Suppress("UNCHECKED_CAST")
    private fun result(): V = when (state) {
        DONE -> value as V
        CANCELLED -> throw java.util.concurrent.CancellationException("Task was cancelled.")
        else -> throw ExecutionException(failure?.toString(), failure)
    }

    protected open fun set(value: V): Boolean = finish(DONE, value, null, false)
    protected open fun setException(throwable: Throwable): Boolean = finish(FAILED, null, throwable, false)

    protected open fun setFuture(future: ListenableFuture<out V>): Boolean {
        lock.lock()
        val taken = state == WAITING && following == null
        if (taken) following = future
        val cancelled = state == CANCELLED
        lock.unlock()
        if (!taken) {
            if (cancelled) future.cancel(false)
            return false
        }
        future.addListener(
            Runnable {
                try {
                    finish(DONE, future.get(), null, true)
                } catch (e: ExecutionException) {
                    finish(FAILED, null, e.cause ?: e, true)
                } catch (e: java.util.concurrent.CancellationException) {
                    finish(CANCELLED, null, null, true)
                }
            },
            MoreExecutors.directExecutor(),
        )
        return true
    }

    private fun finish(newState: Int, newValue: Any?, error: Throwable?, fromFollowed: Boolean): Boolean {
        lock.lock()
        if (state != WAITING || following != null && !fromFollowed) {
            lock.unlock()
            return false
        }
        state = newState
        value = newValue
        failure = error
        following = null
        val tell = waiting
        waiting = null
        lock.broadcast()
        lock.unlock()
        tell?.forEach { (listener, executor) -> executor.execute(listener) }
        return true
    }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private companion object {
        const val WAITING = 0
        const val DONE = 1
        const val FAILED = 2
        const val CANCELLED = 3
    }
}

/** A future whose result someone hands in. */
class SettableFuture<V> private constructor() : AbstractFuture<V>() {
    public override fun set(value: V): Boolean = super.set(value)
    public override fun setException(throwable: Throwable): Boolean = super.setException(throwable)
    public override fun setFuture(future: ListenableFuture<out V>): Boolean = super.setFuture(future)

    companion object {
        fun <V> create(): SettableFuture<V> = SettableFuture()
    }
}

interface FutureCallback<V> {
    fun onSuccess(result: V)
    fun onFailure(t: Throwable)
}

object Futures {
    fun <V> immediateFuture(value: V): ListenableFuture<V> = SettableFuture.create<V>().also { it.set(value) }
    fun <V> immediateFailedFuture(throwable: Throwable): ListenableFuture<V> = SettableFuture.create<V>().also { it.setException(throwable) }
    fun <V> immediateCancelledFuture(): ListenableFuture<V> = SettableFuture.create<V>().also { it.cancel(false) }
    fun immediateVoidFuture(): ListenableFuture<Unit> = immediateFuture(Unit)

    fun <V> getDone(future: Future<V>): V {
        check(future.isDone()) { "Future was expected to be done: $future" }
        return future.get()
    }

    fun <V> addCallback(future: ListenableFuture<V>, callback: FutureCallback<in V>, executor: Executor) {
        future.addListener(
            Runnable {
                val value = try {
                    future.get()
                } catch (e: ExecutionException) {
                    callback.onFailure(e.cause ?: e)
                    return@Runnable
                } catch (e: Throwable) {
                    callback.onFailure(e)
                    return@Runnable
                }
                callback.onSuccess(value)
            },
            executor,
        )
    }

    fun <I, O> transform(input: ListenableFuture<I>, function: (I) -> O, executor: Executor): ListenableFuture<O> {
        val out = SettableFuture.create<O>()
        addCallback(
            input,
            object : FutureCallback<I> {
                override fun onSuccess(result: I) {
                    try {
                        out.set(function(result))
                    } catch (e: Throwable) {
                        out.setException(e)
                    }
                }

                override fun onFailure(t: Throwable) {
                    if (t is java.util.concurrent.CancellationException) out.cancel(false) else out.setException(t)
                }
            },
            executor,
        )
        return out
    }
}

object MoreExecutors {
    private val direct = Executor { command -> command.run() }

    /** Runs what it is given at once, on the thread that gave it. */
    fun directExecutor(): Executor = direct
}
