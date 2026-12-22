package tf.monochrome.android.data.presence

/** The player snapshot handed to the Social SDK. */
object DiscordPresence {
    /** How far the play head may drift before an update is worth sending. */
    const val POSITION_TOLERANCE_MS = 2_000L

    /** What Discord should be told is playing. */
    data class NowPlaying(
        val title: String,
        val artist: String?,
        val album: String?,
        val artworkAsset: String?,
        /** The graph genre, which is where the badge's rhythm comes from. */
        val genreId: String? = null,
        /** The cover image, which is where the badge's colour comes from. */
        val artworkUrl: String? = null,
        /**
         * The song's tryptify.com/listen link, for the card's button: it
         * opens the song in Tryptify where the app is installed, else on the
         * website. Null when the song has no link (a file of the listener's
         * own, a music server's song, a radio station).
         */
        val songUrl: String? = null,
        val positionMs: Long,
        val durationMs: Long,
        val paused: Boolean,
    ) {
        /**
         * Whether this says the same thing as [other], for dropping repeats.
         *
         * The position is compared with a tolerance rather than exactly: the
         * three callbacks that push one song each read the play head a few
         * hundred milliseconds apart, and a bar that is two seconds out is not
         * a difference anyone can see — while a frame Discord counts against a
         * rate limit is a real cost. A seek, which is the case that must never
         * be swallowed, moves it far further than this.
         */
        fun sameAs(other: NowPlaying): Boolean =
            title == other.title &&
                artist == other.artist &&
                album == other.album &&
                paused == other.paused &&
                durationMs == other.durationMs &&
                artworkAsset == other.artworkAsset && songUrl == other.songUrl &&
                kotlin.math.abs(positionMs - other.positionMs) < POSITION_TOLERANCE_MS
    }

    /**
     * Every Discord activity string must be 2–128 characters. One character is
     * rejected, so a track called "4" would take the whole presence down with
     * it — pad rather than drop.
     */
    internal fun pad(value: String): String {
        val trimmed = value.trim().take(128)
        return if (trimmed.length < 2) trimmed.padEnd(2, ' ') else trimmed
    }
}
