package tf.tryptify.selftest

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavController
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import platform.posix.F_OK
import platform.posix.access
import tf.monochrome.android.domain.model.NowPlayingViewMode
import tf.monochrome.android.ui.navigation.Screen
import tf.monochrome.android.ui.navigation.navigateSafe
import tf.monochrome.android.ui.player.PlayerViewModel
import tf.tryptify.android.StoragePaths
import tf.tryptify.di.Graph

/** The app's own ways from screen to screen, handed over by its navigation. Main thread. */
object Screens {
    private var nav: NavController? = null
    private var model: PlayerViewModel? = null
    private var page: String? = null
    private var openPage: (String) -> Unit = {}

    val up: Boolean get() = nav?.currentDestination != null

    /** The player as the screens steer it. */
    internal val player: PlayerViewModel get() = checkNotNull(model) { "the app has no screen yet" }

    /** Each time the navigation is drawn (ios/port/edits, MonochromeNavHost). */
    fun shown(controller: NavController, player: PlayerViewModel, onPage: String?, open: (String) -> Unit) {
        if (!SelfTest.asked) return
        nav = controller
        model = player
        page = onPage
        openPage = open
    }

    /** One of the pages of Home. */
    internal suspend fun openPage(id: String) {
        onMainThread { openPage.invoke(id) }
        until(10, { "still on ${nav?.currentDestination?.route}, page $page" }) {
            nav?.currentDestination?.route == Screen.Home.route && page == id
        }
    }

    /** A screen of its own, from Home. */
    internal suspend fun open(screen: Screen, route: String) {
        home()
        // A tap while a screen is still coming in is not taken: tapped again, as one would.
        until(10, { "still on ${nav?.currentDestination?.route}" }) {
            val nav = nav!!
            if (nav.currentDestination?.route == screen.route) return@until true
            nav.navigateSafe(route)
            delay(200)
            nav.currentDestination?.route == screen.route
        }
    }

    internal suspend fun home() = until(10, { "not back at Home from ${nav?.currentDestination?.route}" }) {
        val nav = nav!!
        nav.currentDestination?.route == Screen.Home.route || nav.popBackStack(Screen.Home.route, inclusive = false)
    }
}

private fun page(id: String) = Check("screen-$id", 45) {
    Screens.openPage(id)
    look(id)
}

private fun screen(name: String, screen: Screen, route: String = screen.route, before: suspend () -> Unit = {}) = Check("screen-$name", 60) {
    before()
    Screens.open(screen, route)
    look(name)
}

private fun playerAs(name: String, mode: NowPlayingViewMode) = screen("player-$name", Screen.NowPlaying) {
    playSomething()
    onMainThread { Screens.player.setNowPlayingViewMode(mode) }
}

/** Settings' tabs in their order (SettingsScreen.kt's settingsTabs). */
private val SETTINGS = listOf(
    "appearance", "fonts", "theme-store", "visual-studio", "audio", "equalizer",
    "library", "downloads", "connections", "radio", "system", "about",
)

