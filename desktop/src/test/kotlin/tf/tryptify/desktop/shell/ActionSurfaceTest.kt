package tf.tryptify.desktop.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test
import tf.tryptify.desktop.touch.TouchWindow

/** Every row of the table in [ActionSurface]'s comment. */
@OptIn(ExperimentalTestApi::class)
class ActionSurfaceTest {

    private class Seen {
        var activated = 0
        var selected = 0
        var menuPicked = 0
        var menusBuilt = 0
        override fun toString() = "activated=$activated selected=$selected menuPicked=$menuPicked"
    }

    private fun ComposeUiTest.row(
        seen: Seen,
        selectable: Boolean = true,
        withMenu: Boolean = true,
        enabled: Boolean = true,
    ) {
        val input = ShellInput { false }
        setContent {
            ShellInputHost(input, Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    ActionSurface(
                        onActivate = { seen.activated++ },
                        onSelect = if (selectable) ({ seen.selected++ }) else null,
                        menu = if (withMenu) ({
                            seen.menusBuilt++
                            listOf(MenuEntry("Play next") { seen.menuPicked++ }, MenuEntry("Not now", enabled = false) { })
                        }) else null,
                        enabled = enabled,
                        modifier = Modifier.size(300.dp, 64.dp).testTag("row"),
                    ) { Text("A song") }
                }
            }
        }
    }

    @Test
    fun `a mouse click selects, it does not play`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performMouseInput { click() }
        waitForIdle()
        assertEquals("activated=0 selected=1 menuPicked=0", seen.toString())
    }

    @Test
    fun `a mouse double click plays`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performMouseInput { doubleClick() }
        waitForIdle()
        assertEquals("activated=1 selected=1 menuPicked=0", seen.toString())
    }

    @Test
    fun `two slow clicks are two selections, not a double click`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        // By the pointer's own clock, which is what tells a double click from two.
        onNodeWithTag("row").performMouseInput {
            click()
            advanceEventTime(650)
            click()
        }
        waitForIdle()
        assertEquals("activated=0 selected=2 menuPicked=0", seen.toString())
    }

    @Test
    fun `where nothing can be selected a mouse click acts at once`() = runComposeUiTest {
        val seen = Seen()
        row(seen, selectable = false)
        onNodeWithTag("row").performMouseInput { click() }
        waitForIdle()
        assertEquals("activated=1 selected=0 menuPicked=0", seen.toString())
    }

    @Test
    fun `the right button opens the menu and does nothing else`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performMouseInput { rightClick() }
        waitForIdle()
        onNodeWithText("Play next").assertExists()
        assertEquals("activated=0 selected=0 menuPicked=0", seen.toString())
        onNodeWithText("Play next").performClick()
        waitForIdle()
        assertEquals("activated=0 selected=0 menuPicked=1", seen.toString())
        onNodeWithText("Play next").assertDoesNotExist()
    }

    @Test
    fun `the menu waits for the right button to be let go, and comes only over the row`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performMouseInput {
            moveTo(center)
            press(MouseButton.Secondary)
        }
        waitForIdle()
        onNodeWithText("Play next").assertDoesNotExist()
        onNodeWithTag("row").performMouseInput { release(MouseButton.Secondary) }
        waitForIdle()
        onNodeWithText("Play next").assertExists()
        onNodeWithText("Play next").performClick()
        waitForIdle()

        // Pressed on the row, dragged off it, let go: changed their mind.
        onNodeWithTag("row").performMouseInput {
            moveTo(center)
            press(MouseButton.Secondary)
            moveTo(Offset(center.x, 400f))
            release(MouseButton.Secondary)
        }
        waitForIdle()
        onNodeWithText("Play next").assertDoesNotExist()
        assertEquals("activated=0 selected=0 menuPicked=1", seen.toString())
    }

    @Test
    fun `a finger that moves is scrolling, not holding`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performTouchInput {
            down(center)
            moveBy(Offset(0f, 40f), delayMillis = 100)
            advanceEventTime(900)
            up()
        }
        waitForIdle()
        onNodeWithText("Play next").assertDoesNotExist()
    }

    @Test
    fun `two fingers on a row are not a hold`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performTouchInput {
            down(0, center)
            down(1, center + Offset(60f, 0f))
            advanceEventTime(900)
            up(0)
            up(1)
        }
        waitForIdle()
        onNodeWithText("Play next").assertDoesNotExist()
    }

    @Test
    fun `a row with no menu ignores the right button`() = runComposeUiTest {
        val seen = Seen()
        row(seen, withMenu = false)
        onNodeWithTag("row").performMouseInput { rightClick() }
        waitForIdle()
        assertEquals("activated=0 selected=0 menuPicked=0", seen.toString())
    }

    @Test
    fun `a mouse button held is still a click when it is let go`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performMouseInput {
            moveTo(center)
            press(MouseButton.Primary)
            advanceEventTime(900)
            release(MouseButton.Primary)
        }
        waitForIdle()
        // No menu: holding is a finger's way to it, a mouse has a button for it.
        onNodeWithText("Play next").assertDoesNotExist()
        assertEquals("activated=0 selected=1 menuPicked=0", seen.toString())
    }

    @Test
    fun `a tap plays, whether or not the row can be selected`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performTouchInput { click() }
        waitForIdle()
        assertEquals("activated=1 selected=0 menuPicked=0", seen.toString())
    }

    @Test
    fun `a finger held opens the menu, and lifting it does not also play`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performTouchInput { longClick() }
        waitForIdle()
        onNodeWithText("Play next").assertExists()
        assertEquals("activated=0 selected=0 menuPicked=0", seen.toString())
    }

    @Test
    fun `a finger held on a row with no menu is a tap`() = runComposeUiTest {
        val seen = Seen()
        row(seen, withMenu = false)
        onNodeWithTag("row").performTouchInput { longClick() }
        waitForIdle()
        assertEquals("activated=1 selected=0 menuPicked=0", seen.toString())
    }

    @Test
    fun `Enter plays what has the focus`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag("row").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("activated=1 selected=0 menuPicked=0", seen.toString())
    }

    @Test
    fun `Enter plays even on the row the mouse last selected`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("row").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("activated=1 selected=1 menuPicked=0", seen.toString())
    }

    @Test
    fun `the Menu key and Shift+F10 open the menu`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        onNodeWithTag("row").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag("row").performKeyInput { pressKey(Key.Menu) }
        waitForIdle()
        onNodeWithText("Play next").assertExists()
        onNodeWithText("Play next").performClick()
        waitForIdle()
        onNodeWithText("Play next").assertDoesNotExist()

        onNodeWithTag("row").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag("row").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } }
        waitForIdle()
        onNodeWithText("Play next").assertExists()
        assertEquals("activated=0 selected=0 menuPicked=1", seen.toString())
    }

    @Test
    fun `the menu is asked for when it opens, not before`() = runComposeUiTest {
        val seen = Seen()
        row(seen)
        waitForIdle()
        assertEquals(0, seen.menusBuilt)
        onNodeWithTag("row").performMouseInput { rightClick() }
        waitForIdle()
        assertEquals(1, seen.menusBuilt)
    }

    @Test
    fun `switched off, nothing does anything`() = runComposeUiTest {
        val seen = Seen()
        row(seen, enabled = false)
        onNodeWithTag("row").performMouseInput { click() }
        onNodeWithTag("row").performMouseInput { rightClick() }
        onNodeWithTag("row").performTouchInput { click() }
        onNodeWithTag("row").performTouchInput { longClick() }
        waitForIdle()
        onNodeWithText("Play next").assertDoesNotExist()
        assertEquals("activated=0 selected=0 menuPicked=0", seen.toString())
    }

    @Test
    fun `a hold Windows takes back opens nothing and plays nothing`() {
        val seen = Seen()
        var menuShown = false
        TouchWindow(width = 400, height = 300) {
            ShellInputHost(ShellInput { false }, Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    ActionSurface(
                        onActivate = { seen.activated++ },
                        onSelect = { seen.selected++ },
                        menu = {
                            menuShown = true
                            listOf(MenuEntry("Play next") { seen.menuPicked++ })
                        },
                        modifier = Modifier.size(300.dp, 64.dp),
                    ) { Text("A song") }
                }
            }
        }.use { w ->
            val scale = w.onUi { w.access.layer.contentScale }
            w.down(1, 150f * scale, 32f * scale)
            // Past the long-press time, finger still down.
            w.settle(900)
            w.cancel(1, 150f * scale, 32f * scale)
            w.settle(300)
            assertEquals("activated=0 selected=0 menuPicked=0", w.onUi { seen.toString() })
            assertEquals("a cancelled hold opened the menu", false, w.onUi { menuShown })

            // And a real hold on the same row still works afterwards.
            w.down(1, 150f * scale, 32f * scale)
            w.settle(900)
            w.up(1, 150f * scale, 32f * scale)
            w.until("the menu to open") { menuShown }
            assertEquals("activated=0 selected=0 menuPicked=0", w.onUi { seen.toString() })
        }
    }
}
