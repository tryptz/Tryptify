package tf.monochrome.android.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import tf.monochrome.android.audio.scratch.ScratchController
import kotlin.math.abs

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ScratchEntryPoint {
    fun scratchController(): ScratchController
}

/**
 * The scratch on the cover, or null where there is no player behind it (a
 * preview). Keeps the tape while it is on screen.
 */
@Composable
internal fun rememberScratchHandle(): ScratchHandle? {
    val context = LocalContext.current
    val handle = remember {
        runCatching {
            EntryPointAccessors.fromApplication(context.applicationContext, ScratchEntryPoint::class.java)
                .scratchController()
        }.getOrNull()?.let { ScratchHandle(it) }
    }
    if (handle != null) {
        DisposableEffect(handle) {
            handle.controller.setRecording(true)
            onDispose {
                handle.release()
                handle.controller.setRecording(false)
            }
        }
    }
    return handle
}
