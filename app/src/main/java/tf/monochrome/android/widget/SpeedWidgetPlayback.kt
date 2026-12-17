package tf.monochrome.android.widget

import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import tf.monochrome.android.player.SpeedSetting

/** The service owns the listener and scope. The launcher holds no session or player. */
internal object SpeedWidgetPlayback {
    data class Track(
        val title: String = "",
        val artwork: String? = null,
        val tempo: Float? = null,
        val playing: Boolean = false,
        val actual: Float? = null,
        val override: SpeedSetting? = null,
    )
    val track = MutableStateFlow(Track())

    fun attach(scope: CoroutineScope, player: Player, tempo: StateFlow<Float?>, override: StateFlow<SpeedSetting?>) {
        fun publish() {
            val metadata = player.mediaMetadata
            val item = player.currentMediaItem
            track.value = Track(
                title = (metadata.title ?: metadata.displayTitle ?: item?.mediaMetadata?.title)?.toString().orEmpty(),
                artwork = metadata.artworkUri?.toString(),
                tempo = if (item == null) null else SpeedControls.validTempo(tempo.value),
                playing = player.isPlaying,
                actual = if (item == null) null else player.playbackParameters.speed,
                override = override.value,
            )
        }
        // onEvents is after onMediaItemTransition, which clears the previous song's BPM.
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED)) publish()
            }
        })
        scope.launch {
            combine(tempo, override) { _, _ -> Unit }.collect { publish() }
        }
    }

    fun detach() { track.value = Track() }
}
