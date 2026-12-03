package tf.tryptify.desktop.touch

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import java.awt.EventQueue
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/**
 * A frame as it comes off the surface: contacts in the surface's own pixels,
 * and the surface's size in those pixels at that moment.
 */
class SurfaceFrame(
    val frame: RawFrame,
    val surfaceWidthPx: Int,
    val surfaceHeightPx: Int,
)

/**
 * Feeds one Compose surface with touch.
 *
 * Frames arrive on whatever thread the system reads input on ([offer]); the
 * scene is only ever touched on AWT's event thread. Between the two is a
 * queue, and when the event thread falls behind, frames in which fingers
 * only moved are folded into the newest one: a list that is slow to draw
 * then skips positions instead of trailing further and further behind the
 * finger. Presses, lifts and cancels are never folded.
 */
@OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
internal class TouchInjector(private val access: ComposeSceneAccess) {

    private val translator = TouchFrameTranslator()
    private val queue = ConcurrentLinkedQueue<SurfaceFrame>()
    private val drainPosted = AtomicBoolean(false)

    /** What was last seen, for the diagnostics and the self-test. */
    val stats = TouchStats()

    /**
     * Called on the event thread after the last finger of a gesture has
     * lifted and the scene has been told. The touch keyboard asks then
     * whether the tap landed in a text field.
     */
    var onAllLifted: (() -> Unit)? = null

    /** When the scene last heard from a finger or pen, in [System.currentTimeMillis]. */
    @Volatile
    var lastTouchMillis: Long = 0L
        private set

    /** Contacts on the screen as the scene knows them. Event thread only. */
    val pressedCount: Int get() = translator.pressedCount

    /** Any thread. */
    fun offer(frame: SurfaceFrame) {
        queue.add(frame)
        if (drainPosted.compareAndSet(false, true)) EventQueue.invokeLater(::drain)
    }

    /** Any thread: whatever is down ends without counting as a tap. */
    fun cancelAll() {
        queue.clear()
        EventQueue.invokeLater {
            apply(translator.reset(), 1f, 1f, 0f, 0f)
        }
    }

    private fun drain() {
        drainPosted.set(false)
        check(SwingUtilities.isEventDispatchThread())
        var pending: SurfaceFrame? = null
        while (true) {
            val next = queue.poll()
            if (next == null) {
                pending?.let(::dispatch)
                return
            }
            if (pending != null) {
                if (pending.frame.isMoveOnly() && next.frame.isMoveOnly() &&
                    pending.frame.sameContactsAs(next.frame)
                ) {
                    stats.coalescedFrames++
                } else {
                    dispatch(pending)
                }
            }
            pending = next
        }
    }

    private fun dispatch(surfaceFrame: SurfaceFrame) {
        val layer = access.layer
        val canvas = layer.canvas
        // Surface pixels to scene pixels. On a process Windows scales for
        // (not per-monitor aware) the surface's pixels are not the scene's;
        // the ratio of the two sizes puts that right without asking which
        // kind of process this is.
        val scale = layer.contentScale
        val sceneW = canvas.width * scale
        val sceneH = canvas.height * scale
        val kx = if (surfaceFrame.surfaceWidthPx > 0 && sceneW > 0f) sceneW / surfaceFrame.surfaceWidthPx else 1f
        val ky = if (surfaceFrame.surfaceHeightPx > 0 && sceneH > 0f) sceneH / surfaceFrame.surfaceHeightPx else 1f
        val origin = access.sceneBoundsInPx?.topLeft ?: Offset.Zero

        val wasPressed = translator.pressedCount
        val wasActive = translator.isActive
        val ops = translator.translate(surfaceFrame.frame)
        if (!wasActive && ops.any { it is SceneOp.Pointers }) mouseLeaves()
        apply(ops, kx, ky, origin.x, origin.y)
        if (ops.isNotEmpty()) lastTouchMillis = System.currentTimeMillis()
        if (wasPressed > 0 && translator.pressedCount == 0 && ops.none { it == SceneOp.CancelAll }) {
            onAllLifted?.invoke()
        }
    }

    /**
     * The mouse leaves the scene as the first finger or pen arrives.
     *
     * A PC's mouse pointer rests somewhere, usually over the window. To the
     * scene it is a pointer hovering there, and the scene hands a list the
     * finger's press together with that hovering mouse. A scroll, a pinch
     * and a pager only start from an event in which every pointer went
     * down, so over a resting mouse a finger scrolled nothing: found on
     * Windows, where a tap still worked (it landed on another control than
     * the one the mouse was over) and every drag did not. Windows itself
     * hides the mouse pointer while a finger is on the screen; this tells
     * the scene the same. The mouse's next real move brings it back.
     */
    private fun mouseLeaves() {
        val scene = access.scene ?: return
        scene.sendPointerEvent(
            eventType = PointerEventType.Exit,
            position = Offset(-1f, -1f),
            type = PointerType.Mouse,
        )
    }

    private fun apply(ops: List<SceneOp>, kx: Float, ky: Float, originX: Float, originY: Float) {
        if (ops.isEmpty()) return
        val scene = access.scene ?: return
        for (op in ops) {
            when (op) {
                SceneOp.CancelAll -> {
                    stats.cancels++
                    scene.cancelPointerInput()
                }
                is SceneOp.Pointers -> {
                    if (op.type == SceneEventType.Press) {
                        stats.presses++
                        // A mouse press gives the surface the keyboard; a
                        // finger must too, or typing after tapping a text
                        // field goes nowhere.
                        access.focusTarget?.let { if (!it.isFocusOwner) it.requestFocusInWindow() }
                    }
                    if (op.type == SceneEventType.Release) stats.releases++
                    if (op.type == SceneEventType.Move) stats.moves++
                    stats.maxPointers = maxOf(stats.maxPointers, op.pointers.count { it.pressed })
                    scene.sendPointerEvent(
                        eventType = when (op.type) {
                            SceneEventType.Press -> PointerEventType.Press
                            SceneEventType.Move -> PointerEventType.Move
                            SceneEventType.Release -> PointerEventType.Release
                            SceneEventType.Enter -> PointerEventType.Enter
                            SceneEventType.Exit -> PointerEventType.Exit
                        },
                        pointers = op.pointers.map {
                            ComposeScenePointer(
                                id = PointerId(it.id),
                                position = Offset(it.x * kx - originX, it.y * ky - originY),
                                pressed = it.pressed,
                                type = when (it.kind) {
                                    ContactKind.Finger -> PointerType.Touch
                                    ContactKind.Pen -> PointerType.Stylus
                                    ContactKind.Eraser -> PointerType.Eraser
                                },
                                pressure = it.pressure,
                            )
                        },
                        timeMillis = op.timeMillis,
                    )
                }
            }
        }
    }
}

/** Counters, read by the self-test and the diagnostics. Event thread only. */
class TouchStats {
    var presses = 0
    var releases = 0
    var moves = 0
    var cancels = 0
    var coalescedFrames = 0
    var maxPointers = 0
    override fun toString() =
        "presses=$presses releases=$releases moves=$moves cancels=$cancels coalesced=$coalescedFrames maxPointers=$maxPointers"
}

private fun RawFrame.isMoveOnly() = contacts.all { it.phase == ContactPhase.Move || it.phase == ContactPhase.Hover }

private fun RawFrame.sameContactsAs(other: RawFrame): Boolean {
    if (contacts.size != other.contacts.size) return false
    for (i in contacts.indices) if (contacts[i].id != other.contacts[i].id) return false
    return true
}
