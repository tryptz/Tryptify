package tf.monochrome.android.ui.library

import tf.monochrome.android.ui.theme.quiet
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.google.accompanist.permissions.isGranted
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.google.accompanist.permissions.shouldShowRationale
import tf.monochrome.android.player.ListRef
import tf.monochrome.android.player.ListTrail
import tf.monochrome.android.data.local.scanner.ScanProgress
import tf.monochrome.android.domain.model.UnifiedAlbum
import tf.monochrome.android.domain.model.UnifiedArtist
import tf.monochrome.android.domain.model.UnifiedTrack
import androidx.navigation.NavController
import tf.monochrome.android.ui.components.FastScroller
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.LazyPagingItems
import tf.monochrome.android.ui.components.TrackArtistAlbumLine
import tf.monochrome.android.ui.components.UnifiedTrackContextMenuHost
import tf.monochrome.android.ui.components.bounceClick
import tf.monochrome.android.ui.components.bounceCombinedClick
import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.navigation.openAlbum
import tf.monochrome.android.ui.navigation.Screen
import tf.monochrome.android.ui.navigation.navigateSafe
import tf.monochrome.android.ui.navigation.navigateTool
import tf.monochrome.android.ui.navigation.openArtist
import tf.monochrome.android.ui.player.PlayerViewModel
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import tf.monochrome.android.ui.navigation.LocalNowPlayingTrackId
import tf.monochrome.android.ui.theme.MonoDimens
import tf.monochrome.android.util.safTreeUriToPath
import tf.monochrome.android.ui.components.SearchOverlay
import tf.monochrome.android.ui.detail.LocalFacet
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import tf.monochrome.android.R
import tf.monochrome.android.player.preview.SongPreview
import tf.monochrome.android.ui.components.rememberHoldToPreview
import tf.monochrome.android.ui.components.songPreviewHold

