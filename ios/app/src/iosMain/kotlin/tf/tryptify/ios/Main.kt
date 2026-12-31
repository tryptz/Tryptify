package tf.tryptify.ios

import android.media.AudioManager
import coil3.SingletonImageLoader
import kotlinx.cinterop.COpaquePointer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import platform.UIKit.UIViewController
import tf.monochrome.android.MonochromeApp
import tf.monochrome.android.ui.main.MainActivity
import tf.tryptify.android.IosHost
import tf.tryptify.android.StoragePaths
import tf.tryptify.android.WorkerRegistry
import tf.tryptify.di.Graph
import tf.tryptify.di.newGraph
import tf.tryptify.jvm.Jni
import tf.tryptify.selftest.SelfTest

// What the shell calls (docs/ios-port.md). The app starts as it does on
// Android: the application, then its one activity, both the phone's own.

fun installNative(find: COpaquePointer, free: COpaquePointer) = Jni.install(find, free)

/** The window's root. The scene may be made anew while the app lives on: the same one again. */
fun MainViewController(): UIViewController {
    IosHost.rootViewController?.let { return it }
    IosHost.prepare()
    AudioManager.install()
    val graph = newGraph()
    Graph.install(graph)
    graph.registerServices()
    graph.registerWorkers()
    val application = IosHost.start {
        // Android finds the loader through the application; Coil has to be told here.
        MonochromeApp().also { app -> SingletonImageLoader.setSafe { app.newImageLoader(it) } }
    } as MonochromeApp
    firstStart(application)
    WorkerRegistry.ready()
    return IosHost.open { MainActivity().also { graph.inject(it) } }.also { SelfTest.start() }
}

/** A link, or a file to play. Before the window is there it waits for it. */
fun openUrl(url: String) { IosHost.openUrl(url) }

// The stand-ins hear of these from iOS themselves (IosHost).
fun didEnterBackground() = Unit
fun willEnterForeground() = Unit

/**
 * On Android the library is what the system's index has. There is no such
 * index here, only the folders the listener names, so a new install starts
 * with the one they can put songs in: Tryptify's own, in Files. Once: a
 * listener who removes it has removed it.
 */
private fun firstStart(app: MonochromeApp) {
    val seen = app.getSharedPreferences("tryptify_ios", 0)
    if (seen.getBoolean("own_folder_added", false)) return
    CoroutineScope(Dispatchers.Default).launch {
        app.preferencesProvider.get().addUserFolderRoot(StoragePaths.PRIMARY)
        seen.edit().putBoolean("own_folder_added", true).apply()
    }
}
