package tf.monochrome.android.data.presence

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop

/** Each settings transaction is one event, even if presence stays enabled.
 * The queue watcher already sends the initial track. A late window attachment
 * must send the song again if playback started before the activity opened. */
internal fun discordConnectionChanges(
    settings: Flow<Boolean>,
    attached: Flow<Boolean>,
): Flow<Boolean> = combine(settings, attached) { enabled, _ -> enabled }.drop(1)
