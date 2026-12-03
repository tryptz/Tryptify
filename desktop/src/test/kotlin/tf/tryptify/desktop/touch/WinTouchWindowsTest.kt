package tf.tryptify.desktop.touch

import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import tf.tryptify.desktop.touch.WinTouchNative.POINTER_FLAG_DOWN
import tf.tryptify.desktop.touch.WinTouchNative.POINTER_FLAG_INCONTACT
import tf.tryptify.desktop.touch.WinTouchNative.POINTER_FLAG_INRANGE
import tf.tryptify.desktop.touch.WinTouchNative.POINTER_FLAG_UP
import tf.tryptify.desktop.touch.WinTouchNative.POINTER_FLAG_UPDATE
import java.awt.GraphicsEnvironment
import java.util.Collections

/**
 * The native half, on Windows itself: the library loads, hooks the window
 * Compose draws to, and what it sends through the window's own procedure
 * comes out of Compose as a finger. Skipped everywhere else; the build's
 * Windows machine (`.github/workflows/windows.yml`) is where it runs.
 *
 * The contacts are made up inside the library (`nSimulateTouch`) and sent as
 * the real messages, WM_POINTERDOWN and the rest, so everything from the
 * window procedure on is the code a real finger reaches. Only the last test
 * asks Windows to inject touch for real, and says so when Windows will not.
 */
class WinTouchWindowsTest {

    private val down = POINTER_FLAG_DOWN or POINTER_FLAG_INRANGE or POINTER_FLAG_INCONTACT
    private val moving = POINTER_FLAG_UPDATE or POINTER_FLAG_INRANGE or POINTER_FLAG_INCONTACT
    private val lifted = POINTER_FLAG_UP or POINTER_FLAG_INRANGE

    @Before
    fun onlyOnWindows() {
        assumeTrue("Windows only", NativeLibraries.isWindows)
        assumeFalse("needs a desktop", GraphicsEnvironment.isHeadless())
    }

    @After
    fun unhook() {
        if (!NativeLibraries.isWindows) return
        runCatching { WinTouchNative.nSimulateEnd() }
        WinTouch.stop()
    }

    private class Seen {
        val clicks = Collections.synchronizedList(ArrayList<String>())
        val types = Collections.synchronizedSet(HashSet<PointerType>())

        /**
         * What pressed. A mouse resting over the window is seen by the scene
         * (it hovers) and says nothing about whose press a tap was: the test
         * machine's pointer is wherever the test before left it.
         */
        val pressers = Collections.synchronizedSet(HashSet<PointerType>())
        @Volatile var zoom = 1f

        /** Every event the scene was given, in order: what a failure is read from. */
        private val events = Collections.synchronizedList(ArrayList<String>())

        fun note(event: PointerEvent) {
            event.changes.forEach {
                types += it.type
                if (it.pressed || it.previousPressed) pressers += it.type
            }
            if (events.size >= 400) return
            events += event.changes.joinToString(" ", prefix = "${event.type}[", postfix = "]") {
                "${it.type}#${it.id.value}@${it.position.x.toInt()},${it.position.y.toInt()}" +
                    (if (it.pressed) "v" else "^") + "t${it.uptimeMillis % 100000}"
            }
        }

        /** The events, and what the hook and the injector counted. */
        fun evidence(): String {
            val all = synchronized(events) { events.toList() }
            val shown = if (all.size <= 80) all else all.take(30) + "... ${all.size - 60} more ..." + all.takeLast(30)
            return "${WinTouch.describe()}\nswallowed mouse messages: ${WinTouchNative.nSwallowedMouse()}\n" +
                "the scene was given ${all.size} events:\n  " + shown.joinToString("\n  ")
        }
    }

