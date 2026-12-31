import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import tf.tryptify.di.Single

@OptIn(ExperimentalAtomicApi::class)
class SingleTest {
    @Test
    fun madeOnceForAllThreads() = runBlocking {
        val times = AtomicInt(0)
        val one = Single { times.addAndFetch(1); Any() }
        val got = (1..64).map { async(Dispatchers.Default) { one.get() } }.awaitAll()
        assertEquals(1, got.toSet().size)
        assertEquals(1, times.load())
    }

    @Test
    fun aFailureIsNotKept() {
        var fail = true
        val one = Single { if (fail) error("no") else 7 }
        assertFailsWith<IllegalStateException> { one.get() }
        fail = false
        assertEquals(7, one.get())
    }

    @Test
    fun nullIsAValue() {
        var times = 0
        val one = Single<String?> { times++; null }
        assertNull(one.get())
        assertNull(one.get())
        assertEquals(1, times)
    }
}
