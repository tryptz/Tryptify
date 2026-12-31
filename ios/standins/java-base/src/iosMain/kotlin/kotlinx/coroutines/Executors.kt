package kotlinx.coroutines

import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import tf.tryptify.jvm.InterruptedException
import tf.tryptify.jvm.Thread

// What kotlinx.coroutines has on the JVM only, in its own package because the
// phone's files import it from there.

abstract class ExecutorCoroutineDispatcher : CloseableCoroutineDispatcher() {
    abstract val executor: Executor
}

private class ExecutorDispatcher(override val executor: Executor) : ExecutorCoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        try {
            executor.execute(block)
        } catch (e: RejectedExecutionException) {
            // Shut down: the coroutine is cancelled, and still gets to end.
            context.cancel(CancellationException("The task was rejected", e))
            Dispatchers.IO.dispatch(context, block)
        }
    }

    override fun close() {
        (executor as? ExecutorService)?.shutdown()
    }

    override fun toString(): String = executor.toString()
    override fun equals(other: Any?): Boolean = other is ExecutorDispatcher && other.executor === executor
    override fun hashCode(): Int = executor.hashCode()
}

fun ExecutorService.asCoroutineDispatcher(): ExecutorCoroutineDispatcher = ExecutorDispatcher(this)
fun Executor.asCoroutineDispatcher(): CoroutineDispatcher = ExecutorDispatcher(this)
fun CoroutineDispatcher.asExecutor(): Executor {
    val dispatcher = this
    return Executor { command -> dispatcher.dispatch(EmptyCoroutineContext, command) }
}

@OptIn(InternalCoroutinesApi::class)
/** Runs [block] on [context] and interrupts its thread when the coroutine is cancelled. */
suspend fun <T> runInterruptible(context: CoroutineContext = EmptyCoroutineContext, block: () -> T): T = withContext(context) {
    val state = Interruption(Thread.currentThread())
    val watch = coroutineContext.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
        if (cause != null) state.cancel()
    }
    try {
        block()
    } catch (e: InterruptedException) {
        throw CancellationException("Blocking call was interrupted due to parent cancellation", e)
    } finally {
        watch.dispose()
        state.end()
    }
}

/** Sees to it that the interrupt never outlives the block and hits the thread's next work. */
private class Interruption(private val thread: Thread) {
    private val lock = java.util.concurrent.locks.ReentrantLock()
    private var over = false
    private var interrupted = false

    fun cancel() {
        lock.lock()
        if (!over && !interrupted) {
            interrupted = true
            thread.interrupt()
        }
        lock.unlock()
    }

    fun end() {
        lock.lock()
        over = true
        if (interrupted) Thread.interrupted()
        lock.unlock()
    }
}
