package tf.monochrome.android

import tf.monochrome.android.R
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.crossfade
import tf.monochrome.android.data.local.coil.AudioFileCoverFetcher
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tf.monochrome.android.data.auth.SupabaseAuthManager
import tf.monochrome.android.data.device.DeviceRegistry
import tf.monochrome.android.debug.CrashLogger
import tf.monochrome.android.debug.DebugLogCollector
import tf.monochrome.android.performance.DeviceCapabilities
import tf.monochrome.android.performance.PerformanceProfile
import javax.inject.Inject

@HiltAndroidApp
class MonochromeApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {

    companion object {
        /**
         * Resolved performance envelope for this process. Initialized at class-load
         * time (i.e. before `Application.onCreate` and before `Dispatchers.Default`
         * wakes) so the scheduler pool properties below can be set from it.
         *
         * `val` is safe here — Kotlin guarantees eager initialization of top-level
         * and companion-object `val`s with a static initializer (safe publication
         * across threads), and we never reassign after first-boot detection.
         */
        @JvmStatic
        val profile: PerformanceProfile =
            PerformanceProfile.forTier(DeviceCapabilities.detect().first)

        init {
            // Detection must run before Dispatchers.Default wakes up — the Kotlin
            // scheduler reads `kotlinx.coroutines.scheduler.*.pool.size` exactly
            // once on first access. `companion object { init {} }` fires when the
            // Application class is loaded, which precedes onCreate() and any
            // coroutine dispatch.
            // The core size only. The maximum is left at the scheduler's own:
            // it caps every thread the scheduler runs, Dispatchers.IO's too
            // (see PerformanceProfile).
            System.setProperty("kotlinx.coroutines.scheduler.core.pool.size", profile.corePoolSize.toString())
            val snapshot = DeviceCapabilities.detect().second
            Log.i(
                "MonoPerf",
                "tier=${profile.tier} cores=${snapshot.cores} big=${snapshot.bigCores} " +
                    "maxFreq=${snapshot.maxFreqMhz}MHz ram=${snapshot.ramMb}MB " +
                    "pool=${profile.corePoolSize} " +
                    "spectrumFps=${profile.spectrumFps} haze=${profile.allowHazeBlur}"
            )
        }
    }

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var subsonicRepository: tf.monochrome.android.data.subsonic.SubsonicRepository

    @Inject
    lateinit var authManager: SupabaseAuthManager

    @Inject
    lateinit var deviceRegistry: DeviceRegistry

    @Inject
    lateinit var debugLogCollector: DebugLogCollector

    @Inject
    lateinit var crashLogger: CrashLogger

    @Inject
    lateinit var usbExclusiveController: tf.monochrome.android.audio.usb.UsbExclusiveController

    @Inject
    lateinit var systemAudioEqController: tf.monochrome.android.audio.eq.SystemAudioEqController

    @Inject
    lateinit var outputEqSwitcher: tf.monochrome.android.audio.eq.OutputEqSwitcher

    @Inject
    lateinit var crossfeedKeeper: tf.monochrome.android.audio.dsp.crossfeed.CrossfeedKeeper

    @Inject
    lateinit var settingsSyncCoordinator: tf.monochrome.android.data.sync.SettingsSyncCoordinator

    @Inject
    lateinit var libraryRestoreCoordinator: tf.monochrome.android.data.sync.LibraryRestoreCoordinator

    @Inject
    lateinit var artworkStoreMigration: tf.monochrome.android.data.local.tags.ArtworkStoreMigration

    @Inject
    lateinit var playbackStateRepository: tf.monochrome.android.player.PlaybackStateRepository

    // Providers, not `lateinit var`. Every field above is built by Hilt during
    // Application construction, on the startup path, before onCreate returns —
    // twelve singletons and their graphs. These three exist only to be warmed
    // on a background coroutine, so field-injecting them would move their
    // construction cost onto the very path the warm-up is meant to clear. The
    // Provider is resolved inside the launch below instead.
    @Inject
    lateinit var genreGraph: javax.inject.Provider<tf.monochrome.android.data.repository.GenreGraphRepository>

    @Inject
    lateinit var projectMAssets: javax.inject.Provider<tf.monochrome.android.visualizer.ProjectMAssetInstaller>

    @Inject
    lateinit var preferencesProvider: javax.inject.Provider<tf.monochrome.android.data.preferences.PreferencesManager>

    // A Provider for the same reason as the three above: it is started on a
    // background coroutine, so constructing it belongs there too.
    @Inject
    lateinit var libraryWatcher: javax.inject.Provider<tf.monochrome.android.data.local.watcher.LibraryWatcher>

    // Tryptify Stream's pass keeper: a Provider for the same reason, built and
    // started on a background coroutine.
    @Inject
    lateinit var hifiProAccess: javax.inject.Provider<tf.monochrome.android.data.cloud.HifiProAccess>

