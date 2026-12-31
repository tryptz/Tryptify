package tf.monochrome.android.ui.discover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A picture of the glass globe is shown by its own size and camera, whatever became of the others. */
class PictureNotesTest {

    @Test
    fun `a picture that never arrives does not shift the ones after it`() {
        val notes = PictureNotes<String>()
        notes.add(10, "whole")
        notes.add(20, "80%")
        notes.add(30, "84%")
        // 10 was dropped on the way: by order, 20 would be shown as a whole one.
        assertEquals("80%", notes.take(20))
        assertEquals("84%", notes.take(30))
        assertEquals(0, notes.size)
    }

    @Test
    fun `only a picture's own stamp finds its note`() {
        val notes = PictureNotes<String>()
        notes.add(10, "a")
        notes.add(20, "b")
        assertNull(notes.take(15))
        assertEquals(1, notes.size)
        assertEquals("b", notes.takeLast())
        assertNull(notes.takeLast())
    }
}
