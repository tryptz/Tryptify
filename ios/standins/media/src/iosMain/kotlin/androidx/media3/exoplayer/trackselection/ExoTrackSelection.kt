package androidx.media3.exoplayer.trackselection

import androidx.media3.common.Format
import androidx.media3.common.TrackGroup

/** The track that plays. A song has one, so there is nothing to choose. */
interface ExoTrackSelection {
    fun getTrackGroup(): TrackGroup
    fun length(): Int
    fun getFormat(index: Int): Format
    fun getSelectedFormat(): Format
    fun getSelectedIndex(): Int

    val trackGroup: TrackGroup get() = getTrackGroup()
    val selectedFormat: Format get() = getSelectedFormat()
}

class FixedTrackSelection(private val group: TrackGroup, private val track: Int) : ExoTrackSelection {
    override fun getTrackGroup(): TrackGroup = group
    override fun length(): Int = 1
    override fun getFormat(index: Int): Format = group.getFormat(track)
    override fun getSelectedFormat(): Format = group.getFormat(track)
    override fun getSelectedIndex(): Int = 0
}
