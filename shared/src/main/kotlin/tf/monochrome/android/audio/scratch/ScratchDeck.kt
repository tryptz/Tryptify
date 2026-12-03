package tf.monochrome.android.audio.scratch

/**
 * The record under a hand on the 3D spectrogram: what the picture asks of
 * whatever plays the sound. The phone's is `ScratchController`.
 */
interface ScratchDeck {
    /**
     * How far ahead of what was heard the landscape (and the tape) ran when
     * the record was grabbed, in seconds: the output's buffer.
     */
    val leadSeconds: Float

    /** Keeps the tape while the 3D spectrogram is on the cover, and lets it go after. */
    fun setRecording(on: Boolean)

    /** A hand on the record. False when there is nothing to scratch yet. */
    fun grab(): Boolean

    /** The record moved to [seconds] from where it was grabbed. */
    fun scrubTo(seconds: Float)

    /** Where the record is, as heard, in seconds from where it was grabbed. */
    fun offsetSeconds(): Float

    /** Lets go. Returns how far the record moved, in seconds. */
    fun release(): Float
}
