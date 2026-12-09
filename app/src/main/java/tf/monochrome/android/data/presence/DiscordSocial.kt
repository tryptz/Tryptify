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

        @Volatile private var attached = false

        /** Whether this build has the SDK and its library loaded. */
        val available: Boolean by lazy {
            BuildConfig.DISCORD_SOCIAL_SDK && runCatching {
                System.loadLibrary("monochrome_discord")
            }.onFailure { Log.w(TAG, "library did not load", it) }.isSuccess
        }

        /** Whether an activity has been handed to the SDK yet: see [attach]. */
        val isAttached: Boolean get() = attached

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
                attached = true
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
            return Activity(
                details = DiscordPresence.pad(now.title),
                state = now.artist?.takeIf { it.isNotBlank() }?.let(DiscordPresence::pad),
                largeImage = now.artworkAsset?.takeIf { it.startsWith("https://") },
                largeText = now.album?.takeIf { it.isNotBlank() }?.let(DiscordPresence::pad),
                smallImage = if (playing) badgeUrl?.takeIf { it.startsWith("https://") } else null,
                smallText = if (playing) "Playing" else "Paused",
                startMs = start,
                endMs = if (start > 0) start + now.durationMs else 0L,
                buttonLabel = BUTTON_LABEL,
                buttonUrl = BUTTON_URL,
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