    /** Sees every pointer that reaches the scene, of whatever kind. */
    private fun Modifier.watch(seen: Seen) = pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) seen.note(awaitPointerEvent(PointerEventPass.Initial))
        }
    }

    @Composable
    private fun Buttons(seen: Seen) {
        Column(Modifier.fillMaxSize().watch(seen)) {
            Button({ seen.clicks += "first" }, Modifier.fillMaxWidth().height(120.dp)) { Text("first") }
            Button({ seen.clicks += "second" }, Modifier.fillMaxWidth().height(120.dp)) { Text("second") }
        }
    }

    private class Hooked(val w: TouchWindow, val hwnd: Long) {
        private val scale = w.onUi { w.access.layer.contentScale }
        fun px(dp: Float) = (dp * scale).toInt()
        fun touch(changed: Int, vararg contact: IntArray) {
            assertTrue(
                "the window did not take the message",
                WinTouchNative.nSimulateTouch(hwnd, contact.flatMap { it.toList() }.toIntArray(), changed),
            )
            Thread.sleep(12)
            w.onUi { }
        }
        val pressed get() = WinTouchNative.nState(hwnd) and 0xFF
    }

    private fun hook(w: TouchWindow): Hooked {
        val status = WinTouch.start()
        assertTrue("touch did not start: $status", status is WinTouch.Status.Active)
        WinTouch.scheduleScan()
        val hwnd = w.waitFor("the window to be hooked") { w.onUi { WinTouch.targetOf(w.window)?.hwnd } }
        println(WinTouch.describe())
        return Hooked(w, hwnd)
    }

    @Test
    fun `the library loads and hooks the window Compose draws to`() {
        TouchWindow { Buttons(Seen()) }.use { w ->
            val h = hook(w)
            assertTrue(WinTouch.hookedCount >= 1)
            assertEquals("contacts before anyone touched it", 0, WinTouchNative.nState(h.hwnd))
            assertTrue(WinTouchNative.nDescribe(h.hwnd).isNotBlank())
        }
    }

    @Test
    fun `a tap is one click, from a finger and not from a mouse`() {
        val seen = Seen()
        TouchWindow { Buttons(seen) }.use { w ->
            val h = hook(w)
            val swallowedBefore = WinTouchNative.nSwallowedMouse()
            h.touch(0, intArrayOf(1, h.px(200f), h.px(60f), down))
            assertEquals(1, h.pressed)
            h.touch(0, intArrayOf(1, h.px(200f), h.px(60f), moving))
            Thread.sleep(40)
            h.touch(0, intArrayOf(1, h.px(200f), h.px(60f), lifted))
            w.until("the click") { seen.clicks.isNotEmpty() }
            w.settle(200)
            assertEquals(listOf("first"), seen.clicks.toList())
            assertEquals(seen.evidence(), setOf(PointerType.Touch), seen.pressers.toSet())
            assertEquals(0, h.pressed)

            // The mouse click Windows makes up after a tap must not click a second time.
            fun mouse(msg: Int, buttons: Int) =
                assertTrue(WinTouchNative.nSimulateMouse(h.hwnd, msg, buttons, h.px(200f), h.px(180f), true))
            mouse(WinTouchNative.WM_MOUSEMOVE, 0)
            mouse(WinTouchNative.WM_LBUTTONDOWN, WinTouchNative.MK_LBUTTON)
            mouse(WinTouchNative.WM_LBUTTONUP, 0)
            w.settle(300)
            assertEquals("the made-up mouse clicked the other button", listOf("first"), seen.clicks.toList())
            assertEquals(3, WinTouchNative.nSwallowedMouse() - swallowedBefore)
        }
    }

    @Test
    fun `a real mouse still clicks`() {
        val seen = Seen()
        TouchWindow { Buttons(seen) }.use { w ->
            val h = hook(w)
            val swallowed = WinTouchNative.nSwallowedMouse()
            // A mouse message Windows did not make up from a finger goes on to the window.
            assertTrue(WinTouchNative.nSimulateMouse(h.hwnd, WinTouchNative.WM_MOUSEMOVE, 0, h.px(200f), h.px(180f), false))
            assertEquals("a mouse's own message was swallowed", swallowed, WinTouchNative.nSwallowedMouse())

            // And the real thing, the system's own mouse over the second
            // button. A click cannot be made up from messages: Java asks
            // Windows whether the button is really down.
            val at = w.onUi {
                w.window.toFront()
                w.access.layer.locationOnScreen
            }
            w.settle(200)
            val robot = java.awt.Robot().apply { autoDelay = 40 }
            robot.mouseMove(at.x + 200, at.y + 180)
            robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
            robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK)
            w.until("the mouse's click", timeoutMillis = 5000) { seen.clicks.isNotEmpty() }
            assertEquals(listOf("second"), seen.clicks.toList())
            assertTrue("a mouse was reported as a finger: ${seen.types}", PointerType.Touch !in seen.types)
            assertEquals("the mouse's messages were swallowed", swallowed, WinTouchNative.nSwallowedMouse())
        }
    }

    @Test
    fun `a finger dragged up a list scrolls it`() {
        val state = LazyListState()
        val seen = Seen()
        TouchWindow {
            Box(Modifier.fillMaxSize().watch(seen)) {
                LazyColumn(Modifier.fillMaxSize(), state) {
                    items(200) { Text("row $it", Modifier.fillMaxWidth().height(48.dp)) }
                }
            }
        }.use { w ->
            val h = hook(w)
            h.touch(0, intArrayOf(1, h.px(200f), h.px(500f), down))
            for (i in 1..25) h.touch(0, intArrayOf(1, h.px(200f), h.px(500f - i * 14f), moving))
            h.touch(0, intArrayOf(1, h.px(200f), h.px(150f), lifted))
            w.until(
                "the list to scroll",
                evidence = { "first row ${state.firstVisibleItemIndex}+${state.firstVisibleItemScrollOffset}px\n" + seen.evidence() },
            ) { state.firstVisibleItemIndex >= 4 }
        }
    }

    @Test
    fun `two fingers moving apart zoom`() {
        val seen = Seen()
        TouchWindow {
            Box(
                Modifier.fillMaxSize().watch(seen).pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ -> seen.zoom *= zoom }
                },
            )
        }.use { w ->
            val h = hook(w)
            fun pair(spread: Float, flagsA: Int, flagsB: Int) = arrayOf(
                intArrayOf(1, h.px(240f - spread), h.px(300f), flagsA),
                intArrayOf(2, h.px(240f + spread), h.px(300f), flagsB),
            )
            h.touch(0, intArrayOf(1, h.px(200f), h.px(300f), down))
            h.touch(1, *pair(40f, moving, down))
            assertEquals(2, h.pressed)
            for (i in 1..20) h.touch(0, *pair(40f + i * 6f, moving, moving))
            h.touch(1, *pair(160f, moving, lifted))
            h.touch(0, intArrayOf(1, h.px(80f), h.px(300f), lifted))
            w.until("the zoom", evidence = { "zoom ${seen.zoom}\n" + seen.evidence() }) { seen.zoom > 2f }
            assertEquals(0, h.pressed)
        }
    }

    @Test
    fun `a touch Windows takes away is not a click`() {
        val seen = Seen()
        TouchWindow { Buttons(seen) }.use { w ->
            val h = hook(w)
            h.touch(0, intArrayOf(1, h.px(200f), h.px(60f), down))
            assertEquals(1, h.pressed)
            // An edge swipe, a palm: Windows sends this instead of an up.
            assertTrue(WinTouchNative.nSimulateMessage(h.hwnd, WinTouchNative.WM_POINTERCAPTURECHANGED, 1, 0L, true))
            w.settle(300)
            assertEquals(0, h.pressed)
            assertTrue("a cancelled touch clicked: ${seen.clicks}", seen.clicks.isEmpty())

            // The finger after it is an ordinary one.
            h.touch(0, intArrayOf(2, h.px(200f), h.px(60f), down))
            h.touch(0, intArrayOf(2, h.px(200f), h.px(60f), lifted))
            w.until("the next tap") { seen.clicks.size == 1 }
        }
    }

    @Test
    fun `a closed window takes its hook with it`() {
        val w = TouchWindow { Buttons(Seen()) }
        val h = hook(w)
        w.close()
        val end = System.currentTimeMillis() + 5000
        while (WinTouch.hookedCount > 0 && System.currentTimeMillis() < end) {
            WinTouch.scheduleScan()
            Thread.sleep(50)
        }
        assertEquals(0, WinTouch.hookedCount)
        assertEquals("the hook outlived its window", -1, WinTouchNative.nState(h.hwnd))
    }

    @Test
    fun `switched off, the window is as Compose left it`() {
        val seen = Seen()
        TouchWindow { Buttons(seen) }.use { w ->
            val h = hook(w)
            assertTrue(WinTouchNative.nSetEnabled(h.hwnd, false))
            h.touch(0, intArrayOf(1, h.px(200f), h.px(60f), down))
            h.touch(0, intArrayOf(1, h.px(200f), h.px(60f), lifted))
            w.settle(300)
            assertEquals("the hook acted while switched off", 0, h.pressed)
            assertTrue(PointerType.Touch !in seen.types)
            // And on again.
            assertTrue(WinTouchNative.nSetEnabled(h.hwnd, true))
            h.touch(0, intArrayOf(2, h.px(200f), h.px(60f), down))
            h.touch(0, intArrayOf(2, h.px(200f), h.px(60f), lifted))
            w.until("a tap after switching back on") { seen.clicks.size == 1 }
        }
    }

    @Test
    fun `touch injected into Windows itself reaches the scene as a finger`() {
        // The whole road: Windows' own input stack, the window's messages,
        // the hook, the scene. Windows allows injection only on a desktop
        // that takes input; where it refuses, this says why and is skipped.
        val seen = Seen()
        TouchWindow { Buttons(seen) }.use { w ->
            hook(w)
            val init = WinTouchNative.nInjectInit(2)
            println("WinTouch: InitializeTouchInjection -> $init")
            assumeTrue("Windows would not start touch injection here (error $init)", init == 0)
            val (x, y) = w.onUi {
                w.window.toFront()
                w.window.requestFocus()
                val at = w.access.layer.locationOnScreen
                val scale = w.access.layer.contentScale
                ((at.x + 200) * scale).toInt() to ((at.y + 60) * scale).toInt()
            }
            w.settle(300)
            val first = WinTouchNative.nInjectTouch(intArrayOf(0, x, y, down))
            println("WinTouch: InjectTouchInput(down) -> $first")
            assumeTrue("Windows refused the injected touch (error $first)", first == 0)
            Thread.sleep(30)
            WinTouchNative.nInjectTouch(intArrayOf(0, x, y, moving))
            Thread.sleep(30)
            val last = WinTouchNative.nInjectTouch(intArrayOf(0, x, y, POINTER_FLAG_UP))
            println("WinTouch: InjectTouchInput(up) -> $last")
            w.until("the injected tap's click", timeoutMillis = 4000) { seen.clicks.isNotEmpty() }
            w.settle(400)
            println(WinTouch.describe())
            assertEquals("one tap, one click", listOf("first"), seen.clicks.toList())
            assertEquals("the tap arrived as a mouse\n" + seen.evidence(), setOf(PointerType.Touch), seen.pressers.toSet())
        }
    }
}
