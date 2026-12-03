package tf.tryptify.desktop.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.tryptify.desktop.touch.TouchWindow

/** Every row of the table in [ShellSlider]'s comment. */
@OptIn(ExperimentalTestApi::class)
class ShellSliderTest {

    private class Seen(start: Float) {
        var value by mutableFloatStateOf(start)
        val releases = ArrayList<Boolean>()
        var changes = 0
    }

    // 216 dp wide with 8 dp unused at each end: 2 dp of line a hundredth.
    private fun x(fraction: Float) = 8f + 200f * fraction

    private fun ComposeUiTest.slider(seen: Seen, enabled: Boolean = true, keyStep: Float = 0.05f) {
        val input = ShellInput { false }
        setContent {
            ShellInputHost(input, Modifier.fillMaxSize()) {
                Box(Modifier.padding(40.dp)) {
                    ShellSlider(
                        value = seen.value,
                        onValueChange = { seen.value = it; seen.changes++ },
                        onRelease = { seen.releases += it },
                        enabled = enabled,
                        keyStep = keyStep,
                        modifier = Modifier.width(216.dp).testTag("slider"),
                    )
                }
            }
        }
    }

    @Test
    fun `a press anywhere on it puts the value there`() = runComposeUiTest {
        val seen = Seen(0f)
        slider(seen)
        onNodeWithTag("slider").performMouseInput {
            moveTo(Offset(x(0.25f), 16f))
            press(MouseButton.Primary)
        }
        waitForIdle()
        assertEquals(0.25f, seen.value, 0.01f)
        assertTrue("let go before it was let go", seen.releases.isEmpty())
        onNodeWithTag("slider").performMouseInput { release(MouseButton.Primary) }
        waitForIdle()
        assertEquals(listOf(true), seen.releases)
    }

    @Test
    fun `it follows the mouse, past its ends too`() = runComposeUiTest {
        val seen = Seen(0.5f)
        slider(seen)
        onNodeWithTag("slider").performMouseInput {
            moveTo(Offset(x(0.5f), 16f))
            press(MouseButton.Primary)
            moveTo(Offset(x(0.8f), 16f))
        }
        waitForIdle()
        assertEquals(0.8f, seen.value, 0.01f)
        // Off the right end and well below it: still held, at the end.
        onNodeWithTag("slider").performMouseInput { moveTo(Offset(600f, 200f)) }
        waitForIdle()
        assertEquals(1f, seen.value, 0.0001f)
        onNodeWithTag("slider").performMouseInput { moveTo(Offset(-300f, -50f)) }
        waitForIdle()
        assertEquals(0f, seen.value, 0.0001f)
        onNodeWithTag("slider").performMouseInput { release(MouseButton.Primary) }
        waitForIdle()
        assertEquals(listOf(true), seen.releases)
    }

    @Test
    fun `a finger drags it`() = runComposeUiTest {
        val seen = Seen(0f)
        slider(seen)
        onNodeWithTag("slider").performTouchInput {
            down(Offset(x(0.1f), 16f))
            moveTo(Offset(x(0.4f), 16f))
            moveTo(Offset(x(0.7f), 20f))
            up()
        }
        waitForIdle()
        assertEquals(0.7f, seen.value, 0.01f)
        assertEquals(listOf(true), seen.releases)
    }

    @Test
    fun `a finger on its top or bottom edge still has it`() = runComposeUiTest {
        // The line is 4 dp; the hand's target is the whole 32.
        val seen = Seen(0f)
        slider(seen)
        onNodeWithTag("slider").performTouchInput {
            down(Offset(x(0.6f), 1f))
            up()
        }
        waitForIdle()
        assertEquals(0.6f, seen.value, 0.01f)
        onNodeWithTag("slider").performTouchInput {
            down(Offset(x(0.3f), 31f))
            up()
        }
        waitForIdle()
        assertEquals(0.3f, seen.value, 0.01f)
    }

    @Test
    fun `the right button does not grab it`() = runComposeUiTest {
        val seen = Seen(0.5f)
        slider(seen)
        onNodeWithTag("slider").performMouseInput {
            moveTo(Offset(x(0.1f), 16f))
            press(MouseButton.Secondary)
            moveTo(Offset(x(0.9f), 16f))
            release(MouseButton.Secondary)
        }
        waitForIdle()
        assertEquals(0.5f, seen.value, 0.0001f)
        assertTrue(seen.releases.isEmpty())
    }

