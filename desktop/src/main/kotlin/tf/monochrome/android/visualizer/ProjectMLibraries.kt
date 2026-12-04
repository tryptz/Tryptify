package tf.monochrome.android.visualizer

import tf.tryptify.desktop.touch.NativeLibraries

/**
 * projectM's libraries on Windows: the files beside the program
 * (`desktop/native/visualizer`), found and loaded by the app's own loader,
 * never by name from the PATH. The phone has a file of this name that asks
 * its APK.
 */
internal object ProjectMLibraries {
    /** Loads them; throws, saying which file and where it was looked for, when one is not there. */
    fun load(): Boolean {
        NativeLibraries.loadVisualizer().getOrThrow()
        return true
    }
}
