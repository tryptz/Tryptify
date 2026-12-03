package tf.tryptify.desktop.touch

import org.jetbrains.skiko.SkiaLayer
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.HierarchyEvent
import java.awt.event.WindowEvent
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fingers and pens for every Compose window of the app, on Windows.
 *
 * [start] once, before or after the first window; from then on each Compose
 * surface that appears is hooked (a dialog is a window of its own, with a
 * surface of its own), and one whose native window was made again (AWT does
 * that when a window is taken off screen and shown again) is hooked again.
 *
 * It only ever adds: when anything it needs is missing (not Windows, the
 * library will not load, a later Compose has moved its scene) [status] says
 * why and the app runs as Compose for Desktop always has, with Windows
 * turning a finger into a mouse. Nothing here may throw into the app.
 */
object WinTouch {

    sealed interface Status {
        data object NotStarted : Status
        data object NotWindows : Status
        data class Unavailable(val reason: String) : Status
        data class Active(val library: String) : Status
    }

    @Volatile
    var status: Status = Status.NotStarted
        private set

    internal class Target(
        val token: Int,
        val access: ComposeSceneAccess,
        val injector: TouchInjector,
        val hwnd: Long,
    ) {
        val layer: SkiaLayer get() = access.layer
    }

    private val targets = ConcurrentHashMap<Int, Target>()
    private val nextToken = AtomicInteger(1)
    private val scanPosted = AtomicBoolean(false)
    private var listener: AWTEventListener? = null
    private val keyboard = TouchKeyboard { hwnd, show -> WinTouchNative.nTouchKeyboard(hwnd, show) }

    /** Any thread; calling it again changes nothing. */
    @Synchronized
    fun start(): Status {
        if (status is Status.Active) return status
        status = begin()
        log("$status")
        if (status is Status.Active) scheduleScan()
        return status
    }

    private fun begin(): Status {
        if (!NativeLibraries.isWindows) return Status.NotWindows
        if (System.getProperty("tryptify.touch") == "off") return Status.Unavailable("switched off (-Dtryptify.touch=off)")
        ComposeSceneAccess.unsupportedReason?.let {
            return Status.Unavailable("this Compose keeps its scene elsewhere: $it")
        }
        val library = NativeLibraries.loadTouch().getOrElse {
            return Status.Unavailable("the touch library did not load: ${it.message ?: it}")
        }
        WinTouchNative.sink = ::onFrame
        val l = AWTEventListener { e ->
            when (e) {
                is WindowEvent -> scheduleScan()
                is HierarchyEvent -> {
                    val changed = e.changeFlags and
                        (HierarchyEvent.DISPLAYABILITY_CHANGED or HierarchyEvent.SHOWING_CHANGED).toLong()
                    if (changed != 0L) scheduleScan()
                }
            }
        }
        Toolkit.getDefaultToolkit().addAWTEventListener(l, AWTEvent.WINDOW_EVENT_MASK or AWTEvent.HIERARCHY_EVENT_MASK)
        listener = l
        return Status.Active(library.name)
    }

    /** Takes every hook out again. For tests, and a setting that turns touch off. */
    @Synchronized
    fun stop() {
        listener?.let { Toolkit.getDefaultToolkit().removeAWTEventListener(it) }
        listener = null
        if (status is Status.Active) {
            for (t in targets.values.toList()) forget(t)
            status = Status.NotStarted
        }
        targets.clear()
    }

    /** Looks for new windows now instead of at the next window event. Any thread. */
    fun scheduleScan() {
        if (scanPosted.compareAndSet(false, true)) EventQueue.invokeLater(::scan)
    }

    private fun scan() {
        scanPosted.set(false)
        if (status !is Status.Active) return
        val live = ArrayList<Pair<ComposeSceneAccess, Long>>()
        for (window in Window.getWindows()) {
            if (!window.isDisplayable) continue
            for (access in ComposeSceneAccess.findAll(window)) {
                val hwnd = handleOf(access.layer)
                if (hwnd != 0L) live += access to hwnd
            }
        }
        // Old hooks go before new ones are made: Windows hands a closed
        // window's handle out again, and taking the old hook out afterwards
        // would take the new window's.
        for (t in targets.values.toList()) {
            if (live.none { (access, hwnd) -> access.layer === t.layer && hwnd == t.hwnd }) forget(t)
        }
        for ((access, hwnd) in live) {
            if (targets.values.none { it.layer === access.layer }) hook(access, hwnd)
        }
    }

    private fun handleOf(layer: SkiaLayer): Long =
        try {
            if (layer.isDisplayable && layer.isShowing) layer.contentHandle else 0L
        } catch (_: Throwable) {
            // No native window yet, or not any more.
            0L
        }

    private fun hook(access: ComposeSceneAccess, hwnd: Long) {
        val token = nextToken.getAndIncrement()
        val injector = TouchInjector(access)
        val target = Target(token, access, injector, hwnd)
        // In the table before the hook is in: a frame may come at once.
        targets[token] = target
        val ok = try {
            WinTouchNative.nInstall(hwnd, token) && WinTouchNative.nSetEnabled(hwnd, true)
        } catch (t: Throwable) {
            log("hooking failed: $t")
            false
        }
        if (!ok) {
            targets.remove(token)
            log("a window could not be hooked; it gets Windows' mouse for touch")
            return
        }
        injector.onAllLifted = { keyboard.afterTouch(target) }
        log("hooked a window: ${runCatching { WinTouchNative.nDescribe(hwnd) }.getOrDefault("?")}")
    }

    private fun forget(target: Target) {
        targets.remove(target.token)
        keyboard.forget(target)
        target.injector.cancelAll()
        // A window that is gone took its hook with it (WM_NCDESTROY); this
        // is for one that is still there.
        runCatching { WinTouchNative.nUninstall(target.hwnd) }
    }

    private fun onFrame(token: Int, ageMillis: Int, clientW: Int, clientH: Int, contacts: IntArray): Boolean {
        val target = targets[token] ?: return false
        val time = System.currentTimeMillis() - ageMillis.coerceIn(0, 1000)
        target.injector.offer(SurfaceFrame(WinTouchNative.decode(contacts, time), clientW, clientH))
        return true
    }

    /** The hooked surface of [window], for the self-test and the tests. */
    internal fun targetOf(window: Window): Target? {
        val layers = ComposeSceneAccess.findAll(window).map { it.layer }
        return targets.values.firstOrNull { t -> layers.any { it === t.layer } }
    }

    /** How many surfaces are hooked right now. */
    val hookedCount: Int get() = targets.size

    /** The state of touch, a line a window, for the log and a bug report. */
    fun describe(): String = buildString {
        append("touch: ").append(status)
        for (t in targets.values) {
            append("\n  window ").append(t.token).append(": ")
            append(runCatching { WinTouchNative.nDescribe(t.hwnd) }.getOrDefault("?"))
            append(" | ").append(t.injector.stats)
        }
    }

    internal fun log(message: String) {
        System.err.println("WinTouch: $message")
    }
}
