package tf.monochrome.android.ui.discover

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import tf.monochrome.android.R
import tf.monochrome.android.domain.model.DiscoverMix
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.ui.components.CoverImage
import tf.monochrome.android.ui.components.bounceCombinedClick
import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.components.swallowHorizontalScroll
import tf.monochrome.android.ui.mixer.GlassChoiceChip
import tf.monochrome.android.ui.player.PlayerViewModel

@Composable
private fun mixName(mode: DiscoverMix.Mode) = stringResource(when (mode) {
    DiscoverMix.Mode.DAILY -> R.string.mix_daily
    DiscoverMix.Mode.EXPLORE -> R.string.mix_explore
    DiscoverMix.Mode.REPLAY -> R.string.mix_replay
})

@Composable
private fun Sleeves(tracks: List<UnifiedTrack>) {
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.size(124.dp, 116.dp), contentAlignment = Alignment.CenterStart) {
        Canvas(Modifier.align(Alignment.CenterEnd).size(94.dp)) {
            val radius = size.width / 2
            drawCircle(Brush.sweepGradient(listOf(Color.Black, Color.DarkGray, Color.Black, Color.DarkGray, Color.Black)))
            repeat(11) { drawCircle(Color.White.copy(alpha = .12f), radius * (.48f + .045f * it), style = Stroke(1f)) }
            drawCircle(accent, radius * .36f)
            drawCircle(Color.Black, radius * .055f)
        }
        val art = tracks.distinctBy { it.artworkUri }.take(3)
        for (i in art.indices.reversed()) {
            CoverImage(art[i].artworkUri, null, size = 86.dp, cornerRadius = 7.dp,
                modifier = Modifier.offset(x = (i * 9).dp, y = (-i * 4).dp)
                    .rotate(-8f + i * 10f).shadow(5.dp, RoundedCornerShape(7.dp)))
        }
    }
}

internal fun LazyListScope.mixPanel(
    page: DiscoverViewModel.MixPage, haze: HazeState, loading: Boolean, expanded: Boolean,
    hidden: Boolean, liked: Set<Long>, vm: DiscoverViewModel, player: PlayerViewModel,
    onExpand: () -> Unit, onMenu: (UnifiedTrack) -> Unit,
) {
    val tracks = page.picks.map { it.track }
    if (tracks.isEmpty() && page.mode == DiscoverMix.Mode.DAILY && !hidden) return
    item(key = "mix_head") {
        if (tracks.isNotEmpty()) {
            DiscoverGlassCard(haze = haze) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(pluralStringResource(R.plurals.track_count, tracks.size, tracks.size),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(mixName(page.mode), style = MaterialTheme.typography.headlineSmall)
                        Text(tracks.map { it.artistName }.distinct().take(3).joinToString(" · "),
                            maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilledIconButton(onClick = { player.playUnifiedTrack(tracks.first(), tracks) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.PlayArrow, stringResource(R.string.action_play_all), Modifier.size(30.dp))
                            }
                            IconButton(onClick = { player.addUnifiedToQueue(tracks) }) {
                                Icon(Icons.Default.QueueMusic, stringResource(R.string.action_add_to_queue))
                            }
                        }
                    }
                    Sleeves(tracks)
                }
            }
        }
        LazyRow(Modifier.fillMaxWidth().swallowHorizontalScroll(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(DiscoverMix.Mode.entries) { mode ->
                GlassChoiceChip(label = mixName(mode), selected = page.mode == mode,
                    accent = MaterialTheme.colorScheme.primary, onClick = { vm.selectMix(mode) })
            }
        }
        if (hidden) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.mix_hidden), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = vm::undoMixHide) { Text(stringResource(R.string.deck_undo)) }
            }
        }
        if (tracks.isEmpty() && !loading && page.mode != DiscoverMix.Mode.DAILY) {
            Text(stringResource(if (page.mode == DiscoverMix.Mode.REPLAY) R.string.mix_empty_replay else R.string.mix_empty_explore),
                modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
    items(if (expanded) page.picks else page.picks.take(3),
        key = { "mix_track_" + it.track.legacyId }, contentType = { "mix_track" }) { pick ->
        val track = pick.track
        val saved = track.legacyId in liked
        Row(Modifier.padding(horizontal = 16.dp, vertical = 3.dp).fillMaxWidth()
            .bounceCombinedClick(onLongClick = { onMenu(track) }) { player.playUnifiedTrack(track, tracks) }
            .materialSurface().padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CoverImage(track.artworkUri, null, size = 50.dp)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artistName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(shelfText(pick.reason, null) ?: stringResource(R.string.recently_played),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { player.toggleFavoriteUnified(track) }) {
                Icon(if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    stringResource(if (saved) R.string.action_unlike else R.string.action_like),
                    tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { vm.hideFromMix(track) }) {
                Icon(Icons.Default.RemoveCircleOutline, stringResource(R.string.mix_hide, track.title))
            }
        }
    }
    if (tracks.size > 3) item(key = "mix_expand") {
        TextButton(onClick = onExpand, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (expanded) R.string.action_show_less else R.string.action_see_all))
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
        }
    }
}
