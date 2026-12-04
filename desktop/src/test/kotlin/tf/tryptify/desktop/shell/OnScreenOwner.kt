package tf.tryptify.desktop.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/**
 * What a window gives everything in it and a bare test scene does not.
 *
 * An owner that says the screen is in front: the phone's lyric view
 * collects the place in the song by it, and with none an
 * `ImageComposeScene` lost its whole composition to "CompositionLocal
 * LocalLifecycleOwner not present" and went on drawing its first frame for
 * ever, with no test failing.
 *
 * And a main thread that is the one drawing it. In the app the window is
 * drawn on Swing's event thread and `Dispatchers.Main` is that thread. A
 * test draws its scene on its own thread, so whatever asked for the main
 * one (androidx.lifecycle's collectors do) went to the event thread and
 * drove the scene from there, while the test drew it from here: two
 * threads in one composition. On 2026-12-04 that was a deadlock in a
 * picture test (the frame clock's lock against the scene dispatcher's,
 * found with a thread dump of a suite that never ended) and a page that
 * did not hear its player in another. So while a test's scene is up, the
 * main dispatcher is the thread that asks.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun OnScreen(content: @Composable () -> Unit) {
    val owner = remember {
        // Before anything below is composed and asks for it.
        Dispatchers.setMain(Dispatchers.Unconfined)
        object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this).also { it.currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
    }
    DisposableEffect(Unit) { onDispose { Dispatchers.resetMain() } }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}

/**
 * The thread a bare test scene (`ImageComposeScene`) lives on: the one that
 * made it, and no other.
 *
 * Such a scene's own default is to run its coroutines on whatever thread
 * wakes them. A change to any state is announced by Compose on Swing's
 * event thread, and an effect waiting on that state (`snapshotFlow`) then
 * went on from there: an animation of the scene running on the event thread
 * while the test drew the scene from its own. On 2026-12-04 that was a
 * deadlock in a picture of the lyrics' settings, whose god rays wait on
 * state that way, and the full suite never ended. A window has no such
 * trouble: its scene is on the event thread to begin with.
 *
 * On the scene's own thread this changes nothing (work goes on at once, as
 * before); woken from another thread, the work waits for the scene's next
 * frame, which is drawn here.
 */
internal class SceneThread : CoroutineDispatcher() {
    private val owner = Thread.currentThread()
    private val waiting = ConcurrentLinkedQueue<Runnable>()

    override fun isDispatchNeeded(context: CoroutineContext): Boolean = Thread.currentThread() !== owner

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        // Only ever from another thread. The scene runs what it was asked at its next frame, and what
        // waits here then finds it done; it is kept so that nothing asked of the scene is dropped.
        waiting.add(block)
    }

    /** What other threads asked of the scene since, run here: for a test that waits without drawing. */
    fun catchUp() {
        check(Thread.currentThread() === owner) { "a scene is caught up on its own thread" }
        while (true) (waiting.poll() ?: return).run()
    }
}
