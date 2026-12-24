package tf.monochrome.android.ui.debug

import androidx.compose.ui.res.stringResource
import tf.monochrome.android.R
import tf.monochrome.android.debug.LiveLog
import tf.monochrome.android.ui.navigation.popBackStackSafe
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import tf.monochrome.android.debug.DebugLogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import tf.monochrome.android.ui.navigation.LocalBottomChromeInset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugLogScreen(
    navController: NavController,
    viewModel: DebugLogViewModel = hiltViewModel(),
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val levelFilter by viewModel.levelFilter.collectAsStateWithLifecycle()
    val totalSize by viewModel.totalSize.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // The live log says what it did: it sends the log off the phone, which
    // nobody should find out from a chip's colour alone.
    val live by viewModel.live.collectAsStateWithLifecycle()
    var liveSaid by remember { mutableStateOf(live) }
    LaunchedEffect(live) {
        if (live == liveSaid) return@LaunchedEffect
        liveSaid = live
        val said = when (live) {
            LiveLog.State.ON -> R.string.debug_live_log_on
            LiveLog.State.OFF -> R.string.debug_live_log_off
            LiveLog.State.SIGNED_OUT -> R.string.debug_live_log_signed_out
            LiveLog.State.FAILED -> R.string.debug_live_log_failed
        }
        Toast.makeText(context, said, Toast.LENGTH_LONG).show()
    }

    var showClearConfirm by remember { mutableStateOf(false) }
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear log buffer?") },
            text = { Text("This discards the current diagnostic log. Copy or export it first if you need it.") },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    viewModel.clear()
                    Toast.makeText(context, "Log cleared", Toast.LENGTH_SHORT).show()
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }

    // Create a text file picker, seeded with a timestamped filename so successive
    // exports don't overwrite each other. SAF handles the actual write.
    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(viewModel.exportText().toByteArray())
                }
                Toast.makeText(context, "Saved debug log", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val listState = rememberLazyListState()

    // Auto-scroll to the newest entry only when the user is already at (or
    // near) the bottom — otherwise a new log line every ~250ms yanked them
    // back down and made scrolling up to read an earlier entry impossible.
    //
    // Keyed on the newest line rather than the count: once the buffer is full
    // the count stops changing, and with keyed rows the list holds on to the
    // rows it shows instead of sliding newer ones under them. "At the bottom"
    // is then whether the line that was newest last time is still in view.
    val newestKey = if (entries.isEmpty()) -1L else entries.keyAt(entries.lastIndex)
    var followedKey by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(newestKey) {
        if (entries.isEmpty()) return@LaunchedEffect
        val previous = followedKey
        followedKey = newestKey
        val visible = listState.layoutInfo.visibleItemsInfo
        val atBottom = if (previous < 0L) {
            (visible.lastOrNull()?.index ?: -1) >= entries.lastIndex - 1
        } else {
            visible.any { (it.key as? Long ?: -1L) >= previous - 1 }
        }
        if (atBottom) listState.scrollToItem(entries.lastIndex)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text("Debug Log", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${entries.size} shown / $totalSize buffered",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStackSafe() }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                IconButton(onClick = {
                    // The newest lines that fit: the whole buffer is past what the
                    // clipboard takes in one go and crashed the app (1.3 MB, on
                    // device). Export to file keeps all of it.
                    val all = viewModel.logText()
                    val copied = tf.monochrome.android.util.SafeClipboard.newestLinesThatFit(all)
                    val ok = tf.monochrome.android.util.SafeClipboard.copy(context, "monotrypt-debug-log", viewModel.header + "\n" + copied)
                    val message = when {
                        !ok -> "The log could not be copied. Use Export to file."
                        copied.length < all.length -> "Copied the newest ${copied.lines().size} lines. Export to file for all of it."
                        else -> "Log copied to clipboard"
                    }
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy all")
                }
                IconButton(onClick = {
                    saveLauncher.launch(defaultFilename())
                }) {
                    Icon(Icons.Default.Download, contentDescription = "Export to file")
                }
                IconButton(onClick = { showClearConfirm = true }) {
                    Icon(Icons.Default.Delete, contentDescription = "Clear buffer")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        )

        // A permanent floating bar, as every list search is: the log scrolls
        // up under the glass instead of starting below two inline rows.
        tf.monochrome.android.ui.components.SearchOverlay(
            open = true,
            query = query,
            onQueryChange = viewModel::setQuery,
            placeholder = "Filter (tag or message)",
            onClose = null,
            autoFocus = false,
            barContent = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LevelFilter.entries.forEach { option ->
                        tf.monochrome.android.ui.mixer.GlassChoiceChip(
                            label = option.label,
                            selected = levelFilter == option,
                            accent = MaterialTheme.colorScheme.primary,
                            onClick = { viewModel.setLevelFilter(option) },
                        )
                    }
                    tf.monochrome.android.ui.mixer.GlassChoiceChip(
                        label = stringResource(R.string.debug_live_log),
                        selected = live == LiveLog.State.ON,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = { viewModel.setLive(live != LiveLog.State.ON) },
                    )
                }
            },
        ) { searchTopInset ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(top = searchTopInset, bottom = 80.dp + LocalBottomChromeInset.current),
        ) {
            items(count = entries.size, key = { entries.keyAt(it) }) { index ->
                LogRow(entry = entries[index])
            }
        }
        }
    }
}

@Composable
private fun LogRow(entry: DebugLogEntry) {
    val tintColor = colorForLevel(entry.level)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // Colored level pill — lets the eye skim Warnings / Errors at a glance.
        Text(
            text = entry.level.toString(),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = Color.White,
            modifier = Modifier
                .background(tintColor, shape = RoundedCornerShape(3.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "${entry.timestamp} ${entry.tag}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

private fun colorForLevel(level: Char): Color = when (level) {
    'V' -> Color(0xFF6E6E6E)
    'D' -> Color(0xFF2196F3)
    'I' -> Color(0xFF4CAF50)
    'W' -> Color(0xFFFFC107)
    'E' -> Color(0xFFE53935)
    'F' -> Color(0xFFB71C1C)
    else -> Color(0xFF9E9E9E)
}

private fun defaultFilename(): String {
    val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    return "monotrypt-debug-$ts.log"
}
