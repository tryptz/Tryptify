package tf.monochrome.android.ui.detail

import tf.monochrome.android.player.ListRef
import tf.monochrome.android.player.ListTrail
import tf.monochrome.android.ui.navigation.popBackStackSafe
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import tf.monochrome.android.domain.model.UnifiedAlbum
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.ui.components.ErrorScreen
import tf.monochrome.android.ui.components.LoadingScreen
import tf.monochrome.android.ui.components.SectionHeader
import tf.monochrome.android.ui.components.bounceClick
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import tf.monochrome.android.ui.navigation.Screen
import tf.monochrome.android.ui.navigation.isNavigableAlbumId
import tf.monochrome.android.ui.navigation.openAlbum
import tf.monochrome.android.ui.components.TrackListToolbar
import tf.monochrome.android.ui.components.TrackOrder
import tf.monochrome.android.ui.components.TrackSort
import tf.monochrome.android.ui.components.TrackSortSaver
import tf.monochrome.android.ui.components.UnifiedTrackContextMenuHost
import tf.monochrome.android.ui.components.applyUnifiedSearchAndSort
import tf.monochrome.android.ui.player.PlayerViewModel
import tf.monochrome.android.ui.theme.MonoDimens
import tf.monochrome.android.ui.navigation.navigateSafe
import tf.monochrome.android.ui.navigation.LocalBottomChromeInset
import tf.monochrome.android.ui.components.SearchOverlay
import tf.monochrome.android.ui.components.SearchAction
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import tf.monochrome.android.R
import androidx.compose.ui.platform.LocalContext
import tf.monochrome.android.player.preview.SongPreview
import tf.monochrome.android.ui.components.rememberHoldToPreview
import tf.monochrome.android.ui.components.songPreviewHold

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalArtistDetailScreen(
    navController: NavController,
    onPlayTrack: (UnifiedTrack, List<UnifiedTrack>) -> Unit,
    onPlayAll: (List<UnifiedTrack>) -> Unit,
    onShuffleAll: (List<UnifiedTrack>) -> Unit,
    onAddToQueue: (UnifiedTrack) -> Unit,
    playerViewModel: PlayerViewModel,
    viewModel: LocalArtistDetailViewModel = hiltViewModel()
) {
    val artist by viewModel.artist.collectAsStateWithLifecycle()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()

    val sortedTracks = remember(tracks) {
        tracks.sortedWith(
            compareBy({ it.albumTitle ?: "" }, { it.discNumber ?: 1 }, { it.trackNumber ?: 0 })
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

        val artistData = artist
        when {
            isLoading -> LoadingScreen()
            error != null -> ErrorScreen(
                message = error?.resolve(LocalContext.current) ?: stringResource(R.string.unknown_error),
                onRetry = { viewModel.retry() }
            )
            artistData != null -> {
                SearchOverlay(
                    open = searchOpen,
                    query = listQuery,
                    onQueryChange = { listQuery = it },
                    placeholder = stringResource(R.string.search_this_artist),
                    onClose = { searchOpen = false; listQuery = "" },
                ) { searchTopInset ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = searchTopInset,
                        bottom = 80.dp + LocalBottomChromeInset.current,
                    )
                ) {
                    // Artist header
                    item {
                        tf.monochrome.android.devedit.DevEditable("artist_hero", Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (artistData.artworkUri != null) {
                                AsyncImage(
                                    model = artistData.artworkUri,
                                    contentDescription = artistData.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(180.dp)
                                        .clip(CircleShape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier.size(180.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Person,
                                        contentDescription = null,
                                        modifier = Modifier.size(80.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = artistData.name,
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.separator_dot, pluralStringResource(R.plurals.albums_count, artistData.albumCount, artistData.albumCount), pluralStringResource(R.plurals.track_count, artistData.trackCount, artistData.trackCount)),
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

                    // Albums section
                    if (albums.isNotEmpty()) {
                        item { tf.monochrome.android.devedit.DevEditable("artist_albums_header", Modifier.fillMaxWidth()) { SectionHeader(title = stringResource(R.string.filter_albums)) } }
                        item {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(albums, key = { it.id }) { album ->
                                    LocalAlbumCard(
                                        album = album,
                                        onClick = {
                                            ListTrail.opened(album, albums) { ListTrail.localAlbum(it.id) }
                                            val albumId = album.id.removePrefix("local_album_").toLongOrNull()
                                            if (albumId != null) {
                                                navController.navigateSafe(Screen.LocalAlbumDetail.createRoute(albumId))
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // All tracks
                    if (sortedTracks.isNotEmpty()) {
                        item { tf.monochrome.android.devedit.DevEditable("artist_tracks_header", Modifier.fillMaxWidth()) { SectionHeader(title = stringResource(R.string.all_tracks)) } }
                        stickyHeader {
                            TrackListToolbar(
                                sort = listSort,
                                onSortChange = { listSort = it },
                                // No "Artist": it's this artist on every row.
                                orders = listOf(
                                    TrackOrder.ORIGINAL,
                                    TrackOrder.TITLE,
                                    TrackOrder.ALBUM,
                                    TrackOrder.DURATION,
                                ),
                            )
                        }
                        items(visibleTracks, key = { it.id }) { track ->
                            ArtistTrackRow(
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
    }
}

@Composable
private fun LocalAlbumCard(
    album: UnifiedAlbum,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .width(150.dp)
            .bounceClick(onClick = onClick),
        shape = MonoDimens.shapeMd,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MonoDimens.cardAlpha)
        )
    ) {
        Column {
            if (album.artworkUri != null) {
                AsyncImage(
                    model = album.artworkUri,
                    contentDescription = album.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(MonoDimens.shapeMd)
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Album,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    )
                }
            }
            Column(modifier = Modifier.padding(MonoDimens.spacingSm)) {
                Text(
                    album.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = listOfNotNull(
                    album.year?.toString(),
                    pluralStringResource(R.plurals.track_count, album.trackCount, album.trackCount)
                ).joinToString(" · ")
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ArtistTrackRow(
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
                .padding(horizontal = MonoDimens.listItemPaddingH, vertical = MonoDimens.spacingSm),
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
                val albumTitle = track.albumTitle
                if (!albumTitle.isNullOrBlank()) {
                    // While selecting, a tap anywhere on the row picks it.
                    val albumLinkable = !selectionMode && isNavigableAlbumId(track.albumId)
                    Text(
                        text = albumTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (albumLinkable) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (albumLinkable) {
                            Modifier.clickable { navController.openAlbum(track.albumId) }
                        } else {
                            Modifier
                        }
                    )
                }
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
