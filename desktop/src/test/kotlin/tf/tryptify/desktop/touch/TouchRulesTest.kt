package tf.tryptify.desktop.touch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.tryptify.desktop.touch.TouchKeyboard.Action

/** The small decisions of the touch layer that need no window. */
class TouchRulesTest {

    @Test
    fun `the touch keyboard comes for a finger in a text field and for nothing else`() {
        // A tap into a field: show.
        assertEquals(Action.Show, TouchKeyboard.decide(textInputActive = true, touched = true, shownByUs = false))
        assertEquals(Action.Show, TouchKeyboard.decide(textInputActive = true, touched = true, shownByUs = true))
        // A field that has the keyboard without a touch (a mouse click, Ctrl+F): leave it.
        assertEquals(Action.Nothing, TouchKeyboard.decide(textInputActive = true, touched = false, shownByUs = false))
        // A tap anywhere else, nothing shown: nothing.
        assertEquals(Action.Nothing, TouchKeyboard.decide(textInputActive = false, touched = true, shownByUs = false))
        assertEquals(Action.Nothing, TouchKeyboard.decide(textInputActive = false, touched = false, shownByUs = false))
    }

    @Test
    fun `it goes away only if the app brought it up`() {
        assertEquals(Action.Hide, TouchKeyboard.decide(textInputActive = false, touched = false, shownByUs = true))
        assertEquals(Action.Hide, TouchKeyboard.decide(textInputActive = false, touched = true, shownByUs = true))
        // Still in the field it was shown for: it stays.
        assertEquals(Action.Nothing, TouchKeyboard.decide(textInputActive = true, touched = false, shownByUs = true))
    }

    @Test
    fun `a frame from the library is read contact by contact`() {
        val frame = WinTouchNative.decode(
            intArrayOf(
                7, 100, 200, 0, 0, 1024, // a finger lands
                8, 300, 400, 1, 1, 512, // a pen moves, half pressed
                9, 5, 6, 4, 2, 0, // an eraser hovers
            ),
            timeMillis = 42L,
        )
        assertEquals(42L, frame.timeMillis)
        assertEquals(
            listOf(
                RawContact(7, 100f, 200f, ContactPhase.Down, ContactKind.Finger, 1f),
                RawContact(8, 300f, 400f, ContactPhase.Move, ContactKind.Pen, 0.5f),
                RawContact(9, 5f, 6f, ContactPhase.Hover, ContactKind.Eraser, 0f),
            ),
            frame.contacts,
        )
    }

    @Test
    fun `a contact the app cannot read is left out, not guessed`() {
        val frame = WinTouchNative.decode(intArrayOf(1, 10, 10, 99, 0, 1024, 2, 20, 20, 2, 0, 0), 0L)
        assertEquals(listOf(RawContact(2, 20f, 20f, ContactPhase.Up, ContactKind.Finger, 0f)), frame.contacts)
        // Half a contact at the end of the array is not a contact.
        assertEquals(1, WinTouchNative.decode(intArrayOf(1, 10, 10, 0, 0, 1024, 2, 20), 0L).contacts.size)
        assertTrue(WinTouchNative.decode(IntArray(0), 0L).contacts.isEmpty())
        // Pressure outside 0..1024 is clamped.
        assertEquals(1f, WinTouchNative.decode(intArrayOf(1, 0, 0, 0, 0, 5000), 0L).contacts.single().pressure, 0f)
    }

    @Test
    fun `every phase and kind the library sends has a name here`() {
        assertEquals(
            listOf(ContactPhase.Down, ContactPhase.Move, ContactPhase.Up, ContactPhase.Cancel, ContactPhase.Hover, ContactPhase.HoverExit),
            (0..5).map { WinTouchNative.phaseOf(it) },
        )
        assertEquals(null, WinTouchNative.phaseOf(6))
        assertEquals(listOf(ContactKind.Finger, ContactKind.Pen, ContactKind.Eraser), (0..2).map { WinTouchNative.kindOf(it) })
    }

    @Test
    fun `a cancel for a contact nobody saw ends nothing`() {
        // Windows cancels a palm it never reported as down. The finger that
        // is scrolling must go on scrolling.
        val t = TouchFrameTranslator()
        t.translate(RawFrame(1, listOf(RawContact(1, 10f, 10f, ContactPhase.Down))))
        val ops = t.translate(
            RawFrame(2, listOf(RawContact(1, 12f, 30f, ContactPhase.Move), RawContact(9, 200f, 200f, ContactPhase.Cancel))),
        )
        assertFalse("the scrolling finger was cancelled", ops.any { it == SceneOp.CancelAll })
        assertEquals(1, t.pressedCount)
        assertTrue(t.isActive)
    }

    @Test
    fun `on anything but Windows touch stands down and says so`() {
        if (NativeLibraries.isWindows) return
        assertEquals(WinTouch.Status.NotWindows, WinTouch.start())
        assertEquals(0, WinTouch.hookedCount)
        assertTrue(NativeLibraries.loadTouch().isFailure)
        // The library is looked for under Windows' folder only: no other system has one.
        assertTrue(NativeLibraries.platformDir.endsWith("-x64") || NativeLibraries.platformDir.endsWith("-arm64"))
    }
}
