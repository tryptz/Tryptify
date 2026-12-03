package tf.monochrome.android.domain.model

/**
 * Which part of the look a music link moves. The phone's own is in
 * `VisualLinkTargets.kt`, with the names its Studio shows; that file is not
 * shared yet (it reaches into Trypt Mania and the visualizer), and the
 * glass only needs to tell the player's glass from the panels'.
 */
enum class LinkArea(val prefix: String) {
    LYRICS("lyrics"),
    PLAYER("player"),
    PANELS("panels"),
    TV("tv"),
    VISUALIZER("visualizer"),
}
