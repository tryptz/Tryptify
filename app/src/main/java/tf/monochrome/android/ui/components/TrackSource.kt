package tf.monochrome.android.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import tf.monochrome.android.data.api.QobuzIdRegistry
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.Track
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Which catalog a [Track] belongs to, for its source tag.
 *
 * A Track carries a number, not a catalog, and Qobuz and Deezer numbers share
 * TIDAL's range — so the answer comes from the registry every catalog's
 * results are recorded in as they arrive, checked before TIDAL, which is
 * what is left. The same order the stream resolver uses to decide where a
 * track plays from, so the tag and the playback cannot disagree.
 */
@Singleton
class TrackSourceResolver @Inject constructor(
    private val registry: QobuzIdRegistry,
    private val unified: tf.monochrome.android.player.UnifiedTrackRegistry,
) {
    fun of(track: Track): SourceType {
        // The number of a song from no catalogue (a file, a server's, a
        // collection's, a station, YouTube, SoundCloud) is a hash no registry
        // knows, and would read as TIDAL's; the song's own record says.
        unified[track.id]?.sourceType?.takeIf { it in OUTSIDE_CATALOGUES }?.let { return it }
        // A saved file of the listener's own, likewise: it is Local, not TIDAL.
        if (unified[track.id] == null && unified.isSavedLocal(track.id)) return SourceType.LOCAL
        return when {
            track.deezerId != null || registry.isDeezerTrack(track.id) -> SourceType.DEEZER
            registry.isRetiredTrack(track.id) -> SourceType.RETIRED
            registry.isQobuzTrack(track.id) -> SourceType.QOBUZ
            else -> SourceType.API
        }
    }

    private companion object {
        val OUTSIDE_CATALOGUES = setOf(
            SourceType.LOCAL, SourceType.SUBSONIC, SourceType.COLLECTION,
            SourceType.LIVE_RADIO, SourceType.YOUTUBE, SourceType.SOUNDCLOUD,
        )
    }
}

/** The app's [TrackSourceResolver], for rows that only have a [Track]; null shows no tag. */
val LocalTrackSource = staticCompositionLocalOf<(Track) -> SourceType?> { { null } }
