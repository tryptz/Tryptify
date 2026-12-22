package tf.monochrome.android.data.presence

import android.content.Context
import android.util.Log
import tf.monochrome.android.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.data.repository.GenreGraphRepository
import tf.monochrome.android.ui.theme.DynamicColorExtractor
import javax.inject.Inject
import javax.inject.Singleton

/** Publishes the current track exclusively through the installed Discord app. */
@Singleton
class DiscordPresenceManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: PreferencesManager,
    private val genreGraph: GenreGraphRepository,
    private val social: DiscordSocial,
    private val albumArtFinder: tf.monochrome.android.data.local.art.AlbumArtFinder,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Public covers for songs whose cover is only on the phone (Discord app way). */
    private val publicCovers = PublicCovers(albumArtFinder::publicCoverUrl)
    private var lastSent: DiscordPresence.NowPlaying? = null

    private val _status = MutableStateFlow(Status.OFF)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    enum class Status { OFF, CONNECTING, CONNECTED, FAILED }

    // Keep only the latest song while Discord is answering. A new settings
    // revision also travels with the song, so a queued reset cannot be lost.
    private data class Request(
        val revision: Long,
        val song: DiscordPresence.NowPlaying? = null,
        val grace: Boolean = false,
    )
    private val commands = Channel<Request>(Channel.CONFLATED)
    private val revision = java.util.concurrent.atomic.AtomicLong()

    init {
        scope.launch {
            var applied = 0L
            for (event in commands) {
                try {
                    // During a track change the queue can briefly be empty. Do
                    // not tear down the client unless it stays empty.
                    var request = event
                    while (request.grace) {
                        request = withTimeoutOrNull(HIDE_GRACE_MS) { commands.receive() }
                            ?: Request(request.revision)
                    }
                    if (request.revision != applied) {
                        stop()
                        applied = request.revision
                    }
                    val song = request.song
                    if (song != null) show(song, applied) else stop()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not update presence", e)
                    lastSent = null
                    _status.value = Status.FAILED
                    _errorMessage.value = e.message
                }
            }
        }
    }

    fun resetConnection() {
        commands.trySend(Request(revision.incrementAndGet()))
    }

    fun update(now: DiscordPresence.NowPlaying) {
        commands.trySend(Request(revision.get(), now))
    }

    fun clear() {
        commands.trySend(Request(revision.get(), grace = true))
    }

    fun shutdown() = resetConnection()

    private suspend fun show(now: DiscordPresence.NowPlaying, expectedRevision: Long) {
        if (!BuildConfig.DISCORD_SOCIAL_SDK || !preferences.discordPresenceEnabled.first()) return
        if (lastSent?.sameAs(now) == true) return
        val appId = DiscordSocial.applicationIdOf(
            preferences.discordApplicationId.first(),
            BuildConfig.DISCORD_APPLICATION_ID,
        )
        if (appId == null) {
            _status.value = Status.FAILED
            _errorMessage.value =
                "The Discord app needs this app's Application ID: add it under Application ID."
            return
        }
        if (!DiscordSocial.isAttached) {
            _status.value = Status.FAILED
            _errorMessage.value =
                "Open Tryptify's window once: the Discord app is reached through it."
            return
        }
        if (_status.value != Status.CONNECTED) _status.value = Status.CONNECTING
        // A file on the phone (or a music server's song) has its cover only
        // on the phone, and Discord shows only a public picture: the same
        // song's cover is looked up online, as "Find album art" looks one up.
        val shown = if (DiscordSocial.needsPublicCover(now.artworkAsset)) {
            now.copy(artworkAsset = publicCovers.coverFor(now.title, now.artist, now.durationMs))
        } else {
            now
        }
        val activity = DiscordSocial.activityFor(shown, badgeFor(now), System.currentTimeMillis())
        if (expectedRevision != revision.get()) return
        when (val answer = social.show(appId, activity)) {
            "ok" -> {
                lastSent = now
                _status.value = Status.CONNECTED
                _errorMessage.value = null
            }
            null -> {
                lastSent = null
                _status.value = Status.FAILED
                _errorMessage.value =
                    "The Discord app has not answered. Is it installed and signed in?"
            }
            else -> {
                Log.w(TAG, "Discord app refused the presence: $answer")
                lastSent = null
                _status.value = Status.FAILED
                _errorMessage.value = "The Discord app said: $answer"
            }
        }
    }

    private suspend fun stop() {
        if (DiscordSocial.available) social.stop()
        lastSent = null
        _status.value = Status.OFF
        _errorMessage.value = null
    }

    fun clearError() {
        _errorMessage.value = null
        if (_status.value == Status.FAILED) _status.value = Status.OFF
    }

    /** The genre and its ancestors, nearest first. */
    private fun lineageOf(genreId: String?): List<String> {
        val graph = genreGraph.graph
        return buildList {
            var node = genreId?.let { graph[it] }
            var guard = 0
            while (node != null && guard++ < LINEAGE_DEPTH) {
                add(node.id)
                node = node.parents.firstOrNull()?.let { graph[it] }
            }
        }
    }

    /**
     * The animated spectrum for this track, as a URL, or null for none.
     *
     * The rhythm comes from the genre and its ancestors in the graph; the
     * colour from the cover's own palette, which the player already extracts
     * for its theming — so this costs one cached palette read, not a render.
     */
    private suspend fun badgeFor(now: DiscordPresence.NowPlaying): String? {
        if (!preferences.discordPresenceAnimated.first()) return null
        val lineage = lineageOf(now.genreId)
        // No early return for an empty lineage or a colourless cover: both fall
        // back inside PresenceBadge, so every track gets a spectrum rather than
        // the card gaining and losing a graphic depending on how much the app
        // happens to know about what is playing.
        val palette = DynamicColorExtractor.extract(context, now.artworkUrl)
        val colour = palette?.vibrant ?: palette?.dominant
        val rgb = colour?.let {
            val argb = it.value.toULong() shr 32
            Triple(
                ((argb shr 16) and 0xFFu).toInt(),
                ((argb shr 8) and 0xFFu).toInt(),
                (argb and 0xFFu).toInt(),
            )
        }
        return PresenceBadge.url(lineage, rgb)
    }

    private companion object {
        const val TAG = "DiscordPresence"
        const val LINEAGE_DEPTH = 12
        const val HIDE_GRACE_MS = 15_000L
    }
}