    @Inject
    lateinit var connectController: tf.monochrome.android.connect.ConnectController

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    /**
     * Single ImageLoader for the whole app. Without this, every Coil call site
     * spins up a default loader and the in-memory + on-disk caches don't survive
     * navigation, so identical artwork gets re-decoded on every screen change.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val p = profile
        return ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, p.coilMemoryPercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(p.coilDiskBytes)
                    .build()
            }
            .crossfade(true)
            .components {
                // Pulls embedded album art straight from audio files when
                // the cached extraction missed (or got evicted), so local
                // and downloaded tracks always show their cover in the
                // player even before MediaScanner / our scanner have
                // populated the artwork cache.
                add(AudioFileCoverFetcher.Factory(this@MonochromeApp))
                // A Subsonic server's covers, which songs carry as
                // subsonic-cover:// references so the sign-in in the real URL
                // never leaves the app (see Subsonic.coverArtRef).
                add(tf.monochrome.android.data.subsonic.SubsonicCoverMapper { subsonicRepository.current.value })
                // A cover whose address carries a sign-in (a music server's)
                // loads over http:// only at home (CleartextPolicy).
                add(
                    coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = {
                        okhttp3.OkHttpClient.Builder()
                            .addNetworkInterceptor { chain ->
                                tf.monochrome.android.data.net.CleartextPolicy.requireForMedia(chain.request().url.toString())
                                chain.proceed(chain.request())
                            }
                            .build()
                    }),
                )
            }
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        // Catch uncaught exceptions and dump the in-memory log + stack trace
        // to Downloads/monotrypt-crash-<timestamp>.log before chaining to the
        // system handler. Installed before anything else so a crash anywhere
        // in onCreate is captured.
        crashLogger.install()
        // A process restarted for playback can already have widgets on the launcher.
        tf.monochrome.android.widget.SpeedWidgetProvider.connect(this)
        // Pre-create the Now Playing channel so the first foreground-service
        // notification from Media3 has a named channel instead of showing up
        // under "default" in Android Settings → App → Notifications. Media3
        // auto-creates the channel lazily otherwise, but with a generic name.
        registerPlaybackNotificationChannel()
        // Start the in-app logcat collector as early as possible so the "View
        // debug log" screen has a buffered history from (almost) app start.
        debugLogCollector.start()
        // Warm up libmonochrome_dsp on a background thread so the linker work
        // (a few-MB dlopen + relocations) doesn't land on the UI thread when
        // Hilt instantiates MixBusProcessor / InflatorEffect / CompressorEffect
        // singletons. Audio processing happens on its own thread later, which
        // will block on this load if the warm-up hasn't completed yet — but in
        // the typical case the linker is done long before the first audio
        // buffer arrives.
        appScope.launch {
            tf.monochrome.android.audio.dsp.DspNativeLoader.ensureLoaded()
        }
        // The rooms server this build ships with, under Settings › Connections
        // (BuiltInServer), for multiplayer and listening parties; and, once,
        // out with the chart server older builds put there (never built in now).
        appScope.launch {
            runCatching { preferencesProvider.get().seedBuiltInServer(BuildConfig.BUILT_IN_ROOMS_SERVER, BuildConfig.RETIRED_CPU_HOST_SHA256) }
            runCatching { preferencesProvider.get().forgetAssistantKey() }
            // The removed Spotify sign-in's tokens, gone from phones that had one.
            runCatching { preferencesProvider.get().clearRetiredSpotifySignIn() }
            // Sign-ins an older build saved as plain text, sealed with the
            // keystore's key (SecretBox); a no-op once they all are.
            runCatching { preferencesProvider.get().sealStoredSecrets() }
        }
        // libusb gets the same off-thread warm-up so the dlopen + libusb_init
        // don't land on the audio thread the first time the user toggles
        // exclusive USB output.
        appScope.launch {
            runCatching { tf.monochrome.android.audio.usb.UsbNativeLoader.ensureLoaded() }
        }
        // Charts are separated on a server now. A stem model the player
        // imported, and the NPU's compiled copy of it, are hundreds of
        // megabytes nothing will read again.
        appScope.launch {
            runCatching {
                java.io.File(filesDir, "stem-models").deleteRecursively()
                java.io.File(filesDir, "stem_npu_cache").deleteRecursively()
                deleteSharedPreferences("stem_accelerators")
            }
        }
        // Wire the Exclusive USB DAC toggle to actual driver lifecycle
        // and start publishing real status to Settings UI. Without this,
        // the toggle is a persisted boolean with no observable effect.
        usbExclusiveController.start()
        // System-wide AutoEQ: when the toggle is on, attach a global output-mix
        // effect that applies the AutoEQ correction to all device audio. No-op
        // (and self-releasing) while the toggle is off or the device rejects it.
        systemAudioEqController.start()
        // Per-device AutoEQ: switch to the preset assigned to an output when it
        // connects, with the app in the background too.
        outputEqSwitcher.start()
        // The Crossfeed page (Off, Crossfeed or Room) read back from the phone,
        // kept as it changes, and the Room's HRTF loaded off the audio thread.
        crossfeedKeeper.start(appScope)
        // Restore auth on app start, then register this device against whichever
        // user is signed in. The collector re-fires on sign-in / sign-out.
        // A sign-in the server ends (signed out everywhere) is ended here too.
        appScope.launch { authManager.watchSession() }
        appScope.launch {
            authManager.initialize()
            authManager.userProfile
                .distinctUntilChanged { a, b -> a?.id == b?.id }
                .collect { user ->
                    if (user != null) deviceRegistry.registerCurrentDevice()
                    else deviceRegistry.clearOnSignOut()
                }
        }
        // Auto-save app settings to the user's Supabase row: pull on sign-in,
        // then push (debounced) whenever an allow-listed setting changes.
        settingsSyncCoordinator.start(appScope)
        // Tryptify Connect: this phone among the listener's devices, connected
        // only while signed in and on screen or playing (ConnectController).
        connectController.start(this)
        // Settings have repaired themselves on sign-in for a while; the library
        // did not, and an account whose playlists were intact in the cloud
        // still showed an empty Playlists tab. Now both do.
        libraryRestoreCoordinator.start(appScope)
        // The queue, track and second the app was last closed on. Paused:
        // nothing resolves or plays until the user presses play.
        playbackStateRepository.start(appScope)
        // Tryptify Stream: while signed in with it, TrypT HiFi's pass is kept fresh
        // and the server is under Connections (HifiProAccess).
        appScope.launch(kotlinx.coroutines.Dispatchers.Default) { hifiProAccess.get().start(appScope) }
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            tf.monochrome.android.audio.tempo.SoundIndex.restore(cacheDir)
        }
        // Covers lived in cacheDir/artwork, which Android empties whenever it
        // likes — and did, and a launch that found them gone answered with a
        // full rescan. That is why the app seemed to reindex itself on every
        // start. This carries an existing install's art into filesDir, once.
        appScope.launch {
            runCatching { artworkStoreMigration.migrateIfNeeded() }
        }
        // The local library follows the files: songs added, deleted or moved
        // show up without a rescan, including those that changed while the app
        // was closed. Quiet, and nothing at all until there is a library.
        appScope.launch {
            libraryWatcher.get().start(appScope)
        }
        // Settings whose features are gone — Google and PocketBase sign-in, AI
        // radio, the API instance cache — are dropped from the store, once.
        appScope.launch {
            runCatching { preferencesProvider.get().retireRemovedKeys() }
        }
        warmFirstUseCaches()
    }

    /**
     * Android asks for memory back. Once the app is out of sight, the Theme
     * Store's decoded pictures go: they are kept on disk, so a store opened
     * again decodes them once more instead of downloading them.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            tf.monochrome.android.data.repository.ThemeStorePictures.clear()
        }
    }

    /**
     * Work that is otherwise paid for by whoever opens a screen first.
     *
     * After the first frame, never before it. A splash held until the caches
     * are warm does not remove the wait, it moves it to every cold start —
     * including the ones that only wanted the pause button — which is why the
     * platform guidance is not to hold a splash for background loading. The
     * splash here stays gated on one boolean.
     *
     * Warmed selectively, not exhaustively. `genre_history.json` (1.9 MB) and
     * `world_radio.json` are bigger than either of these and are deliberately
     * left alone: both are already suspending and cached, and neither is
     * touched until a screen is opened on purpose. Pre-empting those would be
     * battery spent on something the listener may never look at, which is the
     * failure mode of "warm everything" and the reason this is a list rather
     * than a loop.
     *
     * Nothing here is load-bearing. Every one of these paths still works
     * unwarmed, on its caller's thread, exactly as it did before.
     */
    private fun warmFirstUseCaches() {
        // ~280 KB of JSON behind a blocking `by lazy` that the first search
        // resolves — see GenreGraphRepository.warm.
        appScope.launch {
            runCatching { genreGraph.get().warm() }
        }
        // Unzips the whole preset pack and writes a catalog the first time the
        // visualizer opens. Gated on the toggle: doing it for someone who has
        // turned the engine off is pure waste, and it defaults to on, so the
        // people who benefit are not made to ask.
        appScope.launch {
            runCatching {
                if (preferencesProvider.get().visualizerEngineEnabled.first()) {
                    projectMAssets.get().ensureInstalled()
                }
            }
        }
    }

    private fun registerPlaybackNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        // Match Media3's default channel id so our pre-registered channel is
        // the one used by MediaNotification.Provider — no custom provider
        // needed for the one-time name/description customization.
        val channel = NotificationChannel(
            PLAYBACK_CHANNEL_ID,
            tf.monochrome.android.locale.AppLanguage.wrap(this).getString(R.string.notif_playback_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = tf.monochrome.android.locale.AppLanguage.wrap(this@MonochromeApp)
                .getString(R.string.notif_playback_channel_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }
}

private const val PLAYBACK_CHANNEL_ID = "default_channel_id"
