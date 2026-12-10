package tf.monochrome.android.ui.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A tap on the cover's row shows at once and is let go once the saved value
 * has caught up ([PickedSetting]), so a value saved from elsewhere afterwards
 * (settings synced from another device) shows too. Held for good, the tap hid
 * it until the app was started again.
 */
class PickedSettingTest {
    // Unconfined: every step below runs where it is called, as the view
    // model's main thread runs them one after another.
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())

    /** The saved value, and the writes on their way to it: each is done when the test says so. */
    private val saved = MutableStateFlow("spectrum")
    private val writes = ArrayDeque<Pair<String, CompletableDeferred<Unit>>>()

    private val setting = PickedSetting(saved, scope, initial = "spectrum") { choice ->
        val done = CompletableDeferred<Unit>()
        writes.addLast(choice to done)
        done.await()
    }

    /** The oldest write reaches the file: the saved value changes, then the write returns. */
    private fun writeLands() {
        val (choice, done) = writes.removeFirst()
        saved.value = choice
        done.complete(Unit)
    }

    @After
    fun close() = scope.cancel()

    @Test
    fun `a tap shows at once, before it is saved`() {
        setting.pick("wave")
        assertEquals("wave", setting.value.value)
        assertEquals("spectrum", saved.value)
        writeLands()
        assertEquals("wave", setting.value.value)
    }

    @Test
    fun `once the saved value has caught up, a value saved from elsewhere shows`() {
        setting.pick("wave")
        writeLands()
        saved.value = "spectrum" // another device's, by sync
        assertEquals("spectrum", setting.value.value)
    }

    @Test
    fun `a write that returns before its value is seen lets go just the same`() {
        setting.pick("wave")
        val (choice, done) = writes.removeFirst()
        done.complete(Unit)
        assertEquals("wave", setting.value.value)
        saved.value = choice
        saved.value = "spectrum"
        assertEquals("spectrum", setting.value.value)
    }

    @Test
    fun `a tap on what is saved already holds nothing back`() {
        setting.pick("spectrum")
        writes.removeFirst().second.complete(Unit) // the file had it: no new value comes
        saved.value = "wave"
        assertEquals("wave", setting.value.value)
    }

    @Test
    fun `two quick taps never show the first one's value between their writes`() {
        setting.pick("wave")
        setting.pick("spectrum") // back again, before the first write is done
        assertEquals("spectrum", setting.value.value)
        writeLands() // the file says wave for a moment
        assertEquals("spectrum", setting.value.value)
        writeLands()
        assertEquals("spectrum", setting.value.value)
        // And it is let go after the last of them.
        saved.value = "wave"
        assertEquals("wave", setting.value.value)
    }
}
