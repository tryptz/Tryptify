package tf.monochrome.android.visualizer

/**
 * projectM's libraries on the phone: three of the APK's own. The Windows
 * build has a file of this name that finds its DLLs.
 */
internal object ProjectMLibraries {
    /** Loads them; throws when one is not there. */
    fun load(): Boolean {
        // Load deps in link order: core → playlist → our JNI bridge.
        // CMakeLists.txt pins DEBUG_POSTFIX="" on these, so one name
        // works for both debug and release and there's no scary
        // `dlopen failed` probe in logcat on launch.
        System.loadLibrary("projectM-4")
        System.loadLibrary("projectM-4-playlist")
        System.loadLibrary("monochrome_visualizer")
        return true
    }
}