internal fun screenChecks(): List<Check> =
    listOf("home", "local", "playlists", "favorites", "downloads", "subsonic", "search", "discover", "radio").map(::page) +
        playerAs("cover", NowPlayingViewMode.COVER_ART) +
        playerAs("lyrics", NowPlayingViewMode.LYRICS) +
        playerAs("queue", NowPlayingViewMode.QUEUE) +
        Check("screen-player-visualizer", 200) {
            playSomething()
            onMainThread { Screens.player.setNowPlayingViewMode(NowPlayingViewMode.VISUALIZER) }
            try {
                Screens.open(Screen.NowPlaying, Screen.NowPlaying.route)
                val engine = Screens.player.visualizerRepository
                // Its frames are counted while it draws, and only then.
                until(120, { "no frames: ${engine.engineStatus.value}" }) { engine.currentFps.value > 0 }
                look("player-visualizer") + ", ${engine.currentFps.value} frames a second"
            } finally {
                onMainThread { Screens.player.setNowPlayingViewMode(NowPlayingViewMode.COVER_ART) }
            }
        } +
        screen("mixer", Screen.Mixer) +
        screen("equalizer", Screen.Equalizer) +
        screen("parametric-eq", Screen.ParametricEq) +
        screen("parametric-eq-edit", Screen.ParametricEqEdit) +
        SETTINGS.mapIndexed { i, name -> screen("settings-$name", Screen.Settings, Screen.Settings.createRoute(i)) } +
        Check("screen-album", 60) {
            val album = checkNotNull(parts.library().getAlbumsOnce().firstOrNull { it.title == "Self-test" }) { "the library has no such album" }
            Screens.open(Screen.LocalAlbumDetail, Screen.LocalAlbumDetail.createRoute(album.id))
            look("album")
        } +
        screen("folder", Screen.FolderBrowser, Screen.FolderBrowser.createRoute("${StoragePaths.PRIMARY}/Music/Self-test")) +
        screen("compressor", Screen.Oxford, Screen.Oxford.createRoute(0)) +
        screen("inflator", Screen.Oxford, Screen.Oxford.createRoute(1)) +
        screen("crossfeed", Screen.Crossfeed) +
        screen("atmos", Screen.AtmosRenderer) +
        screen("lyrics-fx", Screen.LyricsFxStudio) +
        screen("music-links", Screen.MusicLinks) +
        screen("theme-store", Screen.ThemeStore) +
        screen("stats", Screen.Stats, Screen.Stats.createRoute(0)) +
        screen("profile", Screen.Profile) +
        screen("listening-party", Screen.ListeningParty) +
        screen("library-galaxy", Screen.LibraryGalaxy) +
        screen("genre-map", Screen.GenreMap) +
        screen("discover-deck", Screen.DiscoverDeck) +
        screen("car-mode", Screen.CarMode) +
        screen("trypt-mania", Screen.Glyph) +
        Check("view-models", 120) {
            Screens.home()
            val broken = ArrayList<String>()
            // The player's is up, and a second one would play against it.
            val types = Graph.current.viewModelTypes() - PlayerViewModel::class
            for (type in types) {
                SelfTest.at = type.simpleName.orEmpty()
                runCatching {
                    onMainThread {
                        val state = SavedStateHandle(mapOf("playlistId" to "none", "albumId" to 0L, "artistId" to 0L, "name" to "Nobody", "facet" to "genre", "value" to "None", "packId" to "none"))
                        val store = ViewModelStore()
                        store.put("it", checkNotNull(Graph.current.viewModel(type, state)))
                        delay(60)
                        store.clear()
                    }
                }.onFailure { broken += "${type.simpleName}: ${it.orCancel()}" }
            }
            SelfTest.at = ""
            check(broken.isEmpty()) { broken.joinToString("; ") }
            "${types.size} made"
        } +
        Check("quiet", 20) {
            onMainThread { if (Screens.player.ownIsPlaying.value) Screens.player.togglePlayPauseHere() }
            null
        }

/** Lets the screen settle, says it is up, and stays while a picture is taken. Tells the longest the main thread was away. */
private suspend fun look(name: String): String = coroutineScope {
    val done = CompletableDeferred<Unit>()
    val away = async(Dispatchers.Default) {
        var longest = 0L
        while (!done.isCompleted) {
            val asked = TimeSource.Monotonic.markNow()
            withContext(Dispatchers.Main) { }
            longest = maxOf(longest, asked.elapsedNow().inWholeMilliseconds)
            delay(16)
        }
        longest
    }
    delay(1_000)
    Report.line("screen: $name")
    delay(3_000)
    // The one taking pictures leaves a file for each one taken (simulator.sh); on a phone nobody does.
    val taken = StoragePaths.documents + "/selftest-shots"
    if (access(taken, F_OK) == 0) for (i in 0 until 100) {
        if (access("$taken/$name", F_OK) == 0) break
        delay(100)
    }
    done.complete(Unit)
    "main thread away for ${away.await()} ms at most"
}
