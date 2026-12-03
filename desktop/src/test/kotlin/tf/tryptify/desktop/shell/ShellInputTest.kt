package tf.tryptify.desktop.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.tryptify.desktop.touch.TouchWindow

/**
 * The three things [ShellInput] knows that a Compose window does not: a text
 * field has the keyboard, the keyboard is steering the focus, a key is being
 * held. Each test is a fault a listener would meet in the first minute.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ShellInputTest {

    private class Rig {
        val commands = ArrayList<Command>()
        var accept = true
        val input = ShellInput { commands += it; accept }
    }

    private fun down(key: Key, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) =
        KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl, isAltPressed = alt, isShiftPressed = shift)

    private fun up(key: Key, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) =
        KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl, isAltPressed = alt, isShiftPressed = shift)

    // The window's own path: keys with nothing in the window focused.

    @Test
    fun `a shortcut is taken, press and release both`() {
        val rig = Rig()
        assertTrue(rig.input.onPreviewKeyEvent(down(Key.Spacebar)))
        assertEquals(listOf(Command.PlayPause), rig.commands)
        // Its release too, or the control under the focus would see half a key.
        assertTrue(rig.input.onPreviewKeyEvent(up(Key.Spacebar)))
        assertEquals(1, rig.commands.size)
    }

    @Test
    fun `a key that is no shortcut is left for the window`() {
        val rig = Rig()
        assertFalse(rig.input.onPreviewKeyEvent(down(Key.A)))
        assertFalse(rig.input.onPreviewKeyEvent(up(Key.A)))
        assertFalse(rig.input.onPreviewKeyEvent(down(Key.Enter)))
        assertTrue(rig.commands.isEmpty())
    }

    @Test
    fun `holding Space is one pause, not twenty`() {
        val rig = Rig()
        repeat(20) { assertTrue(rig.input.onPreviewKeyEvent(down(Key.Spacebar))) }
        assertEquals(listOf(Command.PlayPause), rig.commands)
        rig.input.onPreviewKeyEvent(up(Key.Spacebar))
        // Let go and pressed again, it is a second one.
        rig.input.onPreviewKeyEvent(down(Key.Spacebar))
        assertEquals(2, rig.commands.size)
    }

    @Test
    fun `holding a volume or a seek key repeats, the next song does not`() {
        val rig = Rig()
        repeat(5) { rig.input.onPreviewKeyEvent(down(Key.DirectionUp, ctrl = true)) }
        rig.input.onPreviewKeyEvent(up(Key.DirectionUp, ctrl = true))
        assertEquals(List(5) { Command.VolumeUp }, rig.commands)
        rig.commands.clear()
        repeat(4) { rig.input.onPreviewKeyEvent(down(Key.DirectionRight, shift = true)) }
        rig.input.onPreviewKeyEvent(up(Key.DirectionRight, shift = true))
        assertEquals(List(4) { Command.SeekForward }, rig.commands)
        rig.commands.clear()
        repeat(6) { rig.input.onPreviewKeyEvent(down(Key.DirectionRight, ctrl = true)) }
        rig.input.onPreviewKeyEvent(up(Key.DirectionRight, ctrl = true))
        assertEquals(listOf(Command.Next), rig.commands)
        rig.commands.clear()
        repeat(6) { rig.input.onPreviewKeyEvent(down(Key.F11)) }
        assertEquals("a held F11 would flicker in and out of full screen", listOf(Command.FullScreen), rig.commands)
    }

    @Test
    fun `a command nobody took leaves its key for the window`() {
        val rig = Rig().apply { accept = false }
        // Escape with nothing to close: a dialog or a menu must get it.
        assertFalse(rig.input.onPreviewKeyEvent(down(Key.Escape)))
        assertFalse(rig.input.onPreviewKeyEvent(up(Key.Escape)))
        assertEquals(listOf(Command.Escape), rig.commands)
    }

    @Test
    fun `one key press heard by the window and by the root is one key press`() {
        val rig = Rig().apply { accept = false }
        val event = down(Key.DirectionUp, ctrl = true)
        rig.input.onPreviewKeyEvent(event)
        rig.input.onPreviewKeyEvent(event)
        assertEquals(1, rig.commands.size)
    }

    @Test
    fun `a key let go in another program is not held for ever`() {
        val rig = Rig()
        rig.input.onPreviewKeyEvent(down(Key.Spacebar))
        // Alt+Tab away with Space down: the release goes to the other window.
        rig.input.releaseAll()
        rig.input.onPreviewKeyEvent(down(Key.Spacebar))
        assertEquals(2, rig.commands.size)
    }

    @Test
    fun `Tab and the arrows mean the keyboard is steering, and then Space presses`() {
        val rig = Rig()
        assertFalse(rig.input.keyboardFocus)
        assertFalse("Tab is the window's to move the focus with", rig.input.onPreviewKeyEvent(down(Key.Tab)))
        assertTrue(rig.input.keyboardFocus)
        rig.input.onPreviewKeyEvent(up(Key.Tab))
        assertFalse("Space belongs to the control that has the focus", rig.input.onPreviewKeyEvent(down(Key.Spacebar)))
        assertTrue(rig.commands.isEmpty())
        // The other shortcuts are unchanged.
        rig.input.onPreviewKeyEvent(down(Key.M, ctrl = true))
        assertEquals(listOf(Command.Mute), rig.commands)
    }

    @Test
    fun `the arrow keys steer too, but not with Ctrl or Shift`() {
        val rig = Rig()
        rig.input.onPreviewKeyEvent(down(Key.DirectionRight, shift = true))
        rig.input.onPreviewKeyEvent(down(Key.DirectionUp, ctrl = true))
        assertFalse(rig.input.keyboardFocus)
        rig.input.onPreviewKeyEvent(down(Key.DirectionDown))
        assertTrue(rig.input.keyboardFocus)
    }

    // In a scene: text fields, the focus, the mouse.

    @Test
    fun `Space in a text field is a space, and the shortcuts no field uses still work`() = runComposeUiTest {
        val rig = Rig()
        var text by mutableStateOf("")
        setContent {
            ShellInputHost(rig.input, Modifier.fillMaxSize()) {
                Column {
                    BasicTextField(text, { text = it }, Modifier.size(300.dp, 40.dp).testTag("field"))
                    Button({ }, Modifier.testTag("button")) { Text("b") }
                }
            }
        }
        assertFalse(rig.input.typing)
        onNodeWithTag("field").performMouseInput { click() }
        waitForIdle()
        assertTrue("clicking into a field is typing", rig.input.typing)

        onNodeWithTag("field").performKeyInput {
            pressKey(Key.Spacebar)
            pressKey(Key.Slash)
            withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionLeft) }
            withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionLeft) }
        }
        waitForIdle()
        assertEquals("the song paused, searched or skipped while typing", emptyList<Command>(), rig.commands)

        onNodeWithTag("field").performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.M) }
            pressKey(Key.Escape)
        }
        waitForIdle()
        assertEquals(listOf(Command.Mute, Command.Escape), rig.commands)

        // The keyboard goes back to the window when the field loses it.
        onNodeWithTag("button").performMouseInput { click() }
        waitForIdle()
        assertFalse(rig.input.typing)
        onNodeWithTag("button").performKeyInput { pressKey(Key.Spacebar) }
        assertEquals(Command.PlayPause, rig.commands.last())
    }

    @Test
    fun `a button clicked with the mouse is not pressed again by Space`() = runComposeUiTest {
        val rig = Rig()
        var clicks by mutableIntStateOf(0)
        setContent {
            ShellInputHost(rig.input, Modifier.fillMaxSize()) {
                Button({ clicks++ }, Modifier.testTag("button")) { Text("b") }
            }
        }
        onNodeWithTag("button").performMouseInput { click() }
        waitForIdle()
        assertEquals(1, clicks)
        // The button still has the focus, unseen. Space is play and pause.
        onNodeWithTag("button").performKeyInput { pressKey(Key.Spacebar) }
        waitForIdle()
        assertEquals("Space clicked the button a second time", 1, clicks)
        assertEquals(listOf(Command.PlayPause), rig.commands)
    }

    @Test
    fun `after Tab, Space and Enter press the button that has the focus`() = runComposeUiTest {
        val rig = Rig()
        var clicks by mutableIntStateOf(0)
        setContent {
            ShellInputHost(rig.input, Modifier.fillMaxSize()) {
                Column {
                    Button({ }, Modifier.testTag("first")) { Text("a") }
                    Button({ clicks++ }, Modifier.testTag("second")) { Text("b") }
                }
            }
        }
        onNodeWithTag("first").performMouseInput { click() }
        onNodeWithTag("first").performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertTrue(rig.input.keyboardFocus)
        onNodeWithTag("second").performKeyInput { pressKey(Key.Spacebar) }
        waitForIdle()
        assertEquals(1, clicks)
        onNodeWithTag("second").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(2, clicks)
        assertTrue("the song paused instead", rig.commands.isEmpty())

        // A press of the mouse, anywhere, and the keyboard is no longer steering.
        onNodeWithTag("first").performMouseInput { click() }
        waitForIdle()
        assertFalse(rig.input.keyboardFocus)
    }

    @Test
    fun `a finger ends keyboard steering as a mouse does`() = runComposeUiTest {
        val rig = Rig()
        setContent {
            ShellInputHost(rig.input, Modifier.fillMaxSize()) {
                Button({ }, Modifier.testTag("button")) { Text("b") }
            }
        }
        onNodeWithTag("button").performMouseInput { click() }
        onNodeWithTag("button").performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertTrue(rig.input.keyboardFocus)
        onNodeWithTag("button").performTouchInput { click() }
        waitForIdle()
        assertFalse(rig.input.keyboardFocus)
    }

    @Test
    fun `the mouse's thumb buttons are Back and Forward`() {
        val rig = Rig()
        TouchWindow(width = 400, height = 300) {
            ShellInputHost(rig.input, Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize()) }
        }.use { w ->
            fun click(button: PointerButton) = w.onUi {
                val scene = w.access.scene!!
                scene.sendPointerEvent(PointerEventType.Move, Offset(100f, 100f), type = PointerType.Mouse)
                scene.sendPointerEvent(PointerEventType.Press, Offset(100f, 100f), type = PointerType.Mouse, button = button)
                scene.sendPointerEvent(PointerEventType.Release, Offset(100f, 100f), type = PointerType.Mouse, button = button)
            }
            click(PointerButton.Back)
            click(PointerButton.Forward)
            click(PointerButton.Primary)
            click(PointerButton.Secondary)
            w.settle()
            assertEquals(listOf(Command.Back, Command.Forward), w.onUi { rig.commands.toList() })
        }
    }
}
