package tf.monochrome.android.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import tf.monochrome.android.data.spotify.SpotifyImportPreview
import tf.monochrome.android.data.spotify.SpotifyImportProgress
import tf.monochrome.android.data.spotify.SpotifyImportReport
import tf.monochrome.android.data.spotify.SpotifyImportSkipped
import java.text.DateFormat
import java.util.Date

/**
 * The one-shot importer's dialogs, shared by Settings › Connections and
 * the Library's create-playlist import actions: preview counts before
 * anything is written, then the per-surface report after.
 */
@Composable
internal fun SpotifyImportDialogs(
    progress: SpotifyImportProgress,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (progress) {
        is SpotifyImportProgress.PreviewReady -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Import Spotify export?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        previewText(progress.preview),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onConfirm) {
                    Text(
                        if (progress.preview.alreadyImportedAt != null) {
                            "Import anyway"
                        } else {
                            "Import everything"
                        },
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            },
        )
        is SpotifyImportProgress.Done -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Spotify import done") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        reportText(progress.report),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("Done") }
            },
        )
        is SpotifyImportProgress.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Spotify import") },
            text = {
                Text(
                    progress.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("OK") }
            },
        )
        else -> Unit
    }
}

/** The import's running line, for wherever the import was started from. */
@Composable
internal fun SpotifyImportProgressLine(progress: SpotifyImportProgress) {
    val text = when (progress) {
        SpotifyImportProgress.Reading -> "Reading the export file…"
        is SpotifyImportProgress.Storing ->
            "Importing ${progress.surface}… ${progress.count}"
        is SpotifyImportProgress.Matching ->
            "Matching songs on TrypT… ${progress.done}/${progress.total} · ${progress.matched} found"
        else -> return
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

private fun previewText(preview: SpotifyImportPreview): String = buildString {
    append("${preview.fileName}\n${preview.formatLabel}\n\n")
    if (preview.likedSongs > 0) append("Liked Songs: ${preview.likedSongs}\n")
    if (preview.playlists > 0) {
        append("Playlists: ${preview.playlists} (${preview.playlistTracks} songs)\n")
    }
    if (preview.savedAlbums > 0) append("Saved albums: ${preview.savedAlbums}\n")
    if (preview.followedArtists > 0) append("Followed artists: ${preview.followedArtists}\n")
    if (preview.topTracks > 0) append("Top tracks: ${preview.topTracks}\n")
    if (preview.recentlyPlayed > 0) append("Recently played: ${preview.recentlyPlayed}\n")
    if (preview.historyPlays > 0) {
        append("Listening history: ${preview.historyPlays} plays read\n")
    }
    append("\n${preview.uniqueTracks} unique songs will be matched on TrypT. ")
    append("This imports once — no Spotify login, no Premium, no sync. ")
    append("Importing a newer export later only adds what's new.")
    skippedText(preview.skipped)?.let { append("\n\n$it") }
    preview.alreadyImportedAt?.let { at ->
        val whenText = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(at))
        append("\n\nThis exact file was already imported on $whenText. ")
        append("Importing it again adds nothing new.")
    }
}

private fun reportText(report: SpotifyImportReport): String = buildString {
    append("${report.fileName}\n${report.formatLabel}\n")
    if (report.alreadyImported) {
        append("\nThis exact file was already imported, so nothing was written again.\n")
    }
    for (surface in report.surfaces) {
        append("\n${surface.surface}: ${surface.imported} imported")
        if (surface.matched + surface.ambiguous + surface.unmatched > 0) {
            append(
                " · ${surface.matched} on TrypT, ${surface.ambiguous} ambiguous, " +
                    "${surface.unmatched} not on TrypT",
            )
        }
    }
    append(
        "\n\nMatched songs are in your library playlists now. Ambiguous and " +
            "unmatched songs stay greyed in Library › Spotify — never substituted.",
    )
    skippedText(report.skipped)?.let { append("\n\n$it") }
}

private fun skippedText(skipped: SpotifyImportSkipped): String? {
    if (skipped.total == 0) return null
    val parts = buildList {
        if (skipped.localTracks > 0) add("${skipped.localTracks} local files")
        if (skipped.episodes > 0) add("${skipped.episodes} podcast episodes/shows")
        if (skipped.malformedRows > 0) add("${skipped.malformedRows} unreadable rows")
        if (skipped.otherEntries > 0) add("${skipped.otherEntries} non-library files")
    }
    return "Skipped: ${parts.joinToString(", ")}."
}
