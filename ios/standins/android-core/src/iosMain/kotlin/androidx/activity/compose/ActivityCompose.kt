package androidx.activity.compose

import android.app.Activity
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.ComposeView
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch

/** The activity a composition is in. */
val LocalActivity: ProvidableCompositionLocal<Activity?> = compositionLocalOf { null }

fun ComponentActivity.setContent(parent: CompositionContext? = null, content: @Composable () -> Unit) {
    setContentView(ComposeView(this).also { it.setContent(content) })
}

/**
 * Back, which on an iPhone is the swipe in from the screen's edge. Compose
 * has one dispatcher for it, which the navigation's own back is in too, so the
 * innermost of all that are on gets it, as on Android.
 */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val run by rememberUpdatedState(onBack)
    val state = rememberNavigationEventState<NavigationEventInfo>(NavigationEventInfo.None)
    NavigationBackHandler(state = state, isBackEnabled = enabled, onBackCompleted = { run() })
}

/**
 * Back as it happens: [onBack] gets the swipe's progress. The flow ends when
 * the swipe is let go, and is cancelled with the coroutine when it is taken back.
 */
@Composable
fun PredictiveBackHandler(enabled: Boolean = true, onBack: suspend (progress: Flow<BackEventCompat>) -> Unit) {
    val run by rememberUpdatedState(onBack)
    val scope = rememberCoroutineScope()
    val swipe = remember(scope) { Swipe(scope) { run(it) } }
    val state = rememberNavigationEventState<NavigationEventInfo>(NavigationEventInfo.None)
    NavigationBackHandler(
        state = state,
        isBackEnabled = enabled,
        onBackCancelled = { swipe.cancel() },
        onBackCompleted = { swipe.complete() },
    )
    LaunchedEffect(state.transitionState) {
        val now = state.transitionState
        if (enabled && now is NavigationEventTransitionState.InProgress &&
            now.direction == NavigationEventTransitionState.TRANSITIONING_BACK
        ) swipe.moved(now.latestEvent)
    }
    DisposableEffect(swipe) { onDispose { swipe.cancel() } }
}

private class Swipe(private val scope: CoroutineScope, private val onBack: suspend (Flow<BackEventCompat>) -> Unit) {
    private var progress: Channel<BackEventCompat>? = null
    private var job: Job? = null

    fun moved(event: NavigationEvent) { started().trySend(BackEventCompat(event.touchX, event.touchY, event.progress, event.swipeEdge)) }

    private fun started(): Channel<BackEventCompat> = progress ?: Channel<BackEventCompat>(Channel.BUFFERED, BufferOverflow.DROP_OLDEST).also {
        progress = it
        job = scope.launch { onBack(it.consumeAsFlow()) }
    }

    fun complete() {
        started().close()
        progress = null
        job = null
    }

    fun cancel() {
        progress?.cancel(CancellationException("onBack cancelled"))
        job?.cancel()
        progress = null
        job = null
    }
}

class ManagedActivityResultLauncher<I, O> internal constructor(
    override val contract: ActivityResultContract<I, O>,
    private val callback: (O) -> Unit,
) : ActivityResultLauncher<I>() {
    internal var live = true

    override fun launch(input: I, options: Any?) = contract.ask(input) {
        // The screen that asked may have gone meanwhile, as when the app was left with a picker up.
        if (live) callback(it)
    }

    override fun unregister(): Unit = error("Registration is automatically handled by rememberLauncherForActivityResult")
}

@Composable
fun <I, O> rememberLauncherForActivityResult(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): ManagedActivityResultLauncher<I, O> {
    val run by rememberUpdatedState(onResult)
    // The first contract is as good as the next: the app makes one anew each time it draws, all alike.
    val launcher = remember { ManagedActivityResultLauncher(contract) { run(it) } }
    DisposableEffect(launcher) {
        launcher.live = true
        onDispose { launcher.live = false }
    }
    return launcher
}
