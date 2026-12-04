package tf.monochrome.android.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import tf.monochrome.android.audio.eq.LinkBandAnalysis
import tf.monochrome.android.audio.eq.SpectrumAnalyzerTap
import tf.monochrome.android.domain.model.BandRange
import tf.monochrome.android.domain.model.LinkShape
import tf.monochrome.android.domain.model.LyricsFxSettings
import kotlin.math.exp
import kotlin.math.sqrt

// Where the lyrics' bass pulse comes from on the phone: the player's
// spectrum. What is drawn with it (LyricsBassFx.kt) is shared with the
// Windows build, which has a file of this name of its own.

/**
 * The shared FFT tap, provided by the player screen so lyric composables deep
 * in the tree can drive audio-reactive effects. Null (the default) disables
 * the bass path entirely — previews and tests never touch the audio engine.
 */
val LocalLyricsSpectrum = compositionLocalOf<SpectrumAnalyzerTap?> { null }

private const val BASS_LO_HZ = 40f
private const val BASS_HI_HZ = 110f

/** Anything quieter than this (dBFS) is silence: the music links' own quiet limit. */
private const val BASS_QUIET_DB = LinkShape.DEFAULT_QUIET_DB

private const val SPRING_STIFFNESS = 300f

/**
 * Per-frame bass pulse in 0..~1.6 (>1 on overshoot): the beat engine. It
 * listens as the music links do, never to the display's spectrum: the energy
 * of 40–110 Hz alone, from the links' own short-window analysis
 * ([SpectrumAnalyzerTap.linkPower], [LinkBandAnalysis.bandDb]), and the kick
 * read off it by the links' own detector ([BandRange]: an adaptive floor and
 * ceiling, silence-proof, restarting after a pause). Then the Studio's attack
 * and release, and an underdamped spring for the bounce.
 *
 * It used to average the display spectrum's bass bins: tilted, re-centred each
 * frame on the mids (so the kick read lower when the vocals rose), smoothed
 * over a fifth of a second and taken over an 8K window, with a floor of its own
 * that silence dragged down, so after every pause it swelled and stuck. It
 * also ran the display's big FFT just for this.
 *
 * Read from draw/layer lambdas only, so the pulse never causes recomposition.
 * Holds a stake on the links' analysis while the screen is started.
 */
@Composable
internal fun rememberBassPulse(): State<Float> =
    rememberBassPulse(LocalLyricsSpectrum.current, LocalLyricsFx.current)

@Composable
internal fun rememberBassPulse(tap: SpectrumAnalyzerTap?, fx: LyricsFxSettings): State<Float> {
    val pulse = remember { mutableFloatStateOf(0f) }
    // Bail before the analyzer stake and the per-frame loop, not after: with
    // animations off there is no pulse to draw, so there is no reason to keep
    // the analysis alive or to wake on every frame.
    if (tf.monochrome.android.ui.theme.reduceMotion()) return pulse
    if (tap == null) return pulse

    // Held while the screen is started, not merely composed: in the
    // background, or with the phone locked, nothing is reading the pulse.
    androidx.lifecycle.compose.LifecycleStartEffect(tap) {
        tap.acquireLinks()
        LyricsDebug.log("beat engine listening (links' analysis staked)")
        onStopOrDispose {
            tap.releaseLinks()
            LyricsDebug.log("beat engine stopped (links' analysis released)")
        }
    }
    LaunchedEffect(tap, fx.attackMs, fx.releaseMs, fx.bounce) {
        val attackSec = (fx.attackMs / 1000f).coerceAtLeast(0.001f)
        val releaseSec = (fx.releaseMs / 1000f).coerceAtLeast(0.01f)
        val springDamping = 2f * fx.springDampingRatio * sqrt(SPRING_STIFFNESS)
        val kick = BandRange()
        var env = 0f
        var pos = 0f
        var vel = 0f
        var lastNanos = -1L
        while (true) {
            withFrameNanos { now ->
                val dt = if (lastNanos < 0) 0.016f
                else ((now - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNanos = now
                val spectrum = tap.linkPower.value
                val db = LinkBandAnalysis.bandDb(spectrum.power, spectrum.sampleRate, BASS_LO_HZ, BASS_HI_HZ)
                val raw = kick.step(db, BASS_QUIET_DB, dt)
                val coef = if (raw > env) 1f - exp(-dt / attackSec) else 1f - exp(-dt / releaseSec)
                env += (raw - env) * coef
                vel += ((env - pos) * SPRING_STIFFNESS - vel * springDamping) * dt
                pos += vel * dt
                pulse.floatValue = pos.coerceIn(0f, 1.6f)
            }
        }
    }
    return pulse
}
