package tf.tryptify.android

import platform.Foundation.NSThread
import platform.UIKit.UIApplication
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_sync
import platform.darwin.dispatch_time

/** Runs at once on the main thread, or as soon as it is free from any other. */
fun onMain(block: () -> Unit) {
    if (NSThread.isMainThread) block() else dispatch_async(dispatch_get_main_queue()) { block() }
}

/** After what the main thread has on hand, even when called from it. */
fun laterOnMain(delayMs: Long = 0, block: () -> Unit) {
    if (delayMs <= 0) dispatch_async(dispatch_get_main_queue()) { block() }
    else dispatch_after(dispatch_time(DISPATCH_TIME_NOW, delayMs * NSEC_PER_MSEC.toLong()), dispatch_get_main_queue()) { block() }
}

/** UIKit answers on the main thread only; a worker that asks waits for it. */
fun <T> askMain(block: () -> T): T {
    if (NSThread.isMainThread) return block()
    var result: Result<T>? = null
    dispatch_sync(dispatch_get_main_queue()) { result = runCatching(block) }
    return result!!.getOrThrow()
}

/** The window the app is in. Main thread. */
internal fun currentWindow(): UIWindow? {
    val scenes = UIApplication.sharedApplication.connectedScenes.mapNotNull { it as? UIWindowScene }
    val scene = scenes.firstOrNull { it.activationState == UISceneActivationStateForegroundActive } ?: scenes.firstOrNull()
    val windows = scene?.windows?.mapNotNull { it as? UIWindow }.orEmpty()
    return windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull()
}

/** The controller on top of the app, which is the one that may present another. Main thread. */
internal fun topController(): UIViewController? {
    var top = IosHost.rootViewController ?: currentWindow()?.rootViewController ?: return null
    while (true) {
        val next = top.presentedViewController ?: return top
        if (next.isBeingDismissed()) return top
        top = next
    }
}
