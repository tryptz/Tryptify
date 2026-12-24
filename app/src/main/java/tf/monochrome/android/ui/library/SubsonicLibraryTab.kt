package tf.monochrome.android.ui.library

import tf.monochrome.android.ui.theme.quiet
import tf.monochrome.android.player.ListRef
import tf.monochrome.android.player.ListTrail
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import tf.monochrome.android.R
import tf.monochrome.android.data.subsonic.ServerPlaylist
import tf.monochrome.android.data.subsonic.SubsonicAlbumSort
import tf.monochrome.android.domain.model.UnifiedAlbum
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.ui.components.FastScroller
import tf.monochrome.android.ui.components.SearchOverlay
import tf.monochrome.android.ui.components.UnifiedTrackContextMenuHost
import tf.monochrome.android.ui.components.bounceClick
import tf.monochrome.android.ui.library.SubsonicLibraryViewModel.Load
import tf.monochrome.android.ui.library.SubsonicLibraryViewModel.Section
import tf.monochrome.android.ui.library.SubsonicLibraryViewModel.View
import tf.monochrome.android.ui.navigation.Screen
import tf.monochrome.android.ui.navigation.navigateTool
import tf.monochrome.android.ui.player.PlayerViewModel
import tf.monochrome.android.ui.settings.settingsTabIndex
import tf.monochrome.android.ui.theme.MonoDimens

/**
 * The "My server" Library page: albums, artists, songs, playlists and liked
 * (starred) songs on the listener's Subsonic server, an album's or a
 * playlist's songs, and a search of the server's songs.
 *
 * Built from the Local page's own lists ([AlbumGrid], [ArtistList],
 * [SongList]) so the two read as one library: Material rows at the shared row
 * height, never glass (see docs/ui-invariants.md, List rows).
 */
