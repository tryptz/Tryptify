package tf.tryptify.android

import android.app.Activity
import android.app.Application
import android.app.ApplicationHost
import android.content.ActivityNotFoundException
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.PreferenceFiles
import android.net.NetworkPath
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationDidReceiveMemoryWarningNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIApplicationWillTerminateNotification
import platform.UIKit.UIColor
import platform.UIKit.UIInterfaceOrientationMaskAll
import platform.UIKit.UIInterfaceOrientationMaskAllButUpsideDown
import platform.UIKit.UIInterfaceOrientationMaskLandscape
import platform.UIKit.UIInterfaceOrientationMaskLandscapeLeft
import platform.UIKit.UIInterfaceOrientationMaskPortrait
import platform.UIKit.UIInterfaceOrientationMaskPortraitUpsideDown
import platform.UIKit.UIStatusBarStyleDarkContent
import platform.UIKit.UIStatusBarStyleLightContent
import platform.UIKit.UIUserInterfaceIdiomPad
import platform.UIKit.UIDevice
import platform.UIKit.UIView
import platform.UIKit.UIViewController
import platform.UIKit.UIWindowScene
import platform.UIKit.UIWindowSceneGeometryPreferencesIOS
import platform.UIKit.setNeedsUpdateOfHomeIndicatorAutoHidden
import platform.UIKit.setNeedsUpdateOfSupportedInterfaceOrientations
import platform.objc.class_addMethod
import platform.objc.object_getClass
import platform.objc.sel_registerName
import tf.tryptify.jvm.SecretKeys
import android.content.pm.ActivityInfo

/** The one application context, for code that has none in hand. */
object AppContext {
    val current: Context get() = ApplicationHost.applicationContext
}

/**
 * Between iOS and the app's Android manner of life.
 *
 * The app's root calls [prepare] before anything else of the app is made,
 * [start] with the application, and [open] with the activity; the controller
 * that gives is the window's root. Links and files that iOS hands over go to
 * [openUrl]. The rest (coming to the front, going to the background, low
 * memory) is heard here from iOS itself.
 */
object IosHost {
    /** The controller the app lives in; pickers and sheets are presented from its top. */
    var rootViewController: UIViewController? = null
        private set

    private var prepared = false
    private var opened: (() -> Activity)? = null
    private val waiting = ArrayList<Intent>()

    var isForeground: Boolean = false
        private set

    private val foreground = ArrayList<() -> Unit>()
    private val background = ArrayList<() -> Unit>()

    /** Told on the main thread each time the app comes to the front or leaves it. */
    fun onForeground(block: () -> Unit) { foreground += block }
    fun onBackground(block: () -> Unit) { background += block }

    /** Paths, language, keys and services of the system. Main thread; more than once is once. */
    fun prepare() {
        if (prepared) return
        prepared = true
        StoragePaths.install()
        onForeground { StoragePaths.lookAgain() }
        SecretKeys.vault = KeychainVault
        AppLocales.install()
        Notices.install()
        NetworkPath.start()
        // Read here once: a drawing thread that asked later would wait for the main one, which may be waiting for it.
        android.view.Display.main.mode
        // The same: the first lifecycle there is asks the main thread who it is.
        androidx.lifecycle.ProcessLifecycleOwner.get()
        listen()
    }

    /** Makes the application and runs its onCreate. */
    fun start(application: () -> Application): Application {
        prepare()
        return ApplicationHost.start(application)
    }

    /** Makes the activity, with its window, and gives the controller to show. */
    fun open(activity: () -> Activity): UIViewController {
        prepare()
        opened = activity
        val root = HostController()
        rootViewController = root
        val first = waiting.removeFirstOrNull() ?: AppContext.current.run { packageManager.getLaunchIntentForPackage(packageName) } ?: Intent()
        val made = ApplicationHost.open(activity, first)
        root.show(made)
        // Links that came before there was anyone to take them.
        waiting.toList().also { waiting.clear() }.forEach { deliver(it) }
        WorkerRegistry.ready()
        return root
    }

