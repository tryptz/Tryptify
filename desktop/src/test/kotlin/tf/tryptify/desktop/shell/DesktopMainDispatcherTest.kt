package tf.tryptify.desktop.shell

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import org.junit.Before
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.SwingUtilities

/**
 * `Dispatchers.Main` exists here and is the window's own thread.
 *
 * It did not: this build stands in for `android.os.Build`, kotlinx.coroutines
 * takes that for Android and looks for Android's main dispatcher by name
 * (`kotlinx/coroutines/android/AndroidDispatcherFactory.kt`). Anything that
 * touched `Dispatchers.Main` threw "Module with the Main dispatcher is
 * missing": androidx.lifecycle's collectors do, and the phone's lyric view
 * collects through them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopMainDispatcherTest {
    /** The app's own, whatever a window test before this one left in its place ([OnScreen]). */
    @Before
    fun theAppsOwn() = Dispatchers.resetMain()

    @Test
    fun `the main dispatcher is Swing's event thread`() = runBlocking {
        val onEventThread = withTimeout(10_000) { withContext(Dispatchers.Main) { SwingUtilities.isEventDispatchThread() } }
        assertTrue("Dispatchers.Main did not run on the event thread", onEventThread)
        // What androidx.lifecycle asks for: the immediate one.
        assertEquals(true, withTimeout(10_000) { withContext(Dispatchers.Main.immediate) { SwingUtilities.isEventDispatchThread() } })
    }

    @Test
    fun `the stand-in that makes the library think this is Android is still there`() {
        // If this class goes, so can the factory under Android's name; while it is here, the factory must be.
        assertEquals("android.os.Build", Class.forName("android.os.Build").name)
        assertEquals(
            "kotlinx.coroutines.android.AndroidDispatcherFactory",
            Class.forName("kotlinx.coroutines.android.AndroidDispatcherFactory").name,
        )
    }
}
