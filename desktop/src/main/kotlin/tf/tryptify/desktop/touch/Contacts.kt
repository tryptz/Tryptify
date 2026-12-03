package tf.tryptify.desktop.touch

/**
 * What the operating system says about a finger or pen, before Compose
 * hears of it. Nothing here knows Windows or Compose: the native hook fills
 * these in, [TouchFrameTranslator] turns them into scene events, and the
 * tests make them up.
 */
enum class ContactPhase {
    /** Touched the screen in this frame. */
    Down,

    /** Still on the screen. */
    Move,

    /** Left the screen in this frame. */
    Up,

    /**
     * Taken away by the system: a palm, an edge swipe, the window losing the
     * pointer. Never a tap, whatever it did before.
     */
    Cancel,

    /** A pen near the screen, not touching it. */
    Hover,

    /** A hovering pen went out of range. */
    HoverExit,
}

enum class ContactKind { Finger, Pen, Eraser }

/**
 * One finger or pen in one frame. [x] and [y] are pixels inside the surface
 * that was touched, [pressure] 0 to 1 (1 where the device measures none).
 * [id] is the system's own number for the contact, the same from its Down
 * to its Up and free to be used again afterwards.
 */
data class RawContact(
    val id: Int,
    val x: Float,
    val y: Float,
    val phase: ContactPhase,
    val kind: ContactKind = ContactKind.Finger,
    val pressure: Float = 1f,
)

/** Every contact the system reported together, and when. */
data class RawFrame(val timeMillis: Long, val contacts: List<RawContact>)

/** The kinds of event a Compose scene takes for touch and pen. */
enum class SceneEventType { Press, Move, Release, Enter, Exit }

/** A pointer as the scene is told about it. */
data class ScenePointer(
    val id: Long,
    val x: Float,
    val y: Float,
    val pressed: Boolean,
    val kind: ContactKind,
    val pressure: Float,
)

/** One call into the scene. */
sealed interface SceneOp {
    /** An event carrying every pointer that is down or hovering. */
    data class Pointers(
        val type: SceneEventType,
        val pointers: List<ScenePointer>,
        val timeMillis: Long,
    ) : SceneOp

    /** Every gesture in progress ends without counting as a tap. */
    data object CancelAll : SceneOp
}
