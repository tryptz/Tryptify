package tf.monochrome.android.ui.detail

import androidx.compose.foundation.combinedClickable
import tf.monochrome.android.ui.navigation.popBackStackSafe
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.ui.components.TrackArtistAlbumLine
import tf.monochrome.android.ui.components.TrackListToolbar
import tf.monochrome.android.ui.components.TrackSort
import tf.monochrome.android.ui.components.TrackSortSaver
import tf.monochrome.android.ui.components.UnifiedTrackContextMenuHost
import tf.monochrome.android.ui.components.applyUnifiedSearchAndSort
import tf.monochrome.android.ui.navigation.openAlbum
import tf.monochrome.android.ui.navigation.openArtist
import tf.monochrome.android.ui.player.PlayerViewModel
import tf.monochrome.android.ui.theme.MonoDimens
import tf.monochrome.android.ui.navigation.LocalBottomChromeInset
import tf.monochrome.android.ui.components.SearchOverlay
import tf.monochrome.android.ui.components.SearchAction
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import tf.monochrome.android.R
import tf.monochrome.android.player.preview.SongPreview
import tf.monochrome.android.ui.components.rememberHoldToPreview
import tf.monochrome.android.ui.components.songPreviewHold

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalFacetDetailScreen(
    navController: NavController,
    onPlayTrack: (UnifiedTrack, List<UnifiedTrack>) -> Unit,
    onPlayAll: (List<UnifiedTrack>) -> Unit,
    onShuffleAll: (List<UnifiedTrack>) -> Unit,
    onAddToQueue: (UnifiedTrack) -> Unit,
    playerViewModel: PlayerViewModel,
    viewModel: LocalFacetDetailViewModel = hiltViewModel()
) {
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val facet = viewModel.facet
    val facetValue = viewModel.value

    val sortedTracks = remember(tracks) {
        tracks.sortedWith(
            compareBy({ it.artistName }, { it.albumTitle ?: "" }, { it.discNumber ?: 1 }, { it.trackNumber ?: 0 })
        )
    }

    var listQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var searchOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    var listSort by androidx.compose.runtime.saveable.rememberSaveable(stateSaver = TrackSortSaver) {
        mutableStateOf(TrackSort())
    }
    val visibleTracks = remember(sortedTracks, listQuery, listSort) {
        sortedTracks.applyUnifiedSearchAndSort(listQuery, listSort)
    }

    // Multi-select, begun from a song's menu ("Select").
    val selection = tf.monochrome.android.ui.components.rememberUnifiedTrackSelection()
    var menuTrack by remember { mutableStateOf<UnifiedTrack?>(null) }
    UnifiedTrackContextMenuHost(
        track = menuTrack,
        onDismissRequest = { menuTrack = null },
        navController = navController,
        playerViewModel = playerViewModel,
        onSelect = menuTrack?.let { t -> { selection.toggle(t) } },
    )

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            actions = {
                SearchAction(open = searchOpen, onToggle = {
                    searchOpen = !searchOpen
                    // Closing clears the filter. A hidden query in place is how
                    // a list ends up looking like it has lost rows.
                    if (!searchOpen) listQuery = ""
                })
            },
            title = {},
            navigationIcon = {
                IconButton(onClick = { navController.popBackStackSafe() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            )
        )
        tf.monochrome.android.ui.components.UnifiedTrackSelectionBar(
            selection = selection,
            playerViewModel = playerViewModel,
            order = visibleTracks,
        )

        SearchOverlay(
            open = searchOpen,
            query = listQuery,
            onQueryChange = { listQuery = it },
            placeholder = stringResource(facet.searchHint),
            onClose = { searchOpen = false; listQuery = "" },
        ) { searchTopInset ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                        top = searchTopInset,
                        bottom = 80.dp + LocalBottomChromeInset.current,
                    )
        ) {
            item {
                tf.monochrome.android.devedit.DevEditable("facet_hero", Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(160.dp)
                            .clip(CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            facet.icon,
                            contentDescription = null,
                            modifier = Modifier.size(80.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = facetValue.ifBlank { stringResource(facet.unknownLabel) },
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = pluralStringResource(R.plurals.track_count, visibleTracks.size, visibleTracks.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilledIconButton(
                            onClick = { if (visibleTracks.isNotEmpty()) onPlayAll(visibleTracks) },
                            modifier = Modifier.size(48.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = stringResource(R.string.action_play_all),
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                        FilledIconButton(
                            onClick = { if (visibleTracks.isNotEmpty()) onShuffleAll(visibleTracks) },
                            modifier = Modifier.size(48.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Icon(
                                Icons.Default.Shuffle,
                                contentDescription = stringResource(R.string.visualizer_shuffle),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                }
            }

            // Gated on the unfiltered list, not the visible one: a search that
            // matches nothing must still leave the toolbar on screen to clear it.
            if (sortedTracks.isNotEmpty()) {
                // Every one of these facets spans more than one artist and
                // album, so every sort key groups something real — the default
                // set applies unchanged.
                stickyHeader {
                    TrackListToolbar(
                        sort = listSort,
                        onSortChange = { listSort = it },
                    )
                }
                items(visibleTracks, key = { it.id }) { track ->
                    FacetTrackRow(
                        track = track,
                        onClick = { if (selection.active) selection.toggle(track) else onPlayTrack(track, visibleTracks) },
                        onAddToQueue = { onAddToQueue(track) },
                        onMoreClick = { menuTrack = track },
                        navController = navController,
                        selectionMode = selection.active,
                        selected = selection.isSelected(track),
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun FacetTrackRow(
    track: UnifiedTrack,
    onClick: () -> Unit,
    onAddToQueue: () -> Unit,
    onMoreClick: () -> Unit,
    navController: NavController,
    selectionMode: Boolean = false,
    selected: Boolean = false,
) {
    // Holding plays the song's preview until the finger lifts.
    val holdToPreview = rememberHoldToPreview(track)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MonoDimens.listItemPaddingH, vertical = MonoDimens.spacingXs)
            .clip(MonoDimens.shapeMd)
            .combinedClickable(onClick = onClick, onLongClick = holdToPreview),
        shape = MonoDimens.shapeMd,
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MonoDimens.cardAlpha),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // On the row, above the card's own tint, which would cover it.
                .songPreviewHold(SongPreview.keyOf(track), MonoDimens.shapeMd)
                .height(MonoDimens.listRowHeight)
                .padding(horizontal = MonoDimens.listItemPaddingH),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) tf.monochrome.android.ui.components.SelectionCheck(selected)
            if (track.artworkUri != null) {
                AsyncImage(
                    model = track.artworkUri,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(MonoDimens.shapeSm)
                )
            } else {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
            }
            Spacer(modifier = Modifier.width(MonoDimens.spacingMd))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // While selecting, a tap anywhere on the row picks it.
                TrackArtistAlbumLine(
                    track = track,
                    onArtistClick = { ref -> if (!selectionMode) ref.id?.let { navController.openArtist(track.sourceType, it) } },
                    onAlbumClick = { if (!selectionMode) navController.openAlbum(track.albumId) },
                )
            }
            // Where it plays from — on this screen, the device.
            val badges = tf.monochrome.android.ui.theme.rowBadges()
            if (badges.source) {
                tf.monochrome.android.ui.components.SourcePill(track.sourceType)
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.width(6.dp))
            }
            val badge = track.qualityBadge
            if (badges.quality && badge != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = badge,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
            }
            if (badges.duration) {
                Text(
                    text = track.formattedDuration,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!selectionMode) {
                IconButton(onClick = onAddToQueue, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.AutoMirrored.Filled.PlaylistAdd,
                        contentDescription = stringResource(R.string.action_add_to_queue),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onMoreClick, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.action_more_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