@Composable
fun SubsonicLibraryTab(
    viewModel: SubsonicLibraryViewModel,
    navController: NavController,
    playerViewModel: PlayerViewModel,
) {
    val serverLoad by viewModel.server.collectAsStateWithLifecycle()
    val server = (serverLoad as? Load.Loaded)?.value
    when {
        serverLoad is Load.Loading -> return
        server == null -> {
            NotConnected(onSetUp = {
                navController.navigateTool(Screen.Settings, Screen.Settings.createRoute(settingsTabIndex("Connections")))
            })
            return
        }
    }
    LaunchedEffect(server) { server?.let(viewModel::onServer) }

    // Multi-select over a song list, begun from a song's menu.
    val selection = tf.monochrome.android.ui.components.rememberUnifiedTrackSelection()
    var menuTrack by remember { mutableStateOf<UnifiedTrack?>(null) }
    UnifiedTrackContextMenuHost(
        track = menuTrack,
        onDismissRequest = { menuTrack = null },
        navController = navController,
        playerViewModel = playerViewModel,
        onSelect = menuTrack?.let { t -> { selection.toggle(t) } },
    )

    val stack by viewModel.view.collectAsStateWithLifecycle()
    // Back leaves an album or artist before it leaves the page. Registered
    // only while this page is composed, so it never swallows Back elsewhere.
    BackHandler(enabled = stack.size > 1) { viewModel.back() }
    // A selection belongs to the list it was made in: leaving it ends it.
    LaunchedEffect(stack.last()) { selection.clear() }

    Column(Modifier.fillMaxSize()) {
    tf.monochrome.android.ui.components.UnifiedTrackSelectionBar(selection = selection, playerViewModel = playerViewModel)
    when (val top = stack.last()) {
        View.Index -> Index(viewModel, playerViewModel, navController, onMore = { menuTrack = it }, selection = selection)
        is View.Artist -> {
            val albums by viewModel.artistAlbums.collectAsStateWithLifecycle()
            Column(Modifier.fillMaxSize()) {
                DetailHeader(title = top.artist.name, subtitle = null, onBack = { viewModel.back() })
                LoadContent(albums, onRetry = { viewModel.back(); viewModel.openArtist(top.artist) }) { list ->
                    AlbumGrid(albums = list, onAlbumClick = { album -> openServerAlbum(viewModel, album, list) })
                }
            }
        }
        is View.Album -> {
            val tracks by viewModel.albumTracks.collectAsStateWithLifecycle()
            Column(Modifier.fillMaxSize()) {
                val loaded = (tracks as? Load.Loaded)?.value.orEmpty()
                DetailHeader(
                    title = top.album.title,
                    subtitle = top.album.artistName,
                    onBack = { viewModel.back() },
                ) {
                    if (loaded.isNotEmpty()) {
                        IconButton(onClick = { playerViewModel.playUnifiedTrack(loaded.first(), loaded, ListRef.SubsonicAlbum(top.album.id)) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.action_play))
                        }
                        IconButton(onClick = { playerViewModel.shufflePlayUnified(loaded, ListRef.SubsonicAlbum(top.album.id)) }) {
                            Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.action_shuffle))
                        }
                    }
                }
                LoadContent(tracks, onRetry = { viewModel.back(); viewModel.openAlbum(top.album) }) { list ->
                    SongList(
                        tracks = list,
                        onTrackClick = { track, queue -> playerViewModel.playUnifiedTrack(track, queue, ListRef.SubsonicAlbum(top.album.id)) },
                        onMoreClick = { menuTrack = it },
                        navController = navController,
                        selection = selection,
                    )
                }
            }
        }
        is View.Playlist -> {
            val tracks by viewModel.albumTracks.collectAsStateWithLifecycle()
            Column(Modifier.fillMaxSize()) {
                val loaded = (tracks as? Load.Loaded)?.value.orEmpty()
                DetailHeader(
                    title = top.playlist.name,
                    subtitle = pluralStringResource(R.plurals.track_count, top.playlist.songCount, top.playlist.songCount),
                    onBack = { viewModel.back() },
                ) {
                    if (loaded.isNotEmpty()) {
                        IconButton(onClick = { playerViewModel.playUnifiedTrack(loaded.first(), queueFrom(loaded, loaded.first()), ListRef.SubsonicPlaylist(top.playlist.id)) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.action_play))
                        }
                        IconButton(onClick = { playerViewModel.shufflePlayUnified(loaded, ListRef.SubsonicPlaylist(top.playlist.id)) }) {
                            Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.action_shuffle))
                        }
                    }
                }
                LoadContent(tracks, onRetry = { viewModel.back(); viewModel.openPlaylist(top.playlist) }) { list ->
                    SongList(
                        tracks = list,
                        onTrackClick = { track, queue ->
                            val from = queueFrom(queue, track)
                            playerViewModel.playUnifiedTrack(
                                track, from, ListRef.SubsonicPlaylist(top.playlist.id),
                                // A long playlist is queued from the song tapped.
                                cut = from.firstOrNull() !== queue.firstOrNull(),
                            )
                        },
                        onMoreClick = { menuTrack = it },
                        navController = navController,
                        selection = selection,
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun Index(
    viewModel: SubsonicLibraryViewModel,
    playerViewModel: PlayerViewModel,
    navController: NavController,
    onMore: (UnifiedTrack) -> Unit,
    selection: tf.monochrome.android.ui.components.UnifiedTrackSelection,
) {
    val section by viewModel.section.collectAsStateWithLifecycle()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val artists by viewModel.artists.collectAsStateWithLifecycle()
    val songs by viewModel.songs.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val liked by viewModel.liked.collectAsStateWithLifecycle()
    val unsupported by viewModel.unsupported.collectAsStateWithLifecycle()
    val sort by viewModel.albumSort.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val closeSearch = { searchOpen = false; viewModel.setQuery("") }
    // Back closes the search before it leaves the page.
    BackHandler(enabled = searchOpen && !selection.active) { closeSearch() }
    LaunchedEffect(section, searchOpen && query.isNotBlank()) { selection.clear() }
    val playSong = { track: UnifiedTrack, list: List<UnifiedTrack> ->
        playerViewModel.playUnifiedTrack(track, queueFrom(list, track))
    }

    // The search floats over the page, as on Local, and asks the server: a
    // library on a server is too big to hold on the phone and filter here.
    SearchOverlay(
        open = searchOpen,
        query = query,
        onQueryChange = viewModel::setQuery,
        placeholder = stringResource(R.string.subsonic_search_songs),
        onClose = closeSearch,
    ) { searchTopInset ->
    // Not padded by the bar's height: the lists take it as content padding,
    // so rows start below the glass and scroll up under it, as on the Search
    // tab. Padding this Column pushed the page down and clipped the list at a
    // hard line under the bar.
    Column(Modifier.fillMaxSize()) {
        val listInset = if (searchOpen) searchTopInset else 0.dp
        if (searchOpen && query.isNotBlank()) {
            LoadContent(results, onRetry = viewModel::retrySearch, empty = R.string.no_results, topInset = listInset) { list ->
                SongList(tracks = list, onTrackClick = playSong, onMoreClick = onMore, navController = navController, selection = selection, topInset = listInset)
            }
            return@Column
        }
        // While the search is open the bar takes the header's place, as on
        // Local: its own button closes it, and the list stays as it was.
        if (!searchOpen) Row(
            modifier = Modifier.fillMaxWidth().padding(start = MonoDimens.spacingLg, end = MonoDimens.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The chips slide sideways when they and the buttons are
            // wider than the phone; the buttons stay put on the right.
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(MonoDimens.spacingSm),
            ) {
                for ((value, label) in listOf(
                    Section.ALBUMS to R.string.filter_albums,
                    Section.ARTISTS to R.string.filter_artists,
                    Section.SONGS to R.string.category_songs,
                    Section.PLAYLISTS to R.string.filter_playlists,
                    Section.LIKED to R.string.liked_songs,
                ).filterNot { it.first in unsupported }) {
                    tf.monochrome.android.ui.mixer.GlassChoiceChip(
                        label = stringResource(label),
                        selected = section == value,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = { viewModel.selectSection(value) },
                    )
                }
            }
            if (section == Section.ALBUMS) AlbumSortMenu(sort, viewModel::setAlbumSort)
            IconButton(onClick = { if (searchOpen) closeSearch() else searchOpen = true }) {
                Icon(Icons.Default.Search, contentDescription = stringResource(R.string.tab_search))
            }
            IconButton(onClick = { viewModel.shuffleAll(playerViewModel::shufflePlayUnified) }) {
                Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.shuffle_all))
            }
            IconButton(onClick = viewModel::reload) {
                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.subsonic_refresh))
            }
        }
        when (section) {
            Section.ALBUMS -> LoadContent(albums, onRetry = viewModel::reload, topInset = listInset) { list ->
                AlbumGrid(albums = list, onAlbumClick = { album -> openServerAlbum(viewModel, album, list) }, topInset = listInset)
            }
            Section.ARTISTS -> LoadContent(artists, onRetry = viewModel::reload, topInset = listInset) { list ->
                ArtistList(artists = list, onArtistClick = viewModel::openArtist, topInset = listInset)
            }
            Section.SONGS -> LoadContent(songs, onRetry = viewModel::reload, topInset = listInset) { list ->
                SongList(tracks = list, onTrackClick = playSong, onMoreClick = onMore, navController = navController, selection = selection, topInset = listInset)
            }
            Section.PLAYLISTS -> LoadContent(playlists, onRetry = viewModel::reload, topInset = listInset) { list ->
                PlaylistList(
                    playlists = list,
                    onPlaylistClick = { playlist ->
                        ListTrail.opened(playlist, list) { ListRef.SubsonicPlaylist(it.id) }
                        viewModel.openPlaylist(playlist)
                    },
                    topInset = listInset,
                )
            }
            Section.LIKED -> LoadContent(liked, onRetry = viewModel::reload, topInset = listInset) { list ->
                SongList(tracks = list, onTrackClick = playSong, onMoreClick = onMore, navController = navController, selection = selection, topInset = listInset)
            }
        }
    }
    }
}

