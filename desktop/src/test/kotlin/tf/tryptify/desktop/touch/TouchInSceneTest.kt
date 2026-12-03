package tf.tryptify.desktop.touch

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A finger on a Compose window does what a finger does on the phone.
 *
 * Each test is one of the things that goes wrong on a Windows touchscreen
 * when Compose is left to the mouse events Windows makes up for a finger.
 * The window is real and so is everything from the queue down; only the
 * frames are made up here instead of read from the screen.
 */
@OptIn(ExperimentalFoundationApi::class, InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
class TouchInSceneTest {

    @Test
    fun `the way to the scene exists in this Compose`() {
        // No display needed. If this fails after a Compose upgrade, the
        // touch layer cannot work: see ComposeSceneAccess.
        assertNull(ComposeSceneAccess.unsupportedReason)
    }

    @Test
    fun `a mouse drag does not scroll a list, which is why this layer exists`() {
        val state = LazyListState()
        TouchWindow { NumberList(state) }.use { w ->
            w.onUi {
                val scene = w.access.scene!!
                var t = 0L
                scene.sendPointerEvent(PointerEventType.Press, Offset(200f, 500f), timeMillis = t, type = PointerType.Mouse)
                for (i in 1..20) {
                    t += 8
                    scene.sendPointerEvent(PointerEventType.Move, Offset(200f, 500f - i * 15f), timeMillis = t, type = PointerType.Mouse)
                }
                scene.sendPointerEvent(PointerEventType.Release, Offset(200f, 200f), timeMillis = t + 8, type = PointerType.Mouse)
            }
            w.settle(300)
            assertEquals(0, w.onUi { state.firstVisibleItemIndex })
            assertEquals(0, w.onUi { state.firstVisibleItemScrollOffset })
        }
    }

    @Test
    fun `a finger drag scrolls a list`() {
        val state = LazyListState()
        TouchWindow { NumberList(state) }.use { w ->
            // Slowly, so nothing is left to a fling.
            w.drag(200f, 500f, 200f, 200f, steps = 30, stepMillis = 16, lift = false)
            w.settle(200)
            val scrolled = w.onUi { state.firstVisibleItemIndex * ROW_PX + state.firstVisibleItemScrollOffset }
            // 300 px of finger, less the slop a drag must cross to start.
            assertTrue("scrolled $scrolled px", scrolled in 250..300)
            w.up(1, 200f, 200f)
        }
    }

    /** The mouse comes to rest over the window, as it is on any PC with a touch screen. */
    private fun TouchWindow.restTheMouseAt(x: Float, y: Float) {
        onUi {
            val scene = access.scene!!
            scene.sendPointerEvent(PointerEventType.Enter, Offset(x, y), timeMillis = 0, type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Move, Offset(x, y), timeMillis = 1, type = PointerType.Mouse)
        }
        settle(50)
    }

    @Test
    fun `a finger drag scrolls a list the mouse is resting over`() {
        // Found on Windows (the workflow's run for 89f2239f): the pointer
        // rested where a test before had left it, and the list did not move.
        // The scene handed the list the finger's press together with the
        // resting mouse, and a drag only starts from an event in which every
        // pointer went down.
        val state = LazyListState()
        TouchWindow { NumberList(state) }.use { w ->
            w.restTheMouseAt(200f, 180f)
            w.drag(200f, 500f, 200f, 200f, steps = 30, stepMillis = 16, lift = false)
            w.settle(200)
            val scrolled = w.onUi { state.firstVisibleItemIndex * ROW_PX + state.firstVisibleItemScrollOffset }
            assertTrue("scrolled $scrolled px", scrolled in 250..300)
            w.up(1, 200f, 200f)
        }
    }

    @Test
    fun `two fingers zoom over a resting mouse`() {
        var zoom = 1f
        TouchWindow {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTransformGestures { _, _, z, _ -> zoom *= z } })
        }.use { w ->
            w.restTheMouseAt(200f, 180f)
            w.down(1, 200f, 300f)
            w.frame(RawContact(1, 200f, 300f, ContactPhase.Move), RawContact(2, 280f, 300f, ContactPhase.Down))
            for (i in 1..20) {
                w.frame(
                    RawContact(1, 200f - i * 6f, 300f, ContactPhase.Move),
                    RawContact(2, 280f + i * 6f, 300f, ContactPhase.Move),
                )
            }
            w.frame(RawContact(1, 80f, 300f, ContactPhase.Up), RawContact(2, 400f, 300f, ContactPhase.Up))
            w.settle(100)
            assertTrue("zoom $zoom", w.onUi { zoom } > 2f)
        }
    }

    @Test
    fun `after a finger the mouse still hovers and clicks`() {
        val clicks = ArrayList<String>()
        TouchWindow {
            Column(Modifier.fillMaxSize()) {
                Button({ clicks += "first" }, Modifier.fillMaxWidth().height(120.dp)) { Text("first") }
                Button({ clicks += "second" }, Modifier.fillMaxWidth().height(120.dp)) { Text("second") }
            }
        }.use { w ->
            w.restTheMouseAt(200f, 180f)
            w.tap(200f, 60f)
            w.settle(100)
            assertEquals(listOf("first"), w.onUi { clicks.toList() })
            // The mouse, where it was all along.
            w.onUi {
                val scene = w.access.scene!!
                scene.sendPointerEvent(PointerEventType.Move, Offset(201f, 181f), timeMillis = 5000, type = PointerType.Mouse)
                scene.sendPointerEvent(PointerEventType.Press, Offset(201f, 181f), timeMillis = 5010, type = PointerType.Mouse)
                scene.sendPointerEvent(PointerEventType.Release, Offset(201f, 181f), timeMillis = 5050, type = PointerType.Mouse)
            }
            w.settle(100)
            assertEquals(listOf("first", "second"), w.onUi { clicks.toList() })
        }
    }

    @Test
    fun `a flick keeps the list moving after the finger lifts`() {
        val state = LazyListState()
        TouchWindow { NumberList(state) }.use { w ->
            w.drag(200f, 500f, 200f, 200f, steps = 6, stepMillis = 8)
            val atLift = w.onUi { state.firstVisibleItemIndex * ROW_PX + state.firstVisibleItemScrollOffset }
            w.until("the fling to carry the list on") {
                state.firstVisibleItemIndex * ROW_PX + state.firstVisibleItemScrollOffset > atLift + 300
            }
        }
    }

    @Test
    fun `a finger scrolls a plain scrolling column too`() {
        var offset = 0
        TouchWindow {
            val scroll = rememberScrollState()
            offset = scroll.value
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                repeat(60) { Text("Row $it", Modifier.height(50.dp)) }
            }
        }.use { w ->
            w.drag(200f, 500f, 200f, 300f, steps = 20, stepMillis = 16, lift = false)
            w.until("the column to scroll") { offset > 150 }
            w.up(1, 200f, 300f)
        }
    }

    @Test
    fun `a tap is one click`() {
        var clicks by mutableIntStateOf(0)
        TouchWindow {
            Button(onClick = { clicks++ }, Modifier.size(200.dp, 80.dp)) { Text("Tap") }
        }.use { w ->
            w.tap(100f, 40f)
            w.until("the click") { clicks > 0 }
            w.settle(400)
            assertEquals(1, clicks)
        }
    }

    @Test
    fun `holding a finger down is a long press, not a click and not a right click`() {
        var clicks by mutableIntStateOf(0)
        var longClicks by mutableIntStateOf(0)
        TouchWindow {
            Box(
                Modifier.size(200.dp).background(Color.Gray)
                    .combinedClickable(onClick = { clicks++ }, onLongClick = { longClicks++ })
            )
        }.use { w ->
            w.down(1, 100f, 100f)
            w.until("the long press") { longClicks > 0 }
            w.up(1, 100f, 100f)
            w.settle(200)
            assertEquals(1, longClicks)
            assertEquals(0, clicks)
        }
    }

    @Test
    fun `a cancelled touch is not a click`() {
        var clicks by mutableIntStateOf(0)
        TouchWindow {
            Button(onClick = { clicks++ }, Modifier.size(200.dp, 80.dp)) { Text("Tap") }
        }.use { w ->
            w.down(1, 100f, 40f)
            w.settle(50)
            w.cancel(1, 100f, 40f)
            w.settle(300)
            assertEquals(0, clicks)
            // And the button is not left pressed: the next tap is a click.
            w.tap(100f, 40f, id = 2)
            w.until("the click after the cancel") { clicks == 1 }
        }
    }

    @Test
    fun `two fingers moving apart zoom`() {
        var zoom by mutableFloatStateOf(1f)
        var fingers by mutableIntStateOf(0)
        TouchWindow {
            Box(
                Modifier.fillMaxSize().background(Color.DarkGray)
                    .pointerInput(Unit) { detectTransformGestures { _, _, z, _ -> zoom *= z } }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent()
                                fingers = maxOf(fingers, e.changes.count { it.pressed })
                            }
                        }
                    }
            )
        }.use { w ->
            w.frame(RawContact(1, 200f, 300f, ContactPhase.Down))
            w.frame(RawContact(1, 200f, 300f, ContactPhase.Move), RawContact(2, 280f, 300f, ContactPhase.Down))
            for (i in 1..20) {
                w.frame(
                    RawContact(1, 200f - i * 6f, 300f, ContactPhase.Move),
                    RawContact(2, 280f + i * 6f, 300f, ContactPhase.Move),
                    stepMillis = 16,
                )
            }
            w.frame(RawContact(1, 80f, 300f, ContactPhase.Up), RawContact(2, 400f, 300f, ContactPhase.Up))
            w.settle(100)
            assertEquals(2, fingers)
            // 80 px apart to 320 px apart.
            assertTrue("zoom $zoom", zoom > 3f && zoom < 4.5f)
        }
    }

    @Test
    fun `a swipe turns the page`() {
        val pager = PagerState { 3 }
        TouchWindow {
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                Box(Modifier.fillMaxSize().background(if (page % 2 == 0) Color.DarkGray else Color.Gray)) { Text("Page $page") }
            }
        }.use { w ->
            w.drag(400f, 300f, 100f, 300f, steps = 10, stepMillis = 8)
            w.until("page 1") { pager.currentPage == 1 && !pager.isScrollInProgress }
            w.drag(100f, 300f, 400f, 300f, steps = 10, stepMillis = 8, id = 2)
            w.until("page 0 again") { pager.currentPage == 0 && !pager.isScrollInProgress }
        }
    }

    @Test
    fun `a finger drags a slider`() {
        var value by mutableFloatStateOf(0f)
        TouchWindow {
            Slider(value, { value = it }, Modifier.fillMaxWidth().height(48.dp))
        }.use { w ->
            w.drag(20f, 24f, 400f, 24f, steps = 20, stepMillis = 8)
            w.settle(100)
            assertTrue("slider at $value", value > 0.7f)
        }
    }

    @Test
    fun `the scene is told a finger is a finger and a pen is a pen`() {
        val seen = ArrayList<PointerType>()
        var pressure = 0f
        TouchWindow {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            e.changes.forEach {
                                if (it.pressed && it.type !in seen) seen += it.type
                                if (it.type == PointerType.Stylus && it.pressed) pressure = it.pressure
                            }
                        }
                    }
                }
            )
        }.use { w ->
            w.tap(100f, 100f)
            w.frame(RawContact(5, 150f, 150f, ContactPhase.Hover, ContactKind.Pen, 0f))
            w.frame(RawContact(5, 150f, 150f, ContactPhase.Down, ContactKind.Pen, 0.5f))
            w.frame(RawContact(5, 150f, 150f, ContactPhase.Up, ContactKind.Pen, 0f))
            w.frame(RawContact(5, 150f, 150f, ContactPhase.HoverExit, ContactKind.Pen, 0f))
            w.frame(RawContact(6, 150f, 150f, ContactPhase.Down, ContactKind.Eraser, 0.5f))
            w.frame(RawContact(6, 150f, 150f, ContactPhase.Up, ContactKind.Eraser, 0f))
            w.settle(100)
            assertEquals(listOf(PointerType.Touch, PointerType.Stylus, PointerType.Eraser), w.onUi { seen.toList() })
            assertEquals(0.5f, pressure)
        }
    }

    @Test
    fun `a burst of frames is folded, and the finger ends where it ended`() {
        var lastY by mutableFloatStateOf(0f)
        TouchWindow {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent().changes.forEach { lastY = it.position.y }
                    }
                }
            )
        }.use { w ->
            w.down(1, 100f, 100f)
            // Hold the event thread while the frames pile up, as a slow
            // frame of the app would.
            val (sw, sh) = w.onUi { w.access.layer.canvas.width to w.access.layer.canvas.height }
            val feeder = Thread {
                for (i in 1..200) {
                    w.injector.offer(SurfaceFrame(RawFrame(i.toLong(), listOf(RawContact(1, 100f, 100f + i, ContactPhase.Move))), sw, sh))
                }
            }
            w.onUi {
                feeder.start()
                feeder.join()
            }
            w.until("the last frame") { lastY == 300f }
            assertTrue("folded ${w.onUi { w.injector.stats.coalescedFrames }}", w.onUi { w.injector.stats.coalescedFrames } > 100)
            w.up(1, 100f, 300f)
            assertEquals(0, w.onUi { w.injector.pressedCount })
        }
    }

    @Test
    fun `a surface scaled by Windows still puts the finger under the finger`() {
        var at by mutableStateOf(Offset.Unspecified)
        TouchWindow {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { at = it.position } }
                }
            )
        }.use { w ->
            // The system reports the surface as twice its size in its own
            // pixels: every position is halved to land where it was aimed.
            val (sw, sh) = w.onUi { w.access.layer.canvas.width to w.access.layer.canvas.height }
            w.injector.offer(
                SurfaceFrame(RawFrame(1, listOf(RawContact(1, sw.toFloat(), sh.toFloat(), ContactPhase.Down))), sw * 2, sh * 2)
            )
            w.until("the press") { at != Offset.Unspecified }
            assertEquals(Offset(sw / 2f, sh / 2f), w.onUi { at })
            w.injector.cancelAll()
            w.settle(50)
        }
    }
}

private const val ROW_PX = 50

@androidx.compose.runtime.Composable
private fun NumberList(state: LazyListState) {
    LazyColumn(Modifier.fillMaxSize(), state) {
        items(200) { Text("Row $it", Modifier.height(ROW_PX.dp).fillMaxWidth()) }
    }
}
