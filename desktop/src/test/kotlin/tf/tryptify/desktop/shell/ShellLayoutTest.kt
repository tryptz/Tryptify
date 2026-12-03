package tf.tryptify.desktop.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The window's size decides the layout, and nothing else does. */
class ShellLayoutTest {

    @Test
    fun `a 16 to 9 window is the wide layout, not the phone's stretched`() {
        // 1280x720: the default window, and a 1920x1080 laptop at Windows' 150 %.
        val hd = ShellLayout.forWindow(1280f, 720f)
        assertEquals(WindowClass.Expanded, hd.windowClass)
        assertEquals(NavigationStyle.Sidebar, hd.navigation)
        assertEquals(PlayerBarStyle.Full, hd.playerBar)
        assertFalse(hd.short)

        val fullHd = ShellLayout.forWindow(1920f, 1080f)
        assertEquals(NavigationStyle.Sidebar, fullHd.navigation)
        assertEquals(PlayerBarStyle.Full, fullHd.playerBar)
        assertTrue(fullHd.sidePanelFits)
    }

    @Test
    fun `the three widths meet exactly at their boundaries`() {
        assertEquals(WindowClass.Compact, ShellLayout.forWindow(719.9f, 800f).windowClass)
        assertEquals(WindowClass.Medium, ShellLayout.forWindow(720f, 800f).windowClass)
        assertEquals(WindowClass.Medium, ShellLayout.forWindow(1119.9f, 800f).windowClass)
        assertEquals(WindowClass.Expanded, ShellLayout.forWindow(1120f, 800f).windowClass)
    }

    @Test
    fun `a narrow window is the phone's layout`() {
        val phone = ShellLayout.forWindow(420f, 800f)
        assertEquals(NavigationStyle.BottomBar, phone.navigation)
        assertEquals(PlayerBarStyle.Mini, phone.playerBar)
        assertEquals(0, phone.navigationWidthDp)
        assertEquals(66, phone.playerBarHeightDp)
        assertFalse(phone.sidePanelFits)
    }

    @Test
    fun `a window snapped to half a full HD screen keeps a rail`() {
        // Win+Left on 1920x1080 at 100 %: 960 wide.
        val half = ShellLayout.forWindow(960f, 1040f)
        assertEquals(NavigationStyle.Rail, half.navigation)
        assertEquals(PlayerBarStyle.Full, half.playerBar)
        assertEquals(ShellLayout.RAIL_WIDTH_DP, half.navigationWidthDp)
    }

    @Test
    fun `a low window gives its height to the page`() {
        // A 1366x768 laptop at 150 %, maximised: 911x472 under the taskbar.
        val small = ShellLayout.forWindow(911f, 472f)
        assertTrue(small.short)
        assertEquals(NavigationStyle.Rail, small.navigation)
        assertEquals(PlayerBarStyle.Mini, small.playerBar)

        // Wide and low: still no sidebar heading and no tall bar.
        val wideLow = ShellLayout.forWindow(1600f, 500f)
        assertTrue(wideLow.short)
        assertEquals(NavigationStyle.Rail, wideLow.navigation)
        assertEquals(PlayerBarStyle.Mini, wideLow.playerBar)

        assertFalse(ShellLayout.forWindow(1600f, 520f).short)
    }

    @Test
    fun `the panel sits beside the page only where the page keeps its width`() {
        // The sidebar, the panel and a page of 720.
        val fits = (ShellLayout.SIDEBAR_WIDTH_DP + ShellLayout.SIDE_PANEL_WIDTH_DP + ShellLayout.PAGE_MIN_BESIDE_PANEL_DP).toFloat()
        assertEquals(1324f, fits, 0f)
        assertFalse(ShellLayout.forWindow(fits - 1f, 800f).sidePanelFits)
        assertTrue(ShellLayout.forWindow(fits, 800f).sidePanelFits)
        // The default 1280x720 window: the panel covers the page instead.
        assertFalse(ShellLayout.forWindow(1280f, 720f).sidePanelFits)
    }

    @Test
    fun `the page's width is what the navigation and an open panel leave`() {
        val wide = ShellLayout.forWindow(1920f, 1080f)
        assertEquals(1920f - ShellLayout.SIDEBAR_WIDTH_DP, wide.pageWidthDp(1920f, panelOpen = false), 0.01f)
        assertEquals(1920f - ShellLayout.SIDEBAR_WIDTH_DP - 360f, wide.pageWidthDp(1920f, panelOpen = true), 0.01f)
        // Where the panel covers the page it takes no width from it.
        val hd = ShellLayout.forWindow(1280f, 720f)
        assertEquals(1280f - ShellLayout.SIDEBAR_WIDTH_DP, hd.pageWidthDp(1280f, panelOpen = true), 0.01f)
        assertEquals(0f, hd.pageWidthDp(100f, panelOpen = false), 0.01f)
    }

    @Test
    fun `a grid has as many columns as fit, and never fewer than two`() {
        val wide = ShellLayout.forWindow(1920f, 1080f)
        // Cells of at least 180 with 16 between: 5 need 964, 6 need 1160.
        assertEquals(5, wide.gridColumns(964f))
        assertEquals(5, wide.gridColumns(1159f))
        assertEquals(6, wide.gridColumns(1160f))
        assertEquals(2, wide.gridColumns(100f))
        assertEquals(1, wide.gridColumns(100f, min = 1))
        // A phone-wide window: two columns of 148.
        assertEquals(2, ShellLayout.forWindow(420f, 800f).gridColumns(388f))
    }

    @Test
    fun `text never runs the width of a monitor`() {
        for ((w, h) in listOf(420f to 800f, 960f to 720f, 1280f to 720f, 2560f to 1440f, 3840f to 2160f)) {
            val layout = ShellLayout.forWindow(w, h)
            assertTrue("$w x $h reads ${layout.readingWidthDp} wide", layout.readingWidthDp in 600..900)
        }
    }

    @Test
    fun `every size from a phone to 4K gives a layout whose parts fit`() {
        var w = 300f
        while (w <= 3840f) {
            var h = 300f
            while (h <= 2160f) {
                val layout = ShellLayout.forWindow(w, h)
                assertTrue("$w x $h: navigation wider than the window", layout.navigationWidthDp < w)
                assertTrue("$w x $h: no room above the player", layout.playerBarHeightDp < h)
                if (layout.sidePanelFits) {
                    assertTrue(
                        "$w x $h: the panel squeezes the page",
                        layout.pageWidthDp(w, panelOpen = true) >= ShellLayout.PAGE_MIN_BESIDE_PANEL_DP,
                    )
                }
                h += 37f
            }
            w += 41f
        }
    }
}
