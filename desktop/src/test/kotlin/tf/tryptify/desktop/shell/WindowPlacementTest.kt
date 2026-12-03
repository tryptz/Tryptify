package tf.tryptify.desktop.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The window opens where it can be reached, on whatever screens there are today. */
class WindowPlacementTest {

    private val fullHd = DeskRect(0, 0, 1920, 1040)
    private val second = DeskRect(1920, 0, 2560, 1400)

    @Test
    fun `the first time it is 1280 by 720, centred`() {
        val start = WindowPlacementRules.start(null, listOf(fullHd))
        assertNull(start.bounds)
        assertEquals(1280, start.width)
        assertEquals(720, start.height)
        assertFalse(start.maximized)
        // 16:9.
        assertEquals(16 * start.height, 9 * start.width)
    }

    @Test
    fun `on a screen smaller than that it is the screen's size`() {
        // 1366x768 at 150 %: 911x472 usable.
        val start = WindowPlacementRules.start(null, listOf(DeskRect(0, 0, 911, 472)))
        assertEquals(911, start.width)
        assertEquals(472, start.height)
    }

    @Test
    fun `it comes back where it was left`() {
        val saved = SavedPlacement(DeskRect(200, 100, 1400, 800), maximized = false)
        val start = WindowPlacementRules.start(saved, listOf(fullHd))
        assertEquals(DeskRect(200, 100, 1400, 800), start.bounds)
        assertEquals(1400, start.width)
        assertEquals(800, start.height)
    }

    @Test
    fun `maximised is remembered, with the size to come back to`() {
        val saved = SavedPlacement(DeskRect(200, 100, 1400, 800), maximized = true)
        val start = WindowPlacementRules.start(saved, listOf(fullHd))
        assertTrue(start.maximized)
        assertEquals(DeskRect(200, 100, 1400, 800), start.bounds)
    }

    @Test
    fun `a window left on a monitor that is gone opens on the main one`() {
        val saved = SavedPlacement(DeskRect(2400, 200, 1300, 800), maximized = false)
        assertNotNull(WindowPlacementRules.start(saved, listOf(fullHd, second)).bounds)
        val start = WindowPlacementRules.start(saved, listOf(fullHd))
        assertNull("it would open off every screen", start.bounds)
        assertEquals(1280, start.width)
        assertEquals(720, start.height)
    }

    @Test
    fun `a window whose title bar is off the screen is not put back there`() {
        // Above the top edge: nothing to drag it by.
        val above = SavedPlacement(DeskRect(100, -400, 1280, 720), maximized = false)
        assertNull(WindowPlacementRules.start(above, listOf(fullHd)).bounds)
        // Only a sliver of the title bar still on the screen's right edge.
        val sliver = SavedPlacement(DeskRect(1900, 100, 1280, 720), maximized = false)
        assertNull(WindowPlacementRules.start(sliver, listOf(fullHd)).bounds)
        // Hanging off the right with plenty of title bar left is fine.
        val hanging = SavedPlacement(DeskRect(1500, 100, 1280, 720), maximized = false)
        assertNotNull(WindowPlacementRules.start(hanging, listOf(fullHd)).bounds)
    }

    @Test
    fun `it is never larger than the screen it is on`() {
        // Saved on a 4K screen, opened after the resolution went down.
        val saved = SavedPlacement(DeskRect(0, 0, 3000, 1800), maximized = false)
        val start = WindowPlacementRules.start(saved, listOf(fullHd))
        assertEquals(1920, start.width)
        assertEquals(1040, start.height)
    }

    @Test
    fun `nonsense in the file is not a window`() {
        val tiny = SavedPlacement(DeskRect(100, 100, 3, 2), maximized = false)
        assertNull(WindowPlacementRules.start(tiny, listOf(fullHd)).bounds)
        assertNull(WindowPlacementRules.decode(null))
        assertNull(WindowPlacementRules.decode(""))
        assertNull(WindowPlacementRules.decode("1,2,3"))
        assertNull(WindowPlacementRules.decode("a,b,c,d,e"))
        assertNull(WindowPlacementRules.decode("1,2,3,4,5,6"))
    }

    @Test
    fun `what is written is what is read`() {
        for (p in listOf(
            SavedPlacement(DeskRect(200, 100, 1400, 800), maximized = false),
            SavedPlacement(DeskRect(-1920, -40, 1280, 720), maximized = true),
        )) {
            assertEquals(p, WindowPlacementRules.decode(WindowPlacementRules.encode(p)))
        }
    }

    @Test
    fun `no screens at all still gives a window`() {
        val start = WindowPlacementRules.start(SavedPlacement(DeskRect(0, 0, 1400, 800), false), emptyList())
        assertNull(start.bounds)
        assertEquals(1280, start.width)
    }

    @Test
    fun `the smallest window is never larger than the smallest screen`() {
        assertEquals(420 to 560, WindowPlacementRules.minimum(listOf(fullHd)))
        assertEquals(420 to 560, WindowPlacementRules.minimum(emptyList()))
        // Under 560 of height there, the player bar would be off the screen.
        assertEquals(420 to 472, WindowPlacementRules.minimum(listOf(DeskRect(0, 0, 911, 472))))
        assertEquals(400 to 560, WindowPlacementRules.minimum(listOf(fullHd, DeskRect(1920, 0, 400, 900))))
        // And a window that small, saved there, is a window.
        val saved = SavedPlacement(DeskRect(0, 0, 911, 472), maximized = false)
        assertNotNull(WindowPlacementRules.start(saved, listOf(DeskRect(0, 0, 911, 472))).bounds)
    }
}
