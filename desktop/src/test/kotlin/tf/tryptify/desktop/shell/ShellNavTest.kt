package tf.tryptify.desktop.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Back and Forward, as a browser has them. */
class ShellNavTest {

    @Test
    fun `it starts at Home with nowhere to go back to`() {
        val nav = ShellNav()
        assertEquals(Section.Home, nav.current)
        assertFalse(nav.canGoBack)
        assertFalse(nav.canGoForward)
        assertFalse(nav.back())
        assertFalse(nav.forward())
        assertEquals(Section.Home, nav.current)
    }

    @Test
    fun `back and forward walk the way taken`() {
        val nav = ShellNav()
        nav.go(Section.Library)
        nav.go(Section.Settings)
        assertTrue(nav.canGoBack)
        assertTrue(nav.back())
        assertEquals(Section.Library, nav.current)
        assertTrue(nav.canGoForward)
        assertTrue(nav.back())
        assertEquals(Section.Home, nav.current)
        assertFalse(nav.canGoBack)
        assertTrue(nav.forward())
        assertTrue(nav.forward())
        assertEquals(Section.Settings, nav.current)
        assertFalse(nav.canGoForward)
    }

    @Test
    fun `going somewhere new forgets the way forward`() {
        val nav = ShellNav()
        nav.go(Section.Library)
        nav.back()
        nav.go(Section.Radio)
        assertFalse(nav.canGoForward)
        assertTrue(nav.back())
        assertEquals(Section.Home, nav.current)
    }

    @Test
    fun `going where it already is is not history`() {
        val nav = ShellNav()
        nav.go(Section.Home)
        assertFalse(nav.canGoBack)
        nav.go(Section.Search)
        nav.go(Section.Search)
        nav.go(Section.Search)
        assertTrue(nav.back())
        assertFalse(nav.canGoBack)
    }

    @Test
    fun `history does not grow for ever`() {
        val nav = ShellNav()
        repeat(500) { nav.go(if (it % 2 == 0) Section.Library else Section.Radio) }
        var steps = 0
        while (nav.back()) steps++
        assertEquals(50, steps)
    }

    @Test
    fun `the numbered sections are the phone's tabs in the phone's order`() {
        assertEquals(listOf(Section.Home, Section.Discover, Section.Radio, Section.Library), Section.numbered)
        assertEquals(
            listOf("tab_home", "tab_discover", "tab_radio", "tab_library", "tab_search"),
            Section.entries.filter { it.primary }.map { it.labelKey },
        )
    }
}
