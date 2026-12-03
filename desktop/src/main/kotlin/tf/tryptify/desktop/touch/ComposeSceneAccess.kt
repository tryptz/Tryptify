package tf.tryptify.desktop.touch

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.scene.ComposeScene
import org.jetbrains.skiko.SkiaLayer
import java.awt.Component
import java.awt.Container
import javax.swing.JComponent

/**
 * The way from a window to the Compose scene drawn in it.
 *
 * Compose for Desktop has no public way to hand it a touch: it listens to
 * AWT's mouse events and calls every one of them a mouse (1.8.2 and 1.9.3,
 * `ComposeSceneMediator.desktop.kt`), and a list does not scroll under a
 * mouse drag. The scene itself takes touch gladly
 * ([ComposeScene.sendPointerEvent] with a list of pointers, the call
 * Compose's own UI tests use); only the door to it is shut. This is the
 * door, and the only reflection in the touch layer:
 *
 * - the window's [SkiaLayer] (public, found by walking the components),
 * - its `renderDelegate` (public), which is Compose's `ComposeSceneMediator`,
 * - that class's `access$getScene`, the accessor the compiler writes for its
 *   own lambdas, public and static in the bytecode.
 *
 * No private field is read and nothing is forced open. If a later Compose
 * moves any of it, [find] returns null, the touch layer stays out of the
 * way and Windows goes on sending touches as a mouse; `TouchInSceneTest`
 * fails first, at build time, so that is a failed build and not a release
 * whose lists do not scroll.
 */
@OptIn(InternalComposeUiApi::class)
internal class ComposeSceneAccess private constructor(
    /** The component that owns the native surface. */
    val layer: SkiaLayer,
    private val mediator: Any,
) {
    /** Null once the window has let go of its scene. */
    val scene: ComposeScene?
        get() = try {
            getScene?.invoke(null, mediator) as? ComposeScene
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: IllegalStateException) {
            // The mediator throws once it is disposed.
            null
        }

    /** Where the scene sits inside the surface, in pixels. Zero for a window. */
    val sceneBoundsInPx: Rect?
        get() = try {
            getSceneBounds?.invoke(mediator) as? Rect
        } catch (_: ReflectiveOperationException) {
            null
        }

    /** The component Compose gives the keyboard to. */
    val focusTarget: JComponent?
        get() = try {
            getContentComponent?.invoke(mediator) as? JComponent
        } catch (_: ReflectiveOperationException) {
            null
        }

    /**
     * True while a text field in this scene has the keyboard. Compose hands
     * AWT its input-method requests for exactly that long (a public AWT
     * getter on the component), so this needs nothing of Compose's own.
     */
    val textInputActive: Boolean
        get() = try {
            focusTarget?.inputMethodRequests != null
        } catch (_: RuntimeException) {
            false
        }

    companion object {
        private const val MEDIATOR = "androidx.compose.ui.scene.ComposeSceneMediator"

        private val mediatorClass: Class<*>? = try {
            Class.forName(MEDIATOR)
        } catch (_: ClassNotFoundException) {
            null
        }
        private val getScene = mediatorClass?.methods?.firstOrNull {
            it.name == "access\$getScene" && it.parameterCount == 1 &&
                ComposeScene::class.java.isAssignableFrom(it.returnType)
        }
        private val getSceneBounds = mediatorClass?.methods?.firstOrNull {
            it.name == "getSceneBoundsInPx" && it.parameterCount == 0
        }
        private val getContentComponent = mediatorClass?.methods?.firstOrNull {
            it.name == "getContentComponent" && it.parameterCount == 0
        }

        /** Why [find] cannot work with this Compose, or null when it can. */
        val unsupportedReason: String?
            get() = when {
                mediatorClass == null -> "$MEDIATOR is gone"
                getScene == null -> "$MEDIATOR has no access\$getScene"
                else -> null
            }

        /** Every Compose surface under [root], a window or any component. */
        fun findAll(root: Component): List<ComposeSceneAccess> {
            if (unsupportedReason != null) return emptyList()
            val out = ArrayList<ComposeSceneAccess>(1)
            collect(root, out)
            return out
        }

        /** The first Compose surface under [root]: a window has one. */
        fun find(root: Component): ComposeSceneAccess? = findAll(root).firstOrNull()

        private fun collect(c: Component, out: MutableList<ComposeSceneAccess>) {
            if (c is SkiaLayer) {
                val delegate = c.renderDelegate
                if (delegate != null && mediatorClass!!.isInstance(delegate)) {
                    out += ComposeSceneAccess(c, delegate)
                }
                return
            }
            if (c is Container) for (child in c.components) collect(child, out)
        }
    }
}
