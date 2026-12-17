package tf.monochrome.android.widget

import tf.monochrome.android.audio.PitchRatio
import tf.monochrome.android.audio.SpeedUnit
import kotlin.math.roundToInt

internal enum class SpeedTap {
    SLOWER, FASTER, LOWER, HIGHER, CORRECT, RESET
}

/** Stored controls. The actual clock, detector and temporary overrides belong to the player. */
internal data class SpeedControls(
    val ratio: Float = 1f,
    val correct: Boolean = true,
) {
    fun edit(tap: SpeedTap, base: Float?, locked: Boolean): SpeedControls {
        if (locked) return this
        return when (tap) {
            SpeedTap.SLOWER, SpeedTap.FASTER -> {
                val direction = if (tap == SpeedTap.SLOWER) -1 else 1
                val source = validTempo(base)
                val next = if (source == null) {
                    ((ratio * 100f).roundToInt() + direction) / 100f
                } else {
                    val bpm = SpeedUnit.stepBpm(ratio * source, direction)
                    SpeedUnit.speedFor(bpm, source)
                }
                copy(ratio = next.coerceIn(PitchRatio.MIN_SPEED, PitchRatio.MAX_SPEED))
            }
            SpeedTap.LOWER, SpeedTap.HIGHER -> {
                // Both steppers control playback speed. Leave the independent pitch effect alone.
                val direction = if (tap == SpeedTap.LOWER) -1 else 1
                val next = PitchRatio.step(ratio, direction)
                // Match the player's guard at 3×, above the highest whole semitone.
                if ((next - ratio) * direction > 0.0001f) copy(ratio = next) else this
            }
            SpeedTap.CORRECT -> copy(correct = !correct)
            SpeedTap.RESET -> copy(ratio = 1f)
        }
    }

    companion object {
        fun read(speed: String?, keep: Boolean?) = SpeedControls(
            speed?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(PitchRatio.MIN_SPEED, PitchRatio.MAX_SPEED) ?: 1f,
            keep ?: true,
        )

        fun validTempo(value: Float?): Float? = value?.takeIf { it.isFinite() && it > 0f && it <= 1000f }
    }
}
