package tf.tryptify.desktop.touch

import androidx.compose.runtime.Composable
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.awt.ComposeWindow
import java.awt.GraphicsEnvironment
import javax.swing.SwingUtilities
import org.junit.Assume.assumeFalse

/**
 * A real Compose window with the touch layer's own injector on it, and
 * fingers to press it with. Everything below the native hook is the code the
 * app runs: the way to the scene, the queue, the translator, the scene's
 * own gesture handling.
 *
 * Needs a display. On a server run it under one: `xvfb-run -a ./gradlew
 * :desktop:test`.
 */
@OptIn(InternalComposeUiApi::class)
internal class TouchWindow(
    width: Int = 480,
    height: Int = 640,
    content: @Composable () -> Unit,
) : AutoCloseable {

    lateinit var window: ComposeWindow
        private set
    val access: ComposeSceneAccess
    val injector: TouchInjector
    private var time = System.currentTimeMillis()

    init {
        assumeFalse("no display: run under xvfb-run", GraphicsEnvironment.isHeadless())
        SwingUtilities.invokeAndWait {
            window = ComposeWindow()
            window.isUndecorated = true
            window.setSize(width, height)
            window.setLocation(0, 0)
            window.setContent { content() }
            window.isVisible = true
        }
        access = waitFor("the window's Compose surface") { onUi { ComposeSceneAccess.find(window) } }
        waitFor("the scene") { onUi { access.scene } }
        waitFor("a laid-out surface") { onUi { access.layer.canvas.width.takeIf { it > 0 } } }
        injector = TouchInjector(access)
        settle(300)
    }

    fun <T> onUi(block: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    /** Lets the event thread and the frame clock run for [millis]. */
    fun settle(millis: Long = 100) {
        Thread.sleep(millis)
        onUi { }
        time += millis
    }

    /** [evidence] is asked for only when the wait fails, and goes into the failure's message. */
    fun <T : Any> waitFor(
        what: String,
        timeoutMillis: Long = 5000,
        evidence: (() -> String)? = null,
        probe: () -> T?,
    ): T {
        val end = System.currentTimeMillis() + timeoutMillis
        while (true) {
            probe()?.let { return it }
            if (System.currentTimeMillis() > end) {
                val found = evidence?.let { runCatching(it).getOrElse { e -> "no evidence: $e" } }
                throw AssertionError("timed out waiting for $what" + if (found != null) "\n$found" else "")
            }
            Thread.sleep(20)
        }
    }

    fun until(what: String, timeoutMillis: Long = 5000, evidence: (() -> String)? = null, condition: () -> Boolean) {
        waitFor(what, timeoutMillis, evidence) { if (onUi(condition)) Unit else null }
    }

    /** One frame from the system, in the surface's pixels. */
    fun frame(vararg contacts: RawContact, stepMillis: Long = 8) {
        val (w, h) = onUi {
            val s = access.layer.contentScale
            (access.layer.canvas.width * s).toInt() to (access.layer.canvas.height * s).toInt()
        }
        injector.offer(SurfaceFrame(RawFrame(time, contacts.toList()), w, h))
        Thread.sleep(stepMillis)
        time += stepMillis
        onUi { }
    }

    fun down(id: Int, x: Float, y: Float, kind: ContactKind = ContactKind.Finger) =
        frame(RawContact(id, x, y, ContactPhase.Down, kind))

    fun move(id: Int, x: Float, y: Float, kind: ContactKind = ContactKind.Finger) =
        frame(RawContact(id, x, y, ContactPhase.Move, kind))

    fun up(id: Int, x: Float, y: Float, kind: ContactKind = ContactKind.Finger) =
        frame(RawContact(id, x, y, ContactPhase.Up, kind))

    fun cancel(id: Int, x: Float, y: Float) = frame(RawContact(id, x, y, ContactPhase.Cancel))

    fun tap(x: Float, y: Float, id: Int = 1) {
        down(id, x, y)
        frame(RawContact(id, x, y, ContactPhase.Move), stepMillis = 40)
        up(id, x, y)
    }

    /** A finger dragged in a straight line, [steps] frames [stepMillis] apart. */
    fun drag(
        fromX: Float, fromY: Float, toX: Float, toY: Float,
        steps: Int = 20, stepMillis: Long = 8, id: Int = 1, lift: Boolean = true,
    ) {
        down(id, fromX, fromY)
        for (i in 1..steps) {
            val f = i / steps.toFloat()
            frame(RawContact(id, fromX + (toX - fromX) * f, fromY + (toY - fromY) * f, ContactPhase.Move), stepMillis = stepMillis)
        }
        if (lift) up(id, toX, toY)
    }

    override fun close() {
        SwingUtilities.invokeAndWait { window.dispose() }
    }
}
