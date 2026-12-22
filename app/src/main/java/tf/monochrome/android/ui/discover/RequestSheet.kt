package tf.monochrome.android.ui.discover

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tf.monochrome.android.R
import tf.monochrome.android.ui.components.CoverImage
import tf.monochrome.android.ui.components.SearchOverlay
import tf.monochrome.android.ui.player.PlayerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RequestSheet(vm: DiscoverViewModel, player: PlayerViewModel, close: () -> Unit) {
    val answer by vm.answer.collectAsStateWithLifecycle()
    val service by vm.service.collectAsStateWithLifecycle()
    var prompt by rememberSaveable(service) { mutableStateOf(vm.lastPrompt) }
    val ready = answer?.takeIf { !it.loading && it.tracks.isNotEmpty() }
    val focusOnOpen = remember { answer == null }
    val keyboard = LocalFocusManager.current
    val queued by vm.queued.collectAsStateWithLifecycle()
    val save by vm.save.collectAsStateWithLifecycle()
    var submitted by rememberSaveable(service) { mutableStateOf("") }
    fun submit() {
        if (prompt.isBlank() || answer?.loading == true) return
        keyboard.clearFocus()
        submitted = prompt
        vm.ask(prompt)
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LaunchedEffect(answer?.loading) {
            if (ready != null && vm.lastPrompt.isEmpty() && prompt == submitted) prompt = ""
        }
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(submitted) { listState.scrollToItem(0) }
        SearchOverlay(
            open = true,
            query = prompt,
            onQueryChange = { prompt = it.take(240) },
            placeholder = stringResource(if (ready == null) R.string.discover_ask_hint else R.string.discover_refine),
            modifier = Modifier.imePadding(),
            autoFocus = focusOnOpen,
            enabled = answer?.loading != true,
            onClose = null,
            onSubmit = ::submit,
            wrapHeight = true,
            trailingAction = {
                IconButton(onClick = ::submit, enabled = prompt.isNotBlank() && answer?.loading != true,
                    modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.ArrowForward, stringResource(R.string.tab_search))
                }
            },
        ) { inset ->
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = inset, bottom = 16.dp),
            ) {
                item {
                    Column(Modifier.fillMaxWidth()) {
                        val caption = if (ready == null) service.label else {
                            val count = ready.tracks.size
                            val total = ready.requested
                            val size = if (total != null && count < total) stringResource(R.string.discover_ask_count, count, total)
                                else pluralStringResource(R.plurals.track_count, count, count)
                            "${ready.subject} · $size · ${service.label}"
                        }
                        Text(caption, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(vertical = 8.dp),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        answer?.let { result ->
                            val tracks = result.tracks
                            if (result.estimated && tracks.isNotEmpty()) {
                                Text(stringResource(R.string.discover_tempo_hint), style = MaterialTheme.typography.bodySmall)
                            }
                            if (result.missingAudio) {
                                Text(stringResource(R.string.ask_unmeasured), style = MaterialTheme.typography.bodySmall)
                            }
                            if (result.loading) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(if (tracks.isEmpty()) R.string.searching else R.string.building_feed),
                                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick = vm::cancelRequest) { Text(stringResource(R.string.action_cancel)) }
                                }
                            }
                            if (tracks.isEmpty() && !result.loading) {
                                Text(if (result.failed) stringResource(R.string.scxyt_error_network, service.label)
                                    else if (result.unsupported) stringResource(R.string.ask_unsupported)
                                    else if (result.bpmFilter) stringResource(R.string.discover_bpm_empty)
                                    else if (result.genreRequest) stringResource(R.string.ask_genre_empty, result.subject, service.label)
                                    else stringResource(R.string.discover_try))
                            }
                            if (tracks.isNotEmpty() && !result.loading) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Button(onClick = {
                                        vm.queueAnswer(result, player)
                                    }, enabled = !queued, modifier = Modifier.weight(1f)) {
                                        Text(stringResource(if (queued) R.string.download_queued else R.string.action_add_to_queue))
                                    }
                                    TextButton(onClick = vm::saveAnswer,
                                        enabled = save == DiscoverViewModel.Save.IDLE || save == DiscoverViewModel.Save.ERROR,
                                        modifier = Modifier.weight(1f)) {
                                        Text(stringResource(when (save) {
                                            DiscoverViewModel.Save.IDLE -> R.string.action_save
                                            DiscoverViewModel.Save.SAVED -> R.string.discover_saved
                                            DiscoverViewModel.Save.ERROR -> R.string.action_retry
                                            DiscoverViewModel.Save.BUSY -> R.string.loading
                                        }))
                                    }
                                }
                            }
                        }
                    }
                }
                answer?.let { result ->
                    val tracks = result.tracks
                    items(tracks, key = { it.id }) { song ->
                        Row(Modifier.fillMaxWidth().clickable {
                            vm.playAnswer(result, song, player)
                            close()
                        }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            CoverImage(song.artworkUri, null, size = if (song == tracks.first()) 68.dp else 48.dp)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artistName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                result.reasons[song.id]?.let { reason ->
                                    Text(if (reason.argument == null) stringResource(reason.text)
                                        else stringResource(reason.text, reason.argument),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
