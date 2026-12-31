package tf.monochrome.android.audio.eq

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * System-wide AutoEQ on iPhone: never active. iOS keeps each app's sound to
 * itself, so the EQ is for Tryptify's own, and the switch is not shown.
 */
@Singleton
class SystemAudioEqController @Inject constructor() {
    val active: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
    fun start() = Unit
}