    @Test
    fun `the arrows step it and Home and End send it to the ends`() = runComposeUiTest {
        val seen = Seen(0.5f)
        slider(seen, keyStep = 0.1f)
        onNodeWithTag("slider").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag("slider").performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        assertEquals(0.6f, seen.value, 0.0001f)
        onNodeWithTag("slider").performKeyInput { pressKey(Key.DirectionUp) }
        waitForIdle()
        assertEquals(0.7f, seen.value, 0.0001f)
        onNodeWithTag("slider").performKeyInput {
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionDown)
        }
        waitForIdle()
        assertEquals(0.4f, seen.value, 0.0001f)
        onNodeWithTag("slider").performKeyInput { pressKey(Key.MoveEnd) }
        waitForIdle()
        assertEquals(1f, seen.value, 0.0001f)
        // Past the end is the end.
        onNodeWithTag("slider").performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        assertEquals(1f, seen.value, 0.0001f)
        onNodeWithTag("slider").performKeyInput { pressKey(Key.MoveHome) }
        waitForIdle()
        assertEquals(0f, seen.value, 0.0001f)
        // Each key is a change and a release: a seek bar commits on every one.
        assertEquals(seen.changes, seen.releases.size)
        assertTrue(seen.releases.all { it })
    }

    @Test
    fun `an arrow with Ctrl or Shift is the window's shortcut, not the slider's`() = runComposeUiTest {
        val seen = Seen(0.5f)
        slider(seen)
        onNodeWithTag("slider").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag("slider").performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionRight) }
            withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionLeft) }
            withKeyDown(Key.AltLeft) { pressKey(Key.DirectionLeft) }
        }
        waitForIdle()
        assertEquals(0.5f, seen.value, 0.0001f)
        assertEquals(0, seen.changes)
    }

    @Test
    fun `a screen reader reads its value and can set it`() = runComposeUiTest {
        val seen = Seen(0.25f)
        slider(seen)
        val info = onNodeWithTag("slider").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
        assertEquals(0.25f, info!!.current, 0.0001f)
        assertEquals(0f..1f, info.range)
        onNodeWithTag("slider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.9f) }
        waitForIdle()
        assertEquals(0.9f, seen.value, 0.0001f)
        assertEquals(listOf(true), seen.releases)
        // Out of range is the nearest end.
        onNodeWithTag("slider").performSemanticsAction(SemanticsActions.SetProgress) { it(7f) }
        waitForIdle()
        assertEquals(1f, seen.value, 0.0001f)
    }

    @Test
    fun `switched off it takes no hand and no key`() = runComposeUiTest {
        val seen = Seen(0.5f)
        slider(seen, enabled = false)
        onNodeWithTag("slider").performMouseInput {
            moveTo(Offset(x(0.1f), 16f))
            press(MouseButton.Primary)
            release(MouseButton.Primary)
        }
        onNodeWithTag("slider").performTouchInput {
            down(Offset(x(0.9f), 16f))
            up()
        }
        waitForIdle()
        assertEquals(0.5f, seen.value, 0.0001f)
        assertEquals(0, seen.changes)
        assertTrue(seen.releases.isEmpty())
    }

    @Test
    fun `it is tall enough for a finger`() = runComposeUiTest {
        val seen = Seen(0.5f)
        slider(seen)
        val size = onNodeWithTag("slider").fetchSemanticsNode().size
        assertEquals(32, size.height)
        assertEquals(216, size.width)
    }

    @Test
    fun `a touch Windows takes away is not a release`() {
        // A seek bar must not jump to wherever the finger was when a palm
        // or a system gesture cancelled the touch.
        val seen = Seen(0.2f)
        val input = ShellInput { false }
        TouchWindow(width = 400, height = 200) {
            ShellInputHost(input, Modifier.fillMaxSize()) {
                Box(Modifier.padding(40.dp)) {
                    ShellSlider(
                        value = seen.value,
                        onValueChange = { seen.value = it },
                        onRelease = { seen.releases += it },
                        modifier = Modifier.width(216.dp),
                    )
                }
            }
        }.use { w ->
            val scale = w.onUi { w.access.layer.contentScale }
            fun px(dp: Float) = dp * scale
            w.down(1, px(40f + x(0.3f)), px(56f))
            w.move(1, px(40f + x(0.8f)), px(56f))
            w.until("the slider to follow the finger") { seen.value > 0.75f }
            w.cancel(1, px(40f + x(0.8f)), px(56f))
            w.until("the slider to hear the end of the touch") { seen.releases.isNotEmpty() }
            assertEquals(listOf(false), w.onUi { seen.releases.toList() })

            // The next touch is an ordinary one.
            w.down(1, px(40f + x(0.5f)), px(56f))
            w.up(1, px(40f + x(0.5f)), px(56f))
            w.until("the second touch to end") { seen.releases.size == 2 }
            assertEquals(listOf(false, true), w.onUi { seen.releases.toList() })
            assertEquals(0.5f, w.onUi { seen.value }, 0.02f)
        }
    }
}
