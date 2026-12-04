package tf.monochrome.android.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember

// Where the lyrics' bass pulse comes from. On the phone it is the player's
// spectrum tap (its file of this name); here it is the file player, asked
// each frame for the level of the bass in what is being heard. What is done
// with that level (LyricsBassPulse.kt) and what is drawn with the pulse
// (LyricsBassFx.kt) are the phone's own.

/** Where the beat engine hears the song on Windows. */
interface LyricsBass {
    /**
     * The level of [loHz]..[hiHz] in the sound being heard now, in dBFS, as
     * the music links measure a band; silence while nothing sounds.
     */
    fun bandDb(loHz: Float, hiHz: Float): Float
}

/** The player whose sound the lyrics kick with. Null (the default): nothing plays here, and the words are still. */
val LocalLyricsBass = compositionLocalOf<LyricsBass?> { null }

/** The bass pulse, 0 at rest: the phone's beat engine on what [LocalLyricsBass] hears. */
@Composable
internal fun rememberBassPulse(): State<Float> {
    val pulse = remember { mutableFloatStateOf(0f) }
    val bass = LocalLyricsBass.current ?: return pulse
    BassPulseLoop(pulse, bass, LocalLyricsFx.current) { bass.bandDb(BASS_LO_HZ, BASS_HI_HZ) }
    return pulse
}
