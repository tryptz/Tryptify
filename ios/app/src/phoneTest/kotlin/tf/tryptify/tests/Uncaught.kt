package tf.tryptify.tests

import java.lang.Thread

/**
 * An exception nobody catches on a thread or in a coroutine is printed, as the
 * JVM the phone's tests run on does. Kotlin/Native would end the whole run,
 * and with it every test still to come. Set before the first test: a file's
 * other properties are set only when it is first used.
 */
@Suppress("DEPRECATION", "unused")
@OptIn(ExperimentalStdlibApi::class)
@EagerInitialization
private val printed = Thread.setDefaultUncaughtExceptionHandler { thread, e ->
    println("Uncaught on ${thread.name}: ${e.stackTraceToString()}")
}
