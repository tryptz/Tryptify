package tf.monochrome.android.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tf.monochrome.android.data.spotify.SpotifyOAuth
import tf.monochrome.android.data.spotify.SpotifySyncProgress
import tf.monochrome.android.util.SafeClipboard
import java.text.DateFormat
import java.util.Date

/**
 * Spotify, under Connections beside Last.fm and Discord: the listener's own
 * dashboard app, their own sign-in, and a sync that brings their whole
 * Spotify library — Liked Songs, playlists, saved albums, followed
 * artists, top tracks, recently played — into the Tryptify library,
 * matched to TrypT where a twin exists.
 *
 * The setup is the Last.fm shape with one more value to copy: Spotify's
 * dashboard wants the redirect address, the package name and this build's
 * signing SHA-1, so the wizard shows all three with copy buttons instead
 * of leaving the listener to guess which of them Spotify just refused.
 */
@Composable
internal fun SpotifyControls(
    viewModel: SpotifyViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showSetup by rememberSaveable { mutableStateOf(false) }
    val importPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> if (uri != null) viewModel.previewImport(uri) },
    )
    var showForget by rememberSaveable { mutableStateOf(false) }

    if (showSetup) {
        SpotifySetupDialog(
            clientId = state.clientId,
            signingSha1 = viewModel.signingSha1,
            packageName = context.packageName,
            onSave = { viewModel.setClientId(it) },
            onDismiss = { showSetup = false },
        )
    }

    if (showForget) {
        AlertDialog(
            onDismissRequest = { showForget = false },
            title = { Text("Forget synced Spotify data?") },
            text = {
                Text(
                    "The synced Spotify songs, playlists, albums and artists come out of " +
                        "the Library's Spotify section. Playlists already made in your " +
                        "library stay, and reconnecting syncs everything again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.forgetSyncedData()
                    showForget = false
                }) { Text("Forget", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showForget = false }) { Text("Cancel") }
            },
        )
    }

    SpotifyImportDialogs(
        progress = state.importProgress,
        onConfirm = { viewModel.confirmImport() },
        onDismiss = { viewModel.dismissImport() },
    )

    SettingsGroupHeader("Spotify")
    SettingItem(
        title = "Your Spotify app",
        subtitle = when {
            state.clientId.isBlank() ->
                "Not set — tap for the two-minute dashboard setup"
            SpotifyOAuth.looksLikeClientId(state.clientId) ->
                "Client ID set"
            else ->
                "That Client ID doesn't look right — tap to fix it"
        },
        onClick = { showSetup = true },
    )
    SettingItem(
        title = "Spotify",
        subtitle = when {
            state.account != null ->
                "Connected as ${state.account?.displayName ?: state.account?.userId}" +
                    (state.account?.product?.let { " · $it" } ?: "")
            state.connecting -> androidx.compose.ui.res.stringResource(tf.monochrome.android.R.string.spotify_retry_login)
            else -> "Tap to sign in and sync your whole Spotify library"
        },
        onClick = {
            if (state.account == null) viewModel.connect(context)
        },
    )

    SettingItem(
        title = "Import Spotify export",
        subtitle = "One file, everything in it, once — no login, no Premium, no sync. " +
            "Exportify ZIP/CSV or Spotify's data download",
        onClick = { importPicker.launch(arrayOf("*/*")) },
    )
    SpotifyImportProgressLine(state.importProgress)

    when (val sync = state.sync) {
        is SpotifySyncProgress.Reading -> SyncLine("Reading ${sync.surface} from Spotify… ${sync.count}")
        is SpotifySyncProgress.Matching ->
            SyncLine("Matching songs on TrypT… ${sync.done}/${sync.total} · ${sync.matched} found")
        is SpotifySyncProgress.Done -> SyncLine(
            "Synced: ${sync.counts.likedSongs} liked songs, ${sync.counts.playlists} playlists, " +
                "${sync.counts.savedAlbums} saved albums, ${sync.counts.followedArtists} followed artists. " +
                "${sync.counts.matchedTracks} of ${sync.counts.uniqueTracks} songs are on TrypT" +
                if (sync.counts.unmatchedTracks > 0) {
                    "; ${sync.counts.unmatchedTracks} aren't, and stay greyed in Library › Spotify."
                } else {
                    "."
                },
        )
        is SpotifySyncProgress.Failed -> SyncLine(sync.message, error = true)
        SpotifySyncProgress.Idle -> {
            if (state.account != null && state.syncedTracks > 0) {
                SyncLine(
                    "${state.syncedPlaylists} playlists and ${state.syncedTracks} songs synced" +
                        " · ${state.matchedTracks} on TrypT" +
                        (state.lastSyncAt?.let {
                            " · last synced ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))}"
                        } ?: ""),
                )
            }
        }
    }

    if (state.account != null) {
        Row {
            TextButton(onClick = { viewModel.syncNow() }) { Text("Sync now") }
            TextButton(onClick = { viewModel.disconnect() }) {
                Text("Disconnect", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (state.syncedTracks > 0) {
        TextButton(onClick = { showForget = true }) {
            Text("Forget synced Spotify data", color = MaterialTheme.colorScheme.error)
        }
    }
    state.error?.let { message ->
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        TextButton(onClick = { viewModel.clearError() }) { Text("Dismiss") }
    }
}

@Composable
private fun SyncLine(text: String, error: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun SpotifySetupDialog(
    clientId: String,
    signingSha1: String?,
    packageName: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var input by rememberSaveable { mutableStateOf(clientId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your Spotify app") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Spotify only lets an app sign in a handful of people unless each " +
                        "listener brings their own — so this uses yours. It takes two " +
                        "minutes, needs Premium on the account that creates it, and " +
                        "nothing here ever asks for your Client Secret.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, SpotifyOAuth.DASHBOARD_URL.toUri()),
                        )
                    }
                }) { Text("Open Spotify's Developer Dashboard") }
                Text(
                    "1. Create an app, any name. Tick Web API.\n" +
                        "2. In its Settings, add this Redirect URI:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CopyableValue("Redirect URI", SpotifyOAuth.REDIRECT_URI)
                Text(
                    "3. In the same Settings, under Android, add this package name:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CopyableValue("Package name", packageName)
                Text(
                    "…and this SHA-1 fingerprint (this build's signing certificate):",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (signingSha1 != null) {
                    CopyableValue("SHA-1", signingSha1)
                } else {
                    Text(
                        "Couldn't read this build's certificate.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    "4. Save, then in User Management add the name and email of the " +
                        "Spotify account you'll sign in with.\n" +
                        "5. Paste the app's Client ID here:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("Client ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(input)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun CopyableValue(label: String, value: String) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(top = 10.dp),
        )
        TextButton(onClick = { SafeClipboard.copy(context, label, value) }) {
            Text("Copy")
        }
    }
}
