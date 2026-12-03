package tf.tryptify.desktop.touch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.tryptify.desktop.touch.ContactPhase.Cancel
import tf.tryptify.desktop.touch.ContactPhase.Down
import tf.tryptify.desktop.touch.ContactPhase.Hover
import tf.tryptify.desktop.touch.ContactPhase.HoverExit
import tf.tryptify.desktop.touch.ContactPhase.Move
import tf.tryptify.desktop.touch.ContactPhase.Up

/** The rules in [TouchFrameTranslator]'s comment, one test each. */
class TouchFrameTranslatorTest {

    private val t = TouchFrameTranslator()
    private var time = 1000L

    private fun frame(vararg contacts: RawContact): List<SceneOp> = t.translate(RawFrame(time++, contacts.toList()))
    private fun c(id: Int, x: Float, y: Float, phase: ContactPhase, kind: ContactKind = ContactKind.Finger) =
        RawContact(id, x, y, phase, kind)

    private fun List<SceneOp>.types() = map { (it as? SceneOp.Pointers)?.type?.name ?: "CancelAll" }
    private fun SceneOp.pointers() = (this as SceneOp.Pointers).pointers

    @Test
    fun `a tap is a press and a release at the same place`() {
        val down = frame(c(7, 10f, 20f, Down))
        assertEquals(listOf("Press"), down.types())
        assertEquals(listOf(ScenePointer(1, 10f, 20f, true, ContactKind.Finger, 1f)), down[0].pointers())

        val up = frame(c(7, 10f, 20f, Up))
        assertEquals(listOf("Release"), up.types())
        // The lifted finger is still in the list, no longer pressed.
        assertEquals(listOf(ScenePointer(1, 10f, 20f, false, ContactKind.Finger, 1f)), up[0].pointers())
        assertFalse(t.isActive)
    }

    @Test
    fun `no scene pointer is ever the mouse's`() {
        val down = frame(c(0, 1f, 1f, Down))
        assertNotEquals(0L, down[0].pointers().single().id)
    }

    @Test
    fun `a finger that does not move sends nothing`() {
        frame(c(1, 5f, 5f, Down))
        assertEquals(emptyList<SceneOp>(), frame(c(1, 5f, 5f, Move)))
        assertEquals(listOf("Move"), frame(c(1, 6f, 5f, Move)).types())
    }

    @Test
    fun `two fingers moving are one event with both`() {
        frame(c(1, 0f, 0f, Down))
        frame(c(1, 0f, 0f, Move), c(2, 100f, 0f, Down))
        val ops = frame(c(1, 10f, 0f, Move), c(2, 90f, 0f, Move))
        assertEquals(listOf("Move"), ops.types())
        assertEquals(listOf(10f, 90f), ops[0].pointers().map { it.x })
        assertTrue(ops[0].pointers().all { it.pressed })
        assertEquals(2, t.pressedCount)
    }

    @Test
    fun `two fingers landing together are two presses, the second listing both`() {
        val ops = frame(c(1, 0f, 0f, Down), c(2, 50f, 0f, Down))
        assertEquals(listOf("Press", "Press"), ops.types())
        assertEquals(1, ops[0].pointers().size)
        assertEquals(2, ops[1].pointers().size)
    }

    @Test
    fun `a finger lifting as another lands is a release, then a press`() {
        frame(c(1, 0f, 0f, Down))
        val ops = frame(c(1, 0f, 0f, Up), c(2, 50f, 0f, Down))
        assertEquals(listOf("Release", "Press"), ops.types())
        // The press no longer lists the finger that left.
        assertEquals(1, ops[1].pointers().size)
        assertEquals(50f, ops[1].pointers().single().x)
    }

    @Test
    fun `a lifted finger's number, used again, is a new pointer`() {
        val first = frame(c(4, 0f, 0f, Down))[0].pointers().single().id
        frame(c(4, 0f, 0f, Up))
        val second = frame(c(4, 0f, 0f, Down))[0].pointers().single().id
        assertNotEquals(first, second)
    }

    @Test
    fun `a move for a finger never seen is its landing`() {
        val ops = frame(c(9, 30f, 40f, Move))
        assertEquals(listOf("Press"), ops.types())
        assertEquals(1, t.pressedCount)
    }

    @Test
    fun `a lift for a finger never seen is dropped`() {
        assertEquals(emptyList<SceneOp>(), frame(c(9, 30f, 40f, Up)))
    }

    @Test
    fun `a cancel is never a release`() {
        frame(c(1, 0f, 0f, Down))
        val ops = frame(c(1, 0f, 0f, Cancel))
        assertEquals(listOf("CancelAll"), ops.types())
        assertFalse(t.isActive)
        // And its late lift, if the system sends one, is nothing.
        assertEquals(emptyList<SceneOp>(), frame(c(1, 0f, 0f, Up)))
    }

