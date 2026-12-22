package tf.monochrome.android.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import tf.monochrome.android.data.db.dao.SpotifyDao
import tf.monochrome.android.data.db.entity.SpotifyCollectionEntity
import tf.monochrome.android.data.db.entity.SpotifyCollectionKind
import tf.monochrome.android.data.db.entity.SpotifyMatchState
import tf.monochrome.android.data.db.entity.SpotifyPlaylistEntity
import tf.monochrome.android.data.db.entity.SpotifyTrackEntity
import tf.monochrome.android.ui.components.SectionHeader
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
            followedArtists.isEmpty() && topTracks.isEmpty() && recent.isEmpty()
}

@HiltViewModel
class SpotifyLibraryViewModel @Inject constructor(dao: SpotifyDao) : ViewModel() {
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
}

/**
 * The Library's Spotify section: everything the sync brought in, with its
 * match state. Matched songs also live in their TrypT playlists (the
 * Playlists page) and play from there; this section is the whole truth,
 * including the songs TrypT doesn't have, greyed rather than hidden.
 * Renders nothing until a sync has brought something in.
 */
@Composable
internal fun SpotifyLibrarySection(
    viewModel: SpotifyLibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state.isEmpty) return

    Column {
        SectionHeader(title = "Spotify")
        if (state.playlists.isNotEmpty()) {
            ExpandableRows(
                title = "Playlists",
                count = state.playlists.size,
                rows = state.playlists.map { playlist ->
                    SpotifyRow(
                        title = playlist.name,
                        subtitle = when {
                            playlist.metadataOnly ->
                                "Spotify only shares this playlist's name — its songs can't sync"
                            playlist.totalTracks > 0 -> "${playlist.totalTracks} songs"
                            else -> "Synced from Spotify"
                        },
                        greyed = playlist.metadataOnly,
                    )
                },
            )
        }
        if (state.liked.isNotEmpty()) {
            ExpandableRows(
                title = "Liked Songs",
                count = state.liked.size,
                rows = state.liked.map { track ->
                    SpotifyRow(
                        title = track.title,
                        subtitle = track.artists + matchSuffix(track.matchState),
                        greyed = track.matchState != SpotifyMatchState.ON_TRYPT,
                    )
                },
            )
        }
        CollectionRows("Saved albums", state.savedAlbums)
        CollectionRows("Followed artists", state.followedArtists)
        CollectionRows("Top tracks", state.topTracks)
        CollectionRows("Top artists", state.topArtists)
        CollectionRows("Recently played on Spotify", state.recent)
    }
}

private data class SpotifyRow(val title: String, val subtitle: String, val greyed: Boolean)

private fun matchSuffix(state: String): String = when (state) {
    SpotifyMatchState.ON_TRYPT -> " · on TrypT"
    SpotifyMatchState.AMBIGUOUS -> " · match unclear"
    SpotifyMatchState.NOT_ON_TRYPT -> " · not on TrypT"
    else -> " · matching…"
}

@Composable
private fun CollectionRows(title: String, items: List<SpotifyCollectionEntity>) {
    if (items.isEmpty()) return
    ExpandableRows(
        title = title,
        count = items.size,
        rows = items.map { SpotifyRow(it.name, it.subtitle, greyed = false) },
    )
}

private const val PREVIEW_ROWS = 5

@Composable
private fun ExpandableRows(title: String, count: Int, rows: List<SpotifyRow>) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) "$count · show less" else "$count · show all",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val shown = if (expanded) rows else rows.take(PREVIEW_ROWS)
        shown.forEach { row ->
            Column(
                Modifier.fillMaxWidth()
                    .alpha(if (row.greyed) 0.45f else 1f)
                    .padding(vertical = 3.dp),
            ) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (row.subtitle.isNotBlank()) {
                    Text(
                        text = row.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
