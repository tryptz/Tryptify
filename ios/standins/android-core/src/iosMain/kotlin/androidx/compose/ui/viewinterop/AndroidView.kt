package androidx.compose.ui.viewinterop

import android.content.Context
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import platform.UIKit.UIView

val NoOpUpdate: View.() -> Unit = {}

/** An Android view of the app's among Compose's: its UIView, through Compose's own way in for one. */
@Composable
fun <T : View> AndroidView(factory: (Context) -> T, modifier: Modifier = Modifier, update: (T) -> Unit = NoOpUpdate) =
    AndroidView(factory, modifier, onReset = null, update = update)

@Composable
fun <T : View> AndroidView(
    factory: (Context) -> T,
    modifier: Modifier = Modifier,
    onReset: ((T) -> Unit)? = null,
    onRelease: (T) -> Unit = NoOpUpdate,
    update: (T) -> Unit = NoOpUpdate,
) {
    val context = LocalContext.current
    val held = remember { arrayOfNulls<Any?>(1) }

    @Suppress("UNCHECKED_CAST")
    fun view(): T = held[0] as T
    UIKitView<UIView>(
        factory = { factory(context).also { held[0] = it }.uiView },
        modifier = modifier,
        update = { update(view()) },
        onRelease = {
            onRelease(view())
            held[0] = null
        },
        onReset = onReset?.let { reset -> { _: UIView -> reset(view()) } },
    )
}
