package tf.monochrome.android.ui.settings

import tf.monochrome.android.R
import tf.monochrome.android.ui.components.UiText
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import tf.monochrome.android.ui.navigation.APP_PAGE_TITLES
import tf.monochrome.android.ui.navigation.DEFAULT_PAGE_ORDER
import tf.monochrome.android.ui.navigation.canTogglePageVisibility
import tf.monochrome.android.ui.navigation.resolvePageOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tf.monochrome.android.audio.eq.SpectrumAnalyzerTap
import tf.monochrome.android.data.auth.AuthRepository
import tf.monochrome.android.data.api.ApiService
import tf.monochrome.android.data.api.ServiceQuality
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.data.auth.SupabaseAuthManager
import tf.monochrome.android.data.sync.BackupManager
import tf.monochrome.android.data.sync.SupabaseSyncRepository
import tf.monochrome.android.domain.model.AudioQuality
import tf.monochrome.android.domain.model.NowPlayingViewMode
import tf.monochrome.android.domain.model.VisualizerEngineStatus
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.visualizer.PresetRotationMode
import tf.monochrome.android.visualizer.ProjectMEngineRepository
import java.io.File
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferences: PreferencesManager,
    replayGainNow: tf.monochrome.android.audio.replaygain.ReplayGainNow,
    private val replayGainProcessor: tf.monochrome.android.audio.replaygain.ReplayGainProcessor,
    private val apiServerProber: tf.monochrome.android.data.api.ApiServerProber,
    private val serverAccess: tf.monochrome.android.data.api.ApiServerAccess,
    private val authRepository: AuthRepository,
    private val backupManager: BackupManager,
    private val projectMEngineRepository: ProjectMEngineRepository,
    private val supabaseSyncRepository: SupabaseSyncRepository,
    private val supabaseAuthManager: SupabaseAuthManager,
    private val lastFmAuthManager: tf.monochrome.android.data.auth.LastFmAuthManager,
    private val discordPresence: tf.monochrome.android.data.presence.DiscordPresenceManager,
    private val spectrumAnalyzerTap: SpectrumAnalyzerTap,
    private val channelDetectorProcessor: tf.monochrome.android.audio.dsp.ChannelDetectorProcessor,
    private val usbExclusiveController: tf.monochrome.android.audio.usb.UsbExclusiveController,
    private val shizukuPeq: tf.monochrome.android.audio.eq.shizuku.ShizukuPeqController,
    private val scanCoordinator: tf.monochrome.android.data.local.scanner.ScanCoordinator,
    private val downloadDao: tf.monochrome.android.data.db.dao.DownloadDao,
    private val updateChecker: tf.monochrome.android.data.update.UpdateChecker,
    private val crashLogger: tf.monochrome.android.debug.CrashLogger,
    private val logReport: tf.monochrome.android.debug.LogReport,
    private val glyphPacks: tf.monochrome.android.glyph.pack.GlyphPackLibrary,
    @ApplicationContext private val appContext: Context
) : ViewModel(), CrtEffectPrefs {

    /** Whether crashes are written to Downloads; see [tf.monochrome.android.debug.CrashLogger]. */
    val saveCrashReports: StateFlow<Boolean> = crashLogger.saveReports

    fun setSaveCrashReports(enabled: Boolean) {
        crashLogger.setSaveReports(enabled)
    }

    /** How sending the log to the developer is going; see [tf.monochrome.android.debug.LogReport]. */
    val logReportState: StateFlow<tf.monochrome.android.debug.LogReport.State> = logReport.state

    fun canSendLogReport(): Boolean = logReport.signedIn()

    fun sendLogReport(note: String) = logReport.send(note)

    /** True while any library scan is running — lets Settings disable the
     *  "Rescan Library Now" button and show progress. */
    val isScanning: StateFlow<Boolean> = scanCoordinator.isScanning

    /** One-shot user-facing messages (import success/failure, etc.) that the
     *  Settings screen shows as a toast. */
    private val _messages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiText> = _messages.asSharedFlow()

    /** Honest live status of the libusb exclusive-output path. */
    val usbExclusiveStatus: StateFlow<tf.monochrome.android.audio.usb.UsbExclusiveController.Status> =
        usbExclusiveController.status

    /** Negotiated stream parameters when bypass is live. Settings UI
     *  renders "192 kHz · 24-bit · UAC2 HS · async feedback ✓" from this. */
    val usbBypassDiagnostics: StateFlow<tf.monochrome.android.audio.usb.BypassDiagnostics?> =
        usbExclusiveController.diagnostics

    /** Categorised reason the bypass failed, when it did. The UI shows
     *  [tf.monochrome.android.audio.usb.StartFailure.actionableMessage]
     *  in the Error subtitle. */
    val usbBypassFailure: StateFlow<tf.monochrome.android.audio.usb.StartFailure?> =
        usbExclusiveController.lastStartError

    /** The channel widths of the DAC's playback formats, lowest first. */
    val usbDacChannelCounts: StateFlow<List<Int>> = usbExclusiveController.channelCounts

    /** What rates the DAC actually supports, per its GET_RANGE table. */
    val usbBypassSupportedRates: StateFlow<List<tf.monochrome.android.audio.usb.ClockRateRange>> =
        usbExclusiveController.supportedRates

    /** Which DAC is plugged in — name, VID:PID, USB version — as read from
     *  its descriptors. Null while no device is owned. */
    val usbDacInfo: StateFlow<tf.monochrome.android.audio.usb.DacInfo?> =
        usbExclusiveController.dacInfo

    /** Shared live FFT bins from the audio pipeline — same source the NowPlaying overlay uses. */
    val spectrumBins: StateFlow<FloatArray> = spectrumAnalyzerTap.spectrumBins
    /** The 3D spectrogram's own feed; read its value in the preview's frame loop. */
    val spectrogramBins: StateFlow<FloatArray> = spectrumAnalyzerTap.spectrogramBins

    /** The same analyzer's spectra as they are made: what the 3D spectrogram's preview draws live sound from. */
    val spectrogramFeed: tf.monochrome.android.audio.eq.SpectrogramFeed get() = spectrumAnalyzerTap.spectrogramFeed

    /**
     * Reference-counted subscription to the FFT analysis coroutine. The preview
     * keeps running as long as any on-screen caller holds a stake, so opening
     * Settings over another screen that also uses the analyzer doesn't make
     * either preview flicker off when the first one disposes.
     */
    val waveCandy: StateFlow<tf.monochrome.android.domain.model.WaveCandySettings> = preferences.waveCandy
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.domain.model.WaveCandySettings.DEFAULT)
    fun setWaveCandy(settings: tf.monochrome.android.domain.model.WaveCandySettings) {
        viewModelScope.launch { preferences.setWaveCandy(settings) }
    }
    val spectrumWaterfall: StateFlow<tf.monochrome.android.domain.model.SpectrumWaterfallSettings> = preferences.spectrumWaterfall
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.domain.model.SpectrumWaterfallSettings.DEFAULT)
    fun setSpectrumWaterfall(settings: tf.monochrome.android.domain.model.SpectrumWaterfallSettings) {
        viewModelScope.launch { preferences.setSpectrumWaterfall(settings) }
    }
    val spectrogram3d: StateFlow<tf.monochrome.android.domain.model.Spectrogram3DSettings> = preferences.spectrogram3d
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.domain.model.Spectrogram3DSettings.DEFAULT)
    fun setSpectrogram3d(settings: tf.monochrome.android.domain.model.Spectrogram3DSettings) {
        viewModelScope.launch { preferences.setSpectrogram3d(settings) }
    }
    fun acquireSpectrum() = spectrumAnalyzerTap.acquire()
    fun releaseSpectrum() = spectrumAnalyzerTap.release()

    /** Live detected input format + per-channel peaks from the head of the chain. */
    val channelDetectorState: StateFlow<tf.monochrome.android.audio.dsp.ChannelDetectorProcessor.ChannelState?> =
        channelDetectorProcessor.state

    /** Reference-counted like the spectrum tap: metering runs only while shown. */
    fun acquireChannelDetector() = channelDetectorProcessor.acquire()
    fun releaseChannelDetector() = channelDetectorProcessor.release()

    // --- Appearance ---
    val theme: StateFlow<String> = preferences.theme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "monochrome_dark")
    val dynamicColors: StateFlow<Boolean> = preferences.dynamicColors
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val dynamicColorMenus: StateFlow<Boolean> = preferences.dynamicColorMenus
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val dynamicColorKeepBackground: StateFlow<Boolean> = preferences.dynamicColorKeepBackground
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    override val appTvShader: StateFlow<tf.monochrome.android.glyph.engine.GlyphTvShader> = preferences.appTvShader
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.glyph.engine.GlyphTvShader.OFF)

    override val appTvOnLyrics: StateFlow<Boolean> = preferences.appTvOnLyrics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    override fun setAppTvOnLyrics(lyrics: Boolean) {
        viewModelScope.launch { preferences.setAppTvOnLyrics(lyrics) }
    }

    override val appTvTuning: StateFlow<tf.monochrome.android.glyph.engine.GlyphTvTuning> = preferences.appTvTuning
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.glyph.engine.GlyphTvTuning())
    val colorTransitionMs: StateFlow<Int> = preferences.colorTransitionMs
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            tf.monochrome.android.ui.theme.ColorBlend.DEFAULT_MS,
        )
    val fontScale: StateFlow<Float> = preferences.fontScale
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1.0f)
    val fontScaleFollowSystem: StateFlow<Boolean> = preferences.fontScaleFollowSystem
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val customFontUri: StateFlow<String?> = preferences.customFontUri
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    // Lives inside the Lyrics FX blob (a personal field presets never touch)
    // but is surfaced in Appearance under Dynamic Colors — it's an album-art
    // glow, not a Studio material knob.
    val glowBehindArt: StateFlow<Boolean> = preferences.lyricsFx
        .map { it.glowBehindArt }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    // Read through the effective values, so an unpinned slider opens on the
    // lyric glow it follows rather than a default the user never chose.
    // Writing either pins it (see LyricsFxSettings.artGlowRadiusDp).
    val artGlowRadius: StateFlow<Int> = preferences.lyricsFx
        .map { it.effectiveArtGlowRadiusDp.toInt() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 44)
    val artGlowBrightnessPct: StateFlow<Int> = preferences.lyricsFx
        .map { (it.effectiveArtGlowBrightness * 100).toInt() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 22)

    // --- Interface ---
    val gaplessPlayback: StateFlow<Boolean> = preferences.gaplessPlayback
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val continueIntoNextList: StateFlow<Boolean> = preferences.continueIntoNextList
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val showExplicitBadges: StateFlow<Boolean> = preferences.showExplicitBadges
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val rowBadges: StateFlow<tf.monochrome.android.data.preferences.RowBadges> = preferences.rowBadges
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.data.preferences.RowBadges())

    // --- Scrobbling ---
    val lastFmEnabled: StateFlow<Boolean> = preferences.lastFmEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val lastFmUsername: StateFlow<String?> = preferences.lastFmUsername
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val listenBrainzEnabled: StateFlow<Boolean> = preferences.listenBrainzEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val listenBrainzToken: StateFlow<String?> = preferences.listenBrainzToken
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    /** The listener's own credentials — what scrobbling signs with, and what the field shows. */
    val lastFmApiKey: StateFlow<String> = preferences.lastFmApiKey
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val lastFmApiSecret: StateFlow<String> = preferences.lastFmApiSecret
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val lastFmConnecting: StateFlow<Boolean> = lastFmAuthManager.isConnecting
    val lastFmAuthError: StateFlow<String?> = lastFmAuthManager.errorMessage

    /** The address to paste into the Last.fm application's Callback URL field. */
    val lastFmCallbackUrl: String get() = lastFmAuthManager.callbackUrl

    // --- Discord presence ---
    val discordPresenceEnabled: StateFlow<Boolean> = preferences.discordPresenceEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val discordToken: StateFlow<String> = preferences.discordToken
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val discordApplicationId: StateFlow<String> = preferences.discordApplicationId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val discordStatus: StateFlow<tf.monochrome.android.data.presence.DiscordPresenceManager.Status> =
        discordPresence.status
    val discordError: StateFlow<String?> = discordPresence.errorMessage

    fun setDiscordCredentials(token: String, applicationId: String) {
        viewModelScope.launch {
            preferences.setDiscordCredentials(token, applicationId)
            // New credentials are the answer to a refused connection, so they
            // clear the refusal — otherwise the manager keeps refusing to
            // retry a token that has just been replaced.
            discordPresence.clearError()
            // Checked here rather than at the next track change, so a bad
            // token is answered while the person who typed it is still
            // looking at the screen.
            if (token.isNotBlank()) discordPresence.verifyToken(token)
        }
    }

    val discordUsername: StateFlow<String?> = discordPresence.username

    fun setDiscordPresenceEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setDiscordPresenceEnabled(enabled) }
    }

    /** Whether this build has Discord's SDK, for the "through the Discord app" switch. */
    val discordSocialAvailable: Boolean get() = tf.monochrome.android.data.presence.DiscordSocial.available

    val discordViaApp: StateFlow<Boolean> = preferences.discordViaApp
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    /** The Application ID built into this build, or blank. */
    val discordBuiltInApplicationId: String get() = tf.monochrome.android.BuildConfig.DISCORD_APPLICATION_ID

    fun setDiscordApplicationId(applicationId: String) {
        viewModelScope.launch { preferences.setDiscordApplicationId(applicationId) }
    }

    fun setDiscordViaApp(enabled: Boolean) {
        viewModelScope.launch { preferences.setDiscordViaApp(enabled) }
    }

    val discordPresenceAnimated: StateFlow<Boolean> = preferences.discordPresenceAnimated
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setDiscordPresenceAnimated(enabled: Boolean) {
        viewModelScope.launch { preferences.setDiscordPresenceAnimated(enabled) }
    }

    val discordUploadChannel: StateFlow<String> = preferences.discordUploadChannel
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    fun setDiscordUploadChannel(id: String) {
        viewModelScope.launch { preferences.setDiscordUploadChannel(id) }
    }

    fun clearDiscordCredentials() {
        viewModelScope.launch { preferences.clearDiscordCredentials() }
    }

    fun clearDiscordError() = discordPresence.clearError()

    /** Whether charts have a key at all — usually the bundled one, so usually true. */
    val chartsKeyAvailable: StateFlow<Boolean> = preferences.lastFmChartsApiKey
        .map { it.isNotBlank() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setLastFmApiCredentials(apiKey: String, apiSecret: String) {
        viewModelScope.launch { preferences.setLastFmApiCredentials(apiKey, apiSecret) }
    }

    // --- Audio ---
    /**
     * Every service's quality, per setting (Wi-Fi, cellular, download). Each
     * service streams and downloads in its own terms; see ServiceQuality.
     */
    val qualities: StateFlow<Map<Pair<ApiService, ServiceQuality.Setting>, AudioQuality>> =
        combine(
            ServiceQuality.services.flatMap { service ->
                ServiceQuality.Setting.entries.map { setting ->
                    preferences.quality(service, setting).map { (service to setting) to it }
                }
            }
        ) { it.toMap() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())
    val normalizationEnabled: StateFlow<Boolean> = preferences.normalizationEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val systemWideAutoEqEnabled: StateFlow<Boolean> = preferences.systemWideAutoEqEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val dspBlockSize: StateFlow<Int> = preferences.dspBlockSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1024)
    val dspBlockSizes: List<Int> = tf.monochrome.android.data.preferences.PreferencesManager.DSP_BLOCK_SIZES

    val usbExclusiveBitPerfectEnabled: StateFlow<Boolean> = preferences.usbExclusiveBitPerfectEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val hiResHalOutputEnabled: StateFlow<Boolean> = preferences.hiResHalOutputEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    fun setHiResHalOutputEnabled(enabled: Boolean) { viewModelScope.launch {
        preferences.setHiResHalOutputEnabled(enabled)
    } }
    val ignoreAudioFocus: StateFlow<Boolean> = preferences.ignoreAudioFocus
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    fun setIgnoreAudioFocus(enabled: Boolean) { viewModelScope.launch {
        preferences.setIgnoreAudioFocus(enabled)
    } }
    val multichannelDownmixEnabled: StateFlow<Boolean> = preferences.multichannelDownmixEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val crossfadeDuration: StateFlow<Int> = preferences.crossfadeDuration
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val replayGain: StateFlow<tf.monochrome.android.audio.replaygain.ReplayGainSettings> = preferences.replayGainSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.audio.replaygain.ReplayGainSettings())

    // --- Audio speed ---
    val playbackSpeed: StateFlow<Float> = preferences.playbackSpeed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1.0f)
    val preservePitch: StateFlow<Boolean> = preferences.preservePitch
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    // --- Downloads ---
    val downloadLyrics: StateFlow<Boolean> = preferences.downloadLyrics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val downloadFolderUri: StateFlow<String?> = preferences.downloadFolderUri
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // --- Parity features ---
    val visualizerSensitivity: StateFlow<Int> = preferences.visualizerSensitivity
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 50)
    val visualizerBrightness: StateFlow<Int> = preferences.visualizerBrightness
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 80)
    val romajiLyrics: StateFlow<Boolean> = preferences.romajiLyrics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val lyricsWordProvider: StateFlow<tf.monochrome.android.data.preferences.LyricsWordProvider> =
        preferences.lyricsWordProvider.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            tf.monochrome.android.data.preferences.LyricsWordProvider.BOTH
        )
    val lyrics3dRotation: StateFlow<Float> = preferences.lyrics3dRotation
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 12f)
    val lyrics3dWaveSpeed: StateFlow<Float> = preferences.lyrics3dWaveSpeed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1f)
    val lyrics3dShadowDepth: StateFlow<Float> = preferences.lyrics3dShadowDepth
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.7f)
    val lyricsBassReact: StateFlow<Float> = preferences.lyricsBassReact
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.8f)
    val playerDynamicColor: StateFlow<Boolean> = preferences.playerDynamicColor
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val playerBlurredBackground: StateFlow<Boolean> = preferences.playerBlurredBackground
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val miniPlayerHideWithTabs: StateFlow<Boolean> = preferences.miniPlayerHideWithTabs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val immersiveFullScreen: StateFlow<Boolean> = preferences.immersiveFullScreen
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val lowPerformanceMode: StateFlow<Boolean> = preferences.lowPerformanceMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val disableAnimations: StateFlow<Boolean> = preferences.disableAnimations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val legacyPlayer: StateFlow<Boolean> = preferences.legacyPlayer
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val disableLiquidGlass: StateFlow<Boolean> = preferences.disableLiquidGlass
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val renderQuality: StateFlow<tf.monochrome.android.performance.RenderQuality> = preferences.renderQuality
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.performance.RenderQuality.HIGH)
    val frameRateLimit: StateFlow<Int> = preferences.frameRateLimit
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.performance.FrameRateLimit.MAX)
    val showFpsCounter: StateFlow<Boolean> = preferences.showFpsCounter
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val smallFrostBackdrop: StateFlow<Boolean> = preferences.smallFrostBackdrop
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val nowPlayingViewMode: StateFlow<NowPlayingViewMode> = preferences.nowPlayingViewMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NowPlayingViewMode.COVER_ART)
    val visualizerEngineEnabled: StateFlow<Boolean> = preferences.visualizerEngineEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val visualizerPresetRotationMode: StateFlow<PresetRotationMode> =
        preferences.visualizerPresetRotationMode
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PresetRotationMode.Default)
    val visualizerPresetId: StateFlow<String?> = preferences.visualizerPresetId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val visualizerRotationSeconds: StateFlow<Int> = preferences.visualizerRotationSeconds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 20)
    val visualizerTextureSize: StateFlow<Int> = preferences.visualizerTextureSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1024)
    val visualizerMeshX: StateFlow<Int> = preferences.visualizerMeshX
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 32)
    val visualizerMeshY: StateFlow<Int> = preferences.visualizerMeshY
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 24)
    val visualizerAudioDelayMs: StateFlow<Int> = preferences.visualizerAudioDelayMs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val visualizerTargetFps: StateFlow<Int> = preferences.visualizerTargetFps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 60)
    val visualizerVsyncEnabled: StateFlow<Boolean> = preferences.visualizerVsyncEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val visualizerShowFps: StateFlow<Boolean> = preferences.visualizerShowFps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val visualizerFullscreen: StateFlow<Boolean> = preferences.visualizerFullscreen
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val visualizerTouchWaveform: StateFlow<Boolean> = preferences.visualizerTouchWaveform
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    // --- Spectrum analyzer ---
    val spectrumAnalyzerEnabled: StateFlow<Boolean> = preferences.spectrumAnalyzerEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val spectrumShowOnNowPlaying: StateFlow<Boolean> = preferences.spectrumShowOnNowPlaying
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val spectrumFftSize: StateFlow<Int> = preferences.spectrumFftSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 8192)

    val visualizerEngineStatus: StateFlow<VisualizerEngineStatus> = projectMEngineRepository.engineStatus
    val visualizerPresets: StateFlow<List<VisualizerPreset>> = projectMEngineRepository.presets
    /** The preset browser's hearts, shared with the player's browser. */
    val visualizerFavoritePresetIds: StateFlow<Set<String>> = projectMEngineRepository.favoritePresetIds
    val visualizerFlaggedPresetIds: StateFlow<Set<String>> = projectMEngineRepository.flaggedPresetIds
    val visualizerDeviceFlaggedCount: StateFlow<Int> = projectMEngineRepository.deviceFlaggedCount
    fun clearVisualizerCrashFlags() = projectMEngineRepository.clearDeviceCrashFlags()
    fun toggleVisualizerFavoritePreset(presetId: String) = projectMEngineRepository.toggleFavoritePreset(presetId)

    /** Ensures presets are installed/loaded so the visualizer settings have data. */
    fun prepareVisualizerEngine() = projectMEngineRepository.requestPrepare()

    // --- Account ---
    val isLoggedIn: StateFlow<Boolean> = authRepository.isLoggedIn
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val userEmail: StateFlow<String?> = authRepository.userEmail
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** The APIs under Settings › Connections, in priority order. */
    val apiServers: StateFlow<List<tf.monochrome.android.data.api.ApiServer>> = preferences.apiServers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** URLs being re-checked right now, so their cards can show it. */
    private val _apiChecking = MutableStateFlow<Set<String>>(emptySet())
    val apiChecking: StateFlow<Set<String>> = _apiChecking.asStateFlow()

    /** The Add API dialog's progress; see [addApi]. */
    private val _addApiState = MutableStateFlow<AddApiState>(AddApiState.Idle)
    val addApiState: StateFlow<AddApiState> = _addApiState.asStateFlow()
    val devModeEnabled: StateFlow<Boolean> = preferences.devModeEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // --- System ---
    private val _cacheSize = MutableStateFlow("")
    val cacheSize: StateFlow<String> = _cacheSize.asStateFlow()

    // The font library lives in its own screen now (FontBrowserViewModel,
    // over data/fonts/FontLibrary); this screen only names the active font.

    init {
        calculateCacheSize()
    }

    // --- Appearance actions ---
    fun setTheme(theme: String) { viewModelScope.launch { preferences.setTheme(theme) } }

    /** "crisp" or "warm" — the paper every light theme is printed on. */
    val themePaper: StateFlow<String> = preferences.themePaper
        .stateIn(viewModelScope, SharingStarted.Eagerly, "crisp")

    fun setThemePaper(paper: String) {
        viewModelScope.launch { preferences.setThemePaper(paper) }
    }

    /** Custom colours — the listener's own accent and ground, overriding the preset. */
    val customThemeEnabled: StateFlow<Boolean> = preferences.customThemeEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val customAccentColor: StateFlow<Int> = preferences.customAccentColor
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0xFF5865F2.toInt())
    val customBackgroundColor: StateFlow<Int> = preferences.customBackgroundColor
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0xFF101014.toInt())

    fun setCustomThemeEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setCustomThemeEnabled(enabled) }
    }
    fun setCustomAccentColor(argb: Int) {
        viewModelScope.launch { preferences.setCustomAccentColor(argb) }
    }
    fun setCustomBackgroundColor(argb: Int) {
        viewModelScope.launch { preferences.setCustomBackgroundColor(argb) }
    }

    fun setDynamicColors(enabled: Boolean) { viewModelScope.launch { preferences.setDynamicColors(enabled) } }
    fun setDynamicColorMenus(enabled: Boolean) {
        viewModelScope.launch { preferences.setDynamicColorMenus(enabled) }
    }
    fun setDynamicColorKeepBackground(enabled: Boolean) {
        viewModelScope.launch { preferences.setDynamicColorKeepBackground(enabled) }
    }
    override fun setAppTvShader(shader: tf.monochrome.android.glyph.engine.GlyphTvShader) {
        viewModelScope.launch { preferences.setAppTvShader(shader) }
    }

    override fun setAppTvTuning(tuning: tf.monochrome.android.glyph.engine.GlyphTvTuning) {
        viewModelScope.launch { preferences.setAppTvTuning(tuning) }
    }
    fun setColorTransitionMs(millis: Int) {
        viewModelScope.launch { preferences.setColorTransitionMs(millis) }
    }
    fun setFontScale(scale: Float) { viewModelScope.launch { preferences.setFontScale(scale) } }
    fun setFontScaleFollowSystem(enabled: Boolean) {
        viewModelScope.launch { preferences.setFontScaleFollowSystem(enabled) }
    }
    fun setGlowBehindArt(enabled: Boolean) {
        viewModelScope.launch {
            val current = preferences.lyricsFx.first()
            preferences.setLyricsFx(current.copy(glowBehindArt = enabled))
        }
    }

    fun setArtGlowRadius(dp: Int) {
        viewModelScope.launch {
            val current = preferences.lyricsFx.first()
            preferences.setLyricsFx(current.copy(artGlowRadiusDp = dp.toFloat()))
        }
    }

    fun setArtGlowBrightness(percent: Int) {
        viewModelScope.launch {
            val current = preferences.lyricsFx.first()
            preferences.setLyricsFx(current.copy(artGlowBrightness = percent / 100f))
        }
    }

    // --- Interface actions ---
    fun setGaplessPlayback(enabled: Boolean) { viewModelScope.launch { preferences.setGaplessPlayback(enabled) } }
    fun setContinueIntoNextList(enabled: Boolean) { viewModelScope.launch { preferences.setContinueIntoNextList(enabled) } }
    fun setShowExplicitBadges(enabled: Boolean) { viewModelScope.launch { preferences.setShowExplicitBadges(enabled) } }
    fun setRowBadges(badges: tf.monochrome.android.data.preferences.RowBadges) { viewModelScope.launch { preferences.setRowBadges(badges) } }

    // --- Scrobbling actions ---
    /**
     * Open Last.fm's consent page. The session key comes back through the
     * callback deep link, not from anything typed here — see [LastFmAuthManager].
     */
    fun connectLastFm(activityContext: android.content.Context) =
        lastFmAuthManager.connect(activityContext)

    fun clearLastFmSession() { viewModelScope.launch { lastFmAuthManager.disconnect() } }
    fun clearLastFmError() = lastFmAuthManager.clearError()
    fun setListenBrainzToken(token: String) { viewModelScope.launch { preferences.setListenBrainzToken(token) } }
    fun clearListenBrainzToken() { viewModelScope.launch { preferences.clearListenBrainzToken() } }

    // --- Audio actions ---
    fun setQuality(service: ApiService, setting: ServiceQuality.Setting, quality: AudioQuality) {
        viewModelScope.launch {
            preferences.setQuality(service, setting, quality)
            // A stereo tier picked for TIDAL downloads takes Dolby Atmos's place.
            if (service == ApiService.TIDAL && setting == ServiceQuality.Setting.DOWNLOAD) {
                preferences.setTidalDownloadAtmos(false)
            }
        }
    }

    /** TIDAL's download quality is Dolby Atmos (see PreferencesManager.tidalDownloadAtmos). */
    val tidalDownloadAtmos: StateFlow<Boolean> = preferences.tidalDownloadAtmos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** Dolby Atmos as TIDAL's download quality; tracks without an Atmos mix download as Hi-Res FLAC. */
    fun pickTidalDownloadAtmos() {
        viewModelScope.launch {
            preferences.setQuality(ApiService.TIDAL, ServiceQuality.Setting.DOWNLOAD, AudioQuality.HI_RES)
            preferences.setTidalDownloadAtmos(true)
        }
    }

    /** TIDAL Dolby Atmos: TIDAL tracks with an Atmos mix play it instead of stereo. */
    val tidalAtmosPreferred: StateFlow<Boolean> = preferences.tidalAtmosPreferred
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    fun setTidalAtmosPreferred(enabled: Boolean) {
        viewModelScope.launch { preferences.setTidalAtmosPreferred(enabled) }
    }

    /**
     * The fold's master trim (dB) and its LFE low-pass: part of the Atmos
     * renderer's profile, set under the downmix switch. The trim is written
     * at the end of a drag, not at each step of it.
     */
    val downmixPreampDb: StateFlow<Float> = preferences.rendererProfile.map { it.downmixPreampDb }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0f)
    val downmixLfeLowpass: StateFlow<Boolean> = preferences.rendererProfile.map { it.lfeLowpass }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    private var downmixPreampJob: kotlinx.coroutines.Job? = null
    fun setDownmixPreampDb(db: Float) {
        downmixPreampJob?.cancel()
        downmixPreampJob = viewModelScope.launch {
            kotlinx.coroutines.delay(120)
            preferences.updateRendererProfile { it.copy(downmixPreampDb = db) }
        }
    }
    fun setDownmixLfeLowpass(enabled: Boolean) {
        viewModelScope.launch { preferences.updateRendererProfile { it.copy(lfeLowpass = enabled) } }
    }
    fun setNormalizationEnabled(enabled: Boolean) { viewModelScope.launch { preferences.setNormalizationEnabled(enabled) } }
    fun setSystemWideAutoEq(enabled: Boolean) { viewModelScope.launch { preferences.setSystemWideAutoEqEnabled(enabled) } }

    /** System-wide through Shizuku: the option, where it stands, and its two actions. */
    val systemWidePeqShizuku: StateFlow<Boolean> = preferences.systemWidePeqShizuku
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val shizukuPeqState: StateFlow<tf.monochrome.android.audio.eq.shizuku.ShizukuPeqState> = shizukuPeq.state
    fun setSystemWidePeqShizuku(enabled: Boolean) { viewModelScope.launch { preferences.setSystemWidePeqShizuku(enabled) } }

    /**
     * Whether the Shizuku option's setup steps were read on this phone.
     * Null until the answer is read: a tap before then moves the switch
     * without them, which is better than showing them a second time.
     */
    val shizukuPeqStepsSeen: StateFlow<Boolean?> = preferences.shizukuPeqStepsSeen
        .map<Boolean, Boolean?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun setShizukuPeqStepsSeen() { viewModelScope.launch { preferences.setShizukuPeqStepsSeen() } }
    fun requestShizukuPermission() = shizukuPeq.requestPermission()
    fun refreshShizukuPeq() = shizukuPeq.refresh()
    fun setDspBlockSize(value: Int) { viewModelScope.launch { preferences.setDspBlockSize(value) } }
    fun setUsbExclusiveBitPerfectEnabled(enabled: Boolean) { viewModelScope.launch {
        preferences.setUsbExclusiveBitPerfectEnabled(enabled)
    } }
    fun setMultichannelDownmixEnabled(enabled: Boolean) { viewModelScope.launch {
        preferences.setMultichannelDownmixEnabled(enabled)
    } }
    fun setCrossfadeDuration(seconds: Int) { viewModelScope.launch { preferences.setCrossfadeDuration(seconds) } }
    fun setReplayGainMode(mode: tf.monochrome.android.audio.replaygain.ReplayGainMode) { viewModelScope.launch { preferences.setReplayGainMode(mode) } }

    /**
     * ReplayGain's switch. On is Smart: the album's gain while an album plays
     * in order, the song's own otherwise, which is what the Track and Album
     * modes each got right half the time.
     */
    fun setReplayGainOn(on: Boolean) = setReplayGainMode(
        if (on) tf.monochrome.android.audio.replaygain.ReplayGainMode.SMART
        else tf.monochrome.android.audio.replaygain.ReplayGainMode.OFF,
    )

    /**
     * A measured song's gain now, dB, and its loudness so far, LUFS (below
     * -999 before the first reading): read off the stage, for the readout.
     */
    fun replayGainLive(): Pair<Float, Float> =
        20f * kotlin.math.log10(replayGainProcessor.appliedGain) to replayGainProcessor.measuredLufs

    /** What ReplayGain is doing to the song playing; null while off or nothing plays. */
    val replayGainNow: StateFlow<tf.monochrome.android.audio.replaygain.ReplayGainNow.Reading?> = replayGainNow.reading
    fun setReplayGainTarget(lufs: Float) { viewModelScope.launch { preferences.setReplayGainTarget(lufs) } }

    // --- Audio speed actions ---
    fun setPlaybackSpeed(speed: Float) { viewModelScope.launch { preferences.setPlaybackSpeed(speed) } }
    fun setPreservePitch(enabled: Boolean) { viewModelScope.launch { preferences.setPreservePitch(enabled) } }

    // --- Downloads actions ---
    fun setDownloadLyrics(enabled: Boolean) { viewModelScope.launch { preferences.setDownloadLyrics(enabled) } }
    fun setDownloadFolderUri(uri: String?) { viewModelScope.launch { preferences.setDownloadFolderUri(uri) } }


    // --- Parity actions ---
    fun setVisualizerSensitivity(value: Int) { viewModelScope.launch { preferences.setVisualizerSensitivity(value) } }
    fun setVisualizerBrightness(value: Int) { viewModelScope.launch { preferences.setVisualizerBrightness(value) } }
    fun setRomajiLyrics(enabled: Boolean) { viewModelScope.launch { preferences.setRomajiLyrics(enabled) } }
    fun setLyricsWordProvider(mode: tf.monochrome.android.data.preferences.LyricsWordProvider) {
        viewModelScope.launch { preferences.setLyricsWordProvider(mode) }
    }
    fun setNowPlayingViewMode(mode: NowPlayingViewMode) { viewModelScope.launch { preferences.setNowPlayingViewMode(mode) } }
    fun setVisualizerEngineEnabled(enabled: Boolean) { viewModelScope.launch { preferences.setVisualizerEngineEnabled(enabled) } }
    fun setVisualizerRotationSeconds(seconds: Int) { viewModelScope.launch { preferences.setVisualizerRotationSeconds(seconds) } }
    fun setVisualizerTextureSize(size: Int) { viewModelScope.launch { preferences.setVisualizerTextureSize(size) } }
    fun setVisualizerMeshX(value: Int) { viewModelScope.launch { preferences.setVisualizerMeshX(value) } }
    fun setVisualizerMeshY(value: Int) { viewModelScope.launch { preferences.setVisualizerMeshY(value) } }
    fun setVisualizerPresetRotationMode(mode: PresetRotationMode) { viewModelScope.launch { preferences.setVisualizerPresetRotationMode(mode) } }
    fun setVisualizerAudioDelayMs(value: Int) { viewModelScope.launch { preferences.setVisualizerAudioDelayMs(value) } }
    fun setVisualizerTargetFps(value: Int) { viewModelScope.launch { preferences.setVisualizerTargetFps(value) } }
    fun setLyrics3dRotation(value: Float) { viewModelScope.launch { preferences.setLyrics3dRotation(value) } }
    fun setLyrics3dWaveSpeed(value: Float) { viewModelScope.launch { preferences.setLyrics3dWaveSpeed(value) } }
    fun setLyrics3dShadowDepth(value: Float) { viewModelScope.launch { preferences.setLyrics3dShadowDepth(value) } }
    fun setLyricsBassReact(value: Float) { viewModelScope.launch { preferences.setLyricsBassReact(value) } }
    fun setPlayerDynamicColor(enabled: Boolean) { viewModelScope.launch { preferences.setPlayerDynamicColor(enabled) } }
    fun setPlayerBlurredBackground(enabled: Boolean) { viewModelScope.launch { preferences.setPlayerBlurredBackground(enabled) } }
    fun setMiniPlayerHideWithTabs(enabled: Boolean) { viewModelScope.launch { preferences.setMiniPlayerHideWithTabs(enabled) } }
    fun setImmersiveFullScreen(enabled: Boolean) { viewModelScope.launch { preferences.setImmersiveFullScreen(enabled) } }
    // The master writes all three; each of the three re-derives the master.
    // Both directions are single DataStore transactions, so the four switches
    // are never briefly inconsistent on screen.
    fun setLowPerformanceMode(enabled: Boolean) { viewModelScope.launch { preferences.setLowPerformanceMode(enabled) } }
    fun setDisableAnimations(enabled: Boolean) { viewModelScope.launch { preferences.setDisableAnimations(enabled) } }
    fun setLegacyPlayer(enabled: Boolean) { viewModelScope.launch { preferences.setLegacyPlayer(enabled) } }
    fun setDisableLiquidGlass(enabled: Boolean) { viewModelScope.launch { preferences.setDisableLiquidGlass(enabled) } }
    fun setFrameRateLimit(fps: Int) { viewModelScope.launch { preferences.setFrameRateLimit(fps) } }
    fun setRenderQuality(quality: tf.monochrome.android.performance.RenderQuality) {
        viewModelScope.launch { preferences.setRenderQuality(quality) }
    }
    fun setShowFpsCounter(enabled: Boolean) { viewModelScope.launch { preferences.setShowFpsCounter(enabled) } }
    fun setSmallFrostBackdrop(enabled: Boolean) { viewModelScope.launch { preferences.setSmallFrostBackdrop(enabled) } }
    fun setVisualizerVsyncEnabled(value: Boolean) { viewModelScope.launch { preferences.setVisualizerVsyncEnabled(value) } }
    fun setVisualizerShowFps(enabled: Boolean) { viewModelScope.launch { preferences.setVisualizerShowFps(enabled) } }
    fun setVisualizerFullscreen(enabled: Boolean) { viewModelScope.launch { preferences.setVisualizerFullscreen(enabled) } }
    fun setVisualizerTouchWaveform(enabled: Boolean) { viewModelScope.launch { preferences.setVisualizerTouchWaveform(enabled) } }
    fun setVisualizerPresetId(presetId: String?) { viewModelScope.launch { preferences.setVisualizerPresetId(presetId) } }

    // --- Spectrum analyzer actions ---
    fun setSpectrumAnalyzerEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setSpectrumAnalyzerEnabled(enabled) }
    }
    fun setSpectrumShowOnNowPlaying(enabled: Boolean) {
        viewModelScope.launch { preferences.setSpectrumShowOnNowPlaying(enabled) }
    }
    fun setSpectrumFftSize(size: Int) {
        viewModelScope.launch { preferences.setSpectrumFftSize(size) }
    }

    // --- Library settings ---
    val autoDownloadLikedSongs: StateFlow<Boolean> = preferences.autoDownloadLikedSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // Only flips the flag. Downloading happens when a song is liked, so
    // switching this on can't sweep an existing Liked Songs list — see
    // LibraryRepository.autoDownloadOnLike.
    val gaplessNoResample: StateFlow<Boolean> = preferences.gaplessNoResample
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    // --- What's New ---

    val whatsNewSeenVersion: StateFlow<Int> = preferences.whatsNewSeenVersion
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), WhatsNew.currentVersionCode)
    val whatsNewNeverShow: StateFlow<Boolean> = preferences.whatsNewNeverShow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    // --- Tip bar ---
    //
    // Both start at the value that shows NOTHING, like whatsNewNeverShow above:
    // a StateFlow's initial value is read before DataStore answers, and the
    // wrong default here flashes a bar asking for money on every cold start.

    val donatePlaysSincePrompt: StateFlow<Int> = preferences.donatePlaysSincePrompt
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val donateNeverShow: StateFlow<Boolean> = preferences.donateNeverShow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    /**
     * Whether this build's notes were still unread when Settings was opened —
     * what the "New in …" badge on the What's New header goes by.
     *
     * Latched here rather than read in the composable for two reasons.
     * [whatsNewSeenVersion] starts at an optimistic placeholder equal to the
     * current build, so a reader that samples it on first composition always
     * concludes "already read". And opening About marks the notes seen
     * immediately, which would erase the answer a moment after asking — the
     * update notice deep-links straight to that tab, so the two can genuinely
     * land in the same frame.
     */
    private val _whatsNewWasUnread = MutableStateFlow(false)
    val whatsNewWasUnread: StateFlow<Boolean> = _whatsNewWasUnread.asStateFlow()
    private var unreadLatched = false

    /** Reads the stored version once, before anything overwrites it. */
    private suspend fun latchWhatsNewUnread() {
        if (unreadLatched) return
        unreadLatched = true
        _whatsNewWasUnread.value =
            preferences.whatsNewSeenVersion.first() < WhatsNew.currentVersionCode
    }

    init {
        viewModelScope.launch { latchWhatsNewUnread() }
    }

    // --- Update availability ---

    private val _availableUpdate =
        MutableStateFlow<tf.monochrome.android.data.update.AvailableUpdate?>(null)
    val availableUpdate: StateFlow<tf.monochrome.android.data.update.AvailableUpdate?> =
        _availableUpdate.asStateFlow()

    private val updateDismissedVersion: StateFlow<String?> = preferences.updateDismissedVersion
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * True when GitHub has a release newer than this build that the user hasn't
     * already waved away. Dismissal is per-version, so the bar comes back for
     * the *next* release rather than being silenced forever by one tap.
     */
    val showUpdateBar: StateFlow<Boolean> =
        combine(_availableUpdate, updateDismissedVersion, whatsNewNeverShow) { update, dismissed, never ->
            when {
                never -> false
                update == null -> false
                dismissed == null -> true
                else -> tf.monochrome.android.data.update.AppVersion
                    .isNewer(update.versionName, dismissed)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** Cheap on start: serves the cached answer unless a day has passed. */
    fun refreshUpdateStatus(force: Boolean = false) {
        viewModelScope.launch {
            _availableUpdate.value = runCatching {
                updateChecker.check(force = force, nowMs = System.currentTimeMillis())
            }.getOrNull()
        }
    }

    /**
     * The About screen's "Check for updates" — forces a network check and says
     * what it found, since a silent no-op is a poor answer to a button press.
     */
    fun checkForUpdatesNow() {
        viewModelScope.launch {
            val found = runCatching {
                updateChecker.check(force = true, nowMs = System.currentTimeMillis())
            }.getOrNull()
            _availableUpdate.value = found
            _messages.tryEmit(
                if (found != null) UiText.Res(R.string.settings_update_available, listOf(found.versionName))
                else UiText.Res(R.string.settings_up_to_date)
            )
        }
    }

    /** Hide the bar for this release only. */
    fun dismissUpdate() {
        val version = _availableUpdate.value?.versionName ?: return
        viewModelScope.launch { preferences.setUpdateDismissedVersion(version) }
    }

    /** Records that the notes for this build have been read. */
    fun markWhatsNewSeen() {
        viewModelScope.launch {
            // Never overwrite the stored version before it's been read.
            latchWhatsNewUnread()
            preferences.setWhatsNewSeenVersion(WhatsNew.currentVersionCode)
        }
    }

    /** Dismiss forever — also marks the current build seen so nothing lingers. */
    fun neverShowWhatsNew() {
        viewModelScope.launch {
            latchWhatsNewUnread()
            preferences.setWhatsNewNeverShow(true)
            preferences.setWhatsNewSeenVersion(WhatsNew.currentVersionCode)
        }
    }

    /**
     * Put the tip bar away. [neverAgain] is the checkbox on it.
     *
     * The count is reset either way: with the box ticked nothing will read it
     * again, and leaving it at twenty would bring the bar straight back if the
     * user ever changed their mind.
     */
    fun dismissDonatePrompt(neverAgain: Boolean) {
        viewModelScope.launch {
            if (neverAgain) preferences.setDonateNeverShow(true)
            preferences.resetDonatePromptCount()
        }
    }

    fun setGaplessNoResample(enabled: Boolean) {
        viewModelScope.launch { preferences.setGaplessNoResample(enabled) }
    }

    fun setAutoDownloadLikedSongs(enabled: Boolean) {
        viewModelScope.launch { preferences.setAutoDownloadLikedSongs(enabled) }
    }

    val localTitleFromFileName: StateFlow<Boolean> = preferences.localTitleFromFileName
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /**
     * Titles are written by the scanner, so the switch takes effect through a
     * full scan. The scan is the coordinator's, not this screen's: it re-reads
     * every file, and leaving Settings must not cut it off halfway.
     */
    fun setLocalTitleFromFileName(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setLocalTitleFromFileName(enabled)
            scanCoordinator.requestFullScanAfterCurrent()
        }
    }

    /**
     * The folders the library is scanned from, as Library › Local keeps them:
     * one list, read and written in both places, so the two never disagree.
     * Empty means the whole phone is scanned.
     */
    val musicFolders: StateFlow<List<String>> = preferences.userFolderRoots
        .map { it.sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Adds a folder and scans it in; a picker location with no file path still scans. */
    fun addMusicFolder(path: String?) {
        if (path.isNullOrBlank()) scanCoordinator.requestFullScanAfterCurrent()
        else scanCoordinator.addFolderAndScan(path)
    }

    /**
     * Music folders › Add StepMania packs: the folders Trypt Mania's linked
     * packs are read from join the music folders, and a scan brings their
     * songs in with their charts' titles, artists and pictures. With no folders
     * chosen the library is the whole phone and holds them already; the scan
     * then only retags them. False when no pack is linked from a folder.
     */
    suspend fun addStepManiaPacks(): Boolean {
        val linked = glyphPacks.linkedFolders()
        if (linked.isEmpty()) return false
        val roots = preferences.userFolderRoots.first()
        if (roots.isNotEmpty()) {
            linked.filter { folder -> roots.none { folder == it || folder.startsWith("$it/") } }
                .forEach { preferences.addUserFolderRoot(it) }
        }
        scanCoordinator.requestFullScanAfterCurrent()
        return true
    }

    /** Takes a folder out of the library, as Library › Local's remove does. The files stay. */
    fun removeMusicFolder(path: String) = scanCoordinator.excludeFolder(path)

    fun rescanLibrary() {
        // Route through the shared ScanCoordinator (the same guard the Library
        // tab uses), so the button actually scans instead of no-op'ing, and
        // keeps scanning after the user leaves Settings. After the current scan
        // rather than instead of it: a quiet library refresh may be running.
        scanCoordinator.requestFullScanAfterCurrent()
    }

    // The library_tab_order surface that used to live here is gone: the flat page
    // order below replaced it and nothing reads it any more. The PREFERENCE is
    // still read, once, by resolvePageOrder — it is how an upgrade lands on the
    // pages it was already looking at.

    // --- Page order & visibility (the one flat swipe list) ---
    // Same in-memory mirror as the tab order above, for the same reason: a
    // second tap that reads a DataStore-lagged value moves the wrong page. It
    // applies to the visibility toggle too — double-tapping the last visible
    // page's eye would otherwise read "two visible" twice and hide both.
    private val _pageOrder = MutableStateFlow(DEFAULT_PAGE_ORDER)
    val pageOrder: StateFlow<List<String>> = _pageOrder.asStateFlow()
    private val _hiddenPages = MutableStateFlow(emptySet<String>())
    val hiddenPages: StateFlow<Set<String>> = _hiddenPages.asStateFlow()

    init {
        viewModelScope.launch {
            // libraryTabOrder is the legacy key, read only so an install that
            // predates page_order lands on the pages it was already looking at.
            combine(preferences.pageOrderRaw, preferences.libraryTabOrder, ::resolvePageOrder)
                .collect { _pageOrder.value = it }
        }
        viewModelScope.launch {
            preferences.hiddenPages.collect { _hiddenPages.value = it }
        }
        viewModelScope.launch {
            preferences.pageOrderRaw.collect { storedPageOrder = it }
        }
    }

    // The order exactly as stored, legacy ids included — see keepLegacyIds.
    private var storedPageOrder: List<String>? = null

    fun setPageOrder(order: List<String>) {
        _pageOrder.value = order
        val toStore = tf.monochrome.android.ui.navigation.keepLegacyIds(order, storedPageOrder)
        viewModelScope.launch { preferences.setPageOrder(toStore) }
    }

    /** Move a Library section [by] places among the sections — the switcher's order. */
    fun moveLibrarySection(id: String, by: Int) {
        val current = _pageOrder.value
        val next = tf.monochrome.android.ui.navigation.moveLibrarySection(current, id, by)
        if (next != current) setPageOrder(next)
    }

    /** The nav bar's two middle buttons; see [tf.monochrome.android.ui.navigation.NAV_BAR_CHOICES]. */
    val navBarSlots: StateFlow<List<String>> = preferences.navBarSlots
        .stateIn(viewModelScope, SharingStarted.Eagerly, tf.monochrome.android.ui.navigation.DEFAULT_NAV_BAR_SLOTS)

    /** Put [pageId] in slot [index]; picking the other slot's page swaps them. */
    fun setNavBarSlot(index: Int, pageId: String) {
        val next = tf.monochrome.android.ui.navigation.withNavBarSlot(navBarSlots.value, index, pageId)
        viewModelScope.launch { preferences.setNavBarSlots(next) }
    }

    fun setPageVisible(id: String, visible: Boolean) {
        val order = _pageOrder.value
        val hidden = _hiddenPages.value
        if (!visible && !canTogglePageVisibility(order, hidden, id)) return
        val next = if (visible) hidden - id else hidden + id
        _hiddenPages.value = next
        // Prune ids this build has no page for on WRITE, never on read: pruning
        // on read would fight a device that is still syncing an older page list,
        // clearing hidden state this device was only holding on its behalf.
        viewModelScope.launch {
            // Legacy ids stay: an older device syncing this set still has them.
            preferences.setHiddenPages(next.filterTo(mutableSetOf()) {
                it in APP_PAGE_TITLES || it in tf.monochrome.android.ui.navigation.LEGACY_PAGE_IDS
            })
        }
    }
 
    // --- Account actions ---
    fun logout() {
        viewModelScope.launch {
            authRepository.logout()
        }
    }

    // --- Backup & Restore actions ---
    fun exportLibrary(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val json = backupManager.exportLibrary()
            onResult(json)
        }
    }

    /**
     * Delete every downloaded track — the actual files (SAF content:// or
     * plain paths) AND the Room rows — off the main thread. The old dialog
     * did a main-thread deleteRecursively() of only the default folder and
     * never cleared the DB, so tracks stayed listed and failed to play.
     */
    /**
     * What "Clear All Downloads" would delete, for the warning above the
     * button: how many tracks, and how much disk they hold.
     *
     * Zero tracks is worth knowing too — the button is disabled there, because
     * a destructive-looking control that does nothing still costs a moment of
     * worry to press.
     */
    val downloadedCount: StateFlow<Int> = downloadDao.observeDownloadCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    /** Their total size, pre-formatted, or null while it is unknown. */
    val downloadedSize: StateFlow<String?> = downloadDao.getTotalDownloadSize()
        .map { bytes -> bytes?.takeIf { it > 0 }?.let { formatSize(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun clearAllDownloads() {
        viewModelScope.launch(Dispatchers.IO) {
            val tracks = downloadDao.getDownloadedTracks().first()
            var deleted = 0
            for (t in tracks) {
                try {
                    if (t.filePath.startsWith("content://")) {
                        androidx.documentfile.provider.DocumentFile
                            .fromSingleUri(appContext, android.net.Uri.parse(t.filePath))?.delete()
                    } else {
                        val f = File(t.filePath)
                        if (f.exists()) f.delete()
                    }
                } catch (_: Exception) { }
                downloadDao.deleteDownloadedTrack(t.id)
                deleted++
            }
            // Sweep any leftover files in the default downloads directory.
            try {
                File(appContext.getExternalFilesDir(null), "downloads").deleteRecursively()
            } catch (_: Exception) { }
            _messages.tryEmit(
                if (deleted > 0) UiText.Plural(R.plurals.settings_deleted_downloads, deleted)
                else UiText.Res(R.string.settings_no_downloads_to_delete)
            )
        }
    }

    fun importLibrary(jsonStr: String) {
        viewModelScope.launch {
            Log.d("ImportSync", "Starting library import...")
            val result = backupManager.importLibrary(jsonStr)
            Log.d("ImportSync", "Import result: $result")
            if (result.isFailure) {
                // Report the real outcome instead of the old unconditional
                // "Library imported" success toast fired on a corrupt file.
                _messages.tryEmit(UiText.Res(R.string.settings_import_invalid_backup))
                return@launch
            }
            // Auto-sync to Supabase if signed in
            val profile = supabaseAuthManager.userProfile.value
            Log.d("ImportSync", "Current Supabase user: ${profile?.id} (${profile?.email})")
            if (profile != null) {
                Log.d("ImportSync", "Pushing all data to Supabase...")
                supabaseSyncRepository.pushAll()
                Log.d("ImportSync", "Push complete")
            } else {
                Log.w("ImportSync", "Not signed in - skipping Supabase sync")
            }
            _messages.tryEmit(UiText.Res(R.string.settings_library_imported))
        }
    }

    // Playlist imports live in SpotifyImportViewModel, which routes them
    // through SpotifyImportForegroundService — no in-ViewModel import path
    // should exist here, or a big playlist dies when the screen closes.

    /**
     * Check a typed-in address and add it when it serves anything.
     *
     * A server that serves nothing is not added: an entry that can never be
     * used would sit in the list looking configured. The dialog shows why each
     * service didn't answer instead, which is the part worth reading.
     */
    fun addApi(raw: String, password: String = "") {
        val url = tf.monochrome.android.data.api.ApiServers.normalizeUrl(raw)
        if (url == null) {
            _addApiState.value = AddApiState.Invalid
            return
        }
        val listed = apiServers.value.firstOrNull { it.url.equals(url, ignoreCase = true) }
        // A listed server again, with a password: its password changed (or it
        // gained one). Save it and check the server again under it.
        if (listed != null && password.isNotBlank()) {
            _addApiState.value = AddApiState.Checking(listed.url)
            viewModelScope.launch {
                serverAccess.set(listed.url, password)
                val result = apiServerProber.probe(listed.url)
                preferences.setApiServers(preferences.apiServers.first().map {
                    if (it.url == listed.url) {
                        it.copy(services = result.services, checkedAt = System.currentTimeMillis(), stemDevice = result.stemDevice)
                    } else {
                        it
                    }
                })
                _addApiState.value = AddApiState.Done(result)
            }
            return
        }
        if (listed != null) {
            _addApiState.value = AddApiState.AlreadyAdded(url)
            return
        }
        _addApiState.value = AddApiState.Checking(url)
        viewModelScope.launch {
            // Before the check, so the check is asked with it.
            serverAccess.set(url, password)
            val result = apiServerProber.probe(url)
            // Not added: no password of a server that is not in the list.
            if (result.services.isEmpty()) serverAccess.set(url, null)
            if (result.services.isNotEmpty()) {
                val current = preferences.apiServers.first()
                preferences.setApiServers(
                    current + tf.monochrome.android.data.api.ApiServer(
                        url = url,
                        services = result.services,
                        checkedAt = System.currentTimeMillis(),
                        stemDevice = result.stemDevice,
                    )
                )
            }
            _addApiState.value = AddApiState.Done(result)
        }
    }

    fun resetAddApi() {
        _addApiState.value = AddApiState.Idle
    }

    /** Ask a listed server again — after it gained a key, say, or lost one. */
    fun recheckApi(url: String) {
        if (url in _apiChecking.value) return
        _apiChecking.value = _apiChecking.value + url
        viewModelScope.launch {
            val result = apiServerProber.probe(url)
            val current = preferences.apiServers.first()
            preferences.setApiServers(current.map {
                if (it.url == url) {
                    it.copy(services = result.services, checkedAt = System.currentTimeMillis(), stemDevice = result.stemDevice)
                } else {
                    it
                }
            })
            _apiChecking.value = _apiChecking.value - url
        }
    }

    fun removeApi(url: String) {
        if (tf.monochrome.android.data.api.BuiltInServer.isBuiltIn(url, tf.monochrome.android.BuildConfig.BUILT_IN_ROOMS_SERVER)) return
        viewModelScope.launch {
            preferences.setApiServers(preferences.apiServers.first().filterNot { it.url == url })
            serverAccess.set(url, null)
        }
    }

    /** Move a server one place up, so it wins the services it shares with the one above. */
    fun moveApiUp(url: String) {
        viewModelScope.launch {
            val list = preferences.apiServers.first().toMutableList()
            val i = list.indexOfFirst { it.url == url }
            if (i <= 0) return@launch
            // Above the one before it in its own group: the list shows Streaming
            // and Trypt Mania apart, and passing a server of the other group
            // would change nothing on screen.
            val group = list[i].isTryptMania
            val j = (i - 1 downTo 0).firstOrNull { list[it].isTryptMania == group } ?: return@launch
            list.add(j, list.removeAt(i))
            preferences.setApiServers(list)
        }
    }

    fun setDevModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setDevModeEnabled(enabled)
        }
    }

    // --- System actions ---
    private fun calculateCacheSize() {
        viewModelScope.launch {
            // Recursive directory walk off the main thread — a large artwork
            // cache otherwise froze the UI / triggered an ANR.
            val size = withContext(Dispatchers.IO) { getDirSize(appContext.cacheDir) }
            _cacheSize.value = formatSize(size)
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { appContext.cacheDir.deleteRecursively() }
            calculateCacheSize()
            // No rescan to follow: cover art used to live here, so clearing
            // the cache cost every local track its artwork and a full reindex
            // to get it back. It lives in filesDir now, untouched by this,
            // as do the covers of Trypt Mania's pack songs (glyph/art).
        }
    }

    fun clearAllData() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                preferences.clearAllData()
                appContext.cacheDir.deleteRecursively()
            }
            calculateCacheSize()
        }
    }

    /**
     * Re-enter the first-run wizard without touching any data. MainActivity
     * collects this flag, so flipping it swaps the whole tree to onboarding.
     */
    fun restartOnboarding() {
        viewModelScope.launch { preferences.setOnboardingComplete(false) }
    }

    private fun getDirSize(dir: File): Long {
        if (!dir.exists()) return 0
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun formatSize(bytes: Long): String {
        // The platform's own units and number format ("1,2 Mo" in French).
        return android.text.format.Formatter.formatShortFileSize(appContext, bytes)
    }
}

/** Where the Add API dialog is. */
sealed interface AddApiState {
    data object Idle : AddApiState
    /** Not something that can be a server address. */
    data object Invalid : AddApiState
    data class AlreadyAdded(val url: String) : AddApiState
    data class Checking(val url: String) : AddApiState
    /** Checked; added when [ProbeResult.services] is non-empty. */
    data class Done(val result: tf.monochrome.android.data.api.ProbeResult) : AddApiState
}
