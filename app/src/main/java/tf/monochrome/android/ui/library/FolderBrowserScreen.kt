package tf.monochrome.android.ui.library

import tf.monochrome.android.ui.theme.quiet
import tf.monochrome.android.player.ListRef
import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.navigation.popBackStackSafe
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.ui.components.FastScroller
import tf.monochrome.android.ui.components.bounceCombinedClick
import tf.monochrome.android.ui.components.TrackArtistAlbumLine
import tf.monochrome.android.ui.theme.MonoDimens
import tf.monochrome.android.ui.components.UnifiedTrackContextMenuHost
import tf.monochrome.android.ui.components.applyUnifiedQuery
import tf.monochrome.android.ui.navigation.Screen
import tf.monochrome.android.ui.navigation.openAlbum
import tf.monochrome.android.ui.navigation.openArtist
import tf.monochrome.android.ui.player.PlayerViewModel
import tf.monochrome.android.ui.navigation.navigateSafe
import tf.monochrome.android.ui.navigation.openAncestorFolder
import tf.monochrome.android.ui.navigation.LocalBottomChromeInset
import tf.monochrome.android.ui.navigation.LocalNowPlayingTrackId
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
fun FolderBrowserScreen(
    folderPath: String,
    navController: NavController,
    viewModel: LocalLibraryViewModel = hiltViewModel(),
    onPlayTrack: (UnifiedTrack, List<UnifiedTrack>) -> Unit,
    onAddToQueue: (UnifiedTrack) -> Unit,
    playerViewModel: PlayerViewModel
) {
    // Both arrive in the folder sort, which the view model applies and keeps.
    val subfolders by viewModel.getSubfolders(folderPath).collectAsStateWithLifecycle()
    val tracks by viewModel.getTracksInFolder(folderPath).collectAsStateWithLifecycle()
    val folderSort by viewModel.folderSort.collectAsStateWithLifecycle()
    val crumbRoots by viewModel.crumbRoots.collectAsStateWithLifecycle()

    val displayName = folderPath.substringAfterLast('/')
    val crumbs = remember(folderPath, crumbRoots) {
        folderCrumbs(folderPath, crumbRoots, viewModel.deviceStorageRoot)
    }

    var listQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var searchOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val visibleTracks = remember(tracks, listQuery) { tracks.applyUnifiedQuery(listQuery) }

    // Play and Shuffle take the folder and every folder inside it, in the
    // folder sort. While a search is open they take what it shows instead:
    // the buttons play what is on screen.
    fun play(path: String, shuffle: Boolean) {
        // What plays decides where it goes on to: after a search's songs,
        // the next folder; after a whole branch, the folder after the branch.
        val searched = path == folderPath && listQuery.isNotBlank()
        val from = ListRef.Folder(path, withSubfolders = !searched)
        val start: (List<UnifiedTrack>) -> Unit = { list ->
            if (shuffle) playerViewModel.shufflePlayUnified(list, from) else playerViewModel.playAllUnified(list, from)
        }
        if (searched) {
            if (visibleTracks.isNotEmpty()) start(visibleTracks)
        } else {
            viewModel.loadFolderForPlay(path, start)
        }
    }

    var folderToExclude by remember { mutableStateOf<FolderToExclude?>(null) }
    folderToExclude?.let { folder ->
        ExcludeFolderDialog(
            folder = folder,
            onDismiss = { folderToExclude = null },
            onConfirm = {
                viewModel.excludeFolder(folder.path)
                // The folder just left the library; staying on a page that is
                // now guaranteed empty is not useful.
                if (folder.path == folderPath) navController.popBackStackSafe()
            },
        )
    }

    // The subfolder whose long-press menu is open, by path.
    var menuFolder by remember { mutableStateOf<String?>(null) }

    // Multi-select, begun from a song's menu ("Select"): taps then add and
    // remove songs, and the bar acts on all of them at once.
    val selection = tf.monochrome.android.ui.components.rememberTrackSelectionState<String>()
    androidx.activity.compose.BackHandler(enabled = selection.active) { selection.clear() }
    val selectedTracks = { tracks.filter { it.id in selection.selectedIds } }
    var addSelectionToPlaylist by remember { mutableStateOf(false) }
    var createPlaylistForSelection by remember { mutableStateOf(false) }
    val findAlbumArt = tf.monochrome.android.ui.components.LocalFindAlbumArt.current

    var menuTrack by remember { mutableStateOf<UnifiedTrack?>(null) }
    UnifiedTrackContextMenuHost(
        track = menuTrack,
        onDismissRequest = { menuTrack = null },
        navController = navController,
        playerViewModel = playerViewModel,
        onSelect = menuTrack?.let { t -> { selection.toggle(t.id) } },
    )
    if (addSelectionToPlaylist) {
        val playlists by playerViewModel.playlists.collectAsStateWithLifecycle()
        tf.monochrome.android.ui.components.AddToPlaylistSheet(
            playlists = playlists,
            onDismiss = { addSelectionToPlaylist = false },
            onPlaylistSelected = { playlist ->
                selectedTracks().forEach { playerViewModel.addTrackToPlaylist(playlist.id, it.toLegacyTrack()) }
                addSelectionToPlaylist = false
                selection.clear()
            },
            onCreateNew = {
                addSelectionToPlaylist = false
                createPlaylistForSelection = true
            },
        )
    }
    if (createPlaylistForSelection) {
        tf.monochrome.android.ui.components.CreatePlaylistDialog(
            onDismiss = { createPlaylistForSelection = false },
            onSubmit = { name, description ->
                playerViewModel.createPlaylist(name, description, selectedTracks().map { it.toLegacyTrack() })
                createPlaylistForSelection = false
                selection.clear()
            },
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                tf.monochrome.android.devedit.DevEditable("folder_path_bar") {
                    // The path is the crumbs under the bar now, one tap per level.
                    Text(
                        displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStackSafe() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                }
            },
            actions = {
                SearchAction(open = searchOpen, onToggle = {
                    searchOpen = !searchOpen
                    // Closing clears the filter. A hidden query in place is how
                    // a list ends up looking like it has lost rows.
                    if (!searchOpen) listQuery = ""
                })
                FolderSortButton(sort = folderSort, onChange = viewModel::setFolderSort)
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent
            )
        )
        FolderCrumbBar(crumbs = crumbs, onOpen = { navController.openAncestorFolder(it) })
        androidx.compose.animation.AnimatedVisibility(visible = selection.active) {
            tf.monochrome.android.ui.components.TrackSelectionBar(
                selectedCount = selection.count,
                onClose = { selection.clear() },
                onSelectAll = selection.selectAllOf(tracks) { it.id },
                onAddToQueue = {
                    playerViewModel.addUnifiedToQueue(selectedTracks())
                    selection.clear()
                },
                onAddToParty = tf.monochrome.android.ui.party.LocalPartyAdder.current?.let { party ->
                    {
                        party.unified(selectedTracks())
                        selection.clear()
                    }
                },
                onAddToPlaylist = { addSelectionToPlaylist = true },
                onFindAlbumArt = findAlbumArt?.let { find ->
                    {
                        find(
                            selectedTracks().mapNotNull { t ->
                                val path = (t.source as? tf.monochrome.android.domain.model.PlaybackSource.LocalFile)?.filePath
                                    ?: return@mapNotNull null
                                tf.monochrome.android.data.local.art.ArtRequest(t.title, t.artistName, t.albumTitle, t.durationSeconds, path)
                            },
                        )
                        selection.clear()
                    }
                },
                onUploadToCloud = tf.monochrome.android.ui.components.LocalUploadToCloud.current?.let { upload ->
                    {
                        upload(selectedTracks().mapNotNull { (it.source as? tf.monochrome.android.domain.model.PlaybackSource.LocalFile)?.filePath })
                        selection.clear()
                    }
                },
            )
        }

        SearchOverlay(
            open = searchOpen,
            query = listQuery,
            onQueryChange = { listQuery = it },
            placeholder = stringResource(R.string.search_this_folder),
            onClose = { searchOpen = false; listQuery = "" },
        ) { searchTopInset ->
        val listState = rememberLazyListState()
        Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                        top = searchTopInset,
                        bottom = 80.dp + LocalBottomChromeInset.current,
                    )
        ) {
            if (subfolders.isNotEmpty() || tracks.isNotEmpty()) {
                item(key = "play", contentType = "play") {
                    FolderPlayRow(
                        includesSubfolders = subfolders.isNotEmpty() && listQuery.isBlank(),
                        onPlay = { play(folderPath, shuffle = false) },
                        onShuffle = { play(folderPath, shuffle = true) },
                    )
                }
            }

            // Subfolders first, then the folder's own audio files. Both kinds of
            // row live in one list, so each declares its contentType — without it
            // Compose would try to reuse a folder row's slots for a track row.
            items(subfolders, key = { it.path }, contentType = { "folder" }) { folder ->
                Box {
                Row(
                    // The same pane as the Folders tab and Home's page list.
                    // The gap is in this row's own padding rather than the
                    // list's arrangement, because the tracks below share this
                    // LazyColumn and are a dense list, not tiles.
                    //
                    // A Material 3 surface, as everywhere else in scrolling
                    // content — see materialSurface.
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .materialSurface(shape = MonoDimens.shapeMd)
                        .bounceCombinedClick(
                            onLongClick = { menuFolder = folder.path },
                            onClick = {
                                navController.navigateSafe(
                                    Screen.FolderBrowser.createRoute(folder.path)
                                )
                            },
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Folder,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            folder.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            pluralStringResource(R.plurals.track_count, folder.trackCount, folder.trackCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                FolderActionsMenu(
                    expanded = menuFolder == folder.path,
                    onDismiss = { menuFolder = null },
                    onPlay = { play(folder.path, shuffle = false) },
                    onShuffle = { play(folder.path, shuffle = true) },
                    onRemove = {
                        folderToExclude = FolderToExclude(
                            path = folder.path,
                            displayName = folder.displayName,
                            trackCount = folder.trackCount,
                        )
                    },
                )
                }
            }
            items(visibleTracks, key = { it.id }, contentType = { "track" }) { track ->
                // legacyId, not id: the queue holds legacy Tracks, so that is
                // what LocalNowPlayingTrackId carries.
                val nowPlaying = track.legacyId == LocalNowPlayingTrackId.current
                val selected = track.id in selection.selectedIds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(MonoDimens.listRowHeight)
                        .background(
                            when {
                                selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                nowPlaying -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                else -> Color.Transparent
                            }
                        )
                        // Holding plays the song's preview until the finger lifts.
                        // While songs are selected, a tap adds or removes one.
                        .combinedClickable(
                            onClick = {
                                if (selection.active) selection.toggle(track.id) else onPlayTrack(track, visibleTracks)
                            },
                            onLongClick = rememberHoldToPreview(track),
                        )
                        .songPreviewHold(SongPreview.keyOf(track), RectangleShape)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (track.artworkUri != null) {
                        AsyncImage(
                            model = track.artworkUri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                    } else {
                        Icon(
                            Icons.Default.MusicNote,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            track.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (nowPlaying) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row {
                            TrackArtistAlbumLine(
                                track = track,
                                onArtistClick = { ref -> ref.id?.let { navController.openArtist(track.sourceType, it) } },
                                onAlbumClick = { navController.openAlbum(track.albumId) },
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            track.qualityBadge?.let { badge ->
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary.quiet(0.8f)
                                )
                            }
                        }
                    }
                    Text(
                        track.formattedDuration,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(
                        onClick = { onAddToQueue(track) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = stringResource(R.string.action_add_to_queue),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = { menuTrack = track },
                        modifier = Modifier.size(32.dp)
                    ) {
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
        // A folder with nothing in it used to render two empty lists and say
        // nothing at all, which is how the broken folder tree went unnoticed:
        // a blank screen looks the same whether the folder is empty or the
        // browser lost track of its contents.
        if (subfolders.isEmpty() && tracks.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.folder_empty),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    stringResource(R.string.folder_empty_detail),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(16.dp))
                TextButton(onClick = { viewModel.startFullScan() }) { Text(stringResource(R.string.scan_again)) }
            }
        }
        FastScroller(state = listState)
        }
        }
    }
}

/**
 * The folder's path from where browsing starts, one tap per level: "Music ›
 * Swans › 2024 Live". Jumps up any number of levels at once, which Back
 * does one at a time. Scrolled to its end, the folder on screen, which is
 * the one crumb that is not a link.
 */
@Composable
private fun FolderCrumbBar(crumbs: List<FolderCrumb>, onOpen: (String) -> Unit) {
    // A lone crumb is the folder's own name, which the title already shows.
    if (crumbs.size < 2) return
    val scroll = rememberScrollState()
    LaunchedEffect(crumbs) { scroll.scrollTo(scroll.maxValue) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { index, crumb ->
            val current = index == crumbs.lastIndex
            Text(
                crumb.name,
                style = MaterialTheme.typography.labelLarge,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (current) Modifier
                        else Modifier.clickable(
                            onClickLabel = stringResource(R.string.folder_go_to, crumb.name),
                        ) { onOpen(crumb.path) }
                    )
                    .padding(horizontal = 6.dp, vertical = 10.dp),
            )
            if (!current) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Play and Shuffle for the folder on screen, styled like the album and artist pages'. */
@Composable
private fun FolderPlayRow(includesSubfolders: Boolean, onPlay: () -> Unit, onShuffle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FilledIconButton(
            onClick = onPlay,
            modifier = Modifier.size(48.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = stringResource(R.string.action_play),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
        }
        FilledIconButton(
            onClick = onShuffle,
            modifier = Modifier.size(48.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Icon(
                Icons.Default.Shuffle,
                contentDescription = stringResource(R.string.action_shuffle),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (includesSubfolders) {
            Text(
                stringResource(R.string.folder_subfolders_included),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * A folder's long-press menu: play or shuffle it with everything inside it,
 * or take it out of the library. Shared by the folder screen and the Folders
 * list, so a folder offers the same three things wherever it is.
 */
@Composable
internal fun FolderActionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onRemove: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_play)) },
            leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
            onClick = { onDismiss(); onPlay() },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_shuffle)) },
            leadingIcon = { Icon(Icons.Default.Shuffle, contentDescription = null) },
            onClick = { onDismiss(); onShuffle() },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.remove_folder)) },
            leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
            onClick = { onDismiss(); onRemove() },
        )
    }
}