@OptIn(ExperimentalMaterial3Api::class, ExperimentalPermissionsApi::class)
@Composable
fun LocalLibraryTab(
    viewModel: LocalLibraryViewModel,
    onTrackClick: (UnifiedTrack, List<UnifiedTrack>) -> Unit,
    onAlbumClick: (UnifiedAlbum) -> Unit,
    onArtistClick: (UnifiedArtist) -> Unit,
    onFacetClick: (LocalFacet, String) -> Unit,
    onFolderClick: (String) -> Unit,
    onShuffleAll: (List<UnifiedTrack>) -> Unit,
    navController: NavController,
    playerViewModel: PlayerViewModel
) {
    // Pages, not the whole library. `collectAsLazyPagingItems` holds only the
    // rows near the screen; `trackCount` answers "is the library empty" and
    // "can we shuffle" without building a single track to find out.
    val pagedTracks = viewModel.pagedTracks.collectAsLazyPagingItems()
    val trackCount by viewModel.trackCount.collectAsStateWithLifecycle()
    val sortedAlbums by viewModel.sortedAlbums.collectAsStateWithLifecycle()
    val sortedArtists by viewModel.sortedArtists.collectAsStateWithLifecycle()
    val songSort by viewModel.songSort.collectAsStateWithLifecycle()
    val albumSort by viewModel.albumSort.collectAsStateWithLifecycle()
    val artistSort by viewModel.artistSort.collectAsStateWithLifecycle()
    val rootFolders by viewModel.sortedRootFolders.collectAsStateWithLifecycle()
    val folderSort by viewModel.folderSort.collectAsStateWithLifecycle()
    val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()

    // Which category is open, or null for the index. Saved as the category's
    // own id rather than an ordinal so that reordering the enum cannot land a
    // restored session on a different list than it left.
    var openCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
    val openCategory = LibraryCategory.fromId(openCategoryId)
    val subTabScope = rememberCoroutineScope()
    // Back closes the open category before it closes the player page. Scoped
    // to this composable, so it is only registered while the Local page is in
    // the composition and cannot swallow Back on any other page.
    BackHandler(enabled = openCategory != null) { openCategoryId = null }
    var showSearch by remember { mutableStateOf(false) }
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    // Focus the field (and pop the IME) the moment search opens, so it doesn't
    // take a second tap.
    LaunchedEffect(showSearch) {
        if (showSearch) runCatching { searchFocus.requestFocus() }
    }
    // Clear the query when leaving the library, so a stale search doesn't
    // resurface (and instantly replace the tab with old results) next time.
    DisposableEffect(Unit) {
        onDispose { viewModel.setSearchQuery("") }
    }

    val context = LocalContext.current

    // Permissions for reading audio files AND sidecar cover images. On API
    // 33+ these are independent runtime grants — without READ_MEDIA_IMAGES
    // we can't stat() the JPG sitting next to a FLAC, so per-track sidecar
    // covers never load even though the audio plays fine. READ_MEDIA_VIDEO
    // lets the scanner see Atmos music videos, which MediaStore files in the
    // video table (only E-AC-3 tracks are actually imported).
    val mediaPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        listOf(
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
        )
    } else {
        listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    val permissionState = rememberMultiplePermissionsState(mediaPermissions)

    // SAF folder picker - takes persistent URI permission for the selected folder
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            // Take persistent read permission so we can access this folder across restarts
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            // Persist the selected folder so it shows up in the Folders tab even
            // before MediaStore re-indexes and the scanner derives it from tracks,
            // then scan it in: one call, so the scan cannot read the folder list
            // before the folder is in it.
            viewModel.addFolderAndScan(safTreeUriToPath(uri))
        }
    }

    // Multi-select over the songs and the search results, begun from a song's menu.
    val selection = tf.monochrome.android.ui.components.rememberUnifiedTrackSelection()
    var menuTrack by remember { mutableStateOf<UnifiedTrack?>(null) }
    UnifiedTrackContextMenuHost(
        track = menuTrack,
        onDismissRequest = { menuTrack = null },
        navController = navController,
        playerViewModel = playerViewModel,
        onSelect = menuTrack?.let { t -> { selection.toggle(t) } },
    )

    var folderToExclude by remember { mutableStateOf<FolderToExclude?>(null) }
    folderToExclude?.let { folder ->
        ExcludeFolderDialog(
            folder = folder,
            onDismiss = { folderToExclude = null },
            onConfirm = { viewModel.excludeFolder(folder.path) },
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Permission gate — block UI only until READ_MEDIA_AUDIO is granted
        // (image grant is best-effort; tracks still play, sidecar covers
        // just won't render). Audio is permission index 0.
        val audioGranted = permissionState.permissions.firstOrNull {
            it.permission == Manifest.permission.READ_MEDIA_AUDIO ||
                it.permission == Manifest.permission.READ_EXTERNAL_STORAGE
        }?.status?.isGranted == true
        if (!audioGranted) {
            PermissionRequest(
                shouldShowRationale = permissionState.shouldShowRationale,
                onRequestPermission = { permissionState.launchMultiplePermissionRequest() }
            )
            return@Column
        }
        // If we have audio but not the secondary grants yet (images for sidecar
        // covers, video for Atmos music videos), prompt once — but don't gate
        // the UI; the user has already opted into the local library and neither
        // covers nor the odd video file should block playback. This is also what
        // surfaces the new video grant to users upgrading over an install that
        // already had audio, since the audio gate above never re-prompts. Keyed
        // on Unit + a saveable one-shot flag so the system dialog fires once
        // instead of re-firing on every re-composition.
        var secondaryPermissionsRequested by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!permissionState.allPermissionsGranted && !secondaryPermissionsRequested) {
                secondaryPermissionsRequested = true
                permissionState.launchMultiplePermissionRequest()
            }
        }

        // Scan progress bar — also shown on the terminal Complete/Error states
        // (previously dead UI) so the user sees the summary or the error, then
        // auto-dismissed a few seconds later.
        val scanTerminal = scanProgress is ScanProgress.Complete || scanProgress is ScanProgress.Error
        if (isScanning || scanTerminal) {
            ScanProgressBar(scanProgress)
        }
        LaunchedEffect(scanProgress) {
            if (scanProgress is ScanProgress.Complete || scanProgress is ScanProgress.Error) {
                kotlinx.coroutines.delay(4000)
                viewModel.clearScanProgress()
            }
        }

        // The search floats over the library rather than pushing it down: laid
        // out as a row of this Column it shoved the sub-tabs, the action row and
        // the whole grid down by its height every time it opened, and its glass
        // had the page background behind it with nothing to frost.
        SearchOverlay(
            open = showSearch,
            query = searchQuery,
            onQueryChange = { viewModel.setSearchQuery(it) },
            placeholder = stringResource(R.string.search_local_library),
            onClose = { showSearch = false; viewModel.setSearchQuery("") },
        ) { searchTopInset ->
        // Not padded by the bar's height: the list takes it as content
        // padding, so its rows start below the glass and scroll up under it,
        // as on the Search tab. Padding this Column instead pushed the whole
        // page down and the list clipped at a hard line under the bar.
        Column(modifier = Modifier.fillMaxSize()) {
        // While the search is open it is the page, as on the Search tab: the
        // header row goes (the bar's own button closes it), every song is
        // listed until something is typed, then the matches. An `if` rather
        // than the early `return@Column` this used to be: inside the overlay's
        // content lambda there is no Column to return from.
        val searching = showSearch && (isScanning || trackCount > 0)
        val showingResults = searching && searchQuery.isNotBlank()
        // A selection belongs to the list it was made in: leaving it ends it.
        LaunchedEffect(showingResults, searching, openCategory) { selection.clear() }
        tf.monochrome.android.ui.components.UnifiedTrackSelectionBar(
            selection = selection,
            playerViewModel = playerViewModel,
            order = if (showingResults) searchResults else null,
            // Fixed chrome, so it sits below the glass rather than behind it.
            modifier = Modifier.padding(top = if (searching && selection.active) searchTopInset else 0.dp),
        )
        val listInset = if (searching && !selection.active) searchTopInset else 0.dp
        if (showingResults) {
            SongList(
                tracks = searchResults,
                onTrackClick = onTrackClick,
                onMoreClick = { menuTrack = it },
                navController = navController,
                selection = selection,
                topInset = listInset,
            )
        } else if (searching) {
            SongList(
                tracks = pagedTracks,
                onTrackClick = { track ->
                    subTabScope.launch { onTrackClick(track, viewModel.songQueue()) }
                },
                onMoreClick = { menuTrack = it },
                navController = navController,
                selection = selection,
                topInset = listInset,
            )
        } else if (!isScanning && trackCount == 0) {
            // The empty state used to be drawn *below* the pager, so a library
            // with nothing in it showed a half-height empty list with this
            // underneath it. It replaces the index outright instead.
            EmptyLocalLibrary()
        } else {

        // The header. On the index it is the four actions, right-aligned, as
        // it was under the old tab row. Inside a category it also carries the
        // way back and the category's name — system Back alone is not an
        // affordance, and the tab row that used to say where you were is gone.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (openCategory != null) {
                IconButton(onClick = { openCategoryId = null }) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back_to_library),
                    )
                }
                Text(
                    stringResource(openCategory.label),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Sorting only applies to the three lists that have a sort order
            // to choose. A facet list is one query with its ORDER BY baked in.
            val sortTriple = when (openCategory) {
                LibraryCategory.ALBUMS -> Triple(ALBUM_SORT_KEYS, albumSort, viewModel::setAlbumSort)
                LibraryCategory.ARTISTS -> Triple(ARTIST_SORT_KEYS, artistSort, viewModel::setArtistSort)
                LibraryCategory.SONGS -> Triple(SONG_SORT_KEYS, songSort, viewModel::setSongSort)
                else -> null
            }
            if (sortTriple != null) {
                val (keys, current, onChange) = sortTriple
                SortMenu(keys = keys, current = current, onChange = onChange)
            }
            // The folders' half of the one folder sort every folder screen uses.
            if (openCategory == LibraryCategory.FOLDERS) {
                FolderSortButton(sort = folderSort, onChange = viewModel::setFolderSort, showSongs = false)
            }
            IconButton(onClick = { showSearch = !showSearch; if (!showSearch) viewModel.setSearchQuery("") }) {
                Icon(Icons.Default.Search, contentDescription = stringResource(R.string.tab_search))
            }
            IconButton(
                // The queue is fetched when it is needed, not held on the
                // chance it will be. Off the main thread, inside the scope.
                onClick = {
                    if (trackCount > 0) {
                        subTabScope.launch { onShuffleAll(viewModel.songQueue()) }
                    }
                },
                enabled = trackCount > 0
            ) {
                Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.shuffle_all))
            }
            IconButton(onClick = { folderPickerLauncher.launch(null) }) {
                Icon(Icons.Default.CreateNewFolder, contentDescription = stringResource(R.string.add_folder))
            }
            IconButton(
                onClick = {
                    if (!isScanning) {
                        // Always fullScan: incremental only iterates files
                        // whose mtime moved since the last run, which means
                        // when scanner *logic* changes (e.g. a new sidecar
                        // matcher), already-indexed rows never get re-read
                        // and stay stuck with the older logic's verdict.
                        // Full scan walks everything and lets fullScan's
                        // per-file rescan triggers (artworkMissing,
                        // maybeMissedArt) decide what to re-tag.
                        viewModel.startFullScan()
                    }
                }
            ) {
                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_scan))
            }
        }

        // The index, or the one category that is open. Each facet list
        // collects its own flow here rather than at the top of the composable,
        // so browsing one category runs one query: the other three are not
        // subscribed while their row sits unopened on the index.
        when (openCategory) {
            null -> LibraryIndexList(
                onSelect = { openCategoryId = it.id },
                // The library as a galaxy: every artist a star, beside their genre.
                onGalaxy = { navController.navigateSafe(Screen.LibraryGalaxy.route) },
                // Trypt Mania: charts generated from the library's own songs.
                onTryptMania = { navController.navigateTool(Screen.Glyph) },
            )

            LibraryCategory.SONGS -> SongList(
                tracks = pagedTracks,
                onTrackClick = { track ->
                    subTabScope.launch { onTrackClick(track, viewModel.songQueue()) }
                },
                onMoreClick = { menuTrack = it },
                navController = navController,
                selection = selection,
            )

            LibraryCategory.ALBUMS -> AlbumGrid(
                albums = sortedAlbums,
                onAlbumClick = { album ->
                    ListTrail.opened(album, sortedAlbums) { ListTrail.localAlbum(it.id) }
                    onAlbumClick(album)
                },
            )

            LibraryCategory.ARTISTS -> ArtistList(artists = sortedArtists, onArtistClick = onArtistClick)

            LibraryCategory.ALBUM_ARTISTS -> {
                val tallies by viewModel.albumArtistTallies.collectAsStateWithLifecycle()
                FacetTallyList(
                    tallies = tallies,
                    icon = LocalFacet.ALBUM_ARTIST.icon,
                    onClick = { onFacetClick(LocalFacet.ALBUM_ARTIST, it) },
                )
            }

            LibraryCategory.COMPOSERS -> {
                val tallies by viewModel.composerTallies.collectAsStateWithLifecycle()
                FacetTallyList(
                    tallies = tallies,
                    icon = LocalFacet.COMPOSER.icon,
                    onClick = { onFacetClick(LocalFacet.COMPOSER, it) },
                )
            }

            LibraryCategory.GENRES -> {
                val tallies by viewModel.genreTallies.collectAsStateWithLifecycle()
                FacetTallyList(
                    tallies = tallies,
                    icon = LocalFacet.GENRE.icon,
                    onClick = { onFacetClick(LocalFacet.GENRE, it) },
                )
            }

            LibraryCategory.YEARS -> {
                val tallies by viewModel.yearTallies.collectAsStateWithLifecycle()
                FacetTallyList(
                    tallies = tallies,
                    icon = LocalFacet.YEAR.icon,
                    onClick = { onFacetClick(LocalFacet.YEAR, it) },
                )
            }

            LibraryCategory.FOLDERS -> FolderList(
                folders = rootFolders,
                onFolderClick = onFolderClick,
                onPlayFolder = { path, shuffle ->
                    viewModel.loadFolderForPlay(path) { tracks ->
                        // The whole branch plays, so the next folder is the one after it.
                        val from = ListRef.Folder(path, withSubfolders = true)
                        if (shuffle) playerViewModel.shufflePlayUnified(tracks, from) else playerViewModel.playAllUnified(tracks, from)
                    }
                },
                onRemoveFolder = { path, name ->
                    folderToExclude = FolderToExclude(path = path, displayName = name)
                },
            )
        }
        }
        }
        }
    }
}