    @Test
    fun `a palm cancelled beside a finger ends both, and the finger starts again`() {
        frame(c(1, 0f, 0f, Down))
        frame(c(1, 0f, 0f, Move), c(2, 200f, 200f, Down))
        val ops = frame(c(1, 0f, 5f, Move), c(2, 200f, 200f, Cancel))
        // Everything cancelled, then the finger pressed anew, under a new id.
        assertEquals(listOf("CancelAll", "Press"), ops.types())
        val again = ops[1].pointers().single()
        assertEquals(5f, again.y)
        assertTrue(again.id > 2)
        assertEquals(1, t.pressedCount)
    }

    @Test
    fun `reset cancels what is down and says nothing when nothing is`() {
        assertEquals(emptyList<SceneOp>(), t.reset())
        frame(c(1, 0f, 0f, Down))
        assertEquals(listOf<SceneOp>(SceneOp.CancelAll), t.reset())
        assertEquals(0, t.pressedCount)
    }

    @Test
    fun `a down for a finger already down is that finger`() {
        frame(c(1, 0f, 0f, Down))
        val ops = frame(c(1, 3f, 0f, Down))
        assertEquals(emptyList<String>(), ops.types().filter { it == "Press" })
        assertEquals(1, t.pressedCount)
    }

    @Test
    fun `a pen hovers, touches, lifts and leaves under one id`() {
        val enter = frame(c(3, 10f, 10f, Hover, ContactKind.Pen))
        assertEquals(listOf("Enter"), enter.types())
        val id = enter[0].pointers().single().id
        assertFalse(enter[0].pointers().single().pressed)
        assertEquals(0, t.pressedCount)

        assertEquals(listOf("Move"), frame(c(3, 12f, 10f, Hover, ContactKind.Pen)).types())

        val press = frame(c(3, 12f, 10f, Down, ContactKind.Pen))
        assertEquals(listOf("Press"), press.types())
        assertEquals(id, press[0].pointers().single().id)
        assertEquals(ContactKind.Pen, press[0].pointers().single().kind)

        val release = frame(c(3, 12f, 10f, Up, ContactKind.Pen))
        assertEquals(listOf("Release"), release.types())
        assertTrue(t.isActive) // still in range
        assertEquals(0, t.pressedCount)

        assertEquals(listOf("Exit"), frame(c(3, 12f, 10f, HoverExit, ContactKind.Pen)).types())
        assertFalse(t.isActive)
    }

    @Test
    fun `pressure follows the contact`() {
        frame(RawContact(1, 0f, 0f, Down, ContactKind.Pen, 0.25f))
        val ops = frame(RawContact(1, 1f, 0f, Move, ContactKind.Pen, 0.75f))
        assertEquals(0.75f, ops[0].pointers().single().pressure)
    }

    @Test
    fun `every press has its release over a long random session`() {
        // Whatever the system sends, the scene must never be left with a
        // pointer pressed that no later event lifts or cancels.
        val random = java.util.Random(20261203)
        val down = HashSet<Int>()
        val pressedInScene = HashSet<Long>()
        repeat(5000) {
            val contacts = ArrayList<RawContact>()
            for (id in 0 until 5) {
                val isDown = id in down
                val phase = when (random.nextInt(10)) {
                    0 -> if (isDown) Up else Down
                    1 -> if (isDown) Cancel else null
                    2 -> Up // sometimes a lift nobody asked for
                    in 3..7 -> if (isDown) Move else null
                    else -> null
                } ?: continue
                contacts += RawContact(id, random.nextInt(500).toFloat(), random.nextInt(500).toFloat(), phase)
                when (phase) {
                    Down -> down += id
                    Up, Cancel -> down -= id
                    else -> Unit
                }
            }
            // After a cancel the translator forgets everyone; fingers still
            // down return with their next move, as they do on a real screen.
            for (op in frame(*contacts.toTypedArray())) {
                when (op) {
                    SceneOp.CancelAll -> pressedInScene.clear()
                    is SceneOp.Pointers -> {
                        val now = op.pointers.filter { it.pressed }.map { it.id }.toSet()
                        when (op.type) {
                            SceneEventType.Press -> assertEquals("one press an event", 1, (now - pressedInScene).size)
                            SceneEventType.Release -> assertEquals("one release an event", 1, (pressedInScene - now).size)
                            else -> assertEquals("a move changes nobody's press", pressedInScene, now)
                        }
                        pressedInScene.clear(); pressedInScene += now
                    }
                }
            }
            assertEquals(pressedInScene.size, t.pressedCount)
        }
        // Lift everything: nothing is left pressed.
        frame(*down.map { RawContact(it, 0f, 0f, Up) }.toTypedArray()).forEach { op ->
            if (op is SceneOp.Pointers) { pressedInScene.clear(); pressedInScene += op.pointers.filter { it.pressed }.map { it.id } }
        }
        assertEquals(0, t.pressedCount)
        assertTrue(pressedInScene.isEmpty())
    }
}