/**
 * The queue for a tap in a long list: the song and the ones after it, up to
 * [QUEUE_FROM_LIST]. A whole server's songs is tens of thousands of rows, and
 * the player maps every row of a queue on the tap itself.
 */
private fun queueFrom(list: List<UnifiedTrack>, track: UnifiedTrack): List<UnifiedTrack> {
    if (list.size <= QUEUE_FROM_LIST) return list
    val at = list.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
    return list.subList(at, minOf(list.size, at + QUEUE_FROM_LIST))
}

private const val QUEUE_FROM_LIST = 1_000

/** Open a server album, remembering the albums beside it for "the next list". */
private fun openServerAlbum(viewModel: SubsonicLibraryViewModel, album: UnifiedAlbum, row: List<UnifiedAlbum>) {
    ListTrail.opened(album, row) { ListRef.SubsonicAlbum(it.id) }
    viewModel.openAlbum(album)
}

/** The server's playlists, in the rows [ArtistList] draws: Material, the shared row height, never glass. */
@Composable
private fun PlaylistList(
    playlists: List<ServerPlaylist>,
    onPlaylistClick: (ServerPlaylist) -> Unit,
    /** Room for a search bar floating over the list's top; rows still scroll up under it. */
    topInset: Dp = 0.dp,
) {
    val state = rememberLazyListState()
    Box {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(top = topInset, bottom = tf.monochrome.android.ui.navigation.bottomChromePadding),
        ) {
            items(playlists, key = { it.id }) { playlist ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(MonoDimens.listRowHeight)
                        .bounceClick(onClick = { onPlaylistClick(playlist) })
                        .padding(horizontal = MonoDimens.listItemPaddingH),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (playlist.artworkUri != null) {
                        AsyncImage(
                            model = playlist.artworkUri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(4.dp)),
                        )
                    } else {
                        Icon(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(MonoDimens.spacingLg))
                    Column(Modifier.weight(1f)) {
                        Text(playlist.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            pluralStringResource(R.plurals.track_count, playlist.songCount, playlist.songCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        FastScroller(state = state)
    }
}

private val SubsonicAlbumSort.label: Int
    get() = when (this) {
        SubsonicAlbumSort.NAME -> R.string.sort_name
        SubsonicAlbumSort.ARTIST -> R.string.sort_artist
        SubsonicAlbumSort.NEWEST -> R.string.sort_newest
        SubsonicAlbumSort.RECENT -> R.string.recently_played
        SubsonicAlbumSort.FREQUENT -> R.string.subsonic_sort_most_played
        SubsonicAlbumSort.RANDOM -> R.string.subsonic_sort_random
    }

@Composable
private fun AlbumSortMenu(current: SubsonicAlbumSort, onChange: (SubsonicAlbumSort) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.action_sort))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SubsonicAlbumSort.entries.forEach { sort ->
                DropdownMenuItem(
                    text = { Text(stringResource(sort.label)) },
                    onClick = { onChange(sort); expanded = false },
                    trailingIcon = {
                        if (sort == current) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(MonoDimens.iconSm))
                    },
                )
            }
        }
    }
}