/**
 * Sort affordance for the Albums / Artists / Songs tabs and the playlists. Tapping the icon opens a
 * menu of the tab's available [keys]; selecting the current key flips the
 * direction, selecting another switches to it ascending. The active key shows an
 * up/down arrow.
 */
@Composable
internal fun SortMenu(
    keys: List<LibrarySortKey>,
    current: LibrarySort,
    onChange: (LibrarySort) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.action_sort))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            keys.forEach { key ->
                val selected = key == current.key
                DropdownMenuItem(
                    text = { Text(stringResource(key.label)) },
                    onClick = {
                        onChange(
                            if (selected) current.copy(ascending = !current.ascending)
                            else LibrarySort(key, ascending = true)
                        )
                        expanded = false
                    },
                    trailingIcon = {
                        if (selected) {
                            Icon(
                                if (current.ascending) Icons.Default.ArrowUpward
                                else Icons.Default.ArrowDownward,
                                contentDescription = if (current.ascending) stringResource(R.string.sort_ascending) else stringResource(R.string.sort_descending),
                                modifier = Modifier.size(MonoDimens.iconSm),
                            )
                        }
                    },
                )
            }
        }
    }
}

/**
 * What the Local page says when the scanner has found nothing.
 *
 * Its own composable because it is now an alternative to the whole index
 * rather than a strip underneath a list. It used to draw below the pager, so
 * an empty library showed a half-height empty list with this beneath it.
 */
