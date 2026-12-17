package tf.monochrome.android.ui.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * A saved choice that a tap shows at once: the tap is held here while its
 * write is on its way, and let go once the [saved] value has caught up.
 *
 * Held for good (as `picked ?: saved` held it), the first tap hid every value
 * saved afterwards from anywhere else, settings synced from another device
 * above all: the player went on showing the tap until the app was started
 * again, and then changed by itself.
 *
 * It is let go only when no write is still on its way and the saved value is
 * the picked one, so two quick taps never show the first one's value for the
 * moment between their two writes. [value] is read from the start
 * (eagerly), so the player never shows [initial] and then jumps.
 *
 * Everything here runs on [scope]'s own thread (the view model's, the main
 * one), [pick] included.
 */
internal class PickedSetting<T : Any>(
    saved: Flow<T>,
    private val scope: CoroutineScope,
    initial: T,
    private val save: suspend (T) -> Unit,
) {
    private val picked = MutableStateFlow<T?>(null)
    private var writes = 0
    private var lastSaved: T? = null

    val value: StateFlow<T> = combine(saved, picked) { now, pick ->
        lastSaved = now
        // Caught up: from here on the saved value speaks for itself.
        if (pick != null && pick == now && writes == 0) picked.value = null
        pick ?: now
    }.stateIn(scope, SharingStarted.Eagerly, initial)

    fun pick(choice: T) {
        writes++
        picked.value = choice
        scope.launch {
            try {
                save(choice)
            } finally {
                writes--
                // The saved value may have come in while the write was still
                // counted; if not, the combine above lets go when it does.
                if (writes == 0 && lastSaved == choice) picked.compareAndSet(choice, null)
            }
        }
    }
}
