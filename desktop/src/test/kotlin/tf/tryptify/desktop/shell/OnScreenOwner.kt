package tf.tryptify.desktop.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * What a window gives everything in it and a bare test scene does not: an
 * owner that says the screen is in front. The phone's lyric view collects
 * the place in the song by it; with none, an `ImageComposeScene` lost its
 * whole composition to "CompositionLocal LocalLifecycleOwner not present"
 * and went on drawing its first frame for ever, with no test failing.
 */
@Composable
internal fun OnScreen(content: @Composable () -> Unit) {
    val owner = remember {
        object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this).also { it.currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
    }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}
