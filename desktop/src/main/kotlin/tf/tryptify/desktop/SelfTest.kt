package tf.tryptify.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import tf.tryptify.desktop.pages.AppVersion
import tf.tryptify.desktop.shell.Section
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.strings.StringTable
import tf.tryptify.desktop.touch.NativeLibraries
import tf.tryptify.desktop.touch.WinTouch
import java.awt.Window
import java.io.File

/**
 * `Tryptify.exe --selftest=<file>`: the packaged app checking itself on the
 * machine it was just built on. It answers what no unit test can: does the
 * installed program start, with its own Java, find its touch library and
 * its strings, and get its hook into its own window.
 *
 * It writes a line a check and ends with `selftest: passed` or `failed`.
 */
internal object SelfTest {

    suspend fun run(window: Window, shell: ShellState, reportPath: String): Int {
        val lines = ArrayList<String>()
        var failed = false
        fun check(name: String, ok: Boolean, detail: String = "") {
            lines += "${if (ok) "ok  " else "FAIL"} $name${if (detail.isNotEmpty()) ": $detail" else ""}"
            if (!ok) failed = true
        }
        fun note(text: String) {
            lines += "     $text"
        }

        try {
            delay(1500) // the first frames
            note("version ${AppVersion.name}, java ${System.getProperty("java.version")} (${System.getProperty("java.vendor")}), ${System.getProperty("os.name")} ${System.getProperty("os.arch")}")
            check("the window is showing", window.isShowing, "${window.width}x${window.height}")
            check("the version is in the build", AppVersion.name != "dev", AppVersion.name)

            val languages = StringTable.FOLDERS.keys.map { StringTable.load(it) }
            check(
                "all eight languages load",
                languages.size == 8 && languages.all { it.has("tab_home") && it.has("desktop_shortcuts") },
                languages.joinToString(" ") { "${it.language}=${it["tab_home"]}" },
            )

            shell.nav.go(Section.Settings)
            delay(300)
            check("navigation moves", shell.nav.current == Section.Settings && shell.nav.canGoBack)
            shell.nav.back()

            if (NativeLibraries.isWindows) {
                val status = WinTouch.status
                check("touch is on", status is WinTouch.Status.Active, status.toString())
                WinTouch.scheduleScan()
                var hooked = false
                repeat(40) {
                    if (!hooked) {
                        hooked = WinTouch.targetOf(window) != null
                        if (!hooked) delay(100)
                    }
                }
                check("the window is hooked", hooked, "hooked surfaces: ${WinTouch.hookedCount}")
                WinTouch.describe().lines().forEach(::note)
            } else {
                note("not Windows: touch is ${WinTouch.status}")
            }
        } catch (t: Throwable) {
            check("the self-test ran", false, t.toString())
        }

        lines += if (failed) "selftest: failed" else "selftest: passed"
        val text = lines.joinToString(System.lineSeparator()) + System.lineSeparator()
        print(text)
        if (reportPath.isNotBlank()) {
            withContext(Dispatchers.IO) { runCatching { File(reportPath).writeText(text) } }
        }
        return if (failed) 1 else 0
    }
}
