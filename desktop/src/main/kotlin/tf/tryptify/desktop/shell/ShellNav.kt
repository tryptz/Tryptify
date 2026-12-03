package tf.tryptify.desktop.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The shell's destinations: the phone's tabs, in the phone's order, and
 * Settings, which on the phone is reached from every page's top bar and here
 * has a place of its own at the foot of the navigation.
 */
enum class Section(val labelKey: String, val icon: String, val primary: Boolean = true) {
    Home("tab_home", "ic_glass_tab_home"),
    Discover("tab_discover", "ic_glass_tab_discover"),
    Radio("tab_radio", "ic_glass_tab_radio"),
    Library("tab_library", "ic_glass_tab_library"),
    Search("tab_search", "ic_glass_tab_search"),
    Settings("settings", "", primary = false),

    /** The song that is playing, with the window to itself: reached from the player bar, not from the navigation. */
    NowPlaying("now_playing", "", primary = false),
    ;

    companion object {
        /** The ones Ctrl+1, Ctrl+2... reach, in that order. */
        val numbered: List<Section> = listOf(Home, Discover, Radio, Library)
    }
}

/**
 * Where the shell is, and where it has been: Back and Forward as a browser
 * has them, because a mouse has those two buttons and Alt+Left is in every
 * Windows user's hands.
 */
class ShellNav(start: Section = Section.Home) {

    var current: Section by mutableStateOf(start)
        private set

    private val backStack = ArrayDeque<Section>()
    private val forwardStack = ArrayDeque<Section>()

    var canGoBack: Boolean by mutableStateOf(false)
        private set
    var canGoForward: Boolean by mutableStateOf(false)
        private set

    /** Going where the shell already is changes nothing, and is not history. */
    fun go(section: Section) {
        if (section == current) return
        backStack.addLast(current)
        if (backStack.size > HISTORY) backStack.removeFirst()
        forwardStack.clear()
        current = section
        publish()
    }

    /** False when there was nowhere to go back to. */
    fun back(): Boolean {
        val to = backStack.removeLastOrNull() ?: return false
        forwardStack.addLast(current)
        current = to
        publish()
        return true
    }

    fun forward(): Boolean {
        val to = forwardStack.removeLastOrNull() ?: return false
        backStack.addLast(current)
        current = to
        publish()
        return true
    }

    private fun publish() {
        canGoBack = backStack.isNotEmpty()
        canGoForward = forwardStack.isNotEmpty()
    }

    private companion object {
        const val HISTORY = 50
    }
}