    /** A link or file iOS opened the app with. False: nothing here can take it. */
    fun openUrl(url: String): Boolean {
        val parsed = NSURL.URLWithString(url) ?: return false
        val intent = if (parsed.isFileURL()) {
            val path = StoragePaths.adopt(parsed, isFolder = false)
            val uri = Documents.uriOf(path) ?: return false
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, MimeTypeMap.typeOfName(path))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
        }
        onMain {
            WebSheets.dismiss()
            if (ApplicationHost.activity == null) waiting += intent else deliver(intent)
        }
        return true
    }

    /** To the activity that is there, as Android does for launchMode singleTop. */
    internal fun deliver(intent: Intent) {
        val activity = ApplicationHost.activity ?: throw ActivityNotFoundException("The app is not open")
        activity.onNewIntent(intent)
    }

    // --- What the activity's window asks of iOS

    internal var statusBarHidden = false
        set(value) { if (field != value) { field = value; changed() } }
    internal var statusBarDark = false
        set(value) { if (field != value) { field = value; changed() } }

    /** Android's orientation number, as iOS's set of the ways the phone may be held. */
    internal var orientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        set(value) {
            if (field == value) return
            field = value
            onMain { turn() }
        }

    internal val orientationMask: ULong
        get() = when (orientation) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_NOSENSOR -> UIInterfaceOrientationMaskPortrait
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE -> UIInterfaceOrientationMaskLandscape
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE -> UIInterfaceOrientationMaskLandscapeLeft
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT ->
                if (isPad) UIInterfaceOrientationMaskPortrait or UIInterfaceOrientationMaskPortraitUpsideDown
                else UIInterfaceOrientationMaskPortrait
            else -> if (isPad) UIInterfaceOrientationMaskAll else UIInterfaceOrientationMaskAllButUpsideDown
        }

    private val isPad: Boolean by lazy { UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad }

    private fun changed() = onMain {
        rootViewController?.setNeedsStatusBarAppearanceUpdate()
        rootViewController?.setNeedsUpdateOfHomeIndicatorAutoHidden()
    }

    private fun turn() {
        val root = rootViewController ?: return
        root.setNeedsUpdateOfSupportedInterfaceOrientations()
        val scene: UIWindowScene = root.viewIfLoaded?.window?.windowScene ?: return
        // Only a way that is asked for turns the phone; back to "any" waits for the hand.
        if (orientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED || orientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR) return
        scene.requestGeometryUpdateWithPreferences(UIWindowSceneGeometryPreferencesIOS(interfaceOrientations = orientationMask)) {
            Log.w("IosHost", "the screen was not turned: ${it?.localizedDescription}")
        }
    }

    private fun listen() {
        val center = NSNotificationCenter.defaultCenter
        fun on(name: String?, block: () -> Unit) {
            center.addObserverForName(name, null, NSOperationQueue.mainQueue) { _ -> block() }
        }
        isForeground = UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateBackground
        on(UIApplicationWillEnterForegroundNotification) {
            isForeground = true
            ApplicationHost.toStarted()
            foreground.toList().forEach { it() }
        }
        on(UIApplicationDidBecomeActiveNotification) {
            isForeground = true
            ApplicationHost.toResumed()
        }
        on(UIApplicationWillResignActiveNotification) { ApplicationHost.toPaused() }
        on(UIApplicationDidEnterBackgroundNotification) {
            isForeground = false
            ApplicationHost.toStopped()
            background.toList().forEach { it() }
            ApplicationHost.trimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            PreferenceFiles.flush()
        }
        on(UIApplicationDidReceiveMemoryWarningNotification) {
            ApplicationHost.trimMemory(
                if (isForeground) ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL else ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
            )
        }
        on(UIApplicationWillTerminateNotification) { PreferenceFiles.flush() }
    }
}

/** Holds the activity's view, edge to edge, and answers iOS for its window. */
internal class HostController : UIViewController(nibName = null, bundle = null) {
    private var content: UIView? = null

    init {
        addAnswers()
    }

    fun show(activity: Activity) {
        view.backgroundColor = UIColor.blackColor
        content = activity.window.decorView.uiView.also {
            it.setFrame(view.bounds)
            view.addSubview(it)
        }
    }

    override fun viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        content?.setFrame(view.bounds)
    }

    override fun prefersStatusBarHidden(): Boolean = IosHost.statusBarHidden
    override fun preferredStatusBarStyle(): Long =
        if (IosHost.statusBarDark) UIStatusBarStyleDarkContent else UIStatusBarStyleLightContent

    /**
     * Two more that UIKit asks a controller. Its header adds them in a
     * category, where Kotlin cannot override: the class is given them by name.
     */
    private fun addAnswers() {
        if (answered) return
        answered = true
        val type = object_getClass(this)
        val ways = staticCFunction { _: COpaquePointer?, _: COpaquePointer? -> IosHost.orientationMask }
        class_addMethod(type, sel_registerName("supportedInterfaceOrientations"), ways.reinterpret(), "Q@:")
        val bar = staticCFunction { _: COpaquePointer?, _: COpaquePointer? -> IosHost.statusBarHidden }
        class_addMethod(type, sel_registerName("prefersHomeIndicatorAutoHidden"), bar.reinterpret(), "B@:")
    }
}

/** Whether [HostController]'s class has been given its two extra answers. */
private var answered = false
