package tf.monochrome.android.debug

/**
 * The phone counts what its glass drew in each second, for reading a
 * stutter from a log (its file of this name, AGENTS.md "The live log").
 * The glass code reports here as it does there; nothing reads it on Windows
 * yet, so the report costs nothing.
 */
object FrameStallLog {
    enum class Effect { LENS, SLAB, RAYS, CURVE, FROST, SPECTROGRAM }

    @Suppress("UNUSED_PARAMETER")
    fun drew(effect: Effect, area: Long = 0L) = Unit
}
