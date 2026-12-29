package tf.monochrome.android.ui.library

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tf.monochrome.android.R
import tf.monochrome.android.data.db.dao.SpotifyDao
import tf.monochrome.android.data.db.entity.SpotifyCollectionEntity
import tf.monochrome.android.data.db.entity.SpotifyCollectionKind
import tf.monochrome.android.data.db.entity.SpotifyMatchState
import tf.monochrome.android.data.db.entity.SpotifyPlaylistEntity
import tf.monochrome.android.data.db.entity.SpotifyTrackEntity
import tf.monochrome.android.data.spotify.SpotifySyncService
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.ui.components.CoverImage
import tf.monochrome.android.ui.components.SectionHeader
import tf.monochrome.android.ui.components.bounceClick
import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.components.swallowHorizontalScroll
import tf.monochrome.android.ui.theme.MonoDimens
import javax.inject.Inject

data class SpotifyLibraryState(
    val playlists: List<SpotifyPlaylistEntity> = emptyList(),
    val liked: List<SpotifyTrackEntity> = emptyList(),
    val savedAlbums: List<SpotifyCollectionEntity> = emptyList(),
    val followedArtists: List<SpotifyCollectionEntity> = emptyList(),
    val topTracks: List<SpotifyCollectionEntity> = emptyList(),
    val topArtists: List<SpotifyCollectionEntity> = emptyList(),
    val recent: List<SpotifyCollectionEntity> = emptyList(),
) {
    val isEmpty: Boolean
        get() = playlists.isEmpty() && liked.isEmpty() && savedAlbums.isEmpty() &&
            followedArtists.isEmpty() && topTracks.isEmpty() && topArtists.isEmpty() && recent.isEmpty()
}

/** Where a tapped card led, once the catalogue has answered. */
sealed interface SpotifyFound {
    data class Song(val track: Track) : SpotifyFound
    data class AlbumPage(val albumId: Long) : SpotifyFound
    data class Nothing(val name: String) : SpotifyFound
}

