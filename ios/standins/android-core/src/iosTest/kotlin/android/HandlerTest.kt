package android

import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.SystemClock
import java.lang.Runnable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSinceNow

class HandlerTest {
    private fun await(gate: NSCondition, done: () -> Boolean) {
        val until = NSDate.dateWithTimeIntervalSinceNow(5.0)
        gate.lock()
        while (!done() && gate.waitUntilDate(until)) Unit
        gate.unlock()
        assertTrue(done(), "timed out")
    }

    @Test fun inOrderOfTimeThenOfSending() {
        val thread = HandlerThread("order").apply { start() }
        val handler = Handler(thread.looper)
        val gate = NSCondition()
        val seen = ArrayList<String>()
        fun note(what: String) = Runnable { gate.lock(); seen += what; gate.broadcast(); gate.unlock() }
        val at = SystemClock.uptimeMillis() + 50
        handler.postAtTime(note("late"), at + 20)
        handler.postAtTime(note("a"), at)
        handler.postAtTime(note("b"), at)
        handler.post(note("now"))
        handler.postAtFrontOfQueue(note("front"))
        await(gate) { seen.size == 5 }
        assertEquals(setOf("now", "front"), seen.take(2).toSet())
        assertEquals(listOf("a", "b", "late"), seen.drop(2))
        assertTrue(thread.quitSafely())
        thread.join()
        assertFalse(handler.post(note("after")))
    }

    @Test fun removing() {
        val thread = HandlerThread("remove").apply { start() }
        val seen = ArrayList<Int>()
        val gate = NSCondition()
        val handler = object : Handler(thread.looper) {
            override fun handleMessage(msg: Message) { gate.lock(); seen += msg.what; gate.broadcast(); gate.unlock() }
        }
        val token = Any()
        val gone = Runnable { seen += -1 }
        handler.postDelayed(gone, 30)
        handler.postDelayed({ seen += -2 }, token, 30)
        handler.sendEmptyMessageDelayed(1, 30)
        handler.sendMessageDelayed(handler.obtainMessage(2, token), 30)
        handler.sendEmptyMessageDelayed(3, 60)
        assertTrue(handler.hasMessages(1))
        handler.removeCallbacks(gone)
        handler.removeCallbacksAndMessages(token)
        handler.removeMessages(1)
        await(gate) { seen.isNotEmpty() }
        assertEquals(listOf(3), seen)
        thread.quit()
    }

    @Test fun aThreadKnowsItsLooper() {
        val thread = HandlerThread("self").apply { start() }
        val gate = NSCondition()
        var mine: android.os.Looper? = null
        Handler(thread.looper).post { gate.lock(); mine = android.os.Looper.myLooper(); gate.broadcast(); gate.unlock() }
        await(gate) { mine != null }
        assertSame(thread.looper, mine)
        thread.quit()
    }
}
