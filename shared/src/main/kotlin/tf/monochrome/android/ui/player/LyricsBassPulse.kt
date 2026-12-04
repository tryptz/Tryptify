package tf.monochrome.android.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import tf.monochrome.android.domain.model.BandRange
import tf.monochrome.android.domain.model.LinkShape
import tf.monochrome.android.domain.model.LyricsFxSettings
import kotlin.math.exp
import kotlin.math.sqrt

// The beat engine's own steps, the same on the phone and on Windows. Where
// the bass is heard is each build's to say (its LyricsBassSource.kt).

/** The kick and the bass's fundamentals: what the beat engine listens to. */
internal const val BASS_LO_HZ = 40f
internal const val BASS_HI_HZ = 110f

/** Anything quieter than this (dBFS) is silence: the music links' own quiet limit. */
internal const val BASS_QUIET_DB = LinkShape.DEFAULT_QUIET_DB

private const val SPRING_STIFFNESS = 300f

/**
 * Runs the beat engine into [pulse] once a frame, for as long as it is
 * composed: [bassDb] is the level of [BASS_LO_HZ] to [BASS_HI_HZ] in the
 * sound being heard now (dBFS), the kick is read off it by the music links'
 * own detector ([BandRange]: an adaptive floor and ceiling, silence-proof,
 * restarting after a pause), then the Studio's attack and release, and an
 * underdamped spring for the bounce. 0..~1.6 (>1 on overshoot).
 *
 * [source] is whose sound it is: another one starts the engine afresh.
 */
@Composable
internal fun BassPulseLoop(pulse: MutableFloatState, source: Any, fx: LyricsFxSettings, bassDb: () -> Float) {
    val level by rememberUpdatedState(bassDb)
    LaunchedEffect(source, fx.attackMs, fx.releaseMs, fx.bounce) {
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
                val raw = kick.step(level(), BASS_QUIET_DB, dt)
                val coef = if (raw > env) 1f - exp(-dt / attackSec) else 1f - exp(-dt / releaseSec)
                env += (raw - env) * coef
                vel += ((env - pos) * SPRING_STIFFNESS - vel * springDamping) * dt
                pos += vel * dt
                pulse.floatValue = pos.coerceIn(0f, 1.6f)
            }
        }
    }
}