@HiltViewModel
class SpotifyLibraryViewModel @Inject constructor(
    dao: SpotifyDao,
    private val sync: SpotifySyncService,
) : ViewModel() {
    val state: StateFlow<SpotifyLibraryState> = combine(
        dao.playlists(),
        dao.likedTracks(),
        dao.collection(SpotifyCollectionKind.SAVED_ALBUM),
        dao.collection(SpotifyCollectionKind.FOLLOWED_ARTIST),
        dao.collection(SpotifyCollectionKind.topTrack("medium_term")),
        dao.collection(SpotifyCollectionKind.topArtist("medium_term")),
        dao.collection(SpotifyCollectionKind.RECENT),
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        SpotifyLibraryState(
            playlists = values[0] as List<SpotifyPlaylistEntity>,
            liked = values[1] as List<SpotifyTrackEntity>,
            savedAlbums = values[2] as List<SpotifyCollectionEntity>,
            followedArtists = values[3] as List<SpotifyCollectionEntity>,
            topTracks = values[4] as List<SpotifyCollectionEntity>,
            topArtists = values[5] as List<SpotifyCollectionEntity>,
            recent = values[6] as List<SpotifyCollectionEntity>,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SpotifyLibraryState())

    private val _looking = MutableStateFlow<String?>(null)
    /** The Spotify id being looked for, for the wheel on its cover. */
    val looking: StateFlow<String?> = _looking.asStateFlow()

    private val _found = Channel<SpotifyFound>(Channel.CONFLATED)
    val found = _found.receiveAsFlow()

    private var search: Job? = null

    fun openSong(spotifyId: String, name: String) =
        look(spotifyId, name) { sync.findTrack(spotifyId)?.let(SpotifyFound::Song) }

    fun openAlbum(album: SpotifyCollectionEntity) =
        look(album.spotifyId, album.name) {
            sync.findAlbum(album.name, album.subtitle)?.let { SpotifyFound.AlbumPage(it.id) }
        }

    /** The last tap wins: a second card tapped while the first is looked for drops the first. */
    private fun look(id: String, name: String, find: suspend () -> SpotifyFound?) {
        search?.cancel()
        _looking.value = id
        search = viewModelScope.launch {
            val answer = find() ?: SpotifyFound.Nothing(name)
            // The searches swallow a cancellation with every other failure.
            ensureActive()
            _looking.value = null
            _found.send(answer)
        }
    }
}

/**
 * The Library's Spotify section: everything the sync brought in, as shelves of
 * covers like the rest of the app's. Everything on it opens: a playlist the
 * one the sync filled here, an artist and an album their pages, a song plays.
 * Spotify's ids mean nothing to a catalogue, so an album or a song is looked
 * for by name when it is tapped. What has no match yet is greyed, not hidden.
 * Renders nothing until a sync has brought something in.
 */
@Composable
internal fun SpotifyLibrarySection(
    /** The playlists there are here: one the listener has deleted since cannot open. */
    playlistIds: Set<String>,
    onOpenPlaylist: (String) -> Unit,
    onOpenAlbum: (Long) -> Unit,
    onOpenArtist: (String) -> Unit,
    onPlay: (Track) -> Unit,
    viewModel: SpotifyLibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state.isEmpty) return
    val looking by viewModel.looking.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val openAlbum by rememberUpdatedState(onOpenAlbum)
    val play by rememberUpdatedState(onPlay)
    LaunchedEffect(viewModel) {
        viewModel.found.collect { found ->
            when (found) {
                is SpotifyFound.Song -> play(found.track)
                is SpotifyFound.AlbumPage -> openAlbum(found.albumId)
                is SpotifyFound.Nothing -> Toast.makeText(
                    context, context.getString(R.string.error_artist_not_in_catalogues, found.name), Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    Column {
        SectionHeader(title = "Spotify")
        Shelf(stringResource(R.string.page_playlists), state.playlists, { it.spotifyId }) { playlist ->
            val here = playlist.tryptPlaylistId?.takeIf { it in playlistIds }
            SpotifyCard(
                title = playlist.name,
                subtitle = when {
                    playlist.metadataOnly -> stringResource(R.string.spotify_library_name_only)
                    playlist.totalTracks > 0 ->
                        pluralStringResource(R.plurals.track_count, playlist.totalTracks, playlist.totalTracks)
                    else -> ""
                },
                imageUrl = playlist.imageUrl,
                greyed = here == null,
                onClick = here?.let { { onOpenPlaylist(it) } },
            )
        }
        Shelf(stringResource(R.string.liked_songs), state.liked, { it.spotifyId }) { song ->
            SpotifyCard(
                title = song.title,
                subtitle = song.artists,
                imageUrl = song.imageUrl,
                greyed = song.matchState != SpotifyMatchState.ON_TRYPT,
                looking = looking == song.spotifyId,
                onClick = { viewModel.openSong(song.spotifyId, song.title) },
            )
        }
        Shelf(stringResource(R.string.spotify_library_saved_albums), state.savedAlbums, { it.spotifyId }) { album ->
            SpotifyCard(
                title = album.name,
                subtitle = album.subtitle,
                imageUrl = album.imageUrl,
                looking = looking == album.spotifyId,
                onClick = { viewModel.openAlbum(album) },
            )
        }
        ArtistShelf(stringResource(R.string.spotify_library_followed_artists), state.followedArtists, onOpenArtist)
        SongShelf(stringResource(R.string.top_tracks), state.topTracks, looking, viewModel::openSong)
        ArtistShelf(stringResource(R.string.top_artists), state.topArtists, onOpenArtist)
        SongShelf(stringResource(R.string.spotify_library_recent), state.recent, looking, viewModel::openSong)
    }
}

@Composable
private fun ArtistShelf(title: String, artists: List<SpotifyCollectionEntity>, onOpen: (String) -> Unit) =
    Shelf(title, artists, { it.spotifyId }) { artist ->
        SpotifyCard(
            title = artist.name,
            subtitle = "",
            imageUrl = artist.imageUrl,
            round = true,
            onClick = { onOpen(artist.name) },
        )
    }

@Composable
private fun SongShelf(
    title: String,
    songs: List<SpotifyCollectionEntity>,
    looking: String?,
    onOpen: (String, String) -> Unit,
) = Shelf(title, songs, { it.spotifyId }) { song ->
    SpotifyCard(
        title = song.name,
        subtitle = song.subtitle,
        imageUrl = song.imageUrl,
        looking = looking == song.spotifyId,
        onClick = { onOpen(song.spotifyId, song.name) },
    )
}

/** One kind of thing under its name and how many there are; nothing at all when there are none. */
@Composable
private fun <T> Shelf(title: String, items: List<T>, key: (T) -> String, card: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    Text(
        text = "$title · ${items.size}",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    LazyRow(
        modifier = Modifier.fillMaxWidth().swallowHorizontalScroll(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items, key = { key(it) }) { card(it) }
    }
    Spacer(Modifier.height(MonoDimens.spacingSm))
}

private val CARD = 132.dp

@Composable
private fun SpotifyCard(
    title: String,
    subtitle: String,
    imageUrl: String?,
    greyed: Boolean = false,
    round: Boolean = false,
    looking: Boolean = false,
    /** Null for something that cannot open. */
    onClick: (() -> Unit)?,
) {
    val cover = CARD - MonoDimens.spacingMd * 2
    Column(
        modifier = Modifier
            .width(CARD)
            .then(if (onClick != null) Modifier.bounceClick(onClick = onClick) else Modifier)
            .materialSurface(shape = MonoDimens.shapeMd)
            .alpha(if (greyed) 0.45f else 1f)
            .padding(MonoDimens.spacingMd),
    ) {
        Box(contentAlignment = Alignment.Center) {
            CoverImage(
                url = imageUrl,
                contentDescription = null,
                size = cover,
                cornerRadius = if (round) cover / 2 else MonoDimens.radiusSm,
            )
            if (looking) CircularProgressIndicator(Modifier.size(32.dp))
        }
        Spacer(Modifier.height(MonoDimens.spacingSm))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Said even when it is blank, so every card of a shelf is one height.
        if (!round) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
