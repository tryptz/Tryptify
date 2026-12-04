package tf.tryptify.desktop.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tf.tryptify.desktop.audio.FilePlayer
import tf.tryptify.desktop.audio.Track
import tf.tryptify.desktop.shell.ActionSurface
import tf.tryptify.desktop.shell.Command
import tf.tryptify.desktop.shell.MenuEntry
import tf.tryptify.desktop.shell.ScrollPage
import tf.tryptify.desktop.shell.Section
import tf.tryptify.desktop.shell.ShellButton
import tf.tryptify.desktop.shell.ShellLayout
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.clock
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.str

/**
 * Library, for now: the files the listener opened, as a list to play from.
 * The library the phone has (folders watched, tags read natively, the
 * synced one) is not here yet, and the card under the list says so.
 */
@Composable
fun LibraryPage(state: ShellState, layout: ShellLayout) {
    val player = state.files
    ScrollPage(layout) {
        Spacer(Modifier.height(8.dp))
        if (player != null) {
            FilesHeader(state)
            Spacer(Modifier.height(12.dp))
            if (player.queue.isEmpty()) {
                FilesHint()
            } else {
                Notices(player)
                TrackList(player, Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(28.dp))
        }
        NotPortedCard(Section.Library)
    }
}

@Composable
private fun FilesHeader(state: ShellState) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            str(K.FILES_TITLE),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        OpenFilesButton(state)
    }
}

@Composable
fun OpenFilesButton(state: ShellState, modifier: Modifier = Modifier) {
    ShellButton(
        label = str(K.OPEN_FILES),
        tag = "open-files",
        icon = Icons.Rounded.FolderOpen,
        command = Command.OpenFiles,
        modifier = modifier,
    ) { state.run(Command.OpenFiles) }
}

/** What to do where there is nothing to play yet. */
@Composable
fun FilesHint(modifier: Modifier = Modifier, ink: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        str(K.FILES_HINT),
        style = MaterialTheme.typography.bodyMedium,
        color = ink,
        modifier = modifier.widthIn(max = 520.dp).testTag("files-hint"),
    )
}

/** What the player has to say: a file it could not play, a machine with nothing to play on. */
@Composable
fun Notices(player: FilePlayer, modifier: Modifier = Modifier, ink: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val scheme = MaterialTheme.colorScheme
    val bad = player.unplayable
    Column(modifier) {
        if (bad != null) {
            Text(
                str(K.FILE_UNPLAYABLE, bad.file.name),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.error,
                modifier = Modifier.padding(bottom = 8.dp).testTag("file-unplayable"),
            )
        }
        if (!player.audible && player.index >= 0) {
            Text(
                str(K.NO_SOUND_DEVICE),
                style = MaterialTheme.typography.bodyMedium,
                color = ink,
                modifier = Modifier.padding(bottom = 8.dp).testTag("no-sound-device"),
            )
        }
    }
}

/** The queue as rows: a click selects, a double click, a tap or Enter plays. */
@Composable
fun TrackList(player: FilePlayer, modifier: Modifier = Modifier, from: Int = 0, compact: Boolean = false) {
    var selected by remember { mutableStateOf<Track?>(null) }
    val play = str(K.PLAY)
    Column(modifier) {
        val queue = player.queue
        for (i in from until queue.size) {
            val track = queue[i]
            TrackRow(
                track = track,
                number = i + 1,
                current = i == player.index,
                playing = i == player.index && player.playing,
                selected = selected == track,
                compact = compact,
                onSelect = { selected = track },
                onPlay = { player.playAt(i) },
                menu = { listOf(MenuEntry(play) { player.playAt(i) }) },
            )
        }
    }
}

@Composable
private fun TrackRow(
    track: Track,
    number: Int,
    current: Boolean,
    playing: Boolean,
    selected: Boolean,
    compact: Boolean,
    onSelect: () -> Unit,
    onPlay: () -> Unit,
    menu: () -> List<MenuEntry>,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    ActionSurface(
        onActivate = onPlay,
        onSelect = onSelect,
        menu = menu,
        shape = shape,
        role = Role.Button,
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 48.dp else 56.dp)
            .then(if (selected) Modifier.background(scheme.onSurface.copy(alpha = 0.08f), shape) else Modifier)
            .semantics { this.selected = selected }
            .testTag("track-$number"),
    ) {
        Row(Modifier.align(Alignment.CenterStart).padding(horizontal = if (compact) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(if (compact) 24.dp else 32.dp), contentAlignment = Alignment.Center) {
                if (current) {
                    // The song that is loaded: the bars, lit while it plays.
                    Icon(
                        Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = if (playing) scheme.primary else scheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Text(number.toString(), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1)
                }
            }
            Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (current) scheme.primary else scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (track.artist.isNotEmpty()) {
                    Text(
                        track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (track.durationMillis > 0) {
                Spacer(Modifier.width(12.dp))
                Text(clock(track.durationMillis), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}
