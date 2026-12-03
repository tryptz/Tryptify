package tf.tryptify.desktop.touch

/**
 * Turns the system's contacts into the events a Compose scene expects.
 *
 * The scene wants one event per change, each listing every pointer that is
 * on the screen: a Press when one goes down, a Release when one lifts (the
 * lifted pointer still in the list, no longer pressed), a Move otherwise.
 * The system reports a frame instead: all contacts at once, each with what
 * it did. This class keeps the list between frames and writes the events.
 *
 * What it guards against, each of which is a way touch goes wrong on a PC:
 *
 * - A cancelled contact (a palm, an edge swipe, the pointer taken away)
 *   must never be a tap. The scene can only cancel everything at once, so
 *   everything is cancelled, and a finger that is still down starts a new
 *   gesture with its next move.
 * - A contact first seen while already down (the hook came up under a
 *   finger, or its Down was lost) is pressed where it is, not ignored: an
 *   ignored one would be a finger the app never answers.
 * - A Move or Up for a contact nobody pressed is dropped, so the scene never
 *   gets a release without its press.
 * - Scene ids are never used twice and never 0, which is the mouse: the
 *   system gives a lifted finger's number to the next one, and a gesture
 *   detector still finishing with the old finger would take the new one
 *   for it.
 *
 * Not thread-safe: one translator per surface, called from one thread.
 */
class TouchFrameTranslator {

    private class Tracked(
        val sceneId: Long,
        val kind: ContactKind,
        var x: Float,
        var y: Float,
        var pressed: Boolean,
        var pressure: Float,
    )

    private val tracked = LinkedHashMap<Int, Tracked>()
    private var nextSceneId = FIRST_SCENE_ID

    /** How many contacts are on the screen (pressed, not hovering). */
    val pressedCount: Int get() = tracked.values.count { it.pressed }

    /** True while any contact is pressed or hovering. */
    val isActive: Boolean get() = tracked.isNotEmpty()

    fun translate(frame: RawFrame): List<SceneOp> {
        val ops = ArrayList<SceneOp>(2)
        val time = frame.timeMillis

        // 1. A cancel ends everything. Contacts that are still down come
        // back as new presses below, or with their next move. A cancel for
        // a contact nobody is tracking is not news: it must not end the
        // gesture of a finger that has nothing to do with it.
        if (frame.contacts.any { it.phase == ContactPhase.Cancel && tracked.containsKey(it.id) }) {
            ops += SceneOp.CancelAll
            tracked.clear()
        }

        // 2. Lifts, one event each, before anything else in the frame: a
        // finger that lifts as another lands is two gestures, and the scene
        // must see the first one end.
        for (c in frame.contacts) {
            if (c.phase != ContactPhase.Up) continue
            val t = tracked[c.id] ?: continue
            if (!t.pressed) continue
            t.x = c.x; t.y = c.y; t.pressure = c.pressure
            t.pressed = false
            ops += SceneOp.Pointers(SceneEventType.Release, snapshot(), time)
            // A pen stays in range after lifting and goes on as a hover,
            // under the same id; a finger is gone.
            if (t.kind == ContactKind.Finger) tracked.remove(c.id)
        }

        // 3. A hovering pen leaving.
        for (c in frame.contacts) {
            if (c.phase != ContactPhase.HoverExit) continue
            val t = tracked[c.id] ?: continue
            if (t.pressed) continue
            t.x = c.x; t.y = c.y
            ops += SceneOp.Pointers(SceneEventType.Exit, snapshot(), time)
            tracked.remove(c.id)
        }

        // 4. Landings, one event each. A Move for a contact we do not know
        // is a landing we missed.
        for (c in frame.contacts) {
            val lands = when (c.phase) {
                ContactPhase.Down -> true
                ContactPhase.Move -> tracked[c.id]?.pressed != true
                else -> false
            }
            if (!lands) continue
            val known = tracked[c.id]
            if (known != null && known.pressed) {
                // Down again without an Up in between: the same finger.
                known.x = c.x; known.y = c.y; known.pressure = c.pressure
                continue
            }
            val t = if (known != null && known.kind == c.kind) {
                // A hovering pen touching down keeps its id.
                known.also { it.x = c.x; it.y = c.y; it.pressure = c.pressure; it.pressed = true }
            } else {
                Tracked(nextSceneId++, c.kind, c.x, c.y, pressed = true, pressure = c.pressure)
                    .also { tracked[c.id] = it }
            }
            check(t.pressed)
            ops += SceneOp.Pointers(SceneEventType.Press, snapshot(), time)
        }

        // 5. Hovering: a pen in range, not touching.
        var hoverMoved = false
        for (c in frame.contacts) {
            if (c.phase != ContactPhase.Hover) continue
            val t = tracked[c.id]
            if (t == null) {
                tracked[c.id] = Tracked(nextSceneId++, c.kind, c.x, c.y, pressed = false, pressure = 0f)
                ops += SceneOp.Pointers(SceneEventType.Enter, snapshot(), time)
            } else if (!t.pressed && (t.x != c.x || t.y != c.y)) {
                t.x = c.x; t.y = c.y
                hoverMoved = true
            }
        }

        // 6. Everything that only moved, in one event.
        var moved = hoverMoved
        for (c in frame.contacts) {
            if (c.phase != ContactPhase.Move && c.phase != ContactPhase.Down) continue
            val t = tracked[c.id] ?: continue
            if (!t.pressed) continue
            if (t.x != c.x || t.y != c.y) {
                t.x = c.x; t.y = c.y
                moved = true
            }
            t.pressure = c.pressure
        }
        if (moved) ops += SceneOp.Pointers(SceneEventType.Move, snapshot(), time)

        return ops
    }

    /**
     * The surface is going away, or its input was taken (the window was
     * minimised, the hook removed): whatever is down ends as a cancel.
     */
    fun reset(): List<SceneOp> {
        if (tracked.isEmpty()) return emptyList()
        tracked.clear()
        return listOf(SceneOp.CancelAll)
    }

    private fun snapshot(): List<ScenePointer> =
        tracked.values.map { ScenePointer(it.sceneId, it.x, it.y, it.pressed, it.kind, it.pressure) }

    companion object {
        /** The mouse is pointer 0 in a Compose scene; touch starts above it. */
        const val FIRST_SCENE_ID = 1L
    }
}
