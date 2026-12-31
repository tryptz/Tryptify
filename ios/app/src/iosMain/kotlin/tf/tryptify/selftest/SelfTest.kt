package tf.tryptify.selftest

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.NSLock
import platform.Foundation.NSLog
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.posix.abort
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fputs
import platform.posix.remove
import tf.monochrome.android.data.db.dao.LyricsCacheDao
import tf.monochrome.android.data.local.db.LocalMediaDao
import tf.monochrome.android.data.local.scanner.ScanCoordinator
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.visualizer.ProjectMAssetInstaller
import tf.tryptify.android.StoragePaths
import tf.tryptify.di.Graph
import tf.tryptify.jvm.Thread
import tf.tryptify.media.output.AudioOutputs

/**
 * The app tries itself, when it is started with --selftest: the parts it
 * stands on, a song of each kind, the visualizer, then every main screen.
 * ios/shell/simulator.sh starts it so on a simulated iPhone and reads what it
 * writes to Documents/selftest.log (and to iOS's log), a line each:
 *
 *     run name              it began: the last one, when the app fell in it
 *     ok name ms note
 *     FAIL name reason
 *     screen: name          that screen is up: the moment for a picture of it
 *     note: / crash: / stuck:
 *     selftest: passed      or "selftest: failed n": the last line
 *
 * More arguments: --selftest-go-on takes the log up where the last run ended,
 * past the check the app fell in; --selftest-url=http://... is a server that
 * has the test songs and /hello (ios/shell/selftest/server.py).
 */
object SelfTest {
    private val arguments = NSProcessInfo.processInfo.arguments.map { it.toString() }
    val asked: Boolean = "--selftest" in arguments
    internal val server: String? = arguments.firstOrNull { it.startsWith("--selftest-url=") }?.substringAfter('=')

    /** Its threads are its own: one of the app's that hangs must not stop it. */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** What the check under way is at, for one that never ends. */
    @Volatile
    internal var at = ""

    /** After the app has started. Main thread. */
    fun start() {
        if (!asked) return
        AudioOutputs.tap = Ear
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            Report.line("crash: on ${thread.name}: " + e.stackTraceToString().lineSequence().map { it.trim() }.take(16).joinToString(" | "))
            before?.uncaughtException(thread, e)
        }
        scope.launch(threadNamed("selftest")) { run() }
    }

    private suspend fun run() {
        val ended = if ("--selftest-go-on" in arguments) Report.takeUp() else Report.begin()
        // Past the welcome screens, each time: the first check asks for it again.
        for (check in partChecks() + songChecks() + streamChecks() + visualizerChecks() + screenChecks()) {
            if (check.name !in ended) one(check)
        }
        val failed = Report.failures()
        Report.line(if (failed == 0) "selftest: passed" else "selftest: failed $failed")
    }

    private suspend fun one(check: Check) {
        at = ""
        Report.line("run ${check.name}")
        val began = TimeSource.Monotonic.markNow()
        val thread = threadNamed("selftest ${check.name}")
        val work = scope.async(thread) { runCatching { check.body() } }
        // Waited for from outside: a check stuck in a call that never returns cannot be cancelled.
        val result = withTimeoutOrNull(check.seconds * 1000L) { work.await() }
        val where = if (at.isEmpty()) "" else " (at $at)"
        if (result == null) {
            work.cancel()
            Report.line("FAIL ${check.name} not done after ${check.seconds} s$where")
            if (!mainAnswers(10_000)) {
                // Nothing after this could tell anything. Ended so that iOS writes down where every thread stands.
                Report.line("stuck: the main thread does not answer")
                abort()
            }
            return
        }
        thread.close()
        result.fold(
            { note -> Report.line("ok ${check.name} ${began.elapsedNow().inWholeMilliseconds}" + if (note.isNullOrEmpty()) "" else " $note") },
            { e ->
                val why = if (e is IllegalStateException) "" else "${e::class.simpleName}: "
                Report.line("FAIL ${check.name} $why${e.message}$where")
                if (e !is IllegalStateException) Report.aside(e.stackTraceToString())
            },
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
    private fun threadNamed(name: String) = newSingleThreadContext(name)

    internal suspend fun mainAnswers(withinMs: Long): Boolean =
        withTimeoutOrNull(withinMs) { scope.async(Dispatchers.Main) { true }.await() } ?: false
}

/** One thing tried. [body] throws when it is not so, and may give a few words for the log. */
internal class Check(val name: String, val seconds: Int, val body: suspend () -> String?)

internal suspend fun <T> onMainThread(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }

/** Waits for [ready], asked on the main thread. [late] says what there is instead. */
internal suspend fun until(seconds: Int, late: suspend () -> String, ready: suspend () -> Boolean) {
    val began = TimeSource.Monotonic.markNow()
    while (!onMainThread { ready() }) {
        if (began.elapsedNow().inWholeSeconds >= seconds) error("not after $seconds s: " + onMainThread { late() })
        delay(50)
    }
}

internal fun Throwable.orCancel(): Throwable = if (this is CancellationException) throw this else this

/** What the checks ask the graph for. */
@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface SelfTestParts {
    fun preferences(): PreferencesManager
    fun lyrics(): LyricsCacheDao
    fun library(): LocalMediaDao
    fun scans(): ScanCoordinator
    fun http(): HttpClient
    fun presets(): ProjectMAssetInstaller
    fun music(): tf.monochrome.android.data.repository.MusicRepository
}

internal val parts: SelfTestParts get() = Graph.current.entryPoint(SelfTestParts::class) as SelfTestParts

/** Documents/selftest.log. Each line is written through at once, so a crash takes none with it. */
internal object Report {
    private val path = StoragePaths.documents + "/selftest.log"
    private val lock = NSLock()

    fun line(text: String) {
        val one = text.replace('\n', ' ')
        lock.lock()
        val file = fopen(path, "a")
        if (file != null) {
            fputs(one + "\n", file)
            fclose(file)
        }
        lock.unlock()
        aside(one)
    }

    /** For iOS's log alone. */
    fun aside(text: String) = NSLog("[selftest] $text".replace("%", "%%"))

    fun begin(): Set<String> {
        remove(path)
        return emptySet()
    }

    private fun lines(): List<String> =
        NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)?.toString().orEmpty().lines()

    private fun results(): List<String> = lines().filter { it.startsWith("ok ") || it.startsWith("FAIL ") }

    fun failures(): Int = results().count { it.startsWith("FAIL ") }

    /** The checks the runs before this one have been through; the one that ended the last run has failed. */
    fun takeUp(): Set<String> {
        val ended = results().mapTo(HashSet()) { it.split(' ')[1] }
        val last = lines().lastOrNull { it.startsWith("run ") }?.substringAfter(' ')
        if (last != null && ended.add(last)) line("FAIL $last the app ended here")
        return ended
    }
}
