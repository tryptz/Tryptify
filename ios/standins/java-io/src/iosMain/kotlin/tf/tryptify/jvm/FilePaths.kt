package tf.tryptify.jvm

import kotlin.concurrent.Volatile

/**
 * Where a path the app keeps is on this iPhone today.
 *
 * The phone's code stores paths such as "/storage/emulated/0/Music/a.flac" in
 * its database, and an iPhone moves the app's own folder at every update. So
 * a path keeps the name the app gave it, and is turned into the real one only
 * where the system is asked: every call to the file system in java.io and
 * java.nio.file, and anywhere a path is handed to Apple's frameworks or C++.
 *
 * android-core sets [translate] at start.
 */
object FilePaths {
    @Volatile
    var translate: (String) -> String = { it }

    fun real(path: String): String = translate(path)
}
