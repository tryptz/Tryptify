package tf.monochrome.android.ui.discover

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tf.monochrome.android.R
import tf.monochrome.android.ui.components.CoverImage
import tf.monochrome.android.ui.player.PlayerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RequestSheet(vm: DiscoverViewModel, player: PlayerViewModel, close: () -> Unit) {
    var prompt by rememberSaveable { mutableStateOf(vm.lastPrompt) }
    val answer by vm.answer.collectAsStateWithLifecycle()
    val service by vm.service.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    var queued by rememberSaveable { mutableStateOf(vm.queued) }
    val save by vm.save.collectAsStateWithLifecycle()
    fun submit() {
        if (prompt.isBlank() || answer?.loading == true) return
        keyboard.clearFocus()
        queued = false
        vm.ask(prompt)
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).imePadding().padding(bottom = 16.dp)) {
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it.take(240); vm.clearRequest() },
                label = { Text(stringResource(R.string.discover_ask)) },
                placeholder = { Text(stringResource(R.string.discover_ask_hint), maxLines = 1) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                trailingIcon = {
                    IconButton(onClick = ::submit, enabled = prompt.isNotBlank() && answer?.loading != true) {
                        Icon(Icons.Default.ArrowForward, stringResource(R.string.tab_search))
                    }
                },
            )
            Text(service.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(vertical = 8.dp))
            LaunchedEffect(Unit) { if (answer == null) focus.requestFocus() }
            answer?.let { result ->
                val tracks = result.tracks
                if (result.estimated && tracks.isNotEmpty()) {
                    Text(stringResource(R.string.discover_tempo_hint), style = MaterialTheme.typography.bodySmall)
                }
                if (result.loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (tracks.isEmpty()) R.string.searching else R.string.building_feed),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = vm::clearRequest) { Text(stringResource(R.string.action_cancel)) }
                    }
                }
                if (tracks.isEmpty() && !result.loading) {
                    Text(if (result.failed) stringResource(R.string.scxyt_error_network, service.label)
                        else stringResource(R.string.discover_try))
                }
                if (tracks.isNotEmpty() && !result.loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = {
                            player.addUnifiedToQueue(tracks)
                            vm.queued = true
                            queued = true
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
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    items(tracks, key = { it.id }) { song ->
                        Row(Modifier.fillMaxWidth().clickable {
                            player.playUnifiedTrack(song, tracks)
                            close()
                        }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            CoverImage(song.artworkUri, null, size = if (song == tracks.first()) 68.dp else 48.dp)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artistName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