@Composable
private fun DetailHeader(
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
    actions: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MonoDimens.spacingSm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

/** A list that is loading, failed, empty, or there. */
@Composable
private fun <T> LoadContent(
    load: Load<List<T>>,
    onRetry: () -> Unit,
    empty: Int = R.string.subsonic_library_empty,
    /**
     * A search bar's height over the top. The list in [content] takes it as
     * content padding; the states that do not scroll are simply moved below it.
     */
    topInset: Dp = 0.dp,
    content: @Composable (List<T>) -> Unit,
) {
    when (load) {
        Load.Loading -> Box(Modifier.fillMaxSize().padding(top = topInset), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        is Load.Failed -> Box(Modifier.padding(top = topInset)) {
            Message(
                text = stringResource(R.string.subsonic_load_failed),
                action = stringResource(R.string.action_retry),
                onAction = onRetry,
            )
        }
        is Load.Loaded -> if (load.value.isEmpty()) {
            Box(Modifier.padding(top = topInset)) { Message(text = stringResource(empty)) }
        } else {
            content(load.value)
        }
    }
}

@Composable
private fun NotConnected(onSetUp: () -> Unit) {
    Message(
        text = stringResource(R.string.subsonic_not_connected),
        detail = stringResource(R.string.subsonic_not_connected_detail),
        action = stringResource(R.string.subsonic_set_up),
        onAction = onSetUp,
        filledAction = true,
    )
}

@Composable
private fun Message(
    text: String,
    detail: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
    filledAction: Boolean = false,
) {
    Box(Modifier.fillMaxSize().padding(MonoDimens.spacingLg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Default.Dns,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (detail != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.quiet(0.7f),
                    textAlign = TextAlign.Center,
                )
            }
            if (action != null) {
                Spacer(Modifier.height(16.dp))
                if (filledAction) {
                    Button(onClick = onAction) { Text(action) }
                } else {
                    OutlinedButton(onClick = onAction) { Text(action) }
                }
            }
        }
    }
}
