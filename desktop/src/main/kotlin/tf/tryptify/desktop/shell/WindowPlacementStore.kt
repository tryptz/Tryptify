package tf.tryptify.desktop.shell

/** A rectangle on the desktop, in the units AWT reports screens in. */
data class DeskRect(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height

    fun intersectionArea(other: DeskRect): Long {
        val w = minOf(right, other.right) - maxOf(x, other.x)
        val h = minOf(bottom, other.bottom) - maxOf(y, other.y)
        return if (w > 0 && h > 0) w.toLong() * h else 0L
    }
}

/** Where the window was when the app last closed. */
data class SavedPlacement(val bounds: DeskRect, val maximized: Boolean)

/** Where to put the window now. [bounds] null: let Windows centre a window of [width] x [height]. */
data class StartPlacement(val bounds: DeskRect?, val width: Int, val height: Int, val maximized: Boolean)

/**
 * Where the window opens.
 *
 * The first time, 1280x720: 16:9, the shape the wide layout is drawn for,
 * and small enough for a 1366x768 laptop. After that, where the listener
 * left it, if that place still exists: a window remembered on a second
 * monitor that has since been unplugged, or on a screen whose resolution
 * went down, would open where nobody can reach it. Then it opens centred on
 * the main screen instead, never larger than that screen.
 *
 * Pure: `WindowPlacementTest` drives it with made-up monitors.
 */
object WindowPlacementRules {
    const val DEFAULT_WIDTH = 1280
    const val DEFAULT_HEIGHT = 720
    const val MIN_WIDTH = 420
    const val MIN_HEIGHT = 560

    /** How much of the title bar's strip must be on a screen to drag the window by. */
    private const val GRAB_WIDTH = 120
    private const val GRAB_HEIGHT = 32

    /**
     * The smallest the window may be made: [MIN_WIDTH] x [MIN_HEIGHT], or
     * less where a screen is smaller than that. A 1366x768 laptop at 150 %
     * has 472 units of height under its taskbar; a minimum of 560 there is
     * a window whose foot, with the player in it, is off the screen.
     */
    fun minimum(screens: List<DeskRect>): Pair<Int, Int> {
        if (screens.isEmpty()) return MIN_WIDTH to MIN_HEIGHT
        return minOf(MIN_WIDTH, screens.minOf { it.width }) to minOf(MIN_HEIGHT, screens.minOf { it.height })
    }

    /** [screens]: each monitor's usable area (without the taskbar), the main one first. */
    fun start(saved: SavedPlacement?, screens: List<DeskRect>): StartPlacement {
        val main = screens.firstOrNull()
        val fallbackW = if (main != null) minOf(DEFAULT_WIDTH, main.width) else DEFAULT_WIDTH
        val fallbackH = if (main != null) minOf(DEFAULT_HEIGHT, main.height) else DEFAULT_HEIGHT
        if (saved == null || screens.isEmpty()) {
            return StartPlacement(null, fallbackW, fallbackH, maximized = saved?.maximized ?: false)
        }
        val b = saved.bounds
        val (minW, minH) = minimum(screens)
        val sane = b.width >= minW && b.height >= minH
        // The strip at the top of the window, where the title bar is.
        val grab = DeskRect(b.x, b.y, b.width, GRAB_HEIGHT)
        val reachable = screens.any { it.intersectionArea(grab) >= GRAB_WIDTH.toLong() * GRAB_HEIGHT }
        if (!sane || !reachable) {
            return StartPlacement(null, fallbackW, fallbackH, saved.maximized)
        }
        // Never larger than the screen most of it is on.
        val home = screens.maxBy { it.intersectionArea(b) }
        val w = minOf(b.width, home.width)
        val h = minOf(b.height, home.height)
        return StartPlacement(DeskRect(b.x, b.y, w, h), w, h, saved.maximized)
    }

    fun encode(p: SavedPlacement): String =
        "${p.bounds.x},${p.bounds.y},${p.bounds.width},${p.bounds.height},${if (p.maximized) 1 else 0}"

    fun decode(text: String?): SavedPlacement? {
        val parts = text?.split(',')?.map { it.trim().toIntOrNull() ?: return null } ?: return null
        if (parts.size != 5) return null
        return SavedPlacement(DeskRect(parts[0], parts[1], parts[2], parts[3]), parts[4] == 1)
    }
}
