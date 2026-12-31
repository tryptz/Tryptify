package tf.tryptify.io

import kotlinx.cinterop.staticCFunction
import platform.posix.atexit
import platform.posix.remove

/** The files File.deleteOnExit names. iOS mostly ends an app without this, as Android does. */
internal object ExitFiles {
    private val lock = Lock()
    private val paths = LinkedHashSet<String>()
    private var registered = false

    fun add(path: String) = lock.with {
        paths.add(path)
        if (!registered) {
            registered = true
            atexit(staticCFunction<Unit> { removeAll() })
        }
        Unit
    }

    private fun removeAll() {
        // The last made first, so a folder is empty when its turn comes.
        paths.toList().asReversed().forEach { remove(it) }
    }
}
