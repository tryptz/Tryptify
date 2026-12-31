package androidx.compose.ui.platform

import android.app.ScreenGeneration
import android.content.Context
import android.content.res.Configuration
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.uikit.LocalUIView
import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.UIViewController
import platform.UIKit.addChildViewController
import platform.UIKit.didMoveToParentViewController
import platform.UIKit.removeFromParentViewController
import platform.UIKit.willMoveToParentViewController
import tf.tryptify.android.AppContext
import tf.tryptify.android.IosHost
import tf.tryptify.android.laterOnMain

// The Compose locals that exist on Android only. A dialog's content sees the
// same ones: composition locals go with it.

val LocalContext: ProvidableCompositionLocal<Context> = staticCompositionLocalOf { AppContext.current }
val LocalConfiguration: ProvidableCompositionLocal<Configuration> = compositionLocalOf { Configuration.current() }
val LocalView: ProvidableCompositionLocal<View> = staticCompositionLocalOf { error("CompositionLocal LocalView not present") }

/** A view that Compose draws in: a ComposeUIViewController inside an Android view. */
open class ComposeView(context: Context) : ViewGroup(context) {
    constructor(context: Context, attrs: AttributeSet?) : this(context)

    private var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var controller: UIViewController? = null

    fun setContent(content: @Composable () -> Unit) {
        this.content = content
        // The root's child before the root is on screen, so that UIKit tells it
        // of appearing together with the root. Compose waits for the window itself.
        if (isAttachedToWindow || IosHost.rootViewController != null) begin()
    }

    /** iOS's Compose runs each controller on a recomposer of its own; one from outside is not taken. */
    fun setParentCompositionContext(parent: CompositionContext?) = Unit
    fun disposeComposition() = end()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (content != null) begin()
    }

    // Not ended when it leaves the window: a page of iOS's over the whole screen
    // (Safari's) takes the app's views out of it for as long as it is up.

    override fun placeChildren() { controller?.view?.setFrame(uiView.bounds) }

    private fun begin() {
        if (controller != null) return
        val made = ComposeUIViewController(configure = {
            // The shell's Info.plist has the key this looks for; a build without it should still start.
            enforceStrictPlistSanityCheck = false
        }) { AndroidLocals(context) { content?.invoke() } }
        controller = made
        val parent = IosHost.rootViewController
        parent?.addChildViewController(made)
        made.view.setFrame(uiView.bounds)
        made.view.backgroundColor = UIColor.clearColor
        uiView.addSubview(made.view)
        if (parent != null) made.didMoveToParentViewController(parent)
    }

    private fun end() {
        val made = controller ?: return
        controller = null
        made.willMoveToParentViewController(null)
        made.view.removeFromSuperview()
        made.removeFromParentViewController()
    }
}

/** The UIView Compose draws in, as the app's code asks for it: its window, its display, its activity. */
private class CompositionView(context: Context, private val under: UIView) : View(context) {
    override fun onCreateUiView(): UIView = under
}

/** What an Android composition starts with, around [content]. For a root of the app's own, too. */
@Composable
fun AndroidLocals(context: Context, content: @Composable () -> Unit) {
    val activity = context as? ComponentActivity
    val under = LocalUIView.current
    val view = remember(under, context) { CompositionView(context, under) }
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val screens = remember { Screens() }
    // Read anew with each language too: the locale is in it.
    val configuration = remember(size, density, dark, screens.shown) {
        Configuration.of(size.width / density.density, size.height / density.density, density.density, density.fontScale, dark)
    }
    DisposableEffect(screens) {
        val stop = ScreenGeneration.listen { screens.again() }
        onDispose { stop() }
    }
    val locals = arrayOf(LocalContext provides context, LocalView provides view, LocalConfiguration provides configuration)
    if (!screens.shown) return
    val registry = remember { screens.registry() }
    val inner: @Composable () -> Unit = {
        CompositionLocalProvider(*locals, LocalSaveableStateRegistry provides registry, content = content)
    }
    if (activity == null) inner() else {
        // The activity's own: they go by the host, which knows of iOS's sheets over the app.
        CompositionLocalProvider(
            LocalActivity provides activity,
            LocalLifecycleOwner provides activity,
            LocalViewModelStoreOwner provides activity,
            LocalSavedStateRegistryOwner provides activity,
            content = inner,
        )
    }
}

/**
 * The app's screens, laid out anew when the language changes: taken away for
 * a moment and put back with what they had saved, as Android does with an
 * activity.
 */
private class Screens {
    var shown by mutableStateOf(true)
        private set
    private var saved: Map<String, List<Any?>>? = null
    private var now: SaveableStateRegistry? = null

    fun registry(): SaveableStateRegistry = SaveableStateRegistry(saved) { true }.also { now = it; saved = null }

    fun again() {
        saved = now?.performSave()
        shown = false
        laterOnMain(32) { shown = true }
    }
}

/**
 * Android's dispatcher for its composition. iOS's Compose keeps its frame
 * clock to itself, so there is none in here, and the app's frame limit, which
 * asks for one, leaves the rate to iOS.
 */
class AndroidUiDispatcher private constructor() {
    companion object {
        val CurrentThread: CoroutineContext get() = Dispatchers.Main
        val Main: CoroutineContext get() = Dispatchers.Main
    }
}

/** For a composition on a clock of the app's own; see [ComposeView.setParentCompositionContext]. */
fun View.createLifecycleAwareWindowRecomposer(coroutineContext: CoroutineContext = Dispatchers.Main, lifecycle: Lifecycle? = null): Recomposer =
    Recomposer(coroutineContext)
