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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tf.monochrome.android.R
import tf.monochrome.android.domain.usecase.recordedYears
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreNode
import tf.monochrome.android.domain.model.requestedGenre
import tf.monochrome.android.domain.usecase.DISCOVERY_SERVICES
import tf.monochrome.android.ui.components.CoverImage
import tf.monochrome.android.ui.components.SearchOverlay
import tf.monochrome.android.ui.navigation.bottomChromePadding
import tf.monochrome.android.ui.player.PlayerViewModel

@Composable
internal fun rememberGenreHighlight(graph: GenreGraph): VisualTransformation {
    val accent = MaterialTheme.colorScheme.primary
    return remember(graph, accent) {
        val genre = SpanStyle(color = accent, background = accent.copy(alpha = 0.12f))
        VisualTransformation { original ->
            val ranges = graph.genreHighlights(original.text)
            val styled = if (ranges.isEmpty()) original else buildAnnotatedString {
                append(original)
                for (range in ranges) addStyle(genre, range.first, range.last + 1)
            }
            TransformedText(styled, OffsetMapping.Identity)
        }
    }
}

@Composable
internal fun DiscoverRequest(vm: DiscoverViewModel, player: PlayerViewModel, onOpenMap: () -> Unit, close: () -> Unit) {
    val answer by vm.answer.collectAsStateWithLifecycle()
    val era by vm.era.collectAsStateWithLifecycle()
    val service by vm.service.collectAsStateWithLifecycle()
    var prompt by rememberSaveable(service) { mutableStateOf(vm.lastPrompt) }
    val suggestions by vm.genreSuggestions.collectAsStateWithLifecycle()
    val matches = suggestions.second.takeIf { suggestions.first == prompt }.orEmpty()
    val exact = remember(prompt) { vm.genreGraph.exactGenre(prompt) }
    val combined = answer?.combinedGenreId != null
    val catalogues = remember { DISCOVERY_SERVICES.joinToString(" · ") { it.label } }
    val ready = answer?.takeIf { it.tracks.isNotEmpty() }
    val focusOnOpen = remember { answer == null }
    val keyboard = LocalFocusManager.current
    val queued by vm.queued.collectAsStateWithLifecycle()
    val save by vm.save.collectAsStateWithLifecycle()
    var submitted by rememberSaveable(service) { mutableStateOf("") }
    fun select(node: GenreNode) {
        keyboard.clearFocus()
        prompt = node.name
        submitted = prompt
        vm.searchGenre(node)
    }
    fun submit() {
        if (prompt.isBlank()) return
        val requested = vm.genreGraph.requestedGenre(prompt)
        if (requested != null) {
            keyboard.clearFocus()
            submitted = prompt
            vm.searchGenre(requested, prompt)
            return
        }
        val genre = matches.firstOrNull()?.node?.takeIf {
            it.name.startsWith(prompt.trim(), ignoreCase = true) || !prompt.trim().contains(' ')
        }
        if (genre != null) return select(genre)
        keyboard.clearFocus()
        submitted = prompt
        vm.ask(prompt)
    }
    LaunchedEffect(prompt) {
        vm.setGenreQuery(prompt)
        if (exact != null && vm.answer.value?.combinedGenreId != exact.id) {
            kotlinx.coroutines.delay(280)
            vm.searchGenre(exact, prompt)
        }
    }
    LaunchedEffect(answer?.loading) {
        if (ready != null && vm.lastPrompt.isEmpty() && prompt == submitted) prompt = ""
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(prompt, submitted) { listState.scrollToItem(0) }
    SearchOverlay(
        open = true,
        query = prompt,
        visualTransformation = rememberGenreHighlight(vm.genreGraph),
        onQueryChange = {
            vm.cancelRequest()
            prompt = it.take(240)
        },
        placeholder = stringResource(if (ready == null) R.string.search_genres_hint else R.string.discover_refine),
        modifier = Modifier.imePadding(),
        autoFocus = focusOnOpen,
        onClose = null,
        onSubmit = ::submit,
        trailingAction = {
            IconButton(onClick = ::submit, enabled = prompt.isNotBlank(),
                modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.ArrowForward, stringResource(R.string.tab_search))
            }
        },
    ) { inset ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = inset, bottom = bottomChromePadding + 16.dp),
        ) {
            if (matches.isNotEmpty() || prompt.isBlank()) {
                item(key = "genre_suggestions") {
                    GenreRail(matches, prompt, answer?.subject, { select(it.node) }, onOpenMap)
                }
            }
            item {
                Column(Modifier.fillMaxWidth()) {
                    val sources = if (combined || answer == null) catalogues else service.label
                    val caption = if (ready == null) sources else {
                        val count = ready.tracks.size
                        val total = ready.requested
                        val size = if (total != null && count < total) stringResource(R.string.discover_ask_count, count, total)
                            else pluralStringResource(R.plurals.track_count, count, count)
                        "${ready.subject} · $size · $sources"
                    }
                    Text(caption, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(vertical = 8.dp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    answer?.let { result ->
                        // A genre's page can be of certain years. Any other answer has its years in its words.
                        val genre = result.combinedGenreId?.let { vm.genreGraph[it] }
                        if (genre != null) {
                            // Here and not where the years are set: they can be set on the map
                            // too, with this page long left and its genre still on it.
                            LaunchedEffect(genre, era) { vm.searchYearsAgain(genre) }
                            EraPills(
                                bounds = remember(genre) { genre.recordedYears(java.time.Year.now().value) },
                                years = era,
                                onYears = vm::setEra,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }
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
                                TextButton(onClick = { vm.cancelRequest(); prompt = "" }) { Text(stringResource(R.string.action_cancel)) }
                            }
                        }
                        if (tracks.isEmpty() && !result.loading) {
                            Text(if (result.failed) stringResource(R.string.scxyt_error_network, sources)
                                else if (result.unsupported) stringResource(R.string.ask_unsupported)
                                else if (result.bpmFilter) stringResource(R.string.discover_bpm_empty)
                                else if (result.genreRequest && result.years != null)
                                    stringResource(R.string.era_empty, result.subject, result.years.first, result.years.last)
                                else if (result.genreRequest) stringResource(R.string.ask_genre_empty, result.subject, sources)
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
                        if (!combined) close()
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