@Composable
private fun EmptyLocalLibrary() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Default.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                stringResource(R.string.local_empty),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(R.string.local_empty_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.quiet(0.7f)
            )
        }
    }
}

@Composable
private fun PermissionRequest(
    shouldShowRationale: Boolean,
    onRequestPermission: () -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(
                Icons.Default.Folder,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                stringResource(R.string.audio_permission_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                if (shouldShowRationale)
                    stringResource(R.string.audio_permission_denied)
                else
                    stringResource(R.string.audio_permission_rationale),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(modifier = Modifier.height(24.dp))
            OutlinedButton(onClick = onRequestPermission) {
                Text(stringResource(R.string.grant_permission))
            }
        }
    }
}

@Composable
private fun ScanProgressBar(progress: ScanProgress?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        when (progress) {
            is ScanProgress.Started -> {
                Text(pluralStringResource(R.plurals.scanning_files, progress.totalFiles, progress.totalFiles), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            is ScanProgress.Processing -> {
                Text(
                    stringResource(R.string.scanning_file, progress.currentFile),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    progress = { progress.current.toFloat() / progress.total },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            is ScanProgress.Grouping -> {
                Text(progress.message, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            is ScanProgress.Complete -> {
                Text(
                    stringResource(R.string.scan_complete, pluralStringResource(R.plurals.files_count, progress.scanned, progress.scanned), pluralStringResource(R.plurals.new_count, progress.added, progress.added)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            is ScanProgress.Error -> {
                Text(
                    stringResource(R.string.scan_error, progress.message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            null -> {}
        }
    }
}

@Composable
fun AlbumGrid(
    albums: List<UnifiedAlbum>,
    onAlbumClick: (UnifiedAlbum) -> Unit,
    /** Room for a search bar floating over the grid's top; rows still scroll up under it. */
    topInset: Dp = 0.dp,
) {
    val state = rememberLazyGridState()
    Box {
        LazyVerticalGrid(
            state = state,
            columns = GridCells.Adaptive(minSize = 150.dp),
            contentPadding = PaddingValues(
                start = MonoDimens.spacingLg,
                end = MonoDimens.spacingLg,
                top = MonoDimens.spacingLg + topInset,
                bottom = MonoDimens.spacingLg,
            ),
            horizontalArrangement = Arrangement.spacedBy(MonoDimens.spacingMd),
            verticalArrangement = Arrangement.spacedBy(MonoDimens.spacingMd)
        ) {
            items(albums, key = { it.id }) { album ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bounceClick(onClick = { onAlbumClick(album) }),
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
                                    modifier = Modifier.size(MonoDimens.coverList),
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
                            Text(
                                album.artistName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (album.qualitySummary != null) {
                                Text(
                                    album.qualitySummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary.quiet(0.8f)
                                )
                            }
                        }
                    }
                }
            }
        }
        FastScroller(state = state)
    }
}

@Composable
fun ArtistList(
    artists: List<UnifiedArtist>,
    onArtistClick: (UnifiedArtist) -> Unit,
    /** Room for a search bar floating over the list's top; rows still scroll up under it. */
    topInset: Dp = 0.dp,
) {
    val state = rememberLazyListState()
    Box {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(top = topInset, bottom = tf.monochrome.android.ui.navigation.bottomChromePadding)
        ) {
            items(artists, key = { it.id }) { artist ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(MonoDimens.listRowHeight)
                        .bounceClick(onClick = { onArtistClick(artist) })
                        .padding(horizontal = MonoDimens.listItemPaddingH),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (artist.artworkUri != null) {
                        AsyncImage(
                            model = artist.artworkUri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                        )
                    } else {
                        Icon(
                            Icons.Default.Person,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(MonoDimens.spacingLg))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            artist.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val albums = pluralStringResource(R.plurals.albums_count, artist.albumCount, artist.albumCount)
                        Text(
                            // A server's artist list counts albums only (Subsonic's
                            // getArtists has no song count), and "0 songs" would be wrong.
                            if (artist.trackCount > 0) {
                                stringResource(R.string.count_pair, albums, pluralStringResource(R.plurals.track_count, artist.trackCount, artist.trackCount))
                            } else albums,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        FastScroller(state = state)
    }
}
/**
 * One song row. Shared by both lists below so the paged library and the
 * bounded search results cannot drift apart in appearance.
 */
@Composable
private fun SongRow(
    track: UnifiedTrack,
    onClick: () -> Unit,
    onMoreClick: (UnifiedTrack) -> Unit,
    navController: NavController,
    selectionMode: Boolean = false,
    selected: Boolean = false,
) {
    // legacyId, not id: the queue holds legacy Tracks, so that is what
    // `currentTrack.id` — and therefore LocalNowPlayingTrackId — is.
    val nowPlaying = track.legacyId == LocalNowPlayingTrackId.current
    // Holding plays the song's preview until the finger lifts.
    val holdToPreview = rememberHoldToPreview(track)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MonoDimens.listItemPaddingH, vertical = MonoDimens.spacingXs)
            .bounceCombinedClick(onClick = onClick, onLongClick = holdToPreview)
            .materialSurface(shape = MonoDimens.shapeMd)
            .songPreviewHold(SongPreview.keyOf(track), MonoDimens.shapeMd),
        shape = MonoDimens.shapeMd,
        color = when {
            selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
            nowPlaying -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
            else -> Color.Transparent
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(MonoDimens.listRowHeight)
                .padding(horizontal = MonoDimens.listItemPaddingH),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) tf.monochrome.android.ui.components.SelectionCheck(selected)
            // Music-note placeholder sits underneath the artwork: if the
            // cover loads (cached JPG, sidecar, or embedded art pulled on
            // demand by AudioFileCoverFetcher) it covers the icon; if the
            // file genuinely has no art the icon stays visible.
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(MonoDimens.shapeSm),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
                if (track.artworkUri != null) {
                    AsyncImage(
                        model = track.artworkUri,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                }
            }
            Spacer(modifier = Modifier.width(MonoDimens.spacingMd))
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
                    // While selecting, a tap anywhere on the row picks it.
                    TrackArtistAlbumLine(
                        track = track,
                        onArtistClick = { ref -> if (!selectionMode) ref.id?.let { navController.openArtist(track.sourceType, it) } },
                        onAlbumClick = { if (!selectionMode) navController.openAlbum(track.albumId) },
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    val badges = tf.monochrome.android.ui.theme.rowBadges()
                    if (badges.source) {
                        Spacer(modifier = Modifier.width(MonoDimens.spacingSm))
                        tf.monochrome.android.ui.components.SourcePill(track.sourceType)
                    }
                    if (badges.format && track.isDolbyAtmos) {
                        Spacer(modifier = Modifier.width(4.dp))
                        tf.monochrome.android.ui.components.DolbyAtmosBadgePill()
                    }
                    track.qualityBadge?.takeIf { badges.quality }?.let { badge ->
                        Spacer(modifier = Modifier.width(MonoDimens.spacingSm))
                        Text(
                            badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary.quiet(0.8f)
                        )
                    }
                }
            }
            if (tf.monochrome.android.ui.theme.rowBadges().duration) {
                Text(
                    track.formattedDuration,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!selectionMode) {
                IconButton(
                    onClick = { onMoreClick(track) },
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
}

/**
 * The songs list, one page at a time.
 *
 * [tracks] is a paged window, not the library: only the rows near the screen
 * exist. [onTrackClick] therefore takes just the track — the play queue is
 * built by the caller when a row is tapped, because this list cannot supply
 * one. That is the whole point: the library used to be held in memory so that
 * a tap could answer instantly, at ~118 ms and 20,000 objects per emission.
 */
@Composable
fun SongList(
    tracks: LazyPagingItems<UnifiedTrack>,
    onTrackClick: (UnifiedTrack) -> Unit,
    onMoreClick: (UnifiedTrack) -> Unit,
    navController: NavController,
    /** While active, a tap picks the row instead of playing it. */
    selection: tf.monochrome.android.ui.components.UnifiedTrackSelection? = null,
    /** Room for a search bar floating over the list's top; rows still scroll up under it. */
    topInset: Dp = 0.dp,
) {
    val state = rememberLazyListState()
    Box {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(top = topInset, bottom = tf.monochrome.android.ui.navigation.bottomChromePadding)
        ) {
            items(
                count = tracks.itemCount,
                key = tracks.itemKey { it.id },
                contentType = tracks.itemContentType { "track" },
            ) { index ->
                val track = tracks[index]
                if (track == null) {
                    // Placeholders are on, so a row not yet loaded arrives as
                    // null. It still has to occupy its height or the list would
                    // shorten under the scroller mid-drag.
                    Spacer(Modifier.fillMaxWidth().height(MonoDimens.listRowHeight))
                } else {
                    SongRow(
                        track = track,
                        onClick = { if (selection?.active == true) selection.toggle(track) else onTrackClick(track) },
                        onMoreClick = onMoreClick,
                        navController = navController,
                        selectionMode = selection?.active == true,
                        selected = selection?.isSelected(track) == true,
                    )
                }
            }
        }
        FastScroller(state = state)
    }
}

/**
 * The same list over a plain list, for search results.
 *
 * Search is already bounded — a query narrows the library and the flow behind
 * it is debounced — so there is nothing to page, and the result set is the
 * queue, which keeps tapping a search hit behaving as it always has.
 */
@Composable
fun SongList(
    tracks: List<UnifiedTrack>,
    onTrackClick: (UnifiedTrack, List<UnifiedTrack>) -> Unit,
    onMoreClick: (UnifiedTrack) -> Unit,
    navController: NavController,
    /** While active, a tap picks the row instead of playing it. */
    selection: tf.monochrome.android.ui.components.UnifiedTrackSelection? = null,
    /** Room for a search bar floating over the list's top; rows still scroll up under it. */
    topInset: Dp = 0.dp,
) {
    val state = rememberLazyListState()
    Box {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(top = topInset, bottom = tf.monochrome.android.ui.navigation.bottomChromePadding)
        ) {
            items(tracks, key = { it.id }, contentType = { "track" }) { track ->
                SongRow(
                    track = track,
                    onClick = { if (selection?.active == true) selection.toggle(track) else onTrackClick(track, tracks) },
                    onMoreClick = onMoreClick,
                    navController = navController,
                    selectionMode = selection?.active == true,
                    selected = selection?.isSelected(track) == true,
                )
            }
        }
        FastScroller(state = state)
    }
}

@Composable
fun FolderList(
    folders: List<FolderRoot>,
    onFolderClick: (String) -> Unit,
    /** Plays (false) or shuffles (true) a folder and everything inside it. */
    onPlayFolder: (String, Boolean) -> Unit = { _, _ -> },
    onRemoveFolder: (String, String) -> Unit = { _, _ -> },
) {
    val state = rememberLazyListState()
    // The folder whose long-press menu is open, by path.
    var menuFolder by remember { mutableStateOf<String?>(null) }
    Box {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(
                top = 8.dp,
                bottom = tf.monochrome.android.ui.navigation.bottomChromePadding,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(folders, key = { it.path }) { folder ->
                val name = folder.displayName
                val path = folder.path
                Box {
                Row(
                    // A pane each, like Home's page list: the gutter padding
                    // and the gap between rows are what make these read as
                    // separate tiles rather than one striped slab.
                    //
                    // A Material 3 surface (materialSurface), as every row is.
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MonoDimens.listItemPaddingH)
                        .height(MonoDimens.listRowHeight)
                        .materialSurface(shape = MonoDimens.shapeMd)
                        .bounceCombinedClick(
                            onLongClick = { menuFolder = path },
                            onClick = { onFolderClick(path) },
                        )
                        .padding(horizontal = MonoDimens.listItemPaddingH),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Folder,
                        contentDescription = null,
                        modifier = Modifier.size(MonoDimens.iconMd),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(MonoDimens.spacingLg))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // Two folders can share a name, and the level these
                        // roots come from is picked by walking the tree — so
                        // the path is how you tell which one you are looking at.
                        Text(
                            path,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // A root that reads "0 tracks" is a folder the library has
                    // found nothing in, said before you tap it rather than by a
                    // blank screen afterwards.
                    Text(
                        pluralStringResource(R.plurals.track_count, folder.trackCount, folder.trackCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                FolderActionsMenu(
                    expanded = menuFolder == path,
                    onDismiss = { menuFolder = null },
                    onPlay = { onPlayFolder(path, false) },
                    onShuffle = { onPlayFolder(path, true) },
                    onRemove = { onRemoveFolder(path, name) },
                )
                }
            }
        }
        FastScroller(state = state)
    }
}
