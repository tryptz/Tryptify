package tf.monochrome.android.data.presence

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tf.monochrome.android.BuildConfig
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The presence through the Discord app on this phone, with Discord's own Social
 * SDK: no user token, and the activity is Discord's to show, not a client
 * pretending to be Discord's.
 *
 * Only in a build that has the SDK ([BuildConfig.DISCORD_SOCIAL_SDK]; it is
 * Discord's and not in the repository). It needs the Discord app installed and
 * signed in, and the application id the listener saved under Discord settings.
 *
 * Every call into the SDK runs on one thread of its own, and so do its answers:
 * they come out of `RunCallbacks`, which [tick] calls a few times a second while
 * a client exists.
 */
@Singleton
class DiscordSocial @Inject constructor() {

    /** What one presence says, in the SDK's terms. Built by [activityFor]. */
    data class Activity(
        val details: String,
        val state: String?,
        val largeImage: String?,
        val largeText: String?,
        val smallImage: String?,
        val smallText: String?,
        /** 0 for none: no bar. Milliseconds since the epoch otherwise. */
        val startMs: Long,
        val endMs: Long,
        val buttonLabel: String?,
        val buttonUrl: String?,
    )

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "discord-sdk") }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private var ticker: Job? = null
    private var startedFor = 0L

    /**
     * Show [activity]. Returns what Discord answered, "ok" or its error, or
     * null when it has not answered within a few seconds (the Discord app may
     * still be starting).
     */
    suspend fun show(applicationId: Long, activity: Activity): String? = withContext(thread) {
        if (!start(applicationId)) return@withContext "The Discord SDK did not load"
        DiscordSocialNative.nativeUpdate(
            TYPE_LISTENING, STATUS_DISPLAY_STATE,
            activity.details, activity.state,
            activity.largeImage, activity.largeText,
            activity.smallImage, activity.smallText,
            activity.startMs, activity.endMs,
            activity.buttonLabel, activity.buttonUrl,
        )
        // The answer comes through RunCallbacks; wait for it here, on the same
        // thread, so the caller can say what happened. nativeUpdate cleared
        // the last one.
        repeat(ANSWER_WAIT_STEPS) {
            DiscordSocialNative.nativeTick()
            DiscordSocialNative.nativeLastResult()?.let { return@withContext it }
            delay(TICK_MS)
        }
        null
    }

    /** Take the presence off the profile, and let the client go. */
    suspend fun stop() = withContext(thread) {
        ticker?.cancel()
        ticker = null
        if (startedFor != 0L) {
            runCatching { DiscordSocialNative.nativeStop() }
                .onFailure { Log.w(TAG, "stop failed", it) }
        }
        startedFor = 0L
    }

    private fun start(applicationId: Long): Boolean {
        if (!available) return false
        if (startedFor == applicationId) return true
        val ok = runCatching { DiscordSocialNative.nativeStart(applicationId) }
            .onFailure { Log.w(TAG, "start failed", it) }
            .getOrDefault(false)
        if (!ok) return false
        startedFor = applicationId
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                DiscordSocialNative.nativeTick()
                delay(TICK_MS)
            }
        }
        return true
    }

    companion object {
        private const val TAG = "DiscordSocial"
        private const val TICK_MS = 200L
        private const val ANSWER_WAIT_STEPS = 25

        /** discordpp::ActivityTypes::Listening. */
        const val TYPE_LISTENING = 2
        /** discordpp::StatusDisplayTypes::State: the member list shows the artist. */
        const val STATUS_DISPLAY_STATE = 1

        const val BUTTON_LABEL = "Get Tryptify"
        const val BUTTON_URL = "https://tryptify.com"

        /** The button on a song that has a link: opens it in the app or on the site. */
        const val SONG_BUTTON_LABEL = "Play on Tryptify"

        /** Discord refuses a button whose address is longer than this. */
        const val BUTTON_URL_MAX = 512

        /**
         * The song's link as a button can take it. The title and artist in
         * its query are only a courtesy (the path alone finds the song), and
         * a long title in Chinese or Japanese is nine characters a letter
         * once encoded: past Discord's limit the query is dropped, so the
         * whole presence is not refused for it.
         */
        fun buttonUrlOf(songUrl: String?): String? {
            val url = songUrl?.takeIf { it.startsWith("https://") } ?: return null
            if (url.length <= BUTTON_URL_MAX) return url
            return url.substringBefore('?').takeIf { it.length <= BUTTON_URL_MAX }
        }

        private val attached = kotlinx.coroutines.flow.MutableStateFlow(false)
        internal val attachment: kotlinx.coroutines.flow.StateFlow<Boolean> = attached

        /** Whether this build has the SDK and its library loaded. */
        val available: Boolean by lazy {
            BuildConfig.DISCORD_SOCIAL_SDK && runCatching {
                System.loadLibrary("monochrome_discord")
            }.onFailure { Log.w(TAG, "library did not load", it) }.isSuccess
        }

        /** Whether an activity has been handed to the SDK yet: see [attach]. */
        val isAttached: Boolean get() = attached.value

        /**
         * Whether a song's cover has to be looked up online for Discord: it
         * shows only a picture at a public https address, and a file on the
         * phone has its cover at a path, a music server's at a
         * subsonic-cover reference, and some songs have none.
         */
        fun needsPublicCover(artworkAsset: String?): Boolean =
            artworkAsset?.startsWith("https://") != true

        /**
         * The Application ID to use: the listener's own when they typed one,
         * else the one built in. Null when neither is a number.
         */
        fun applicationIdOf(stored: String, builtIn: String): Long? =
            stored.trim().ifEmpty { builtIn.trim() }
                .takeIf { value -> value.all { it in '0'..'9' } }
                ?.toLongOrNull()?.takeIf { it > 0L }

        /**
         * Hand the SDK the app's activity. It binds to the Discord app through
         * it (`DiscordSocialSdkInit.setEngineActivity`), so nothing can be shown
         * before the app's window has been created once. Called from
         * MainActivity; by reflection, so a build without the SDK compiles.
         */
        fun attach(activity: android.app.Activity) {
            if (!BuildConfig.DISCORD_SOCIAL_SDK) return
            runCatching {
                Class.forName("com.discord.socialsdk.DiscordSocialSdkInit")
                    .getMethod("setEngineActivity", android.app.Activity::class.java)
                    .invoke(null, activity)
                attached.value = true
            }.onFailure { Log.w(TAG, "could not hand the activity to the SDK", it) }
        }

        /**
         * The presence for [now]. Pure, for the tests.
         *
         * The SDK takes a picture as a plain https address, so the cover goes
         * as it is; a file's own cover (`content://`) has no address Discord
         * can fetch, and is left out. The badge rides the small slot as on the
         * gateway, and is dropped while paused, with no bar either.
         */
        fun activityFor(
            now: DiscordPresence.NowPlaying,
            badgeUrl: String?,
            clockMs: Long,
        ): Activity {
            val playing = !now.paused
            val start = if (playing && now.durationMs > 0) clockMs - now.positionMs else 0L
            val song = buttonUrlOf(now.songUrl)
            return Activity(
                details = DiscordPresence.pad(now.title),
                state = now.artist?.takeIf { it.isNotBlank() }?.let(DiscordPresence::pad),
                largeImage = now.artworkAsset?.takeIf { it.startsWith("https://") },
                largeText = now.album?.takeIf { it.isNotBlank() }?.let(DiscordPresence::pad),
                smallImage = if (playing) badgeUrl?.takeIf { it.startsWith("https://") } else null,
                smallText = if (playing) "Playing" else "Paused",
                startMs = start,
                endMs = if (start > 0) start + now.durationMs else 0L,
                buttonLabel = if (song != null) SONG_BUTTON_LABEL else BUTTON_LABEL,
                buttonUrl = song ?: BUTTON_URL,
            )
        }
    }
}

/** The JNI side, `cpp/discord/discord_social_jni.cpp`. Call only on [DiscordSocial]'s thread. */
internal object DiscordSocialNative {
    @JvmStatic external fun nativeStart(applicationId: Long): Boolean
    @JvmStatic external fun nativeUpdate(
        type: Int, statusDisplay: Int,
        details: String?, state: String?,
        largeImage: String?, largeText: String?,
        smallImage: String?, smallText: String?,
        startMs: Long, endMs: Long,
        buttonLabel: String?, buttonUrl: String?,
    )
    @JvmStatic external fun nativeTick()
    @JvmStatic external fun nativeLastResult(): String?
    @JvmStatic external fun nativeStop()
}
