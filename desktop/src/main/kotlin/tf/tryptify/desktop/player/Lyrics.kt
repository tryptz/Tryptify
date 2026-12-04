package tf.tryptify.desktop.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tf.monochrome.android.domain.model.Lyrics
import tf.tryptify.desktop.audio.TrackLyrics
import java.io.File

/** A song's words as the window has them: still being read, there, or none. */
class LyricsState(val file: File?, val loading: Boolean, val lyrics: Lyrics?) {
    val has: Boolean get() = lyrics != null && lyrics.lines.isNotEmpty()
}

/** The words of [file], read off the window's thread. A new file starts with nothing: another song's words are worse than none. */
@Composable
fun rememberLyrics(file: File?): LyricsState {
    var state by remember { mutableStateOf(LyricsState(null, loading = false, lyrics = null)) }
    LaunchedEffect(file) {
        if (file == null) {
            state = LyricsState(null, loading = false, lyrics = null)
            return@LaunchedEffect
        }
        state = LyricsState(file, loading = true, lyrics = null)
        val read = withContext(Dispatchers.IO) { runCatching { TrackLyrics.read(file) }.getOrNull() }
        state = LyricsState(file, loading = false, lyrics = read)
    }
    // The state of another file is not this one's, for the frame before the effect has run.
    return if (state.file == file) state else LyricsState(file, loading = file != null, lyrics = null)
}
