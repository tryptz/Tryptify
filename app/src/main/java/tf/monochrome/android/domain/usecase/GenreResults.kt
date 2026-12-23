package tf.monochrome.android.domain.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tf.monochrome.android.data.api.ApiService
import tf.monochrome.android.domain.model.RecordingSet
import tf.monochrome.android.domain.model.UnifiedTrack

/** Each search owns its recording index. Append only, so late matches never move a playing row. */
internal fun genreResults(
    timeoutMs: Long = 12_000L,
    load: suspend (ApiService, suspend (List<UnifiedTrack>) -> Unit) -> Unit,
): Flow<List<UnifiedTrack>> = flow {
    val seen = RecordingSet(preserveVersions = true)
    val tracks = mutableListOf<UnifiedTrack>()
    channelFlow<List<UnifiedTrack>> {
        for (service in DISCOVERY_SERVICES) launch {
            try {
                withTimeoutOrNull(timeoutMs) {
                    load(service) { if (it.isNotEmpty()) send(it) }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A failed instance cannot discard the other catalogues' results.
            }
        }
    }.collect { batch ->
        if (tracks.addAll(batch.filter(seen::add))) emit(tracks.toList())
    }
}
