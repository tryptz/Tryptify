package tf.tryptify.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.modifier.modifierLocalConsumer
import androidx.compose.ui.modifier.modifierLocalOf
import androidx.compose.ui.modifier.modifierLocalProvider
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.delay
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSClassFromString
import platform.Foundation.setValue
import platform.QuartzCore.kCACornerCurveContinuous
import platform.UIKit.UIColor
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIVisualEffect
import platform.UIKit.UIVisualEffectView
import platform.UIKit.addChildViewController
import platform.UIKit.didMoveToParentViewController
import platform.UIKit.removeFromParentViewController
import platform.UIKit.willMoveToParentViewController
import platform.darwin.NSObjectMeta
import tf.tryptify.android.IosHost

// iOS's own glass, for the two bars that float over every page
// (docs/ios-port.md, "Apple's glass").
//
// It bends what lies behind it in the window, so it has to lie over the view
// Compose draws the app in, and what stands on it over the glass: the bar's
// content is drawn by a second, see-through Compose view inside the glass.

/**
 * Whether the bars here may be Apple's. Off but where the app's own bars are
 * (ios/port/edits, MonochromeNavHost): the Studio's preview shows the app's
 * glass, which is what its sliders move.
 */
val LocalAppleGlass = compositionLocalOf { false }

/** iOS 26's `UIGlassEffect`, asked for by name: the app starts on an iOS that has none. */
private val glassClass: NSObjectMeta? by lazy { NSClassFromString("UIGlassEffect") as? NSObjectMeta }

/** Whether a bar drawn here is Apple's glass. */
@Composable
fun appleGlass(): Boolean = LocalAppleGlass.current && glassClass != null

/**
 * False while the app shows a menu or a dialog of its own ([covered]): those
 * are drawn in the view the glass lies over, so it would stand in front of
 * them. The bars are the app's own glass meanwhile, and Apple's again once the
 * menu has faded away.
 */
@Composable
fun rememberBarsInFront(covered: Boolean): Boolean {
    var front by remember { mutableStateOf(!covered) }
    LaunchedEffect(covered) {
        if (!covered) delay(MENU_FADE_MS)
        front = !covered
    }
    return front && !covered
}

/** The longest a menu takes to go (GlassOverlayLayer's fade), and a little. */
private const val MENU_FADE_MS = 350L

/** How visible the row around a bar is. A layer's alpha does not reach a view of UIKit's. */
private val ModifierLocalFade = modifierLocalOf<() -> Float> { { 1f } }

/** Tells the bars inside that they fade with [opacity], read as it changes. */
@OptIn(ExperimentalComposeUiApi::class)
fun barsFade(opacity: () -> Float): Modifier = Modifier.modifierLocalProvider(ModifierLocalFade) { opacity }

/**
 * A pane of Apple's glass with [content] on it. [modifier] has to give it its
 * size: the glass does not measure what it holds. [dark] is the app's theme,
 * which need not be the phone's, and [tint] the listener's own glass colour.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AppleGlass(modifier: Modifier, corner: Dp, dark: Boolean, tint: Color?, content: @Composable () -> Unit) {
    val locals by rememberUpdatedState(currentCompositionLocalContext)
    val inside by rememberUpdatedState(content)
    val pane = remember { GlassPane({ locals }) { inside() } }
    var fade by remember { mutableStateOf<() -> Float>({ 1f }) }
    UIKitView(
        factory = { pane.view.also { pane.begin() } },
        modifier = modifier.modifierLocalConsumer { fade = ModifierLocalFade.current },
        update = { pane.dress(corner, dark, tint) },
        onRelease = { pane.end() },
        properties = UIKitInteropProperties(
            interactionMode = UIKitInteropInteractionMode.NonCooperative,
            isNativeAccessibilityEnabled = true,
            placedAsOverlay = true,
        ),
    )
    LaunchedEffect(pane) { snapshotFlow { fade() }.collect { pane.view.alpha = it.toDouble() } }
}

/** The views of one pane: the glass, and the Compose view that stands on it. Main thread. */
@OptIn(ExperimentalComposeUiApi::class)
private class GlassPane(private val locals: () -> CompositionLocalContext, private val content: @Composable () -> Unit) {
    /** Faded as a whole: a glass whose own alpha is less than 1 stops being glass. */
    val view = UIView(CGRectMake(0.0, 0.0, 0.0, 0.0))
    private val glass = UIVisualEffectView(effect = null)
    private var worn: Color? = null
    private var dressed = false

    private val controller = ComposeUIViewController(configure = {
        opaque = false
        enforceStrictPlistSanityCheck = false
    }) {
        // The app's locals, as if this were composed where the bar is, but for
        // the one that says where layers are made: those are this view's.
        val graphics = LocalGraphicsContext.current
        CompositionLocalProvider(locals()) {
            CompositionLocalProvider(LocalGraphicsContext provides graphics, content = content)
        }
    }

    init {
        glass.clipsToBounds = true
        glass.layer.cornerCurve = kCACornerCurveContinuous
        fill(glass)
        view.addSubview(glass)
    }

    fun begin() {
        val parent = IosHost.rootViewController
        parent?.addChildViewController(controller)
        controller.view.backgroundColor = UIColor.clearColor
        controller.view.setFrame(glass.contentView.bounds)
        fill(controller.view)
        glass.contentView.addSubview(controller.view)
        if (parent != null) controller.didMoveToParentViewController(parent)
    }

    fun dress(corner: Dp, dark: Boolean, tint: Color?) {
        glass.layer.cornerRadius = corner.value.toDouble()
        glass.overrideUserInterfaceStyle =
            if (dark) UIUserInterfaceStyle.UIUserInterfaceStyleDark else UIUserInterfaceStyle.UIUserInterfaceStyleLight
        if (dressed && worn == tint) return
        dressed = true
        worn = tint
        // A new effect for a new tint: one already worn does not change.
        val effect = glassClass?.new() as? UIVisualEffect ?: return
        effect.setValue(true, forKey = "interactive")
        if (tint != null) {
            effect.setValue(
                UIColor(red = tint.red.toDouble(), green = tint.green.toDouble(), blue = tint.blue.toDouble(), alpha = tint.alpha.toDouble()),
                forKey = "tintColor",
            )
        }
        glass.effect = effect
    }

    fun end() {
        controller.willMoveToParentViewController(null)
        controller.view.removeFromSuperview()
        controller.removeFromParentViewController()
    }

    private fun fill(view: UIView) {
        view.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
    }
}
