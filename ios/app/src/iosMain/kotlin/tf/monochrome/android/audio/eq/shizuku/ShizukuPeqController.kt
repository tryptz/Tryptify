package tf.monochrome.android.audio.eq.shizuku

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The exact system-wide EQ on iPhone: there is no Shizuku, and no way to other apps' sound. */
@Singleton
class ShizukuPeqController @Inject constructor() {
    val state: StateFlow<ShizukuPeqState> = MutableStateFlow(ShizukuPeqState.UNSUPPORTED).asStateFlow()
    val active: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
    fun start() = Unit
    fun requestPermission() = Unit
    fun refresh() = Unit
}
