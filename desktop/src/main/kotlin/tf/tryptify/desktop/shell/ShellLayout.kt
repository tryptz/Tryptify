package tf.tryptify.desktop.shell

/**
 * How the shell lays itself out for a window of a given size.
 *
 * The phone app is one column: a page, a mini player and a tab bar under it.
 * Stretched across a 16:9 monitor that is a strip of content with a metre of
 * nothing on either side and every control at the bottom edge, a hand's
 * travel from the mouse. So the wide window is its own arrangement, the one
 * desktop players settled on: navigation down the left edge, the page in the
 * middle, the player across the bottom with the transport in its centre, and
 * room for a panel on the right when the window has it.
 *
 * It is decided from the window's size in dp alone, so a window dragged
 * narrow, snapped to half a screen or on a small tablet turned upright
 * becomes the phone's layout again, and nothing is ever cut off. Sizes are
 * dp: a 1920x1080 laptop at Windows' usual 150% is 1280x720 here, the same
 * as a 1280x720 window at 100%.
 *
 * Pure, so `ShellLayoutTest` holds every boundary.
 */
enum class WindowClass { Compact, Medium, Expanded }

enum class NavigationStyle {
    /** The phone's: a bar of tabs under the page. */
    BottomBar,

    /** Icons with a small label, down the left edge. */
    Rail,

    /** Icons and names, down the left edge. */
    Sidebar,
}

enum class PlayerBarStyle {
    /** Cover, title, play and next: the phone's mini player. */
    Mini,

    /** Three zones: the song, the transport over the seek bar, volume and panels. */
    Full,
}

data class ShellLayout(
    val windowClass: WindowClass,
    val navigation: NavigationStyle,
    /** Width of the rail or sidebar; 0 with a bottom bar. */
    val navigationWidthDp: Int,
    val playerBar: PlayerBarStyle,
    val playerBarHeightDp: Int,
    /** Whether a panel (the queue, lyrics) fits beside the page. Otherwise it covers it. */
    val sidePanelFits: Boolean,
    val sidePanelWidthDp: Int,
    /** Space between the page's content and the pane's edges. */
    val pagePaddingDp: Int,
    /** The widest a page of text and settings grows; it is centred beyond that. */
    val readingWidthDp: Int,
    /** The narrowest a card in a grid gets; a grid has as many columns as fit. */
    val gridCellMinDp: Int,
    /** Too low for the full player bar and the sidebar's heading: a small laptop at 150 %, a window snapped to half the height. */
    val short: Boolean = false,
) {
    /** Width left for the page itself. */
    fun pageWidthDp(windowWidthDp: Float, panelOpen: Boolean): Float =
        (windowWidthDp - navigationWidthDp - if (panelOpen && sidePanelFits) sidePanelWidthDp else 0)
            .coerceAtLeast(0f)

    /** Columns of a grid of cards across [availableDp], never fewer than [min]. */
    fun gridColumns(availableDp: Float, spacingDp: Int = 16, min: Int = 2): Int {
        val fit = ((availableDp + spacingDp) / (gridCellMinDp + spacingDp)).toInt()
        return fit.coerceAtLeast(min)
    }

    companion object {
        const val COMPACT_BELOW_DP = 720
        const val EXPANDED_FROM_DP = 1120

        /** Below this height the full player bar and the sidebar's names are too much. */
        const val SHORT_BELOW_DP = 520

        /** A panel beside the page needs the page to keep this much. */
        const val PAGE_MIN_BESIDE_PANEL_DP = 720

        // Each is a column of the window: a pane of glass and the gap that
        // keeps it off the window's edge (ChromeGap, 12 dp). The panes
        // themselves are 232, 96 and 348 dp wide.
        const val SIDEBAR_WIDTH_DP = 244
        const val RAIL_WIDTH_DP = 108
        const val SIDE_PANEL_WIDTH_DP = 360

        fun forWindow(widthDp: Float, heightDp: Float): ShellLayout {
            val short = heightDp < SHORT_BELOW_DP
            return when {
                widthDp < COMPACT_BELOW_DP -> ShellLayout(
                    windowClass = WindowClass.Compact,
                    navigation = NavigationStyle.BottomBar,
                    navigationWidthDp = 0,
                    playerBar = PlayerBarStyle.Mini,
                    playerBarHeightDp = 66,
                    sidePanelFits = false,
                    sidePanelWidthDp = SIDE_PANEL_WIDTH_DP,
                    pagePaddingDp = 16,
                    readingWidthDp = 720,
                    gridCellMinDp = 148,
                    short = short,
                )
                widthDp < EXPANDED_FROM_DP -> ShellLayout(
                    windowClass = WindowClass.Medium,
                    navigation = NavigationStyle.Rail,
                    navigationWidthDp = RAIL_WIDTH_DP,
                    playerBar = if (short) PlayerBarStyle.Mini else PlayerBarStyle.Full,
                    playerBarHeightDp = if (short) 66 else 88,
                    sidePanelFits = false,
                    sidePanelWidthDp = SIDE_PANEL_WIDTH_DP,
                    pagePaddingDp = 24,
                    readingWidthDp = 760,
                    gridCellMinDp = 164,
                    short = short,
                )
                else -> {
                    val nav = if (short) RAIL_WIDTH_DP else SIDEBAR_WIDTH_DP
                    ShellLayout(
                        windowClass = WindowClass.Expanded,
                        navigation = if (short) NavigationStyle.Rail else NavigationStyle.Sidebar,
                        navigationWidthDp = nav,
                        playerBar = if (short) PlayerBarStyle.Mini else PlayerBarStyle.Full,
                        playerBarHeightDp = if (short) 66 else 88,
                        sidePanelFits = widthDp - nav - SIDE_PANEL_WIDTH_DP >= PAGE_MIN_BESIDE_PANEL_DP,
                        sidePanelWidthDp = SIDE_PANEL_WIDTH_DP,
                        pagePaddingDp = 32,
                        readingWidthDp = 840,
                        gridCellMinDp = 180,
                        short = short,
                    )
                }
            }
        }
    }
}
