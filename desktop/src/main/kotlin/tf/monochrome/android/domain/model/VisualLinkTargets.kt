package tf.monochrome.android.domain.model

/**
 * What a music link can move. The phone's (its file of this name) lists
 * every setting with the name its Studio shows, and reaches into Trypt Mania
 * and the visualizer for it. Nothing is linked on Windows yet, so this
 * answers the one question the shared lyric code asks of it.
 */
object VisualLinkTargets {
    /** Whether any of [linked] moves what the god rays' clock drives. Nothing is linked here. */
    fun movesRayClock(linked: Set<String>): Boolean = false
}
