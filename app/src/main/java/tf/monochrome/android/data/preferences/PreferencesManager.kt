package tf.monochrome.android.data.preferences

import tf.monochrome.android.widget.SpeedControls
import tf.monochrome.android.widget.SpeedTap
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tf.monochrome.android.BuildConfig
import tf.monochrome.android.audio.stretch.PitchEngine
import tf.monochrome.android.audio.stretch.PitchQuality
import tf.monochrome.android.data.api.ApiService
import tf.monochrome.android.data.api.ServiceQuality
import tf.monochrome.android.domain.model.AudioQuality
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.domain.model.NowPlayingViewMode
import tf.monochrome.android.domain.model.ToneControls
import tf.monochrome.android.performance.FrameRateLimit
import tf.monochrome.android.performance.LowPerformanceSettings
import tf.monochrome.android.performance.PerformanceProfile
import tf.monochrome.android.performance.RenderQuality
import tf.monochrome.android.visualizer.AmbientVisualizerSettings
import tf.monochrome.android.visualizer.PresetRotationMode
import tf.monochrome.android.visualizer.VISUALIZER_RESOLUTIONS
import tf.monochrome.android.visualizer.VISUALIZER_RESOLUTION_NATIVE
import tf.monochrome.android.visualizer.VisualizerBlendMode
import tf.monochrome.android.radio.RadioPlannerWeights
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "monochrome_prefs")

/**
 * Which word-level lyrics provider(s) to use when TIDAL has no synced lyrics.
 * BOTH tries NetEase first, then Kugou — each is the other's fallback.
 */
/**
 * The raw preference values [PreferencesManager.lyricsFx] reads, snapshotted so
 * the flow can dedupe on them before deserializing. Exists purely so a write to
 * an unrelated preference doesn't re-parse the Lyrics FX blob.
 */
private data class LyricsFxRaw(
    val json: String?,
    val rotation: Float?,
    val waveSpeed: Float?,
    val shadowDepth: Float?,
    val bassReact: Float?,
)

/**
 * Which free catalogues may supply karaoke timing when the playing catalogue
 * has none. [BOTH] keeps its stored name from when there were two; it now
 * means every source (lrc.red, LyricsPlus, AMLL, NetEase, Kugou), raced
 * together, best timing wins. LRCLib's line timing is the fallback in every
 * mode.
 */
enum class LyricsWordProvider(val displayName: String) {
    NETEASE_ONLY("NetEase"),
    KUGOU_ONLY("Kugou"),
    BOTH("All"),
}

@Singleton
class PreferencesManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val performanceProfile: PerformanceProfile,
) {
    private val dataStore = context.dataStore

    /** Seals the sign-ins in [SEALED_KEYS] on their way in and opens them on their way out. */
    private val secrets = tf.monochrome.android.data.security.SecretBox.device

    /** [value] sealed for storing; an empty one stays empty, so "not set" still reads as not set. */
    private fun sealed(value: String): String = if (value.isEmpty()) value else secrets.seal(value)

    /**
     * The app's one preferences file, handed to [FeatureFlagStore] so flags sit
     * beside the settings they gate. A second `preferencesDataStore` on this
     * name would throw, and a second file would put account-scoped flags out of
     * reach of [SETTINGS_SYNC_KEYS].
     */
    internal val store: DataStore<Preferences> get() = dataStore

    companion object {
        /**
         * The target loudness [prefs] hold, LUFS. Unset, it comes from a
         * pre-amp chosen before the target existed, the nearest target to it.
         * With neither set but ReplayGain on from an earlier build, the
         * pre-amp was at its default of 0 dB, which played at ReplayGain's own
         * reference: -18 LUFS, not the new default of -14, which would have
         * made those listeners' music 4 dB louder after the update. Anyone
         * else gets the default.
         */
        internal fun replayGainTargetOf(prefs: Preferences): Float {
            val rg = tf.monochrome.android.audio.replaygain.ReplayGain
            prefs[REPLAYGAIN_TARGET_LUFS]?.takeIf { it in rg.TARGET_STEPS }?.let { return it }
            prefs[REPLAYGAIN_PREAMP_DB]?.let { return rg.targetFromPreamp(it) }
            val mode = prefs[REPLAYGAIN_MODE]
            val wasOn = mode != null && mode != tf.monochrome.android.audio.replaygain.ReplayGainMode.OFF.name
            return if (wasOn) rg.targetFromPreamp(0f) else rg.DEFAULT_TARGET_LUFS
        }

        private const val MAX_SEARCH_HISTORY_SIZE = 10

        /**
         * The stored rotation mode, or what the old build's switch implies.
         *
         * A named function rather than a lambda inside the flow because the
         * mapping was never the part that broke -- the *key* was. This read
         * used to consult `visualizer_preset_rotation`, a key no build has ever
         * written, so it resolved to null, defaulted to true, and returned
         * Timer for everyone regardless of what they had chosen. The enum's own
         * test passed throughout, because a pure function over two booleans
         * cannot see which key fed it. Driving this with a real [Preferences]
         * is what makes the key name falsifiable.
         */
        /**
         * The cover's view as builds before 2026-12-10 saved it while the 3D
         * spectrogram was one of the cover's views. No build since writes it,
         * so finding it means an older build did: on this phone before it was
         * updated, or on another device of the account, come in by sync.
         */
        internal const val OLD_SPECTROGRAM_VIEW = "SPECTROGRAM_3D"

        /**
         * Turns a 3D view an older build saved as the cover's view
         * ([OLD_SPECTROGRAM_VIEW]) into what it means now, in [prefs]: the 3D
         * spectrogram's own switch on with the cover's own view off, so the
         * player looks as it did; the cover's view itself goes back to the
         * spectrum. A 3D view that was not showing (the cover's view off)
         * turns nothing on. Returns whether anything was changed.
         *
         * Asked of the value every time, at start and for every settings
         * snapshot from the cloud, and never of a "has run" mark. The first
         * version ran once and marked that by writing the switch itself,
         * `false` included: a synced key, so a second device being updated
         * pushed its `false` over the account's `true`, and a 3D view that
         * came in by sync afterwards was left as the cover's spectrum. The
         * switch is written here only when a 3D view is really turned into it.
         *
         * Where the phone cannot draw the 3D view ([spectrogramSupported]
         * false, below Android 10) nothing is written: the cover reads the old
         * value as the spectrum, as the older build fell back to there, and
         * the account keeps its 3D view for the devices that can show it.
         */
        internal fun splitCoverViews(prefs: androidx.datastore.preferences.core.MutablePreferences, spectrogramSupported: Boolean): Boolean {
            if (!spectrogramSupported || prefs[COVER_VISUAL] != OLD_SPECTROGRAM_VIEW) return false
            val wasShown = prefs[SPECTRUM_SHOW_ON_NOW_PLAYING] ?: true
            prefs[COVER_VISUAL] = "SPECTRUM"
            if (wasShown) {
                prefs[SPECTROGRAM_3D_ON] = true
                prefs[SPECTRUM_SHOW_ON_NOW_PLAYING] = false
            }
            return true
        }

        /**
         * Writes a settings snapshot from the cloud ([decoded], by key name)
         * into [prefs]: only keys on the allow-list, each under a key of the
         * decoded value's type. Then [splitCoverViews], since the snapshot may
         * be an older build's. Returns whether that changed anything, which
         * the cloud does not hold yet.
         */
        internal fun applySyncedSettings(
            prefs: androidx.datastore.preferences.core.MutablePreferences,
            decoded: Map<String, Any>,
            spectrogramSupported: Boolean,
        ): Boolean {
            decoded.forEach { (name, value) ->
                if (name !in SETTINGS_SYNC_KEY_NAMES) return@forEach
                when (value) {
                    is Boolean -> prefs[booleanPreferencesKey(name)] = value
                    is Int -> prefs[intPreferencesKey(name)] = value
                    is Long -> prefs[longPreferencesKey(name)] = value
                    is Float -> prefs[floatPreferencesKey(name)] = value
                    is Double -> prefs[doublePreferencesKey(name)] = value
                    is String -> prefs[stringPreferencesKey(name)] = value
                    is Set<*> -> prefs[stringSetPreferencesKey(name)] = value.map { it.toString() }.toSet()
                }
            }
            return splitCoverViews(prefs, spectrogramSupported)
        }

        internal fun rotationModeFrom(prefs: Preferences): PresetRotationMode =
            prefs[VISUALIZER_PRESET_ROTATION_MODE]?.let(PresetRotationMode::fromKey)
                ?: PresetRotationMode.migratedFromAutoShuffle(
                    changeEachTrack = prefs[VISUALIZER_AUTO_SHUFFLE] ?: true,
                )

        /** The app's indigo, and a near-black ground: a sane dark default pair. */
        private const val DEFAULT_CUSTOM_ACCENT = 0xFF5865F2.toInt()
        private const val DEFAULT_CUSTOM_BACKGROUND = 0xFF101014.toInt()

        // Fewer than the catalogue's, because these are pills in a row rather
        // than a list: past half a dozen they are off the end of the screen and
        // the oldest are being kept for nobody.
        private const val MAX_RADIO_SEARCH_HISTORY_SIZE = 6

        // Audio quality
        private val WIFI_QUALITY = stringPreferencesKey("wifi_quality")
        private val CELLULAR_QUALITY = stringPreferencesKey("cellular_quality")


        // Player state
        private val SHUFFLE_ENABLED = booleanPreferencesKey("shuffle_enabled")
        // Device-local, like the list it edits: whether the retired built-in chart server was taken out.
        private val RETIRED_CPU_SERVER_REMOVED = booleanPreferencesKey("retired_cpu_server_removed")
        private val OLD_ROOMS_SERVER_REMOVED = booleanPreferencesKey("old_rooms_server_removed")
        private val REPEAT_MODE = intPreferencesKey("repeat_mode")
        private val VOLUME = doublePreferencesKey("volume")

        // Theme
        private val THEME = stringPreferencesKey("theme")
        private val THEME_PAPER = stringPreferencesKey("theme_paper")
        private val DYNAMIC_COLORS = booleanPreferencesKey("dynamic_colors")
        // Whether the album palette is allowed past the player and into the
        // app-wide scheme, and whether it gets the ground as well as the accent.
        private val DYNAMIC_COLORS_MENUS = booleanPreferencesKey("dynamic_colors_menus")
        private val DYNAMIC_COLORS_KEEP_BACKGROUND =
            booleanPreferencesKey("dynamic_colors_keep_background")
        // The whole app through an old TV: a TV shader's id, "off" for none.
        private val APP_TV_SHADER = stringPreferencesKey("app_tv_shader")
        // Its sliders, as GlyphTvTuning.encode writes them: Trypt Mania's
        // own, plus Chromatic shift and Curvature, kept apart from the game's.
        private val APP_TV_TUNING = stringPreferencesKey("app_tv_tuning")
        // What it draws over: "app" (every screen) or "lyrics" (the lyrics only).
        private val APP_TV_TARGET = stringPreferencesKey("app_tv_target")
        // How long the album colours take to cross over, in ms. Older builds
        // also stored -1 here for "match Blend Between Tracks"; ColorBlend
        // .millisFor turns that back into a real length.
        private val COLOR_TRANSITION_MS = intPreferencesKey("color_transition_ms")
        // Custom colours: when on, an accent and a ground the listener picked
        // replace whichever preset is selected. Stored as ARGB ints.
        private val CUSTOM_THEME_ENABLED = booleanPreferencesKey("custom_theme_enabled")
        private val CUSTOM_ACCENT = intPreferencesKey("custom_accent_color")
        private val CUSTOM_BACKGROUND = intPreferencesKey("custom_background_color")

        // Scrobbling
        private val LASTFM_SESSION_KEY = stringPreferencesKey("lastfm_session_key")
        private val LASTFM_USERNAME = stringPreferencesKey("lastfm_username")
        private val LASTFM_API_KEY = stringPreferencesKey("lastfm_api_key")
        private val LASTFM_API_SECRET = stringPreferencesKey("lastfm_api_secret")
        private val LASTFM_ENABLED = booleanPreferencesKey("lastfm_enabled")
        private val LISTENBRAINZ_TOKEN = stringPreferencesKey("listenbrainz_token")
        private val LISTENBRAINZ_ENABLED = booleanPreferencesKey("listenbrainz_enabled")

        // The retired keys exist only to remove them from upgraded installations.
        private val DISCORD_TOKEN = stringPreferencesKey("discord_token")
        private val DISCORD_APPLICATION_ID = stringPreferencesKey("discord_application_id")
        private val DISCORD_PRESENCE_ENABLED = booleanPreferencesKey("discord_presence_enabled")
        private val DISCORD_PRESENCE_ANIMATED = booleanPreferencesKey("discord_presence_animated")
        private val DISCORD_VIA_APP = booleanPreferencesKey("discord_via_app")
        private val DISCORD_UPLOAD_CHANNEL = stringPreferencesKey("discord_upload_channel")

        // Spotify sign-in (the listener's own dashboard app, PKCE). Named
        // spotify_sync_* because the retired service's spotify_* sign-in keys
        // below are deleted at every start (clearRetiredSpotifySignIn) and
        // must never take these with them. The tokens
        // and the pending verifier are sealed and deliberately NOT in
        // SETTINGS_SYNC_KEYS because a sealed value
        // opens on this phone only, and each device connects separately.
        private val SPOTIFY_CLIENT_ID = stringPreferencesKey("spotify_client_id")
        private val SPOTIFY_SYNC_REFRESH_TOKEN = stringPreferencesKey("spotify_sync_refresh_token")
        private val SPOTIFY_SYNC_ACCESS_TOKEN = stringPreferencesKey("spotify_sync_access_token")
        private val SPOTIFY_ACCESS_EXPIRES_AT = longPreferencesKey("spotify_access_expires_at")
        private val SPOTIFY_PENDING_VERIFIER = stringPreferencesKey("spotify_pending_verifier")
        private val SPOTIFY_PENDING_STATE = stringPreferencesKey("spotify_pending_state")
        private val SPOTIFY_USER_ID = stringPreferencesKey("spotify_user_id")
        private val SPOTIFY_DISPLAY_NAME = stringPreferencesKey("spotify_display_name")
        private val SPOTIFY_COUNTRY = stringPreferencesKey("spotify_country")
        private val SPOTIFY_PRODUCT = stringPreferencesKey("spotify_product")
        private val SPOTIFY_IMAGE_URL = stringPreferencesKey("spotify_image_url")
        private val SPOTIFY_LAST_SYNC_AT = longPreferencesKey("spotify_last_sync_at")

        // The listener's Subsonic server (Navidrome and kin), as JSON. Not in
        // SETTINGS_SYNC_KEYS because it is a sign-in
        // to a server, and stays on the device it was typed into.
        private val SUBSONIC_SERVER = stringPreferencesKey("subsonic_server")
        // The cap on mobile data, in kbps (0 = the original file). Device-local
        // with the server it applies to.
        private val SUBSONIC_CELLULAR_MAX_BITRATE = intPreferencesKey("subsonic_cellular_max_bitrate")

        // Custom API endpoint
        private val CUSTOM_API_ENDPOINT = stringPreferencesKey("custom_api_endpoint")
        private val QOBUZ_INSTANCE_URL = stringPreferencesKey("qobuz_instance_url")
        private val TIDAL_ATMOS_PREFERRED = booleanPreferencesKey("tidal_atmos_preferred")
        private val TIDAL_DOWNLOAD_ATMOS = booleanPreferencesKey("tidal_download_atmos")
        private val DEV_MODE_ENABLED = booleanPreferencesKey("dev_mode_enabled")
        private val API_SERVERS = stringPreferencesKey("api_servers")
        // Device-local, like the Subsonic sign-in: never in SETTINGS_SYNC_KEYS.
        private val API_SERVER_PASSWORDS = stringPreferencesKey("api_server_passwords")
        // The TrypT HiFi server Tryptify Stream put under Connections, so it is taken
        // out again (with its pass) when Tryptify Stream ends. Device-local, like the
        // passwords: never in SETTINGS_SYNC_KEYS.
        private val HIFI_PRO_SERVER = stringPreferencesKey("hifi_pro_server")
        // What Tryptify Stream last heard from Cloud (the status, when the pass ends,
        // whose it is), as HifiProAccess writes it. Device-local for the same
        // reason: never in SETTINGS_SYNC_KEYS.
        private val HIFI_PRO_STATE = stringPreferencesKey("hifi_pro_state")
        // What the in-app assistant kept (the listener's own API key and
        // their choice of model), from the builds that had one. Nothing reads
        // them now: [forgetAssistantKey] takes them off the phone.
        private val RETIRED_ASSISTANT_KEY = stringPreferencesKey("claude_api_key")
        private val RETIRED_ASSISTANT_MODEL = stringPreferencesKey("claude_model")

        // Lyrics 3D appearance (legacy per-field keys, read for migration only)
        private val LYRICS_3D_ROTATION = floatPreferencesKey("lyrics_3d_rotation")
        private val LYRICS_3D_WAVE_SPEED = floatPreferencesKey("lyrics_3d_wave_speed")
        private val LYRICS_3D_SHADOW_DEPTH = floatPreferencesKey("lyrics_3d_shadow_depth")
        private val LYRICS_BASS_REACT = floatPreferencesKey("lyrics_bass_react")
        // Full Player Visuals Studio settings as one JSON blob (takes precedence).
        private val LYRICS_FX_JSON = stringPreferencesKey("lyrics_fx_json")
        // Visual settings that follow the music (a JSON array of VisualLink),
        // and the one switch that pauses every music link at once.
        private val VISUAL_LINKS_JSON = stringPreferencesKey("visual_links_json")
        private val MUSIC_LINKS_PAUSED = booleanPreferencesKey("music_links_paused")
        // The look as it was before the last theme pack was applied, for its
        // undo. Device-local on purpose, and so not in SETTINGS_SYNC_KEYS: it
        // is state, not a choice, and another device has its own look to undo.
        private val THEME_PACK_UNDO_JSON = stringPreferencesKey("theme_pack_undo_json")
        private val GLOBE_FX_JSON = stringPreferencesKey("globe_fx_json")
        // User-saved Lyrics FX presets (a JSON array of {name, settings}).
        private val LYRICS_FX_CUSTOM_PRESETS_JSON = stringPreferencesKey("lyrics_fx_custom_presets_json")
        // Player-chrome (transport button) liquid-glass settings, one JSON blob.
        private val PLAYER_GLASS_JSON = stringPreferencesKey("player_glass_json")
        // User-saved Player Glass themes (a JSON array of {name, settings}).
        private val PLAYER_GLASS_CUSTOM_PRESETS_JSON = stringPreferencesKey("player_glass_custom_presets_json")
        // Mini-player liquid-glass settings — same shape as PLAYER_GLASS_JSON but
        // tuned independently (Player Visuals Studio › "Mini Player" tab).
        private val MINI_PLAYER_GLASS_JSON = stringPreferencesKey("mini_player_glass_json")
        private val WAVE_CANDY_JSON = stringPreferencesKey("wave_candy_json")
        private val SPECTRUM_WATERFALL_JSON = stringPreferencesKey("spectrum_waterfall_json")
        private val SPECTROGRAM_3D_JSON = stringPreferencesKey("spectrogram_3d_json")

        // Atmos renderer profile (mode / target layout / HRTF profile). Kept
        // device-local — the layout tracks the connected DAC and the HRTF is a
        // local measurement — so it is deliberately NOT in SETTINGS_SYNC_KEYS.
        private val RENDERER_PROFILE_JSON = stringPreferencesKey("renderer_profile_json")
        // The mixer's spatial map: where each channel of a multichannel bed sits.
        private val SPATIAL_PLACEMENT_JSON = stringPreferencesKey("spatial_placement_json")

        // Player / display
        private val PLAYER_DYNAMIC_COLOR = booleanPreferencesKey("player_dynamic_color")
        private val PLAYER_BLURRED_BACKGROUND = booleanPreferencesKey("player_blurred_background")
        // The bar only ever shows the tabs or the mini player, never both stacked.
        private val MINI_PLAYER_HIDE_WITH_TABS = booleanPreferencesKey("mini_player_hide_with_tabs")
        // Device-local: which bars a panel has and whether you want them is a
        // property of the phone in your hand, not of the account. Deliberately
        // absent from SETTINGS_SYNC_KEYS.
        private val IMMERSIVE_FULL_SCREEN = booleanPreferencesKey("immersive_full_screen")

        // Low performance mode. The automatic DeviceTier already trims effects on
        // weak hardware; these are the user's own override, for a flagship on a
        // long day out or a GPU whose driver hates the AGSL glass shader.
        // LOW_PERFORMANCE_MODE is a convenience master: it has no independent
        // effect, it just reads/writes the three real switches together.
        // Discover's "familiar ↔ adventurous" knob, 0..1. Synced: unlike the
        // performance switches this is taste, not hardware, and it should
        // follow the listener between devices.

        // Genres the listener has hearted on the map. Taste, like the knob
        // above, so it syncs. The recents beside it are history and stay local,
        // matching how the app treats play history everywhere else.
        private val DISCOVERY_HEARTED_GENRES = stringSetPreferencesKey("discovery_hearted_genres")
        private val FAVOURITE_STATIONS = stringSetPreferencesKey("world_radio_favourite_stations")
        private val DISCOVERY_RECENT_GENRES = stringPreferencesKey("discovery_recent_genres")
        // Every genre ever opened or played from Discover or the map: the
        // galaxy's "explored" count. Device state, not a choice, so not synced.
        private val DISCOVERY_EXPLORED_GENRES = stringSetPreferencesKey("discovery_explored_genres")
        // "<epoch day>|<genre id>": today's discovery, held for the whole day.
        private val DISCOVERY_TODAY_PICK = stringPreferencesKey("discovery_today_pick")
        private val DISCOVERY_SORT = stringPreferencesKey("discovery_sort")
        // Which catalogue Discover finds its music on: an ApiService name.
        // Device-local, like the APIs it depends on being reachable from here.
        private val DISCOVERY_SERVICE = stringPreferencesKey("discovery_service")
        private val GALAXY_VISUALS_JSON = stringPreferencesKey("galaxy_visuals_json")
        private val GENRE_MAP_3D = booleanPreferencesKey("genre_map_3d")
        // Epoch day of the newest release the radar has shown; newer ones are NEW.
        private val RELEASE_RADAR_SEEN_THROUGH = longPreferencesKey("release_radar_seen_through")

        /** How many genres the "recently played" rail remembers. */
        private const val MAX_RECENT_GENRES = 12

        private val LOW_PERFORMANCE_MODE = booleanPreferencesKey("low_performance_mode")
        private val DISABLE_ANIMATIONS = booleanPreferencesKey("disable_animations")
        private val LEGACY_PLAYER = booleanPreferencesKey("legacy_player")
        private val DISABLE_LIQUID_GLASS = booleanPreferencesKey("disable_liquid_glass")
        private val FRAME_RATE_LIMIT = intPreferencesKey("frame_rate_limit")
        // Settings › System › Performance › Rendering quality (RenderQuality.id).
        // Per-device, like the frame rate limit: not in SETTINGS_SYNC_KEYS.
        private val RENDER_QUALITY = stringPreferencesKey("render_quality")
        private val SHOW_FPS_COUNTER = booleanPreferencesKey("show_fps_counter")
        // Settings › System › Performance: frosted panes blur a small backdrop
        // (GlassFrostEffect). This phone's own, so not synced.
        private val SMALL_FROST_BACKDROP = booleanPreferencesKey("small_frost_backdrop")

        // Interface
        private val GAPLESS_PLAYBACK = booleanPreferencesKey("gapless_playback")
        private val GAPLESS_NO_RESAMPLE = booleanPreferencesKey("gapless_no_resample")
        private val CONTINUE_INTO_NEXT_LIST = booleanPreferencesKey("continue_into_next_list")
        private val WHATS_NEW_SEEN_VERSION = intPreferencesKey("whats_new_seen_version")
        private val WHATS_NEW_NEVER_SHOW = booleanPreferencesKey("whats_new_never_show")
        private val DONATE_PLAYS_SINCE_PROMPT = intPreferencesKey("donate_plays_since_prompt")
        private val DONATE_NEVER_SHOW = booleanPreferencesKey("donate_never_show")
        private val UPDATE_LAST_CHECKED_AT = longPreferencesKey("update_last_checked_at")
        private val UPDATE_LATEST_VERSION = stringPreferencesKey("update_latest_version")
        private val UPDATE_LATEST_URL = stringPreferencesKey("update_latest_url")
        private val UPDATE_DISMISSED_VERSION = stringPreferencesKey("update_dismissed_version")
        private val SHOW_EXPLICIT_BADGES = booleanPreferencesKey("show_explicit_badges")
        private val ROW_BADGE_SOURCE = booleanPreferencesKey("row_badge_source")
        private val ROW_BADGE_QUALITY = booleanPreferencesKey("row_badge_quality")
        private val ROW_BADGE_FORMAT = booleanPreferencesKey("row_badge_format")
        private val ROW_BADGE_DOWNLOAD = booleanPreferencesKey("row_badge_download")
        private val ROW_BADGE_DURATION = booleanPreferencesKey("row_badge_duration")

        // Audio extras
        private val NORMALIZATION_ENABLED = booleanPreferencesKey("normalization_enabled")
        // ReplayGain (audio/replaygain): the mode's name and the pre-amp in dB.
        private val REPLAYGAIN_MODE = stringPreferencesKey("replaygain_mode")
        // Replaced by the target; read once more for a listener who chose one.
        private val REPLAYGAIN_PREAMP_DB = floatPreferencesKey("replaygain_preamp_db")
        private val REPLAYGAIN_TARGET_LUFS = floatPreferencesKey("replaygain_target_lufs")
        private val CROSSFADE_DURATION = intPreferencesKey("crossfade_duration")

        // Downloads
        private val DOWNLOAD_QUALITY = stringPreferencesKey("download_quality")
        private val DOWNLOAD_FOLDER_URI = stringPreferencesKey("download_folder_uri")

        // Playback speed
        private val PLAYBACK_SPEED = stringPreferencesKey("playback_speed")
        // The lyrics editor's speed while words are tapped in (SpeedOverride).
        private val LYRICS_WORD_SPEED = stringPreferencesKey("lyrics_word_speed")
        private val PRESERVE_PITCH = booleanPreferencesKey("preserve_pitch")
        private val PITCH_SEMITONES = stringPreferencesKey("pitch_semitones")
        // Which algorithm transposes, and how big a grain it uses. A taste
        // rather than a fact about the hardware, so both travel with the
        // account like the rest of the playback settings.
        private val PITCH_ENGINE = stringPreferencesKey("pitch_engine")
        private val PITCH_QUALITY = stringPreferencesKey("pitch_quality")
        private val SPEED_UNIT_SEMITONES = booleanPreferencesKey("speed_unit_semitones")
        // BPM as the speed unit. A key of its own beside the semitone one rather
        // than widening that to three values: a build from before it reads the
        // semitone key alone and falls back cleanly.
        private val SPEED_UNIT_BPM = booleanPreferencesKey("speed_unit_bpm")

        // Appearance extras
        private val FONT_SCALE = floatPreferencesKey("font_scale")
        // When true, FONT_SCALE is ignored and the OS accessibility font size is
        // used instead (Configuration.fontScale).
        private val FONT_SCALE_FOLLOW_SYSTEM = booleanPreferencesKey("font_scale_follow_system")
        private val CUSTOM_FONT_URI = stringPreferencesKey("custom_font_uri")
        // The Fonts page's typography table. Device-local, like the font it
        // names: an imported font is a path on this phone.
        private val TYPOGRAPHY_JSON = stringPreferencesKey("typography_json")

        // Parity features
        private val VISUALIZER_SENSITIVITY = intPreferencesKey("visualizer_sensitivity")
        private val VISUALIZER_BRIGHTNESS = intPreferencesKey("visualizer_brightness")
        private val ROMAJI_LYRICS = booleanPreferencesKey("romaji_lyrics")
        private val LYRICS_WORD_PROVIDER = stringPreferencesKey("lyrics_word_provider")
        private val DOWNLOAD_LYRICS = booleanPreferencesKey("download_lyrics")
        private val AUTO_DOWNLOAD_LIKED = booleanPreferencesKey("auto_download_liked")
        private val NOW_PLAYING_VIEW_MODE = stringPreferencesKey("now_playing_view_mode")
        // The cover's own view (Spectrum or Wave Candy), by its name. Until
        // 2026-12-10 it could also be the 3D spectrogram (see splitCoverViews).
        private val COVER_VISUAL = stringPreferencesKey("cover_visual")
        // The 3D spectrogram behind the player, on or off: its own switch,
        // beside the cover's view, since 2026-12-10.
        private val SPECTROGRAM_3D_ON = booleanPreferencesKey("spectrogram_3d_on")
        private val VISUALIZER_ENGINE_ENABLED = booleanPreferencesKey("visualizer_engine_enabled")
        private val VISUALIZER_AUTO_SHUFFLE = booleanPreferencesKey("visualizer_auto_shuffle")
        private val VISUALIZER_PRESET_ID = stringPreferencesKey("visualizer_preset_id")
        private val VISUALIZER_ROTATION_SECONDS = intPreferencesKey("visualizer_rotation_seconds")
        private val VISUALIZER_PRESET_ROTATION_MODE = stringPreferencesKey("visualizer_preset_rotation_mode")
        // Which rotating mode to come back to when the player's on/off chip is
        // switched back on. Stored rather than remembered, because the chip
        // writing Off is exactly what makes the choice unreadable afterwards.
        private val VISUALIZER_PRESET_ROTATION_LAST =
            stringPreferencesKey("visualizer_preset_rotation_last")
        // Not the old "visualizer_texture_size": that held pixels, and nothing read it.
        private val VISUALIZER_RESOLUTION = intPreferencesKey("visualizer_resolution_percent")
        private val VISUALIZER_SKIP_UNSEEN = booleanPreferencesKey("visualizer_skip_unseen")
        private val VISUALIZER_SQUARE_CANVAS = booleanPreferencesKey("visualizer_square_canvas")
        private val VISUALIZER_MESH_X = intPreferencesKey("visualizer_mesh_x")
        private val VISUALIZER_MESH_Y = intPreferencesKey("visualizer_mesh_y")
        private val VISUALIZER_AUDIO_DELAY_MS = intPreferencesKey("visualizer_audio_delay_ms")
        private val VISUALIZER_VSYNC_ENABLED = booleanPreferencesKey("visualizer_vsync_enabled")
        private val VISUALIZER_SHOW_FPS = booleanPreferencesKey("visualizer_show_fps")
        private val VISUALIZER_FULLSCREEN = booleanPreferencesKey("visualizer_fullscreen")
        private val VISUALIZER_TOUCH_WAVEFORM = booleanPreferencesKey("visualizer_touch_waveform")
        // Ambient overlay — MilkDrop composited into the player background
        // rather than replacing the artwork. See AmbientVisualizerSettings.
        private val VISUALIZER_OVERLAY_ENABLED = booleanPreferencesKey("visualizer_overlay_enabled")
        private val VISUALIZER_OVERLAY_OPACITY = intPreferencesKey("visualizer_overlay_opacity")
        private val VISUALIZER_OVERLAY_BLACK_POINT = intPreferencesKey("visualizer_overlay_black_point")
        private val VISUALIZER_OVERLAY_BLEND = stringPreferencesKey("visualizer_overlay_blend")
        private val VISUALIZER_OVERLAY_HIDE_COVER = booleanPreferencesKey("visualizer_overlay_hide_cover")
        private val VISUALIZER_FROM_FAVORITES = booleanPreferencesKey("visualizer_from_favorites")
        private val VISUALIZER_FAVORITE_PRESETS = stringSetPreferencesKey("visualizer_favorite_presets")
        // Presets this device crashed on, as paths relative to the preset root.
        // Never synced: a preset that kills one phone's GPU driver can be fine
        // on the next.
        private val VISUALIZER_CRASHED_PRESETS = stringSetPreferencesKey("visualizer_crashed_presets")

        // Radio ranking weights, all scored on-device by LocalRadioPlanner.
        private val RADIO_WEIGHT_LOCAL_LIBRARY = floatPreferencesKey("radio_weight_local_library")
        private val RADIO_WEIGHT_QOBUZ = floatPreferencesKey("radio_weight_qobuz")
        private val RADIO_WEIGHT_SPOTIFY_DISCOVERY = floatPreferencesKey("radio_weight_spotify_discovery")
        private val RADIO_WEIGHT_CANONICAL_VERSION_BIAS = floatPreferencesKey("radio_weight_canonical_version_bias")
        private val RADIO_WEIGHT_NOVELTY = floatPreferencesKey("radio_weight_novelty")
        private val RADIO_WEIGHT_FAMILIARITY = floatPreferencesKey("radio_weight_familiarity")
        private val RADIO_WEIGHT_ARTIST_SIMILARITY = floatPreferencesKey("radio_weight_artist_similarity")
        private val RADIO_WEIGHT_GENRE_TAG_SIMILARITY = floatPreferencesKey("radio_weight_genre_tag_similarity")
        private val RADIO_WEIGHT_ERA_CONSISTENCY = floatPreferencesKey("radio_weight_era_consistency")
        private val RADIO_WEIGHT_AVOID_RECENTLY_PLAYED = floatPreferencesKey("radio_weight_avoid_recently_played")
        private val RADIO_WEIGHT_DISCOVERY_DISTANCE = floatPreferencesKey("radio_weight_discovery_distance")

        // The Spotify account the app no longer has: kept only to delete them
        // from installs that signed in (clearRetiredSpotifySignIn).
        private val SPOTIFY_ACCESS_TOKEN = stringPreferencesKey("spotify_access_token")
        private val SPOTIFY_REFRESH_TOKEN = stringPreferencesKey("spotify_refresh_token")
        private val SPOTIFY_TOKEN_EXPIRES_AT = longPreferencesKey("spotify_token_expires_at")
        private val SPOTIFY_USER_NAME = stringPreferencesKey("spotify_user_name")

        // EQ / AutoEQ
        private val EQ_TUTORIAL_SEEN = booleanPreferencesKey("eq_tutorial_seen")
        private val EQ_ENABLED = booleanPreferencesKey("eq_enabled")
        private val EQ_ACTIVE_PRESET_ID = stringPreferencesKey("eq_active_preset_id")
        private val EQ_TARGET_ID = stringPreferencesKey("eq_target_id")
        private val EQ_PREAMP = doublePreferencesKey("eq_preamp")
        private val EQ_BANDS_JSON = stringPreferencesKey("eq_bands_json")
        // Per-ear AutoEQ: right-channel bands + the 2-channel switch. The R
        // list persists even while the switch is off, so toggling stereo off
        // and back on is non-destructive.
        private val EQ_BANDS_R_JSON = stringPreferencesKey("eq_bands_r_json")
        // Per-device AutoEQ: output key -> preset id, and the named devices seen.
        private val EQ_OUTPUT_ASSIGNMENTS_JSON = stringPreferencesKey("eq_output_assignments_json")
        private val EQ_KNOWN_OUTPUTS_JSON = stringPreferencesKey("eq_known_outputs_json")
        // How late each output plays (OutputSync), by OutputId.key. Kept on this
        // phone, never synced: another phone's Bluetooth is another delay.
        private val OUTPUT_SYNC_JSON = stringPreferencesKey("output_sync_ms_json")
        private val OUTPUT_SYNC_MIGRATED = booleanPreferencesKey("output_sync_migrated")
        private val EQ_STEREO_MODE = booleanPreferencesKey("eq_stereo_mode")
        private val EQ_MEASUREMENT_R_JSON = stringPreferencesKey("eq_measurement_r_json")
        private val EQ_CUSTOM_TARGETS_JSON = stringPreferencesKey("eq_custom_targets_json")
        private val EQ_SELECTED_HEADPHONE_ID = stringPreferencesKey("eq_selected_headphone_id")
        private val EQ_SELECTED_HEADPHONE_NAME = stringPreferencesKey("eq_selected_headphone_name")
        private val EQ_MEASUREMENT_JSON = stringPreferencesKey("eq_measurement_json")
        private val EQ_UPLOADED_HEADPHONES_JSON = stringPreferencesKey("eq_uploaded_headphones_json")
        // Automatic preamp: preamp tracks -(largest band boost) so the filter
        // sum can never push the signal above 0 dBFS. Manual slider disabled
        // while on.
        private val EQ_AUTO_PREAMP = booleanPreferencesKey("eq_auto_preamp")
        // System-wide AutoEQ: apply the correction to ALL device audio via a
        // global output-mix effect (Wavelet-style), not just this app's playback.
        private val SYSTEM_WIDE_AUTOEQ_ENABLED = booleanPreferencesKey("system_wide_autoeq_enabled")
        // The Shizuku mode of system-wide. Deliberately NOT in
        // SETTINGS_SYNC_KEYS: it rests on an app installed and allowed on
        // this phone, and means nothing on another.
        private val SYSTEM_WIDE_PEQ_SHIZUKU = booleanPreferencesKey("system_wide_peq_shizuku")
        // The Crossfeed page: Off, Crossfeed or Room and their settings
        // (CrossfeedState.encode). Not synced: the Room's HRTF is a file on
        // this phone.
        private val CROSSFEED_JSON = stringPreferencesKey("crossfeed_json")
        // Its setup steps were read to the end on this phone. Not synced
        // either: the steps are about this phone's Shizuku.
        private val SHIZUKU_PEQ_STEPS_SEEN = booleanPreferencesKey("shizuku_peq_steps_seen")
        // Bass/treble tone shelves layered after the AutoEQ in that same effect.
        private val SYSTEM_TONE_CONTROLS_JSON = stringPreferencesKey("system_tone_controls_json")

        // Parametric EQ (independent of AutoEQ)
        private val PARAM_EQ_ENABLED = booleanPreferencesKey("param_eq_enabled")
        private val PARAM_EQ_ACTIVE_PRESET_ID = stringPreferencesKey("param_eq_active_preset_id")
        private val PARAM_EQ_PREAMP = doublePreferencesKey("param_eq_preamp")
        private val PARAM_EQ_BANDS_JSON = stringPreferencesKey("param_eq_bands_json")

        // Library / Local Media
        private val EXCLUDED_PATHS_JSON = stringPreferencesKey("excluded_paths_json")
        private val FOLDER_TREE_REBUILD = intPreferencesKey("folder_tree_rebuild_version")
        private val MUSICAL_TAGS_BACKFILL = intPreferencesKey("musical_tags_backfill_version")
        private val USER_FOLDER_ROOTS_JSON = stringPreferencesKey("user_folder_roots_json")
        // Device-local, not in SETTINGS_SYNC_KEYS: the titles are written into
        // this device's library by its scanner, so the switch has to stay next
        // to the scan that applied it.
        private val LOCAL_TITLE_FROM_FILENAME = booleanPreferencesKey("local_title_from_filename")
        private val LOCAL_TITLE_MODE_SCANNED = booleanPreferencesKey("local_title_mode_scanned")
        private val LOCAL_NUMBERING_HEAL_SCANNED = intPreferencesKey("local_numbering_heal_scanned")
        private val LOCAL_TAG_READER_SCANNED = intPreferencesKey("local_tag_reader_scanned")

        // DSP Mixer
        private val DSP_ENABLED = booleanPreferencesKey("dsp_enabled")
        private val DSP_STATE_JSON = stringPreferencesKey("dsp_state_json")
        private val MIXER_CHANNEL_DYNAMIC = booleanPreferencesKey("mixer_channel_dynamic")
        private val DSP_BLOCK_SIZE = intPreferencesKey("dsp_block_size")
        private val DSP_SPREAD_CHANNELS = booleanPreferencesKey("dsp_spread_channels")
        private val DOWNLOAD_QUEUE_JSON = stringPreferencesKey("download_queue_json")

        // One-shot marker for the move of the cover store out of cacheDir.
        // Deliberately NOT in SETTINGS_SYNC_KEYS: it describes this device's
        // filesystem, and syncing it would tell a fresh device the move had
        // already happened there.
        private val ARTWORK_STORE_MIGRATED = booleanPreferencesKey("artwork_store_migrated")
        private val USB_EXCLUSIVE_BIT_PERFECT_ENABLED =
            booleanPreferencesKey("usb_exclusive_bit_perfect_enabled")
        private val MULTICHANNEL_DOWNMIX_ENABLED =
            booleanPreferencesKey("multichannel_downmix_enabled")
        private val HIRES_HAL_OUTPUT_ENABLED = booleanPreferencesKey("hires_hal_output_enabled")
        private val IGNORE_AUDIO_FOCUS = booleanPreferencesKey("ignore_audio_focus")
        // Powers of two mirroring the user-facing chip row in Settings.
        // Native engine's static MAX_BLOCK_SIZE caps the largest entry; bump
        // both together if you add another step.
        val DSP_BLOCK_SIZES = listOf(128, 256, 512, 1024, 2048, 4096, 8192, 16384)

        // Library tab order
        private val LIBRARY_TAB_ORDER = stringPreferencesKey("library_tab_order")

        // The flat page order, and the pages grayed out of it.
        //
        // LIBRARY_TAB_ORDER above is neither reused nor retired. It is still read
        // once, to work out what an install that predates PAGE_ORDER was already
        // looking at, and an older build of the app on another device still syncs
        // and honours it. Writing the seven flat ids into it instead would hand
        // that older build "home" and "discover" as library sections — silently
        // dropped there, then written back without them, at which point this
        // device's migration would fire again and drag Home back to the front.
        private val PAGE_ORDER = stringPreferencesKey("page_order")
        private val HIDDEN_PAGES = stringSetPreferencesKey("hidden_pages")
        // The two pages between Home and Library in the nav bar, comma-separated.
        private val NAV_BAR_SLOTS = stringPreferencesKey("nav_bar_slots")

        // Library sort selections (serialized "<KEY>:asc" / "<KEY>:desc")
        private val SONG_SORT = stringPreferencesKey("library_song_sort")
        private val ALBUM_SORT = stringPreferencesKey("library_album_sort")
        private val ARTIST_SORT = stringPreferencesKey("library_artist_sort")
        private val FOLDER_SORT = stringPreferencesKey("library_folder_sort")
        private val PLAYLIST_SORT = stringPreferencesKey("library_playlist_sort")
        private val LEGACY_BYPASS_VOLUME_RESET = booleanPreferencesKey("legacy_bypass_volume_reset")

        // Car mode
        private val CAR_MODE_BAND_COUNT = intPreferencesKey("car_mode_band_count")

        // Search
        private val SEARCH_HISTORY_JSON = stringPreferencesKey("search_history_json")
        private val RADIO_SEARCH_HISTORY_JSON = stringPreferencesKey("radio_search_history_json")

        // Spectrum analyzer
        private val SPECTRUM_ANALYZER_ENABLED = booleanPreferencesKey("spectrum_analyzer_enabled")
        private val SPECTRUM_SHOW_ON_NOW_PLAYING = booleanPreferencesKey("spectrum_show_on_now_playing")
        private val SPECTRUM_FFT_SIZE = intPreferencesKey("spectrum_fft_size")

        // Device / session (Supabase sync)
        private val DEVICE_LOCAL_ID = stringPreferencesKey("device_local_id")
        private val DEVICE_REMOTE_ID = stringPreferencesKey("device_remote_id")

        // Onboarding
        private val ONBOARDING_COMPLETE = booleanPreferencesKey("onboarding_complete")

        // ── Settings cloud-sync allow-list ───────────────────────────────────
        // ONLY these preferences are exported to the user's Supabase settings
        // row. It is an allow-list on purpose: anything NOT here (auth tokens &
        // OAuth secrets, device ids, per-device GPU/fps tuning, device-local
        // file/SAF paths, caches, transient player state, one-shot flags, and
        // the legacy lyrics keys superseded by LYRICS_FX_JSON) never leaves the
        // device — and a newly added key defaults to "not synced" until it's
        // deliberately added here.
        // Quality, one key per service and setting: quality_tidal_wifi,
        // quality_qobuz_download, ... (see ServiceQuality).
        private fun serviceQualityKey(service: ApiService, setting: ServiceQuality.Setting) =
            stringPreferencesKey("quality_${service.name.lowercase()}_${setting.name.lowercase()}")
        private val SERVICE_QUALITY_KEYS: List<Preferences.Key<String>> =
            ServiceQuality.services.flatMap { service ->
                ServiceQuality.Setting.entries.map { serviceQualityKey(service, it) }
            }

        /**
         * The sign-ins this file holds, each sealed with a key in Android's
         * keystore ([tf.monochrome.android.data.security.SecretBox]): read
         * through `secrets.open`, written through [sealed]. None is ever in
         * [SETTINGS_SYNC_KEYS] (`SealedSecretsTest`): a sealed value opens on
         * this phone only. A sign-in kept in a new key belongs here too.
         */
        val SEALED_KEYS: Set<Preferences.Key<String>> = setOf(
            LASTFM_SESSION_KEY, LASTFM_API_SECRET, LISTENBRAINZ_TOKEN,
            SUBSONIC_SERVER, API_SERVER_PASSWORDS,
            SPOTIFY_SYNC_REFRESH_TOKEN, SPOTIFY_SYNC_ACCESS_TOKEN, SPOTIFY_PENDING_VERIFIER,
        )

        val SETTINGS_SYNC_KEYS: Set<Preferences.Key<*>> = setOf(
            WIFI_QUALITY, CELLULAR_QUALITY,
            THEME, THEME_PAPER, DYNAMIC_COLORS,
            DYNAMIC_COLORS_MENUS, DYNAMIC_COLORS_KEEP_BACKGROUND, APP_TV_SHADER, APP_TV_TUNING, APP_TV_TARGET, COLOR_TRANSITION_MS,
            CUSTOM_THEME_ENABLED, CUSTOM_ACCENT, CUSTOM_BACKGROUND,
            FONT_SCALE, FONT_SCALE_FOLLOW_SYSTEM,
            GAPLESS_PLAYBACK, GAPLESS_NO_RESAMPLE, CONTINUE_INTO_NEXT_LIST, SHOW_EXPLICIT_BADGES,
            ROW_BADGE_SOURCE, ROW_BADGE_QUALITY, ROW_BADGE_FORMAT, ROW_BADGE_DOWNLOAD, ROW_BADGE_DURATION,
            NORMALIZATION_ENABLED, REPLAYGAIN_MODE, REPLAYGAIN_PREAMP_DB, REPLAYGAIN_TARGET_LUFS, CROSSFADE_DURATION, MULTICHANNEL_DOWNMIX_ENABLED,
            PLAYBACK_SPEED, PRESERVE_PITCH, PITCH_SEMITONES, SPEED_UNIT_SEMITONES, SPEED_UNIT_BPM,
            PITCH_ENGINE, PITCH_QUALITY,
            DOWNLOAD_QUALITY, DOWNLOAD_LYRICS, AUTO_DOWNLOAD_LIKED,
            LASTFM_ENABLED, LASTFM_USERNAME, LISTENBRAINZ_ENABLED,
            CUSTOM_API_ENDPOINT, QOBUZ_INSTANCE_URL, API_SERVERS, DEV_MODE_ENABLED,
            NOW_PLAYING_VIEW_MODE, COVER_VISUAL, SPECTROGRAM_3D_ON, PLAYER_DYNAMIC_COLOR, PLAYER_BLURRED_BACKGROUND,
            MINI_PLAYER_HIDE_WITH_TABS,
            ROMAJI_LYRICS, LYRICS_WORD_PROVIDER,
            LYRICS_FX_JSON, LYRICS_FX_CUSTOM_PRESETS_JSON, GLOBE_FX_JSON, PLAYER_GLASS_JSON,
            VISUAL_LINKS_JSON, MUSIC_LINKS_PAUSED,
            PLAYER_GLASS_CUSTOM_PRESETS_JSON, MINI_PLAYER_GLASS_JSON, WAVE_CANDY_JSON,
            SPECTRUM_WATERFALL_JSON, SPECTROGRAM_3D_JSON,
            VISUALIZER_SENSITIVITY, VISUALIZER_BRIGHTNESS, VISUALIZER_AUDIO_DELAY_MS,
            // Not VISUALIZER_PRESET_ID: it is the preset on screen, rewritten on
            // every Next on the visualizer and every per-track rotation, and each
            // rewrite was a full settings read and write against Supabase — the
            // largest single source of API traffic. The favourites and the
            // rotation settings below are the choices worth carrying across.
            VISUALIZER_ENGINE_ENABLED,
            VISUALIZER_ROTATION_SECONDS, VISUALIZER_PRESET_ROTATION_MODE,
            VISUALIZER_PRESET_ROTATION_LAST,
            VISUALIZER_SHOW_FPS, VISUALIZER_FULLSCREEN,
            VISUALIZER_TOUCH_WAVEFORM, VISUALIZER_FAVORITE_PRESETS,
            SPECTRUM_ANALYZER_ENABLED, SPECTRUM_SHOW_ON_NOW_PLAYING, SPECTRUM_FFT_SIZE,
            EQ_ENABLED, EQ_ACTIVE_PRESET_ID, EQ_TARGET_ID, EQ_PREAMP, EQ_BANDS_JSON,
            EQ_CUSTOM_TARGETS_JSON, EQ_SELECTED_HEADPHONE_ID, EQ_SELECTED_HEADPHONE_NAME,
            EQ_UPLOADED_HEADPHONES_JSON, EQ_AUTO_PREAMP,
            EQ_BANDS_R_JSON, EQ_STEREO_MODE, SYSTEM_TONE_CONTROLS_JSON,
            PARAM_EQ_ENABLED, PARAM_EQ_ACTIVE_PRESET_ID, PARAM_EQ_PREAMP, PARAM_EQ_BANDS_JSON,
            DSP_ENABLED, DSP_STATE_JSON, MIXER_CHANNEL_DYNAMIC,
            LIBRARY_TAB_ORDER, PAGE_ORDER, HIDDEN_PAGES, NAV_BAR_SLOTS, CAR_MODE_BAND_COUNT,
            RADIO_WEIGHT_LOCAL_LIBRARY, RADIO_WEIGHT_QOBUZ, RADIO_WEIGHT_SPOTIFY_DISCOVERY,
            RADIO_WEIGHT_CANONICAL_VERSION_BIAS, RADIO_WEIGHT_NOVELTY, RADIO_WEIGHT_FAMILIARITY,
            RADIO_WEIGHT_ARTIST_SIMILARITY, RADIO_WEIGHT_GENRE_TAG_SIMILARITY,
            RADIO_WEIGHT_ERA_CONSISTENCY,
            RADIO_WEIGHT_AVOID_RECENTLY_PLAYED, RADIO_WEIGHT_DISCOVERY_DISTANCE,
            DISCOVERY_HEARTED_GENRES,
            DISCOVERY_SORT,
        ) + SERVICE_QUALITY_KEYS +
            // Folded in from the registry rather than restated here, so the two
            // lists cannot disagree: a flag is on the allow-list because it
            // declares FlagSync.ACCOUNT, and a device-local one cannot arrive by
            // being pasted into the wrong list.
            FeatureFlag.ACCOUNT_SCOPED_KEYS
        private val SETTINGS_SYNC_KEY_NAMES: Set<String> = SETTINGS_SYNC_KEYS.map { it.name }.toSet()
    }

    private val json = Json { ignoreUnknownKeys = true }

    // Audio Quality — per service. Each catalogue streams and downloads in its
    // own setting, in its own terms (see ServiceQuality). A setting never
    // chosen falls back to the old single one for that slot (wifi_quality,
    // cellular_quality, download_quality), so an upgrade starts every service
    // where the one global choice was, snapped to the nearest tier it offers.
    fun quality(service: ApiService, setting: ServiceQuality.Setting): Flow<AudioQuality> =
        dataStore.data.map { prefs ->
            val legacy = when (setting) {
                ServiceQuality.Setting.WIFI -> WIFI_QUALITY
                ServiceQuality.Setting.CELLULAR -> CELLULAR_QUALITY
                ServiceQuality.Setting.DOWNLOAD -> DOWNLOAD_QUALITY
            }
            val stored = (prefs[serviceQualityKey(service, setting)] ?: prefs[legacy])
                ?.let { runCatching { AudioQuality.valueOf(it) }.getOrNull() }
            ServiceQuality.coerce(service, setting, stored ?: ServiceQuality.default(setting))
        }.distinctUntilChanged()

    suspend fun setQuality(service: ApiService, setting: ServiceQuality.Setting, quality: AudioQuality) {
        dataStore.edit { it[serviceQualityKey(service, setting)] = ServiceQuality.coerce(service, setting, quality).name }
    }

    // Player state
    val shuffleEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[SHUFFLE_ENABLED] ?: false
    }

    val repeatMode: Flow<Int> = dataStore.data.map { prefs ->
        prefs[REPEAT_MODE] ?: 0
    }

    val volume: Flow<Double> = dataStore.data.map { prefs ->
        // A stored 0.0 silences the app on launch (the slider can't be
        // grabbed if you can't hear what's playing). Treat exact silence
        // as a stale/uninitialised state and fall back to full volume.
        val stored = prefs[VOLUME] ?: 1.0
        if (stored <= 0.0) 1.0 else stored
    }

    suspend fun setRepeatMode(mode: Int) {
        dataStore.edit { it[REPEAT_MODE] = mode }
    }

    suspend fun setVolume(volume: Double) {
        dataStore.edit { it[VOLUME] = volume }
    }

    /**
     * Once per install: the player volume back to full. Until the exclusive
     * USB path got a volume of its own, its volume keys wrote into this
     * preference, which the normal output also plays at, and nothing in the
     * app can raise it again — so a session on a DAC left everything quiet.
     */
    suspend fun resetLegacyBypassVolumeOnce() {
        dataStore.edit {
            if (it[LEGACY_BYPASS_VOLUME_RESET] != true) {
                it[VOLUME] = 1.0
                it[LEGACY_BYPASS_VOLUME_RESET] = true
            }
        }
    }

    // Theme
    val theme: Flow<String> = dataStore.data.map { prefs ->
        prefs[THEME] ?: "monochrome_dark"
    }

    val dynamicColors: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[DYNAMIC_COLORS] ?: false
    }

    suspend fun setTheme(theme: String) {
        dataStore.edit { it[THEME] = theme }
    }

    /**
     * Which paper the light themes are printed on — "crisp" true white, or
     * "warm" off-white. One axis across every light variant rather than a
     * setting per theme: it is a preference about glare and about how a screen
     * should feel, not about Nord.
     */
    val themePaper: Flow<String> = dataStore.data.map { prefs ->
        prefs[THEME_PAPER] ?: "crisp"
    }

    suspend fun setThemePaper(paper: String) {
        dataStore.edit { it[THEME_PAPER] = paper }
    }

    suspend fun setDynamicColors(enabled: Boolean) {
        dataStore.edit { it[DYNAMIC_COLORS] = enabled }
    }

    /**
     * Whether the album palette also drives the app's own accent and ground,
     * not just the player. Off by default: the menus following whatever is
     * playing is a deliberate taste, not the sane default.
     */
    val dynamicColorMenus: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[DYNAMIC_COLORS_MENUS] ?: false
    }

    suspend fun setDynamicColorMenus(enabled: Boolean) {
        dataStore.edit { it[DYNAMIC_COLORS_MENUS] = enabled }
    }

    /**
     * The bypass for the ground half of [dynamicColorMenus]: the accent still
     * follows the cover, the background stays where the theme put it.
     */
    val dynamicColorKeepBackground: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[DYNAMIC_COLORS_KEEP_BACKGROUND] ?: false
    }

    suspend fun setDynamicColorKeepBackground(enabled: Boolean) {
        dataStore.edit { it[DYNAMIC_COLORS_KEEP_BACKGROUND] = enabled }
    }

    /** Settings › Appearance › CRT effect: the look every screen is drawn through, off by default. */
    val appTvShader: Flow<tf.monochrome.android.glyph.engine.GlyphTvShader> = dataStore.data.map { prefs ->
        tf.monochrome.android.glyph.engine.GlyphTvShader.fromId(prefs[APP_TV_SHADER])
    }

    suspend fun setAppTvShader(shader: tf.monochrome.android.glyph.engine.GlyphTvShader) {
        dataStore.edit { it[APP_TV_SHADER] = shader.id }
    }

    /**
     * The CRT effect's sliders, each held to its range; until one is moved,
     * the effect's own default look (CrtPresets.DEFAULT).
     */
    val appTvTuning: Flow<tf.monochrome.android.glyph.engine.GlyphTvTuning> = dataStore.data.map { prefs ->
        prefs[APP_TV_TUNING]?.takeIf { it.isNotBlank() }
            ?.let { tf.monochrome.android.glyph.engine.GlyphTvTuning.decode(it) }
            ?: tf.monochrome.android.glyph.engine.CrtPresets.DEFAULT.tuning
    }

    suspend fun setAppTvTuning(tuning: tf.monochrome.android.glyph.engine.GlyphTvTuning) {
        dataStore.edit { it[APP_TV_TUNING] = tuning.clamped().encode() }
    }

    /** Whether the CRT effect draws over the lyrics only rather than the whole app; the app by default. */
    val appTvOnLyrics: Flow<Boolean> = dataStore.data.map { it[APP_TV_TARGET] == "lyrics" }

    suspend fun setAppTvOnLyrics(lyrics: Boolean) {
        dataStore.edit { it[APP_TV_TARGET] = if (lyrics) "lyrics" else "app" }
    }

    /**
     * How long the album colours take to cross over, in milliseconds.
     *
     * Read it through `ColorBlend.millisFor`, which handles the `-1` an older
     * build wrote here when this followed "Blend Between Tracks".
     */
    val colorTransitionMs: Flow<Int> = dataStore.data.map { prefs ->
        prefs[COLOR_TRANSITION_MS] ?: tf.monochrome.android.ui.theme.ColorBlend.DEFAULT_MS
    }

    suspend fun setColorTransitionMs(millis: Int) {
        dataStore.edit { it[COLOR_TRANSITION_MS] = millis }
    }

    /**
     * Whether the listener's own two colours override the selected preset.
     *
     * Off by default: the presets are the designed path, and a custom scheme is
     * only as good as the pair someone picks. When it is on, [customAccentColor]
     * and [customBackgroundColor] are what the theme is built from.
     */
    val customThemeEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[CUSTOM_THEME_ENABLED] ?: false
    }

    suspend fun setCustomThemeEnabled(enabled: Boolean) {
        dataStore.edit { it[CUSTOM_THEME_ENABLED] = enabled }
    }

    /** The accent for the custom scheme. Defaults to the app's own indigo. */
    val customAccentColor: Flow<Int> = dataStore.data.map { prefs ->
        prefs[CUSTOM_ACCENT] ?: DEFAULT_CUSTOM_ACCENT
    }

    suspend fun setCustomAccentColor(argb: Int) {
        dataStore.edit { it[CUSTOM_ACCENT] = argb }
    }

    /** The ground for the custom scheme; its luminance decides dark vs light. */
    val customBackgroundColor: Flow<Int> = dataStore.data.map { prefs ->
        prefs[CUSTOM_BACKGROUND] ?: DEFAULT_CUSTOM_BACKGROUND
    }

    suspend fun setCustomBackgroundColor(argb: Int) {
        dataStore.edit { it[CUSTOM_BACKGROUND] = argb }
    }

    // Scrobbling - Last.fm
    val lastFmSessionKey: Flow<String?> = dataStore.data.map { prefs ->
        secrets.open(prefs[LASTFM_SESSION_KEY])
    }

    /**
     * The credentials **scrobbling** signs with — the listener's own, or nothing.
     *
     * Deliberately no key built into the app. A scrobble is a write against
     * a named person's listening history, signed with the shared secret, and a
     * secret shipped inside an APK is extractable by anyone who looks: whoever
     * pulled it could sign traffic that Last.fm attributes to this application,
     * and the resulting suspension would land on every listener at once. Each
     * person registers their own pair, so the blast radius of a leak is one
     * account — their own.
     */
    val lastFmApiKey: Flow<String> = dataStore.data.map { prefs ->
        prefs[LASTFM_API_KEY].orEmpty()
    }

    val lastFmApiSecret: Flow<String> = dataStore.data.map { prefs ->
        secrets.open(prefs[LASTFM_API_SECRET]).orEmpty()
    }

    suspend fun setLastFmApiCredentials(apiKey: String, apiSecret: String) {
        dataStore.edit {
            it[LASTFM_API_KEY] = apiKey.trim()
            it[LASTFM_API_SECRET] = sealed(apiSecret.trim())
        }
    }

    val lastFmUsername: Flow<String?> = dataStore.data.map { prefs ->
        prefs[LASTFM_USERNAME]
    }

    val lastFmEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[LASTFM_ENABLED] ?: false
    }

    suspend fun setLastFmSession(sessionKey: String, username: String) {
        dataStore.edit {
            it[LASTFM_SESSION_KEY] = sealed(sessionKey)
            it[LASTFM_USERNAME] = username
            it[LASTFM_ENABLED] = true
        }
    }

    suspend fun clearLastFmSession() {
        dataStore.edit {
            it.remove(LASTFM_SESSION_KEY)
            it.remove(LASTFM_USERNAME)
            it[LASTFM_ENABLED] = false
        }
    }

    // Scrobbling - ListenBrainz
    val listenBrainzToken: Flow<String?> = dataStore.data.map { prefs ->
        secrets.open(prefs[LISTENBRAINZ_TOKEN])
    }

    val listenBrainzEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[LISTENBRAINZ_ENABLED] ?: false
    }

    suspend fun setListenBrainzToken(token: String) {
        dataStore.edit {
            it[LISTENBRAINZ_TOKEN] = sealed(token)
            it[LISTENBRAINZ_ENABLED] = true
        }
    }

    suspend fun clearListenBrainzToken() {
        dataStore.edit {
            it.remove(LISTENBRAINZ_TOKEN)
            it[LISTENBRAINZ_ENABLED] = false
        }
    }

    // --- Discord presence ---
    internal val discordConnection: Flow<Boolean> = dataStore.data.map { prefs ->
        Triple(
            prefs[DISCORD_PRESENCE_ENABLED] ?: false,
            prefs[DISCORD_APPLICATION_ID].orEmpty(),
            prefs[DISCORD_PRESENCE_ANIMATED] ?: true,
        )
    }.distinctUntilChanged().map { it.first }

    val discordApplicationId: Flow<String> = dataStore.data.map { prefs ->
        prefs[DISCORD_APPLICATION_ID].orEmpty()
    }

    val discordPresenceEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[DISCORD_PRESENCE_ENABLED] ?: false
    }

    suspend fun setDiscordApplicationId(applicationId: String) {
        dataStore.edit { it[DISCORD_APPLICATION_ID] = applicationId.trim() }
    }

    suspend fun setDiscordPresenceEnabled(enabled: Boolean) {
        dataStore.edit { it[DISCORD_PRESENCE_ENABLED] = enabled }
    }

    /**
     * Whether the presence card carries the animated spectrum badge.
     *
     * Separate from the presence itself because it is a different thing to want
     * off: the badge is decoration, and someone may want the track shown
     * without a moving graphic on their profile all day.
     */
    val discordPresenceAnimated: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[DISCORD_PRESENCE_ANIMATED] ?: true
    }

    suspend fun setDiscordPresenceAnimated(enabled: Boolean) {
        dataStore.edit { it[DISCORD_PRESENCE_ANIMATED] = enabled }
    }

    // --- Spotify ---
    /** The listener's own dashboard Client ID; blank until they paste one. */
    val spotifyClientId: Flow<String> = dataStore.data.map { prefs ->
        prefs[SPOTIFY_CLIENT_ID].orEmpty()
    }

    suspend fun setSpotifyClientId(clientId: String) {
        dataStore.edit { it[SPOTIFY_CLIENT_ID] = clientId.trim() }
    }

    /** The connected Spotify account, or null when there is none. */
    val spotifyAccount: Flow<tf.monochrome.android.data.spotify.SpotifyAccount?> =
        dataStore.data.map { prefs ->
            val userId = prefs[SPOTIFY_USER_ID] ?: return@map null
            tf.monochrome.android.data.spotify.SpotifyAccount(
                userId = userId,
                displayName = prefs[SPOTIFY_DISPLAY_NAME],
                country = prefs[SPOTIFY_COUNTRY],
                product = prefs[SPOTIFY_PRODUCT],
                imageUrl = prefs[SPOTIFY_IMAGE_URL],
            )
        }

    val spotifyLastSyncAt: Flow<Long?> = dataStore.data.map { prefs ->
        prefs[SPOTIFY_LAST_SYNC_AT]
    }

    /** Everything the Spotify client needs, read once. */
    suspend fun spotifySession(): tf.monochrome.android.data.spotify.SpotifySession {
        val prefs = dataStore.data.first()
        return tf.monochrome.android.data.spotify.SpotifySession(
            clientId = prefs[SPOTIFY_CLIENT_ID].orEmpty(),
            accessToken = secrets.open(prefs[SPOTIFY_SYNC_ACCESS_TOKEN]),
            refreshToken = secrets.open(prefs[SPOTIFY_SYNC_REFRESH_TOKEN]),
            accessExpiresAt = prefs[SPOTIFY_ACCESS_EXPIRES_AT] ?: 0L,
        )
    }

    suspend fun setSpotifyPendingAuth(verifier: String, state: String) {
        dataStore.edit {
            it[SPOTIFY_PENDING_VERIFIER] = sealed(verifier)
            it[SPOTIFY_PENDING_STATE] = state
        }
    }

    /** A redirect can claim only its own attempt, exactly once, even after recreation. */
    suspend fun takeSpotifyVerifier(state: String): String? {
        var verifier: String? = null
        dataStore.edit {
            if (state.isBlank() || it[SPOTIFY_PENDING_STATE] != state) return@edit
            verifier = secrets.open(it[SPOTIFY_PENDING_VERIFIER])
            it.remove(SPOTIFY_PENDING_VERIFIER)
            it.remove(SPOTIFY_PENDING_STATE)
        }
        return verifier
    }

    suspend fun setSpotifyTokens(
        accessToken: String,
        refreshToken: String?,
        accessExpiresAt: Long,
    ) {
        dataStore.edit {
            it[SPOTIFY_SYNC_ACCESS_TOKEN] = sealed(accessToken)
            // Spotify does not always send a new refresh token; the old one
            // stays good until it is replaced or revoked.
            if (!refreshToken.isNullOrBlank()) it[SPOTIFY_SYNC_REFRESH_TOKEN] = sealed(refreshToken)
            it[SPOTIFY_ACCESS_EXPIRES_AT] = accessExpiresAt
        }
    }

    suspend fun setSpotifyAccount(account: tf.monochrome.android.data.spotify.SpotifyAccount) {
        dataStore.edit {
            it[SPOTIFY_USER_ID] = account.userId
            if (account.displayName != null) it[SPOTIFY_DISPLAY_NAME] = account.displayName
            else it.remove(SPOTIFY_DISPLAY_NAME)
            if (account.country != null) it[SPOTIFY_COUNTRY] = account.country
            else it.remove(SPOTIFY_COUNTRY)
            if (account.product != null) it[SPOTIFY_PRODUCT] = account.product
            else it.remove(SPOTIFY_PRODUCT)
            if (account.imageUrl != null) it[SPOTIFY_IMAGE_URL] = account.imageUrl
            else it.remove(SPOTIFY_IMAGE_URL)
        }
    }

    suspend fun setSpotifyLastSyncAt(at: Long) {
        dataStore.edit { it[SPOTIFY_LAST_SYNC_AT] = at }
    }

    /**
     * Disconnect: the tokens and account go, the Client ID stays (it is the
     * listener's dashboard app, not a secret, and reconnecting should not
     * mean pasting it again). Synced library rows are the sync service's to
     * keep or clear; they are the listener's library now.
     */
    suspend fun clearSpotifySession() {
        dataStore.edit {
            it.remove(SPOTIFY_SYNC_REFRESH_TOKEN)
            it.remove(SPOTIFY_SYNC_ACCESS_TOKEN)
            it.remove(SPOTIFY_ACCESS_EXPIRES_AT)
            it.remove(SPOTIFY_PENDING_VERIFIER)
            it.remove(SPOTIFY_PENDING_STATE)
            it.remove(SPOTIFY_USER_ID)
            it.remove(SPOTIFY_DISPLAY_NAME)
            it.remove(SPOTIFY_COUNTRY)
            it.remove(SPOTIFY_PRODUCT)
            it.remove(SPOTIFY_IMAGE_URL)
        }
    }

    /** The connected Subsonic server, or null when there is none (or it no longer reads). */
    val subsonicServer: Flow<tf.monochrome.android.data.subsonic.SubsonicServer?> = dataStore.data.map { prefs ->
        secrets.open(prefs[SUBSONIC_SERVER])?.let {
            runCatching { json.decodeFromString<tf.monochrome.android.data.subsonic.SubsonicServer>(it) }.getOrNull()
        }
    }

    suspend fun setSubsonicServer(server: tf.monochrome.android.data.subsonic.SubsonicServer?) {
        dataStore.edit {
            if (server == null) it.remove(SUBSONIC_SERVER) else it[SUBSONIC_SERVER] = sealed(json.encodeToString(server))
        }
    }

    /** What a Subsonic song streams at on mobile data: a kbps from [Subsonic.MOBILE_BITRATES], 0 for the original. */
    val subsonicCellularMaxBitrate: Flow<Int> = dataStore.data.map { prefs ->
        prefs[SUBSONIC_CELLULAR_MAX_BITRATE]?.takeIf { it in tf.monochrome.android.data.subsonic.Subsonic.MOBILE_BITRATES } ?: 0
    }

    suspend fun setSubsonicCellularMaxBitrate(kbps: Int) {
        if (kbps !in tf.monochrome.android.data.subsonic.Subsonic.MOBILE_BITRATES) return
        dataStore.edit { it[SUBSONIC_CELLULAR_MAX_BITRATE] = kbps }
    }

    // Qobuz instance — used for downloads. Independent of Dev Mode: any
    // value set here is honored whenever the download path is invoked.
    val qobuzInstanceUrl: Flow<String?> = dataStore.data.map { prefs ->
        prefs[QOBUZ_INSTANCE_URL]
    }

    // Play TIDAL tracks' Dolby Atmos mix (via the TrypT HiFi instance) instead
    // of the stereo stream when one exists.
    val tidalAtmosPreferred: Flow<Boolean> = dataStore.data.map { it[TIDAL_ATMOS_PREFERRED] ?: false }

    suspend fun setTidalAtmosPreferred(enabled: Boolean) {
        dataStore.edit { it[TIDAL_ATMOS_PREFERRED] = enabled }
    }

    /**
     * TIDAL's download quality is "Dolby Atmos": a track with an Atmos mix
     * downloads that mix (the E-AC-3 JOC .m4a), the rest in TIDAL's stereo
     * download tier. Off until chosen. It does not follow the TIDAL Dolby
     * Atmos playback switch: downloads never asked for Atmos before this
     * setting existed, and inheriting the switch turned Atmos downloads on
     * by themselves on upgrade, where a server without the Atmos route then
     * failed every track TIDAL lists as Atmos.
     */
    val tidalDownloadAtmos: Flow<Boolean> = dataStore.data
        .map { it[TIDAL_DOWNLOAD_ATMOS] ?: false }
        .distinctUntilChanged()

    suspend fun setTidalDownloadAtmos(enabled: Boolean) {
        dataStore.edit { it[TIDAL_DOWNLOAD_ATMOS] = enabled }
    }

    /**
     * The APIs added under Settings › Connections, in the user's priority
     * order, each with the services it was found to serve.
     *
     * Never saved yet means an install from before the list existed: it is
     * seeded from the old per-catalog fields, so an update keeps a working
     * setup without anyone re-entering it. The seed is not written back until
     * the list is first edited.
     */
    val apiServers: Flow<List<tf.monochrome.android.data.api.ApiServer>> = dataStore.data.map { prefs -> apiServersOf(prefs) }

    /** The saved list, always with the build's rooms server in it (BuiltInServer). */
    private fun apiServersOf(prefs: Preferences): List<tf.monochrome.android.data.api.ApiServer> =
        withBuiltIn(savedApiServers(prefs))

    private fun withBuiltIn(servers: List<tf.monochrome.android.data.api.ApiServer>) =
        tf.monochrome.android.data.api.BuiltInServer.ensureAll(servers, BuildConfig.BUILT_IN_ROOMS_SERVER) ?: servers

    private fun savedApiServers(prefs: Preferences): List<tf.monochrome.android.data.api.ApiServer> =
        prefs[API_SERVERS]
            ?.let { raw ->
                runCatching { json.decodeFromString<List<tf.monochrome.android.data.api.ApiServer>>(raw) }.getOrNull()
            }
            ?: tf.monochrome.android.data.api.ApiServers.fromLegacy(
                tidalUrl = prefs[CUSTOM_API_ENDPOINT],
                qobuzUrl = prefs[QOBUZ_INSTANCE_URL],
            )

    /**
     * Writes the build's rooms server into the saved list, once a launch, and
     * the first time takes out the chart server older builds put there
     * (BuiltInServer.withoutRetired) and the rooms server they had before it
     * moved (BuiltInServer.withoutOldRooms): once only, so one added again stays.
     */
    suspend fun seedBuiltInServer(roomsServer: String, retiredCpuHostSha256: String = "") {
        dataStore.edit { prefs ->
            var saved = savedApiServers(prefs)
            var changed = false
            if (prefs[RETIRED_CPU_SERVER_REMOVED] != true && retiredCpuHostSha256.isNotBlank()) {
                tf.monochrome.android.data.api.BuiltInServer.withoutRetired(saved, retiredCpuHostSha256)?.let { saved = it; changed = true }
                prefs[RETIRED_CPU_SERVER_REMOVED] = true
            }
            if (prefs[OLD_ROOMS_SERVER_REMOVED] != true && roomsServer.isNotBlank()) {
                tf.monochrome.android.data.api.BuiltInServer.withoutOldRooms(saved, roomsServer)?.let { saved = it; changed = true }
                prefs[OLD_ROOMS_SERVER_REMOVED] = true
            }
            tf.monochrome.android.data.api.BuiltInServer.ensureAll(saved, roomsServer)?.let { saved = it; changed = true }
            if (changed) prefs[API_SERVERS] = json.encodeToString(saved)
        }
    }

    /**
     * Saves the list, and mirrors it onto the old per-catalog keys. Nothing
     * here reads those for routing any more (InstanceManager reads the list),
     * but a few call sites ask whether Qobuz is set up, and a downgrade should
     * find the servers where that build looks for them.
     */
    suspend fun setApiServers(edited: List<tf.monochrome.android.data.api.ApiServer>) {
        // The build's chart server cannot be removed: put back if it was.
        val servers = withBuiltIn(edited)
        val encoded = json.encodeToString(servers)
        fun urlFor(service: tf.monochrome.android.data.api.ApiService) =
            tf.monochrome.android.data.api.ApiServers.serverFor(servers, service)?.url
        dataStore.edit { prefs ->
            prefs[API_SERVERS] = encoded
            urlFor(tf.monochrome.android.data.api.ApiService.TIDAL)
                ?.let { prefs[CUSTOM_API_ENDPOINT] = it } ?: prefs.remove(CUSTOM_API_ENDPOINT)
            urlFor(tf.monochrome.android.data.api.ApiService.QOBUZ)
                ?.let { prefs[QOBUZ_INSTANCE_URL] = it } ?: prefs.remove(QOBUZ_INSTANCE_URL)
        }
    }

    /**
     * The passwords of servers that ask for one, by server URL: a device
     * secret, kept apart from [apiServers], which settings sync uploads.
     * Read through [tf.monochrome.android.data.api.ApiServerAccess].
     */
    val apiServerPasswords: Flow<Map<String, String>> = dataStore.data.map { prefs ->
        secrets.open(prefs[API_SERVER_PASSWORDS])
            ?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
            .orEmpty()
    }

    /** The TrypT HiFi server Tryptify Stream added under Connections; null when it added none. */
    val hifiProServer: Flow<String?> = dataStore.data.map { it[HIFI_PRO_SERVER] }

    suspend fun setHifiProServer(url: String?) {
        dataStore.edit { prefs -> if (url == null) prefs.remove(HIFI_PRO_SERVER) else prefs[HIFI_PRO_SERVER] = url }
    }

    /** What Tryptify Stream last heard from Cloud, as [tf.monochrome.android.data.cloud.HifiProAccess] wrote it; null with nothing kept. */
    val hifiProState: Flow<String?> = dataStore.data.map { it[HIFI_PRO_STATE] }

    suspend fun setHifiProState(state: String?) {
        dataStore.edit { prefs -> if (state == null) prefs.remove(HIFI_PRO_STATE) else prefs[HIFI_PRO_STATE] = state }
    }

    /** Saves [url]'s password, or forgets it when null. */
    suspend fun setApiServerPassword(url: String, password: String?) {
        dataStore.edit { prefs ->
            val current = secrets.open(prefs[API_SERVER_PASSWORDS])
                ?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
                .orEmpty()
            val next = if (password == null) current - url else current + (url to password)
            if (next.isEmpty()) prefs.remove(API_SERVER_PASSWORDS) else prefs[API_SERVER_PASSWORDS] = sealed(json.encodeToString(next))
        }
    }

    /**
     * Seals every sign-in a build before this one wrote as plain text
     * ([SEALED_KEYS]), run at every start. Once sealed there is nothing
     * left to do, so later starts write nothing. A phone whose keystore
     * cannot seal keeps them as they are, and reads them as before.
     */
    suspend fun sealStoredSecrets() {
        dataStore.edit { prefs ->
            // Presence uses only the public Application ID. Never open the retired credential.
            prefs.remove(DISCORD_TOKEN)
            prefs.remove(DISCORD_VIA_APP)
            prefs.remove(DISCORD_UPLOAD_CHANNEL)
            for (key in SEALED_KEYS) {
                val value = prefs[key] ?: continue
                if (value.isEmpty() || secrets.isSealed(value)) continue
                val sealedValue = secrets.seal(value)
                if (sealedValue != value) prefs[key] = sealedValue
            }
        }
    }

    /**
     * Takes the retired assistant's API key and model choice out of the
     * store. The assistant was removed on 2026-11-15 (the owner's decision);
     * a key typed into an earlier build would otherwise stay on the phone
     * for good, with nothing left that could show or delete it.
     */
    suspend fun forgetAssistantKey() {
        dataStore.edit { prefs ->
            prefs.remove(RETIRED_ASSISTANT_KEY)
            prefs.remove(RETIRED_ASSISTANT_MODEL)
        }
    }

    val devModeEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[DEV_MODE_ENABLED] ?: false
    }

    suspend fun setDevModeEnabled(enabled: Boolean) {
        dataStore.edit { it[DEV_MODE_ENABLED] = enabled }
    }

    // --- Interface ---
    val gaplessPlayback: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[GAPLESS_PLAYBACK] ?: true
    }
    suspend fun setGaplessPlayback(enabled: Boolean) {
        dataStore.edit { it[GAPLESS_PLAYBACK] = enabled }
    }

    /**
     * When a playlist, album or folder runs out, play the one beside it on the
     * screen it was opened from, and after the last one, song radio. Previous
     * on its first song goes to the list before. On by default.
     */
    val continueIntoNextList: Flow<Boolean> = dataStore.data.map { it[CONTINUE_INTO_NEXT_LIST] ?: true }
    suspend fun setContinueIntoNextList(enabled: Boolean) {
        dataStore.edit { it[CONTINUE_INTO_NEXT_LIST] = enabled }
    }

    /**
     * Refuse to resample across a gapless transition. On by default.
     *
     * A track that plays at a different sample rate forces the output to be
     * torn down and rebuilt, which is the very gap gapless removes. The only
     * way round it is to resample everything to one fixed rate — exactly what
     * the bit-perfect USB path exists not to do — so by default that one
     * transition takes the gap, which is what every bit-perfect player does.
     * Turn this off to keep the hand-off seamless and let the system resample.
     */
    val gaplessNoResample: Flow<Boolean> = dataStore.data.map { it[GAPLESS_NO_RESAMPLE] ?: true }

    /** versionCode whose "What's New" the user has already seen. 0 = none. */
    val whatsNewSeenVersion: Flow<Int> = dataStore.data.map { it[WHATS_NEW_SEEN_VERSION] ?: 0 }

    /** Set once the user asks never to be told about updates again. */
    val whatsNewNeverShow: Flow<Boolean> = dataStore.data.map { it[WHATS_NEW_NEVER_SHOW] ?: false }

    // --- Tip bar ---
    //
    // Device-local, like the update keys above and for the same reason: this
    // counts what happened on THIS phone. Syncing it would have a second
    // device open on a bar the user just put away on the first.

    /** Songs played since the tip bar was last put away. */
    val donatePlaysSincePrompt: Flow<Int> = dataStore.data.map { it[DONATE_PLAYS_SINCE_PROMPT] ?: 0 }

    /** Set once the user ticks "don't ask again" on the tip bar. */
    val donateNeverShow: Flow<Boolean> = dataStore.data.map { it[DONATE_NEVER_SHOW] ?: false }

    suspend fun setGaplessNoResample(enabled: Boolean) {
        dataStore.edit { it[GAPLESS_NO_RESAMPLE] = enabled }
    }

    suspend fun setWhatsNewSeenVersion(versionCode: Int) {
        dataStore.edit { it[WHATS_NEW_SEEN_VERSION] = versionCode }
    }

    // --- Update availability (GitHub Releases) ---
    //
    // Device-local only, and deliberately not in SETTINGS_SYNC_KEYS: these
    // describe what *this* install has checked and dismissed, and syncing them
    // would hide an update on a device that hasn't been offered it yet.

    val updateLastCheckedAt: Flow<Long> = dataStore.data.map { it[UPDATE_LAST_CHECKED_AT] ?: 0L }
    val updateLatestVersion: Flow<String?> = dataStore.data.map { it[UPDATE_LATEST_VERSION] }
    val updateLatestUrl: Flow<String?> = dataStore.data.map { it[UPDATE_LATEST_URL] }

    /** Version the user has waved away; the bar stays gone until a newer one. */
    val updateDismissedVersion: Flow<String?> = dataStore.data.map { it[UPDATE_DISMISSED_VERSION] }

    suspend fun setUpdateLastCheckedAt(atMs: Long) {
        dataStore.edit { it[UPDATE_LAST_CHECKED_AT] = atMs }
    }

    suspend fun setUpdateLatestVersion(version: String) {
        dataStore.edit { it[UPDATE_LATEST_VERSION] = version }
    }

    suspend fun setUpdateLatestUrl(url: String) {
        dataStore.edit { it[UPDATE_LATEST_URL] = url }
    }

    suspend fun setUpdateDismissedVersion(version: String) {
        dataStore.edit { it[UPDATE_DISMISSED_VERSION] = version }
    }

    suspend fun setWhatsNewNeverShow(enabled: Boolean) {
        dataStore.edit { it[WHATS_NEW_NEVER_SHOW] = enabled }
    }

    /**
     * One more song towards the tip bar.
     *
     * Read-modify-write inside a single `edit`, which DataStore runs on one
     * writer: counting with a separate read would drop plays whenever two
     * tracks ended close together, and this is the only thing that advances it.
     * Stops counting once the user has asked not to be asked, so the number
     * does not sit there climbing forever.
     */
    suspend fun recordPlayTowardsDonatePrompt() {
        dataStore.edit {
            if (it[DONATE_NEVER_SHOW] != true) {
                it[DONATE_PLAYS_SINCE_PROMPT] = (it[DONATE_PLAYS_SINCE_PROMPT] ?: 0) + 1
            }
        }
    }

    /** Put the tip bar away; it comes back after another run of songs. */
    suspend fun resetDonatePromptCount() {
        dataStore.edit { it[DONATE_PLAYS_SINCE_PROMPT] = 0 }
    }

    suspend fun setDonateNeverShow(enabled: Boolean) {
        dataStore.edit { it[DONATE_NEVER_SHOW] = enabled }
    }

    val showExplicitBadges: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[SHOW_EXPLICIT_BADGES] ?: true
    }
    suspend fun setShowExplicitBadges(enabled: Boolean) {
        dataStore.edit { it[SHOW_EXPLICIT_BADGES] = enabled }
    }

    /** Which badges song rows carry ([RowBadges]); all of them by default. */
    val rowBadges: Flow<RowBadges> = dataStore.data.map { prefs ->
        RowBadges(
            source = prefs[ROW_BADGE_SOURCE] ?: true,
            quality = prefs[ROW_BADGE_QUALITY] ?: true,
            format = prefs[ROW_BADGE_FORMAT] ?: true,
            download = prefs[ROW_BADGE_DOWNLOAD] ?: true,
            duration = prefs[ROW_BADGE_DURATION] ?: true,
        )
    }.distinctUntilChanged()

    suspend fun setRowBadges(badges: RowBadges) {
        dataStore.edit {
            it[ROW_BADGE_SOURCE] = badges.source
            it[ROW_BADGE_QUALITY] = badges.quality
            it[ROW_BADGE_FORMAT] = badges.format
            it[ROW_BADGE_DOWNLOAD] = badges.download
            it[ROW_BADGE_DURATION] = badges.duration
        }
    }


    // --- Audio extras ---
    val normalizationEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[NORMALIZATION_ENABLED] ?: false
    }
    suspend fun setNormalizationEnabled(enabled: Boolean) {
        dataStore.edit { it[NORMALIZATION_ENABLED] = enabled }
    }

    /**
     * ReplayGain's mode and target loudness. Off unless chosen, so nothing
     * sounds different until then. A pre-amp chosen before the target existed
     * becomes the target nearest it ([replayGainTargetOf]).
     */
    val replayGainSettings: Flow<tf.monochrome.android.audio.replaygain.ReplayGainSettings> = dataStore.data.map { prefs ->
        tf.monochrome.android.audio.replaygain.ReplayGainSettings(
            mode = prefs[REPLAYGAIN_MODE]
                ?.let { runCatching { tf.monochrome.android.audio.replaygain.ReplayGainMode.valueOf(it) }.getOrNull() }
                ?: tf.monochrome.android.audio.replaygain.ReplayGainMode.OFF,
            targetLufs = replayGainTargetOf(prefs),
        )
    }.distinctUntilChanged()

    suspend fun setReplayGainMode(mode: tf.monochrome.android.audio.replaygain.ReplayGainMode) {
        dataStore.edit {
            // The target as it reads now is written down before the mode
            // changes, since what an unset target reads as depends on the mode
            // (see replayGainTargetOf): turning ReplayGain on in this build
            // must not read as having had it on in an earlier one.
            if (it[REPLAYGAIN_TARGET_LUFS] == null) it[REPLAYGAIN_TARGET_LUFS] = replayGainTargetOf(it)
            it[REPLAYGAIN_MODE] = mode.name
        }
    }

    suspend fun setReplayGainTarget(lufs: Float) {
        if (lufs !in tf.monochrome.android.audio.replaygain.ReplayGain.TARGET_STEPS) return
        dataStore.edit { it[REPLAYGAIN_TARGET_LUFS] = lufs }
    }

    /**
     * The pending download queue, serialized. Persisted so a queue of any size
     * outlives the process that made it — a fifty-track album should not need
     * re-requesting because the app was swapped out mid-download.
     */
    val downloadQueueJson: Flow<String?> = dataStore.data.map { it[DOWNLOAD_QUEUE_JSON] }

    suspend fun setDownloadQueueJson(json: String) {
        dataStore.edit { it[DOWNLOAD_QUEUE_JSON] = json }
    }

    /** Whether cover art has been moved out of cacheDir into the durable store. */
    val artworkStoreMigrated: Flow<Boolean> =
        dataStore.data.map { it[ARTWORK_STORE_MIGRATED] ?: false }

    suspend fun setArtworkStoreMigrated(migrated: Boolean) {
        dataStore.edit { it[ARTWORK_STORE_MIGRATED] = migrated }
    }

    /**
     * Drops the stored values of settings whose features are gone: Google and
     * PocketBase sign-in, AI radio and its Gemini key, the API instance cache,
     * and the switch that pinned Android's output to a USB DAC (exclusive
     * mode is the bit-perfect path). Without this they would sit in every existing install for ever,
     * the Gemini key and the PocketBase token among them, read by nothing.
     *
     * Writes only when one is still there, so after the first launch it costs
     * one read. The keys live here and nowhere else: nothing may read them.
     */
    suspend fun retireRemovedKeys() {
        val retired = listOf(
            stringPreferencesKey("google_user_id"),
            stringPreferencesKey("google_display_name"),
            stringPreferencesKey("google_email"),
            stringPreferencesKey("google_photo_url"),
            stringPreferencesKey("pocketbase_token"),
            stringPreferencesKey("pocketbase_user_id"),
            stringPreferencesKey("pocketbase_email"),
            stringPreferencesKey("gemini_api_key"),
            booleanPreferencesKey("ai_radio_enabled"),
            stringPreferencesKey("instances_cache"),
            longPreferencesKey("instances_cache_timestamp"),
            booleanPreferencesKey("usb_bit_perfect_enabled"),
            // A streaming service taken out on 2026-12-11: its server, its
            // home machine's address and secret, its quality and its Atmos switch.
            stringPreferencesKey("apple_instance_url"),
            stringPreferencesKey("apple_wrapper_url"),
            stringPreferencesKey("apple_wrapper_secret"),
            stringPreferencesKey("apple_quality"),
            booleanPreferencesKey("apple_atmos_preferred"),
        )
        val stored = dataStore.data.first()
        if (retired.none { it in stored }) return
        dataStore.edit { prefs -> retired.forEach { prefs.remove(it) } }
    }

    val crossfadeDuration: Flow<Int> = dataStore.data.map { prefs ->
        prefs[CROSSFADE_DURATION] ?: 0
    }
    suspend fun setCrossfadeDuration(seconds: Int) {
        dataStore.edit { it[CROSSFADE_DURATION] = seconds }
    }

    // --- Downloads ---
    /** The quality [service]'s tracks download in (see [quality]). */
    fun downloadQuality(service: ApiService): Flow<AudioQuality> =
        quality(service, ServiceQuality.Setting.DOWNLOAD)

    val downloadFolderUri: Flow<String?> = dataStore.data.map { it[DOWNLOAD_FOLDER_URI] }
    suspend fun setDownloadFolderUri(uri: String?) {
        dataStore.edit {
            if (uri != null) it[DOWNLOAD_FOLDER_URI] = uri
            else it.remove(DOWNLOAD_FOLDER_URI)
        }
    }

    // The launcher and player share one DataStore. Read-modify-write inside
    // edit so a burst of taps never steps repeatedly from a stale RemoteViews value.
    private fun tuning(p: Preferences) =
        SpeedControls.read(p[PLAYBACK_SPEED], p[PRESERVE_PITCH])

    internal val speedControls: Flow<SpeedControls> = dataStore.data.map { tuning(it) }

    internal suspend fun stepSpeed(tap: SpeedTap, base: Float?, locked: Boolean) {
        dataStore.edit { p ->
            val current = tuning(p)
            val next = current.edit(tap, base, locked)
            if (current.ratio != next.ratio) p[PLAYBACK_SPEED] = next.ratio.toString()
            if (current.correct != next.correct) p[PRESERVE_PITCH] = next.correct
        }
    }

    // --- Playback speed ---
    val playbackSpeed: Flow<Float> = dataStore.data.map { prefs ->
        prefs[PLAYBACK_SPEED]?.toFloatOrNull() ?: 1.0f
    }
    suspend fun setPlaybackSpeed(speed: Float) {
        dataStore.edit { it[PLAYBACK_SPEED] = speed.toString() }
    }

    /** How fast the lyrics editor plays the song while words are tapped in; 1 is its own speed. */
    val lyricsWordSpeed: Flow<Float> = dataStore.data.map { prefs ->
        prefs[LYRICS_WORD_SPEED]?.toFloatOrNull() ?: 1.0f
    }
    suspend fun setLyricsWordSpeed(speed: Float) {
        dataStore.edit { it[LYRICS_WORD_SPEED] = speed.toString() }
    }

    val preservePitch: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[PRESERVE_PITCH] ?: true
    }

    /**
     * Transposition applied independently of the tempo, in semitones.
     *
     * Separate from [playbackSpeed] because it is a different operation: speed
     * resamples (exact ratio, tempo moves with it), this transposes through a
     * phase vocoder (tempo stays, accuracy bounded by the analysis block).
     * Stored as a string for the same reason the speed is — a float rendered
     * through DataStore's own encoding would round-trip lossily.
     */
    val pitchSemitones: Flow<Float> = dataStore.data.map { prefs ->
        prefs[PITCH_SEMITONES]?.toFloatOrNull() ?: 0f
    }
    suspend fun setPitchSemitones(semitones: Float) {
        dataStore.edit { it[PITCH_SEMITONES] = semitones.toString() }
    }

    /**
     * Which pitch engine to use, and its grain size. Stored by enum name rather
     * than by ordinal so reordering the enum cannot silently repoint an
     * existing choice at a different algorithm.
     */
    val pitchEngine: Flow<PitchEngine> = dataStore.data.map { prefs ->
        PitchEngine.fromName(prefs[PITCH_ENGINE])
    }
    suspend fun setPitchEngine(engine: PitchEngine) {
        dataStore.edit { it[PITCH_ENGINE] = engine.name }
    }

    val pitchQuality: Flow<PitchQuality> = dataStore.data.map { prefs ->
        PitchQuality.fromName(prefs[PITCH_QUALITY])
    }
    suspend fun setPitchQuality(quality: PitchQuality) {
        dataStore.edit { it[PITCH_QUALITY] = quality.name }
    }

    /** Which unit the speed control reads in: BPM wins over semitones. */
    val speedUnit: Flow<tf.monochrome.android.audio.SpeedUnit> = dataStore.data.map { prefs ->
        tf.monochrome.android.audio.SpeedUnit.of(
            semitones = prefs[SPEED_UNIT_SEMITONES] ?: false,
            bpm = prefs[SPEED_UNIT_BPM] ?: false,
        )
    }
    suspend fun setSpeedUnit(unit: tf.monochrome.android.audio.SpeedUnit) {
        dataStore.edit {
            it[SPEED_UNIT_SEMITONES] = unit == tf.monochrome.android.audio.SpeedUnit.SEMITONES
            it[SPEED_UNIT_BPM] = unit == tf.monochrome.android.audio.SpeedUnit.BPM
        }
    }
    suspend fun setPreservePitch(enabled: Boolean) {
        dataStore.edit { it[PRESERVE_PITCH] = enabled }
    }

    // --- Font scale ---
    // The UI offers five fixed steps (see FONT_SCALE_PRESETS) rather than a free
    // slider. The stored value is still a plain float so pre-existing arbitrary
    // scales keep working and simply snap to the nearest step in the picker.
    val fontScale: Flow<Float> = dataStore.data.map { prefs ->
        prefs[FONT_SCALE] ?: 1.0f
    }
    suspend fun setFontScale(scale: Float) {
        dataStore.edit { it[FONT_SCALE] = scale.coerceIn(0.5f, 2.0f) }
    }

    /** The typography table: each text style's font, weight, size and spacing. */
    val typography: Flow<tf.monochrome.android.domain.model.TypographySettings> = dataStore.data.map { prefs ->
        tf.monochrome.android.domain.model.TypographySettings.decode(prefs[TYPOGRAPHY_JSON])
    }

    suspend fun setTypography(settings: tf.monochrome.android.domain.model.TypographySettings) {
        dataStore.edit { prefs ->
            if (settings.isDefault) prefs.remove(TYPOGRAPHY_JSON)
            else prefs[TYPOGRAPHY_JSON] = tf.monochrome.android.domain.model.TypographySettings.encode(settings)
        }
    }

    /** When true the app follows the OS font size and ignores [fontScale]. */
    val fontScaleFollowSystem: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[FONT_SCALE_FOLLOW_SYSTEM] ?: false
    }
    suspend fun setFontScaleFollowSystem(enabled: Boolean) {
        dataStore.edit { it[FONT_SCALE_FOLLOW_SYSTEM] = enabled }
    }

    // --- Custom font ---
    val customFontUri: Flow<String?> = dataStore.data.map { prefs ->
        prefs[CUSTOM_FONT_URI]
    }
    suspend fun setCustomFontUri(uri: String?) {
        dataStore.edit {
            if (uri != null) it[CUSTOM_FONT_URI] = uri
            else it.remove(CUSTOM_FONT_URI)
        }
    }

    // --- Search ---
    val searchHistory: Flow<List<String>> = dataStore.data
        .map { it[SEARCH_HISTORY_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw?.let { s ->
                runCatching { json.decodeFromString<List<String>>(s) }.getOrDefault(emptyList())
            } ?: emptyList()
        }

    suspend fun addSearchHistoryQuery(query: String) {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isBlank()) return
        dataStore.edit { prefs ->
            val existing = prefs[SEARCH_HISTORY_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
            }.orEmpty()
            val updated = buildList {
                add(normalizedQuery)
                addAll(existing.filterNot { it.equals(normalizedQuery, ignoreCase = true) })
            }.take(MAX_SEARCH_HISTORY_SIZE)
            prefs[SEARCH_HISTORY_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun clearSearchHistory() {
        dataStore.edit { it.remove(SEARCH_HISTORY_JSON) }
    }

    /**
     * What was last looked up on the world radio globe.
     *
     * Its own key rather than a share of the catalogue's history above: one is
     * artists and albums, the other is places and station names, and offering
     * either as a suggestion for the other is noise in both directions.
     */
    val radioSearchHistory: Flow<List<String>> = dataStore.data
        .map { it[RADIO_SEARCH_HISTORY_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw?.let { s ->
                runCatching { json.decodeFromString<List<String>>(s) }.getOrDefault(emptyList())
            } ?: emptyList()
        }

    suspend fun addRadioSearchQuery(query: String) {
        val normalized = query.trim()
        if (normalized.isBlank()) return
        dataStore.edit { prefs ->
            val existing = prefs[RADIO_SEARCH_HISTORY_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
            }.orEmpty()
            // Move-to-front and case-insensitive dedupe, so searching the same
            // place twice keeps one pill rather than two that differ by a
            // capital letter.
            val updated = buildList {
                add(normalized)
                addAll(existing.filterNot { it.equals(normalized, ignoreCase = true) })
            }.take(MAX_RADIO_SEARCH_HISTORY_SIZE)
            prefs[RADIO_SEARCH_HISTORY_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun clearRadioSearchHistory() {
        dataStore.edit { it.remove(RADIO_SEARCH_HISTORY_JSON) }
    }

    // --- Parity features ---
    val visualizerSensitivity: Flow<Int> = dataStore.data.map { it[VISUALIZER_SENSITIVITY] ?: 50 }
    val visualizerBrightness: Flow<Int> = dataStore.data.map { it[VISUALIZER_BRIGHTNESS] ?: 80 }
    val romajiLyrics: Flow<Boolean> = dataStore.data.map { it[ROMAJI_LYRICS] ?: false }
    val lyricsWordProvider: Flow<LyricsWordProvider> = dataStore.data.map { prefs ->
        prefs[LYRICS_WORD_PROVIDER]
            ?.let { raw -> runCatching { LyricsWordProvider.valueOf(raw) }.getOrNull() }
            ?: LyricsWordProvider.BOTH
    }
    val downloadLyrics: Flow<Boolean> = dataStore.data.map { it[DOWNLOAD_LYRICS] ?: false }

    /**
     * Download a song as it's liked. Off by default, and deliberately
     * forward-only: turning it on downloads nothing that is already liked.
     * Sweeping an existing Liked Songs list would enqueue thousands of workers
     * at once, which is exactly the stampede that takes the app down — new
     * likes arrive one at a time and stay within what WorkManager expects.
     */
    val autoDownloadLikedSongs: Flow<Boolean> = dataStore.data.map { it[AUTO_DOWNLOAD_LIKED] ?: false }
    val visualizerEngineEnabled: Flow<Boolean> = dataStore.data.map { it[VISUALIZER_ENGINE_ENABLED] ?: true }
    val visualizerPresetId: Flow<String?> = dataStore.data.map { it[VISUALIZER_PRESET_ID] }
    val visualizerRotationSeconds: Flow<Int> = dataStore.data.map { it[VISUALIZER_ROTATION_SECONDS] ?: 20 }

    /**
     * When the visualizer changes preset by itself.
     *
     * Falls back to the switch this replaced, so nobody's existing arrangement
     * is reset by the merge. That old key is still read for that reason;
     * nothing writes it any more.
     */
    val visualizerPresetRotationMode: Flow<PresetRotationMode> =
        dataStore.data.map(::rotationModeFrom)

    /**
     * The rotating mode the on/off chip restores. Falls back to whatever is
     * currently set, so a listener who only ever used Settings still gets their
     * own choice back rather than the default.
     */
    val visualizerPresetRotationLast: Flow<PresetRotationMode> = dataStore.data.map { prefs ->
        val remembered = prefs[VISUALIZER_PRESET_ROTATION_LAST]?.let(PresetRotationMode::fromKey)
        val current = prefs[VISUALIZER_PRESET_ROTATION_MODE]?.let(PresetRotationMode::fromKey)
        remembered?.takeIf { it.isRotating }
            ?: current?.takeIf { it.isRotating }
            ?: PresetRotationMode.Default
    }

    /**
     * Both keys in one edit: choosing a rotating mode is also the act of saying
     * which one to come back to, and two edits would let a reader see the pair
     * disagree.
     */
    suspend fun setVisualizerPresetRotationMode(mode: PresetRotationMode) {
        dataStore.edit { prefs ->
            prefs[VISUALIZER_PRESET_ROTATION_MODE] = mode.key
            if (mode.isRotating) prefs[VISUALIZER_PRESET_ROTATION_LAST] = mode.key
        }
    }
    /** How much of the phone's own resolution MilkDrop draws at, in percent. */
    val visualizerResolution: Flow<Int> = dataStore.data.map {
        // 200 was on offer for a day.
        (it[VISUALIZER_RESOLUTION] ?: VISUALIZER_RESOLUTION_NATIVE).coerceIn(VISUALIZER_RESOLUTIONS.first(), VISUALIZER_RESOLUTIONS.last())
    }
    /** Whether MilkDrop keeps its shapes on an upright screen and loses its sides, or fits it all in, stretched. */
    val visualizerSquareCanvas: Flow<Boolean> = dataStore.data.map { it[VISUALIZER_SQUARE_CANVAS] ?: true }
    val visualizerMeshX: Flow<Int> = dataStore.data.map { it[VISUALIZER_MESH_X] ?: 32 }
    val visualizerMeshY: Flow<Int> = dataStore.data.map { it[VISUALIZER_MESH_Y] ?: 24 }
    /**
     * How far behind the audio the visualizer runs, in milliseconds.
     *
     * The tap that feeds the visualizer sits upstream of the output device, so
     * the picture is always a little ahead of the sound. Over a wire the gap is
     * small; over Bluetooth the codec and the receiver's buffering make it
     * plainly visible. Zero by default because it is a property of whatever you
     * are listening on, and the app has no reliable way to ask Android what the
     * current route's latency is.
     */
    val visualizerAudioDelayMs: Flow<Int> = dataStore.data.map {
        it[VISUALIZER_AUDIO_DELAY_MS] ?: 0
    }

    suspend fun setVisualizerAudioDelayMs(value: Int) {
        dataStore.edit { it[VISUALIZER_AUDIO_DELAY_MS] = value }
    }

    val visualizerSkipUnseen: Flow<Boolean> = dataStore.data.map { it[VISUALIZER_SKIP_UNSEEN] ?: true }
    val visualizerVsyncEnabled: Flow<Boolean> = dataStore.data.map { it[VISUALIZER_VSYNC_ENABLED] ?: true }
    val visualizerShowFps: Flow<Boolean> = dataStore.data.map { it[VISUALIZER_SHOW_FPS] ?: false }
    val visualizerFullscreen: Flow<Boolean> = dataStore.data.map { it[VISUALIZER_FULLSCREEN] ?: false }
    val visualizerTouchWaveform: Flow<Boolean> = dataStore.data.map { it[VISUALIZER_TOUCH_WAVEFORM] ?: true }

    suspend fun setVisualizerSensitivity(value: Int) {
        dataStore.edit { it[VISUALIZER_SENSITIVITY] = value }
    }
    suspend fun setVisualizerBrightness(value: Int) {
        dataStore.edit { it[VISUALIZER_BRIGHTNESS] = value }
    }
    suspend fun setRomajiLyrics(enabled: Boolean) {
        dataStore.edit { it[ROMAJI_LYRICS] = enabled }
    }
    suspend fun setLyricsWordProvider(mode: LyricsWordProvider) {
        dataStore.edit { it[LYRICS_WORD_PROVIDER] = mode.name }
    }
    suspend fun setDownloadLyrics(enabled: Boolean) {
        dataStore.edit { it[DOWNLOAD_LYRICS] = enabled }
    }
    suspend fun setAutoDownloadLikedSongs(enabled: Boolean) {
        dataStore.edit { it[AUTO_DOWNLOAD_LIKED] = enabled }
    }
    suspend fun setVisualizerEngineEnabled(enabled: Boolean) {
        dataStore.edit { it[VISUALIZER_ENGINE_ENABLED] = enabled }
    }
    suspend fun setVisualizerPresetId(presetId: String?) {
        dataStore.edit {
            if (presetId.isNullOrBlank()) it.remove(VISUALIZER_PRESET_ID)
            else it[VISUALIZER_PRESET_ID] = presetId
        }
    }
    suspend fun setVisualizerRotationSeconds(seconds: Int) {
        dataStore.edit { it[VISUALIZER_ROTATION_SECONDS] = seconds.coerceIn(5, 120) }
    }
    suspend fun setVisualizerResolution(percent: Int) {
        dataStore.edit { it[VISUALIZER_RESOLUTION] = percent }
    }
    suspend fun setVisualizerSquareCanvas(square: Boolean) {
        dataStore.edit { it[VISUALIZER_SQUARE_CANVAS] = square }
    }
    suspend fun setVisualizerMeshX(value: Int) {
        dataStore.edit { it[VISUALIZER_MESH_X] = value }
    }
    suspend fun setVisualizerMeshY(value: Int) {
        dataStore.edit { it[VISUALIZER_MESH_Y] = value }
    }
    suspend fun setVisualizerSkipUnseen(value: Boolean) {
        dataStore.edit { it[VISUALIZER_SKIP_UNSEEN] = value }
    }
    suspend fun setVisualizerVsyncEnabled(value: Boolean) {
        dataStore.edit { it[VISUALIZER_VSYNC_ENABLED] = value }
    }

    /**
     * The ambient MilkDrop overlay, as one value.
     *
     * Five keys but one setting as far as anything reading it is concerned —
     * the renderer wants all of it at once, and combining here keeps three
     * separate collectors out of the player.
     *
     * **Off by default, deliberately.** It changes what the player looks like,
     * and a visual change nobody asked for should not arrive with an update.
     */
    val ambientVisualizer: Flow<AmbientVisualizerSettings> = dataStore.data.map { prefs ->
        AmbientVisualizerSettings(
            enabled = prefs[VISUALIZER_OVERLAY_ENABLED] ?: false,
            opacityPercent = prefs[VISUALIZER_OVERLAY_OPACITY]
                ?: AmbientVisualizerSettings.DEFAULT_OPACITY,
            blackPointPercent = prefs[VISUALIZER_OVERLAY_BLACK_POINT]
                ?: AmbientVisualizerSettings.DEFAULT_BLACK_POINT,
            blend = VisualizerBlendMode.fromId(prefs[VISUALIZER_OVERLAY_BLEND]),
            hideCover = prefs[VISUALIZER_OVERLAY_HIDE_COVER] ?: false,
        )
    }

    suspend fun setAmbientVisualizerEnabled(enabled: Boolean) {
        dataStore.edit { it[VISUALIZER_OVERLAY_ENABLED] = enabled }
    }

    suspend fun setAmbientVisualizerOpacity(percent: Int) {
        dataStore.edit { it[VISUALIZER_OVERLAY_OPACITY] = percent.coerceIn(0, 100) }
    }

    suspend fun setAmbientVisualizerBlackPoint(percent: Int) {
        dataStore.edit {
            it[VISUALIZER_OVERLAY_BLACK_POINT] =
                percent.coerceIn(0, AmbientVisualizerSettings.MAX_BLACK_POINT)
        }
    }

    suspend fun setAmbientVisualizerBlend(mode: VisualizerBlendMode) {
        dataStore.edit { it[VISUALIZER_OVERLAY_BLEND] = mode.id }
    }

    /** Hide the square album cover in the player while the ambient
     *  visualizer is on — the backdrop stays; the artwork stands down
     *  so the MilkDrop atmosphere is the whole show. */
    suspend fun setAmbientVisualizerHideCover(hide: Boolean) {
        dataStore.edit { it[VISUALIZER_OVERLAY_HIDE_COVER] = hide }
    }
    suspend fun setVisualizerShowFps(enabled: Boolean) {
        dataStore.edit { it[VISUALIZER_SHOW_FPS] = enabled }
    }
    suspend fun setVisualizerFullscreen(enabled: Boolean) {
        dataStore.edit { it[VISUALIZER_FULLSCREEN] = enabled }
    }
    suspend fun setVisualizerTouchWaveform(enabled: Boolean) {
        dataStore.edit { it[VISUALIZER_TOUCH_WAVEFORM] = enabled }
    }

    val visualizerFavoritePresets: Flow<Set<String>> = dataStore.data.map {
        it[VISUALIZER_FAVORITE_PRESETS] ?: emptySet()
    }
    /** Whether the preset was picked from the favourites, which Next and Previous then keep to. */
    val visualizerFromFavorites: Flow<Boolean> =
        dataStore.data.map { it[VISUALIZER_FROM_FAVORITES] ?: false }.distinctUntilChanged()
    suspend fun setVisualizerFromFavorites(value: Boolean) {
        dataStore.edit { it[VISUALIZER_FROM_FAVORITES] = value }
    }
    suspend fun toggleVisualizerFavoritePreset(presetId: String) {
        dataStore.edit { prefs ->
            val current = prefs[VISUALIZER_FAVORITE_PRESETS] ?: emptySet()
            prefs[VISUALIZER_FAVORITE_PRESETS] = if (presetId in current) {
                current - presetId
            } else {
                current + presetId
            }
        }
    }

    val visualizerCrashedPresets: Flow<Set<String>> = dataStore.data.map {
        it[VISUALIZER_CRASHED_PRESETS] ?: emptySet()
    }
    suspend fun addVisualizerCrashedPreset(relativePath: String) {
        dataStore.edit { prefs ->
            prefs[VISUALIZER_CRASHED_PRESETS] = (prefs[VISUALIZER_CRASHED_PRESETS] ?: emptySet()) + relativePath
        }
    }
    suspend fun clearVisualizerCrashedPresets() {
        dataStore.edit { it.remove(VISUALIZER_CRASHED_PRESETS) }
    }

    val nowPlayingViewMode: Flow<NowPlayingViewMode> = dataStore.data.map { prefs ->
        prefs[NOW_PLAYING_VIEW_MODE]?.let { NowPlayingViewMode.valueOf(it) } ?: NowPlayingViewMode.COVER_ART
    }
    suspend fun setNowPlayingViewMode(mode: NowPlayingViewMode) {
        dataStore.edit { it[NOW_PLAYING_VIEW_MODE] = mode.name }
    }

    /**
     * The cover's view the listener left on (the name of a `CoverVisual`),
     * or null before one was ever picked. Kept, so leaving the player or the
     * app does not put it back on the first one.
     */
    val coverVisual: Flow<String?> = dataStore.data.map { it[COVER_VISUAL] }.distinctUntilChanged()
    suspend fun setCoverVisual(name: String) {
        dataStore.edit { it[COVER_VISUAL] = name }
    }

    /** The 3D spectrogram behind the player, on or off: its own switch in the cover's row. */
    val spectrogram3dOn: Flow<Boolean> = dataStore.data.map { it[SPECTROGRAM_3D_ON] ?: false }.distinctUntilChanged()
    suspend fun setSpectrogram3dOn(on: Boolean) {
        dataStore.edit { it[SPECTROGRAM_3D_ON] = on }
    }

    /** Whether this phone can draw the 3D spectrogram: one mesh on the GPU, from Android 10. */
    private val spectrogram3dSupported: Boolean
        get() = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q

    /**
     * At every start: a 3D view an older build saved as the cover's view
     * becomes the 3D spectrogram's switch on, with the cover's own view off
     * (the companion's [splitCoverViews]), so the player looks as it did.
     * With nothing of the kind saved it writes nothing.
     */
    suspend fun splitCoverViews() {
        dataStore.edit { splitCoverViews(it, spectrogram3dSupported) }
    }

    // --- Radio ranking weights ---

    val radioPlannerWeights: Flow<RadioPlannerWeights> = dataStore.data.map { prefs ->
        val defaults = RadioPlannerWeights.DEFAULT
        RadioPlannerWeights(
            localLibrary = prefs[RADIO_WEIGHT_LOCAL_LIBRARY] ?: defaults.localLibrary,
            qobuz = prefs[RADIO_WEIGHT_QOBUZ] ?: defaults.qobuz,
            spotifyDiscovery = prefs[RADIO_WEIGHT_SPOTIFY_DISCOVERY] ?: defaults.spotifyDiscovery,
            canonicalVersionBias = prefs[RADIO_WEIGHT_CANONICAL_VERSION_BIAS] ?: defaults.canonicalVersionBias,
            novelty = prefs[RADIO_WEIGHT_NOVELTY] ?: defaults.novelty,
            familiarity = prefs[RADIO_WEIGHT_FAMILIARITY] ?: defaults.familiarity,
            artistSimilarity = prefs[RADIO_WEIGHT_ARTIST_SIMILARITY] ?: defaults.artistSimilarity,
            genreTagSimilarity = prefs[RADIO_WEIGHT_GENRE_TAG_SIMILARITY] ?: defaults.genreTagSimilarity,
            eraConsistency = prefs[RADIO_WEIGHT_ERA_CONSISTENCY] ?: defaults.eraConsistency,
            avoidRecentlyPlayed = prefs[RADIO_WEIGHT_AVOID_RECENTLY_PLAYED] ?: defaults.avoidRecentlyPlayed,
            discoveryDistance = prefs[RADIO_WEIGHT_DISCOVERY_DISTANCE] ?: defaults.discoveryDistance,
        ).clamped()
    }

    suspend fun setRadioPlannerWeights(weights: RadioPlannerWeights) {
        val clamped = weights.clamped()
        dataStore.edit { prefs ->
            prefs[RADIO_WEIGHT_LOCAL_LIBRARY] = clamped.localLibrary
            prefs[RADIO_WEIGHT_QOBUZ] = clamped.qobuz
            prefs[RADIO_WEIGHT_SPOTIFY_DISCOVERY] = clamped.spotifyDiscovery
            prefs[RADIO_WEIGHT_CANONICAL_VERSION_BIAS] = clamped.canonicalVersionBias
            prefs[RADIO_WEIGHT_NOVELTY] = clamped.novelty
            prefs[RADIO_WEIGHT_FAMILIARITY] = clamped.familiarity
            prefs[RADIO_WEIGHT_ARTIST_SIMILARITY] = clamped.artistSimilarity
            prefs[RADIO_WEIGHT_GENRE_TAG_SIMILARITY] = clamped.genreTagSimilarity
            prefs[RADIO_WEIGHT_ERA_CONSISTENCY] = clamped.eraConsistency
            prefs[RADIO_WEIGHT_AVOID_RECENTLY_PLAYED] = clamped.avoidRecentlyPlayed
            prefs[RADIO_WEIGHT_DISCOVERY_DISTANCE] = clamped.discoveryDistance
        }
    }

    suspend fun resetRadioPlannerWeights() {
        setRadioPlannerWeights(RadioPlannerWeights.DEFAULT)
    }


    // --- Spotify ---
    /**
     * The Spotify account sign-in was removed: playlist import reads a pasted
     * link with no account. A phone that signed in still holds its tokens and
     * the sign-in's half-finished state; they are deleted, once a launch, if
     * there.
     */
    suspend fun clearRetiredSpotifySignIn() {
        dataStore.edit {
            if (it[SPOTIFY_ACCESS_TOKEN] != null || it[SPOTIFY_REFRESH_TOKEN] != null ||
                it[SPOTIFY_TOKEN_EXPIRES_AT] != null || it[SPOTIFY_USER_NAME] != null
            ) {
                it.remove(SPOTIFY_ACCESS_TOKEN)
                it.remove(SPOTIFY_REFRESH_TOKEN)
                it.remove(SPOTIFY_TOKEN_EXPIRES_AT)
                it.remove(SPOTIFY_USER_NAME)
            }
        }
        runCatching { context.deleteSharedPreferences("spotify_pkce") }
    }

    // --- Onboarding ---
    // Missing key reads false so both fresh installs and updates from builds
    // that never wrote it get routed into the first-run flow exactly once.
    val onboardingComplete: Flow<Boolean> = dataStore.data.map { it[ONBOARDING_COMPLETE] ?: false }
    suspend fun setOnboardingComplete(complete: Boolean) {
        dataStore.edit { it[ONBOARDING_COMPLETE] = complete }
    }

    // --- EQ / AutoEQ ---
    val eqTutorialSeen: Flow<Boolean> = dataStore.data.map { it[EQ_TUTORIAL_SEEN] ?: false }
    suspend fun setEqTutorialSeen(seen: Boolean) {
        dataStore.edit { it[EQ_TUTORIAL_SEEN] = seen }
    }

    val eqEnabled: Flow<Boolean> = dataStore.data.map { it[EQ_ENABLED] ?: false }
    val eqActivePresetId: Flow<String?> = dataStore.data.map { it[EQ_ACTIVE_PRESET_ID] }
    val eqTargetId: Flow<String> = dataStore.data.map { it[EQ_TARGET_ID] ?: "harman_oe_2018" }
    val eqPreamp: Flow<Double> = dataStore.data.map { it[EQ_PREAMP] ?: 0.0 }
    val eqAutoPreamp: Flow<Boolean> = dataStore.data.map { it[EQ_AUTO_PREAMP] ?: false }
    val eqBandsJson: Flow<String?> = dataStore.data.map { it[EQ_BANDS_JSON] }
    val eqBandsRJson: Flow<String?> = dataStore.data.map { it[EQ_BANDS_R_JSON] }
    val eqStereoMode: Flow<Boolean> = dataStore.data.map { it[EQ_STEREO_MODE] ?: false }

    /** System-wide AutoEQ master toggle (global output-mix effect). Off by default. */
    val systemWideAutoEqEnabled: Flow<Boolean> =
        dataStore.data.map { it[SYSTEM_WIDE_AUTOEQ_ENABLED] ?: false }

    suspend fun setSystemWideAutoEqEnabled(enabled: Boolean) {
        dataStore.edit { it[SYSTEM_WIDE_AUTOEQ_ENABLED] = enabled }
    }

    /**
     * System-wide through Shizuku: other apps play through the real
     * parametric correction where the standard effect samples it. Off by
     * default; means nothing with system-wide off.
     */
    val systemWidePeqShizuku: Flow<Boolean> =
        dataStore.data.map { it[SYSTEM_WIDE_PEQ_SHIZUKU] ?: false }

    suspend fun setSystemWidePeqShizuku(enabled: Boolean) {
        dataStore.edit { it[SYSTEM_WIDE_PEQ_SHIZUKU] = enabled }
    }

    /** The Crossfeed page's settings as CrossfeedState.encode wrote them, or null. */
    val crossfeedJson: Flow<String?> = dataStore.data.map { it[CROSSFEED_JSON] }

    suspend fun setCrossfeedJson(json: String) {
        dataStore.edit { it[CROSSFEED_JSON] = json }
    }

    /** Whether the Shizuku option's setup steps were read to the end on this phone. */
    val shizukuPeqStepsSeen: Flow<Boolean> =
        dataStore.data.map { it[SHIZUKU_PEQ_STEPS_SEEN] ?: false }

    suspend fun setShizukuPeqStepsSeen() {
        dataStore.edit { it[SHIZUKU_PEQ_STEPS_SEEN] = true }
    }

    /** Bass/treble tone shelves for the system-wide effect (after AutoEQ). */
    val systemToneControls: Flow<ToneControls> = dataStore.data
        .map { it[SYSTEM_TONE_CONTROLS_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw?.let { jsonStr ->
                runCatching { json.decodeFromString<ToneControls>(jsonStr).clamped() }
                    .getOrDefault(ToneControls.DEFAULT)
            } ?: ToneControls.DEFAULT
        }

    suspend fun setSystemToneControls(controls: ToneControls) {
        dataStore.edit {
            it[SYSTEM_TONE_CONTROLS_JSON] = json.encodeToString(controls.clamped())
        }
    }

    suspend fun setEqEnabled(enabled: Boolean) {
        dataStore.edit { it[EQ_ENABLED] = enabled }
    }

    suspend fun setEqActivePreset(presetId: String?) {
        dataStore.edit {
            if (presetId != null) {
                it[EQ_ACTIVE_PRESET_ID] = presetId
            } else {
                it.remove(EQ_ACTIVE_PRESET_ID)
            }
        }
    }

    suspend fun setEqTarget(targetId: String) {
        dataStore.edit { it[EQ_TARGET_ID] = targetId }
    }

    suspend fun setEqPreamp(preamp: Double) {
        dataStore.edit { it[EQ_PREAMP] = preamp }
    }

    suspend fun setEqAutoPreamp(enabled: Boolean) {
        dataStore.edit { it[EQ_AUTO_PREAMP] = enabled }
    }

    suspend fun setEqBands(bandsJson: String?) {
        dataStore.edit {
            if (bandsJson != null) {
                it[EQ_BANDS_JSON] = bandsJson
            } else {
                it.remove(EQ_BANDS_JSON)
            }
        }
    }

    suspend fun setEqBandsR(bandsJson: String?) {
        dataStore.edit {
            if (bandsJson != null) {
                it[EQ_BANDS_R_JSON] = bandsJson
            } else {
                it.remove(EQ_BANDS_R_JSON)
            }
        }
    }

    suspend fun setEqStereoMode(enabled: Boolean) {
        dataStore.edit { it[EQ_STEREO_MODE] = enabled }
    }

    // --- Per-device AutoEQ (see OutputEq) ---

    /** Which preset each output plays through, by OutputId.key. */
    val eqOutputAssignments: Flow<Map<String, String>> = dataStore.data
        .map { it[EQ_OUTPUT_ASSIGNMENTS_JSON] }
        .distinctUntilChanged()
        .map(::decodeAssignments)

    /** Changes the assignments in one edit, so two quick changes cannot drop one. */
    suspend fun updateEqOutputAssignments(transform: (Map<String, String>) -> Map<String, String>) {
        dataStore.edit {
            val now = decodeAssignments(it[EQ_OUTPUT_ASSIGNMENTS_JSON])
            val next = transform(now)
            if (next != now) it[EQ_OUTPUT_ASSIGNMENTS_JSON] = json.encodeToString(next)
        }
    }

    /** The named devices seen, most recent first, for the assign sheet. */
    val eqKnownOutputs: Flow<List<tf.monochrome.android.audio.eq.OutputId>> = dataStore.data
        .map { it[EQ_KNOWN_OUTPUTS_JSON] }
        .distinctUntilChanged()
        .map(::decodeKnownOutputs)

    suspend fun rememberEqOutput(seen: tf.monochrome.android.audio.eq.OutputId) {
        dataStore.edit {
            val known = decodeKnownOutputs(it[EQ_KNOWN_OUTPUTS_JSON])
            val next = tf.monochrome.android.audio.eq.OutputEq.remember(known, seen)
            if (next != known) it[EQ_KNOWN_OUTPUTS_JSON] = json.encodeToString(next)
        }
    }

    // --- Per-output sync (see OutputSync) ---

    /** How late each output plays, in milliseconds, by OutputId.key. */
    val outputSyncDelays: Flow<Map<String, Int>> = dataStore.data
        .map { it[OUTPUT_SYNC_JSON] }
        .distinctUntilChanged()
        .map { raw -> raw?.let { runCatching { json.decodeFromString<Map<String, Int>>(it) }.getOrNull() } ?: emptyMap() }

    /** Changes the delays in one edit, so two quick changes cannot drop one. */
    suspend fun updateOutputSyncDelays(transform: (Map<String, Int>) -> Map<String, Int>) {
        dataStore.edit {
            val now = it[OUTPUT_SYNC_JSON]?.let { raw ->
                runCatching { json.decodeFromString<Map<String, Int>>(raw) }.getOrNull()
            } ?: emptyMap()
            val next = transform(now)
            if (next != now) it[OUTPUT_SYNC_JSON] = json.encodeToString(next)
        }
    }

    /** Whether the old lyrics, visualizer and Trypt Mania delays were folded into it. */
    val outputSyncMigrated: Flow<Boolean> = dataStore.data.map { it[OUTPUT_SYNC_MIGRATED] ?: false }

    suspend fun setOutputSyncMigrated() {
        dataStore.edit { it[OUTPUT_SYNC_MIGRATED] = true }
    }

    private fun decodeAssignments(raw: String?): Map<String, String> =
        raw?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() } ?: emptyMap()

    private fun decodeKnownOutputs(raw: String?): List<tf.monochrome.android.audio.eq.OutputId> =
        raw?.let {
            runCatching { json.decodeFromString<List<tf.monochrome.android.audio.eq.OutputId>>(it) }.getOrNull()
        } ?: emptyList()

    /**
     * Makes [preset] the AutoEQ and switches the EQ on, in one write: the keys
     * EqViewModel.loadPreset writes, for the per-device switch, which runs with
     * no EQ screen open. One edit, so the service never rebuilds its filters
     * from half a preset.
     *
     * The right ear as loadPreset does it: a stereo preset brings its own and
     * turns 2-channel mode on; a mono one drives both ears only while 2-channel
     * mode is on and has a right ear to replace. With it off, the stored right
     * ear is a calibration kept for later, not to be overwritten.
     *
     * The headphone and its curves too (`PresetHeadphones.restore`), so the EQ
     * screen opens on the headphone this preset was made for, not the one
     * picked before the output switched.
     */
    suspend fun applyEqPreset(preset: tf.monochrome.android.domain.model.EqPreset) {
        val bandsSerializer = kotlinx.serialization.builtins.ListSerializer(
            tf.monochrome.android.domain.model.EqBand.serializer(),
        )
        val curveSerializer = kotlinx.serialization.builtins.ListSerializer(
            tf.monochrome.android.domain.model.FrequencyPoint.serializer(),
        )
        val bands = json.encodeToString(bandsSerializer, preset.bands)
        val presetR = preset.bandsR
        dataStore.edit {
            val shown = tf.monochrome.android.audio.eq.PresetHeadphones.restore(
                preset,
                stereoAfterLoad = presetR != null || it[EQ_STEREO_MODE] == true,
            )
            val headphone = shown.headphone
            if (headphone != null) {
                it[EQ_SELECTED_HEADPHONE_ID] = headphone.id
                it[EQ_SELECTED_HEADPHONE_NAME] = headphone.name
            } else {
                it.remove(EQ_SELECTED_HEADPHONE_ID)
                it.remove(EQ_SELECTED_HEADPHONE_NAME)
            }
            val left = shown.left.curve
            if (left.isEmpty()) it.remove(EQ_MEASUREMENT_JSON)
            else it[EQ_MEASUREMENT_JSON] = json.encodeToString(curveSerializer, left)
            shown.right?.curve?.let { right ->
                if (right.isEmpty()) it.remove(EQ_MEASUREMENT_R_JSON)
                else it[EQ_MEASUREMENT_R_JSON] = json.encodeToString(curveSerializer, right)
            }

            if (presetR != null) {
                it[EQ_BANDS_R_JSON] = json.encodeToString(bandsSerializer, presetR)
                it[EQ_STEREO_MODE] = true
            } else if (it[EQ_STEREO_MODE] == true) {
                val storedR = it[EQ_BANDS_R_JSON]
                    ?.let { raw -> runCatching { json.decodeFromString(bandsSerializer, raw) }.getOrNull() }
                if (!storedR.isNullOrEmpty()) it[EQ_BANDS_R_JSON] = bands
            }
            it[EQ_ACTIVE_PRESET_ID] = preset.id
            it[EQ_PREAMP] = preset.preamp.toDouble()
            it[EQ_TARGET_ID] = preset.targetId
            it[EQ_BANDS_JSON] = bands
            it[EQ_ENABLED] = true
        }
    }

    val eqCustomTargetsJson: Flow<String> = dataStore.data.map { it[EQ_CUSTOM_TARGETS_JSON] ?: "[]" }
    suspend fun setEqCustomTargets(json: String) {
        dataStore.edit { it[EQ_CUSTOM_TARGETS_JSON] = json }
    }

    val eqSelectedHeadphoneId: Flow<String?> = dataStore.data.map { it[EQ_SELECTED_HEADPHONE_ID] }
    val eqSelectedHeadphoneName: Flow<String?> = dataStore.data.map { it[EQ_SELECTED_HEADPHONE_NAME] }
    suspend fun setEqSelectedHeadphone(id: String, name: String) {
        dataStore.edit {
            it[EQ_SELECTED_HEADPHONE_ID] = id
            it[EQ_SELECTED_HEADPHONE_NAME] = name
        }
    }
    suspend fun clearEqSelectedHeadphone() {
        dataStore.edit {
            it.remove(EQ_SELECTED_HEADPHONE_ID)
            it.remove(EQ_SELECTED_HEADPHONE_NAME)
        }
    }

    // Cached parsed FR points from the last loaded measurement, JSON-encoded.
    // Lets the EQ screen restore the curve on cold start without re-fetching.
    val eqMeasurementJson: Flow<String?> = dataStore.data.map { it[EQ_MEASUREMENT_JSON] }
    suspend fun setEqMeasurementJson(json: String?) {
        dataStore.edit {
            if (json != null) it[EQ_MEASUREMENT_JSON] = json
            else it.remove(EQ_MEASUREMENT_JSON)
        }
    }

    // Right-channel counterpart of the cached measurement, for 2-channel mode.
    val eqMeasurementRJson: Flow<String?> = dataStore.data.map { it[EQ_MEASUREMENT_R_JSON] }
    suspend fun setEqMeasurementRJson(json: String?) {
        dataStore.edit {
            if (json != null) it[EQ_MEASUREMENT_R_JSON] = json
            else it.remove(EQ_MEASUREMENT_R_JSON)
        }
    }

    // User-uploaded headphone measurements, JSON-encoded as List<Headphone>.
    // Each entry carries its own parsed FR points so it works fully offline.
    val eqUploadedHeadphonesJson: Flow<String> =
        dataStore.data.map { it[EQ_UPLOADED_HEADPHONES_JSON] ?: "[]" }
    suspend fun setEqUploadedHeadphonesJson(json: String) {
        dataStore.edit { it[EQ_UPLOADED_HEADPHONES_JSON] = json }
    }

    // --- Parametric EQ (independent of AutoEQ) ---
    val paramEqEnabled: Flow<Boolean> = dataStore.data.map { it[PARAM_EQ_ENABLED] ?: false }
    val paramEqActivePresetId: Flow<String?> = dataStore.data.map { it[PARAM_EQ_ACTIVE_PRESET_ID] }
    val paramEqPreamp: Flow<Double> = dataStore.data.map { it[PARAM_EQ_PREAMP] ?: 0.0 }
    val paramEqBandsJson: Flow<String?> = dataStore.data.map { it[PARAM_EQ_BANDS_JSON] }

    suspend fun setParamEqEnabled(enabled: Boolean) {
        dataStore.edit { it[PARAM_EQ_ENABLED] = enabled }
    }

    suspend fun setParamEqActivePreset(presetId: String?) {
        dataStore.edit {
            if (presetId != null) {
                it[PARAM_EQ_ACTIVE_PRESET_ID] = presetId
            } else {
                it.remove(PARAM_EQ_ACTIVE_PRESET_ID)
            }
        }
    }

    suspend fun setParamEqPreamp(preamp: Double) {
        dataStore.edit { it[PARAM_EQ_PREAMP] = preamp }
    }

    suspend fun setParamEqBands(bandsJson: String?) {
        dataStore.edit {
            if (bandsJson != null) {
                it[PARAM_EQ_BANDS_JSON] = bandsJson
            } else {
                it.remove(PARAM_EQ_BANDS_JSON)
            }
        }
    }

    // --- DSP Mixer ---
    val dspEnabled: Flow<Boolean> = dataStore.data.map { it[DSP_ENABLED] ?: false }
    suspend fun setDspEnabled(enabled: Boolean) {
        dataStore.edit { it[DSP_ENABLED] = enabled }
    }

    val dspStateJson: Flow<String?> = dataStore.data.map { it[DSP_STATE_JSON] }
    suspend fun setDspStateJson(json: String?) {
        dataStore.edit {
            if (json.isNullOrBlank()) it.remove(DSP_STATE_JSON)
            else it[DSP_STATE_JSON] = json
        }
    }

    /**
     * Mixer channel coloring mode. false (default) = curated fixed palette
     * (distinct per-bus colors); true = colors derived from the current
     * album/theme accent so the strips track the dynamic player color.
     */
    val mixerChannelDynamic: Flow<Boolean> = dataStore.data.map { it[MIXER_CHANNEL_DYNAMIC] ?: false }
    suspend fun setMixerChannelDynamic(enabled: Boolean) {
        dataStore.edit { it[MIXER_CHANNEL_DYNAMIC] = enabled }
    }

    /**
     * Per-block frame count the MixBusProcessor passes into nativeProcess.
     * Smaller = lower latency + higher CPU; larger = lower CPU + slightly
     * higher latency. Restricted to powers of two between 128 and 2048;
     * unknown values fall back to 1024 (the sane default that matches
     * Android's typical AudioTrack period).
     */
    val dspBlockSize: Flow<Int> = dataStore.data.map { prefs ->
        val v = prefs[DSP_BLOCK_SIZE] ?: 1024
        if (v in DSP_BLOCK_SIZES) v else 1024
    }
    suspend fun setDspBlockSize(value: Int) {
        if (value !in DSP_BLOCK_SIZES) return
        dataStore.edit { it[DSP_BLOCK_SIZE] = value }
    }

    /**
     * Whether a multichannel stream is spread across the mixer, one bus per
     * channel group (front, centre, LFE, surrounds, heights), or runs whole
     * through bus 1 like stereo. Spread by default.
     */
    val dspSpreadChannels: Flow<Boolean> = dataStore.data.map { it[DSP_SPREAD_CHANNELS] ?: true }
    suspend fun setDspSpreadChannels(value: Boolean) {
        dataStore.edit { it[DSP_SPREAD_CHANNELS] = value }
    }

    /**
     * Exclusive UAC2 path — libusb-backed, bypasses Android's audio
     * framework entirely (UAPP-style): the bit-perfect path to a USB DAC.
     * Default false; requires the user to also have
     * "Disable USB audio routing" on in Developer Options for the
     * libusb claim to succeed on most non-rooted devices.
     */
    val usbExclusiveBitPerfectEnabled: Flow<Boolean> =
        dataStore.data.map { it[USB_EXCLUSIVE_BIT_PERFECT_ENABLED] ?: false }
    suspend fun setUsbExclusiveBitPerfectEnabled(enabled: Boolean) {
        dataStore.edit { it[USB_EXCLUSIVE_BIT_PERFECT_ENABLED] = enabled }
    }

    /**
     * Hi-res sources (24-bit, 32-bit, float) keep their resolution on the
     * normal Android output — Bluetooth, speaker, wired — instead of being
     * cut to 16 bits before the DSP. Default on; off restores the 16-bit path.
     */
    val hiResHalOutputEnabled: Flow<Boolean> =
        dataStore.data.map { it[HIRES_HAL_OUTPUT_ENABLED] ?: true }
    suspend fun setHiResHalOutputEnabled(enabled: Boolean) {
        dataStore.edit { it[HIRES_HAL_OUTPUT_ENABLED] = enabled }
    }

    /**
     * Play without asking Android for audio focus, so another app's sound —
     * a game, a video — plays alongside instead of pausing this one. Default
     * off: then focus is requested as usual and another app taking it pauses
     * or ducks playback.
     */
    // distinctUntilChanged: DataStore emits on every write to any key (the
    // download queue rewrites itself per track), and the service applies each
    // emission to the player. Re-applied during a call, focus was asked for
    // again, refused, and playback stayed paused once the call ended.
    val ignoreAudioFocus: Flow<Boolean> =
        dataStore.data.map { it[IGNORE_AUDIO_FOCUS] ?: false }.distinctUntilChanged()
    suspend fun setIgnoreAudioFocus(enabled: Boolean) {
        dataStore.edit { it[IGNORE_AUDIO_FOCUS] = enabled }
    }

    /**
     * Fold multichannel (5.1/7.1/16 ch) tracks down to stereo (fixed gain
     * matrix) at the head of the AudioProcessor chain. Default true — the DSP/EQ
     * stages are stereo-only. When false, multichannel PCM passes through
     * to AudioTrack untouched (the device downmixes or outputs natively)
     * and DSP/EQ are bypassed for those tracks.
     */
    val multichannelDownmixEnabled: Flow<Boolean> =
        dataStore.data.map { it[MULTICHANNEL_DOWNMIX_ENABLED] ?: true }
    suspend fun setMultichannelDownmixEnabled(enabled: Boolean) {
        dataStore.edit { it[MULTICHANNEL_DOWNMIX_ENABLED] = enabled }
    }

    // --- Library / Local Media ---

    /**
     * Local tracks are titled by their file name instead of their title tag.
     *
     * For files whose tags are wrong or shared: two renders of one song carry
     * the same title tag, so they listed as the same song, and renaming the
     * files changed nothing because the tag always won.
     */
    val localTitleFromFileName: Flow<Boolean> =
        dataStore.data.map { it[LOCAL_TITLE_FROM_FILENAME] ?: false }

    suspend fun setLocalTitleFromFileName(enabled: Boolean) {
        dataStore.edit { it[LOCAL_TITLE_FROM_FILENAME] = enabled }
    }

    /**
     * The [localTitleFromFileName] the last finished full scan applied. Titles
     * are written at scan time, so when this differs from the switch the next
     * full scan re-reads every file. Recorded only when a scan completes, so a
     * scan cut short is simply redone.
     */
    val localTitleModeScanned: Flow<Boolean> =
        dataStore.data.map { it[LOCAL_TITLE_MODE_SCANNED] ?: false }

    suspend fun setLocalTitleModeScanned(fromFileName: Boolean) {
        dataStore.edit { it[LOCAL_TITLE_MODE_SCANNED] = fromFileName }
    }

    /**
     * The numbering heal (MediaScanner.NUMBERING_HEAL_VERSION) the last
     * finished full scan applied. Below the current one, the next full scan
     * re-reads rows whose artist looks like a track or disc number; then never
     * again, so an artist really named "311" is not re-read on every scan.
     * Recorded only when a scan completes, so a scan cut short is redone.
     * Device-local, like the title mode: it describes this device's library.
     */
    val localNumberingHealScanned: Flow<Int> =
        dataStore.data.map { it[LOCAL_NUMBERING_HEAL_SCANNED] ?: 0 }

    suspend fun setLocalNumberingHealScanned(version: Int) {
        dataStore.edit { it[LOCAL_NUMBERING_HEAL_SCANNED] = version }
    }

    /** The version of the tag reader the library was last read whole with (MediaScanner.TAG_READER_VERSION). */
    val localTagReaderScanned: Flow<Int> =
        dataStore.data.map { it[LOCAL_TAG_READER_SCANNED] ?: 0 }

    suspend fun setLocalTagReaderScanned(version: Int) {
        dataStore.edit { it[LOCAL_TAG_READER_SCANNED] = version }
    }
    val excludedPathsJson: Flow<String> = dataStore.data.map { it[EXCLUDED_PATHS_JSON] ?: "[]" }

    /** The excluded paths, decoded. The stored JSON is the source of truth. */
    val excludedPaths: Flow<Set<String>> = excludedPathsJson
        .distinctUntilChanged()
        .map { raw -> runCatching { json.decodeFromString<Set<String>>(raw) }.getOrDefault(emptySet()) }

    suspend fun addExcludedPath(path: String) {
        dataStore.edit { prefs ->
            val current = prefs[EXCLUDED_PATHS_JSON]
                ?.let { runCatching { json.decodeFromString<Set<String>>(it) }.getOrNull() }
                ?: emptySet()
            prefs[EXCLUDED_PATHS_JSON] = json.encodeToString(current + path)
        }
    }

    /**
     * Which build last rebuilt `local_folders`.
     *
     * The folder tree used to be written without its intermediate folders, and
     * the table is only rebuilt during a scan — so fixing the builder would
     * leave every existing install broken until the user happened to rescan.
     * Bumping [FOLDER_TREE_REBUILD_VERSION] makes the next launch rebuild it
     * once, which costs a query and a table rewrite rather than a scan.
     */
    val folderTreeRebuildVersion: Flow<Int> = dataStore.data.map { it[FOLDER_TREE_REBUILD] ?: 0 }
    suspend fun setFolderTreeRebuildVersion(version: Int) {
        dataStore.edit { it[FOLDER_TREE_REBUILD] = version }
    }

    /**
     * Which build last filled in the library's tempo, key and ReplayGain tags.
     *
     * A scan reads them now, but it only reads a file that changed, so every
     * track scanned before would have stayed without them. Bumping
     * MUSICAL_TAGS_VERSION (ScanCoordinator) makes the next launch read them
     * once, tags only.
     */
    val musicalTagsBackfillVersion: Flow<Int> = dataStore.data.map { it[MUSICAL_TAGS_BACKFILL] ?: 0 }

    /**
     * Where backfill [version] got to, a track id, so a run cut short resumes
     * there. Kept per version: a later backfill starts from the beginning,
     * not from where an earlier one stopped.
     */
    fun musicalTagsBackfillCursor(version: Int): Flow<Long> =
        dataStore.data.map { it[musicalTagsCursorKey(version)] ?: 0L }
    suspend fun setMusicalTagsBackfillCursor(version: Int, resumeAfter: Long) {
        dataStore.edit { it[musicalTagsCursorKey(version)] = resumeAfter }
    }

    /**
     * Tracks backfill [version] found no file for (an SD card out). The walk
     * went on past them; they are tried again at each launch until read, or
     * gone from the library.
     */
    fun musicalTagsBackfillMissing(version: Int): Flow<Set<Long>> =
        dataStore.data.map { prefs ->
            prefs[musicalTagsMissingKey(version)].orEmpty().mapNotNullTo(HashSet()) { it.toLongOrNull() }
        }
    suspend fun setMusicalTagsBackfillMissing(version: Int, ids: Set<Long>) {
        dataStore.edit {
            if (ids.isEmpty()) it.remove(musicalTagsMissingKey(version))
            else it[musicalTagsMissingKey(version)] = ids.mapTo(HashSet()) { id -> id.toString() }
        }
    }

    /** Marks backfill [version] done and drops its resume point, in one write. */
    suspend fun finishMusicalTagsBackfill(version: Int) {
        dataStore.edit {
            it[MUSICAL_TAGS_BACKFILL] = version
            it.remove(musicalTagsCursorKey(version))
        }
    }

    private fun musicalTagsCursorKey(version: Int) = longPreferencesKey("musical_tags_backfill_cursor_v$version")
    private fun musicalTagsMissingKey(version: Int) = stringSetPreferencesKey("musical_tags_backfill_missing_v$version")

    val userFolderRoots: Flow<Set<String>> = dataStore.data
        .map { it[USER_FOLDER_ROOTS_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            if (raw == null) emptySet()
            else runCatching { json.decodeFromString<Set<String>>(raw) }.getOrDefault(emptySet())
        }

    /**
     * Add a folder to scan, and stop excluding it.
     *
     * Both halves, in one edit. Adding a folder that was previously removed
     * used to leave its exclusion in place: the folder reappeared in the list
     * while every scan kept skipping its music, and nothing in the UI could
     * clear the exclusion again. "Add this folder" and "keep ignoring this
     * folder" are contradictory instructions, and the later one wins.
     */
    suspend fun addUserFolderRoot(path: String) {
        val root = path.trimEnd('/')
        dataStore.edit { prefs ->
            val current = prefs[USER_FOLDER_ROOTS_JSON]
                ?.let { runCatching { json.decodeFromString<Set<String>>(it) }.getOrNull() }
                ?: emptySet()
            prefs[USER_FOLDER_ROOTS_JSON] = json.encodeToString(current + root)

            val excluded = prefs[EXCLUDED_PATHS_JSON]
                ?.let { runCatching { json.decodeFromString<Set<String>>(it) }.getOrNull() }
                ?: emptySet()
            // Also drop exclusions ABOVE this folder. Re-adding /Music/Live
            // while /Music is excluded would otherwise still find nothing, and
            // the reason would be invisible.
            val survivors = excluded.filterNot { ex ->
                val e = ex.trimEnd('/')
                e == root || root.startsWith("$e/")
            }.toSet()
            if (survivors.size != excluded.size) {
                prefs[EXCLUDED_PATHS_JSON] = json.encodeToString(survivors)
            }
        }
    }

    suspend fun removeUserFolderRoot(path: String) {
        dataStore.edit { prefs ->
            val current = prefs[USER_FOLDER_ROOTS_JSON]
                ?.let { runCatching { json.decodeFromString<Set<String>>(it) }.getOrNull() }
                ?: return@edit
            prefs[USER_FOLDER_ROOTS_JSON] = json.encodeToString(current - path)
        }
    }

    // --- Library tab order ---
    val libraryTabOrder: Flow<List<String>> = dataStore.data.map { prefs ->
        prefs[LIBRARY_TAB_ORDER]?.split(",")?.filter { it.isNotBlank() }
            ?: listOf("overview", "local", "playlists", "favorites", "downloads")
    }

    // --- Page order & visibility (the one flat swipe list) ---
    // Deliberately no default here. Null means "never set", which is the signal
    // the migration needs to tell a fresh install from one carrying a
    // library_tab_order; a default baked in at this layer would erase it.
    // Defaults, reconciliation and the legacy migration all live together in
    // ui/navigation/AppPages.kt so they can be tested without DataStore.
    val pageOrderRaw: Flow<List<String>?> = dataStore.data.map { prefs ->
        prefs[PAGE_ORDER]?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }
    }
    suspend fun setPageOrder(order: List<String>) {
        dataStore.edit { it[PAGE_ORDER] = order.joinToString(",") }
    }

    val hiddenPages: Flow<Set<String>> = dataStore.data.map { it[HIDDEN_PAGES] ?: emptySet() }
    suspend fun setHiddenPages(hidden: Set<String>) {
        dataStore.edit { it[HIDDEN_PAGES] = hidden }
    }

    /** The nav bar's two middle buttons, always two different pages it can hold. */
    val navBarSlots: Flow<List<String>> = dataStore.data.map { prefs ->
        tf.monochrome.android.ui.navigation.sanitizeNavBarSlots(prefs[NAV_BAR_SLOTS]?.split(','))
    }
    suspend fun setNavBarSlots(slots: List<String>) {
        dataStore.edit { it[NAV_BAR_SLOTS] = slots.joinToString(",") }
    }

    // --- Library sort selections (persist Songs/Albums/Artists sort order) ---
    val songSort: Flow<String?> = dataStore.data.map { it[SONG_SORT] }
    val albumSort: Flow<String?> = dataStore.data.map { it[ALBUM_SORT] }
    val artistSort: Flow<String?> = dataStore.data.map { it[ARTIST_SORT] }
    suspend fun setSongSort(value: String) { dataStore.edit { it[SONG_SORT] = value } }
    suspend fun setAlbumSort(value: String) { dataStore.edit { it[ALBUM_SORT] = value } }
    suspend fun setArtistSort(value: String) { dataStore.edit { it[ARTIST_SORT] = value } }

    /** The one song-and-folder sort every folder screen uses (FolderSort.encode). */
    val folderSort: Flow<String?> = dataStore.data.map { it[FOLDER_SORT] }.distinctUntilChanged()
    suspend fun setFolderSort(value: String) { dataStore.edit { it[FOLDER_SORT] = value } }

    /** How the Library lists the listener's playlists ([tf.monochrome.android.ui.library.PlaylistSort]). */
    val playlistSort: Flow<String?> = dataStore.data.map { it[PLAYLIST_SORT] }.distinctUntilChanged()
    suspend fun setPlaylistSort(value: String) { dataStore.edit { it[PLAYLIST_SORT] = value } }

    // --- Car mode ---
    val carModeBandCount: Flow<Int> = dataStore.data.map { it[CAR_MODE_BAND_COUNT] ?: 10 }
    suspend fun setCarModeBandCount(count: Int) {
        dataStore.edit { it[CAR_MODE_BAND_COUNT] = count.coerceIn(3, 32) }
    }

    // --- Spectrum analyzer ---
    val spectrumAnalyzerEnabled: Flow<Boolean> = dataStore.data.map {
        it[SPECTRUM_ANALYZER_ENABLED] ?: true
    }
    suspend fun setSpectrumAnalyzerEnabled(enabled: Boolean) {
        dataStore.edit { it[SPECTRUM_ANALYZER_ENABLED] = enabled }
    }

    val spectrumShowOnNowPlaying: Flow<Boolean> = dataStore.data.map {
        it[SPECTRUM_SHOW_ON_NOW_PLAYING] ?: true
    }
    suspend fun setSpectrumShowOnNowPlaying(enabled: Boolean) {
        dataStore.edit { it[SPECTRUM_SHOW_ON_NOW_PLAYING] = enabled }
    }

    val spectrumFftSize: Flow<Int> = dataStore.data.map {
        it[SPECTRUM_FFT_SIZE] ?: 8192
    }
    suspend fun setSpectrumFftSize(size: Int) {
        val clamped = when {
            size <= 4096 -> 4096
            size <= 8192 -> 8192
            else -> 16384
        }
        dataStore.edit { it[SPECTRUM_FFT_SIZE] = clamped }
    }

    // --- Device / session (Supabase sync) ---
    val deviceLocalId: Flow<String?> = dataStore.data.map { it[DEVICE_LOCAL_ID] }
    suspend fun setDeviceLocalId(id: String) {
        dataStore.edit { it[DEVICE_LOCAL_ID] = id }
    }

    val deviceRemoteId: Flow<String?> = dataStore.data.map { it[DEVICE_REMOTE_ID] }
    suspend fun setDeviceRemoteId(id: String?) {
        dataStore.edit {
            if (id.isNullOrBlank()) it.remove(DEVICE_REMOTE_ID)
            else it[DEVICE_REMOTE_ID] = id
        }
    }

    // --- Lyrics 3D appearance ---
    val lyrics3dRotation: Flow<Float> = dataStore.data.map { it[LYRICS_3D_ROTATION] ?: 12f }
    val lyrics3dWaveSpeed: Flow<Float> = dataStore.data.map { it[LYRICS_3D_WAVE_SPEED] ?: 1f }
    val lyrics3dShadowDepth: Flow<Float> = dataStore.data.map { it[LYRICS_3D_SHADOW_DEPTH] ?: 0.7f }
    suspend fun setLyrics3dRotation(value: Float) {
        dataStore.edit { it[LYRICS_3D_ROTATION] = value.coerceIn(0f, 20f) }
    }
    suspend fun setLyrics3dWaveSpeed(value: Float) {
        dataStore.edit { it[LYRICS_3D_WAVE_SPEED] = value.coerceIn(0.25f, 3f) }
    }
    suspend fun setLyrics3dShadowDepth(value: Float) {
        dataStore.edit { it[LYRICS_3D_SHADOW_DEPTH] = value.coerceIn(0f, 1f) }
    }

    val lyricsBassReact: Flow<Float> = dataStore.data.map { it[LYRICS_BASS_REACT] ?: 0.8f }
    suspend fun setLyricsBassReact(value: Float) {
        dataStore.edit { it[LYRICS_BASS_REACT] = value.coerceIn(0f, 1f) }
    }

    /**
     * Full Player Visuals Studio settings. The JSON blob wins; installs that only
     * ever used the old four sliders fall back to those legacy keys so their
     * tuned look carries over the first time the Studio opens.
     */
    val lyricsFx: Flow<LyricsFxSettings> = dataStore.data
        // Select the keys this flow actually depends on, dedupe, and only then
        // deserialize. DataStore emits the WHOLE Preferences snapshot on every
        // write, so without this the JSON below was re-parsed every time any
        // unrelated setting anywhere in the app changed.
        .map { prefs ->
            LyricsFxRaw(
                json = prefs[LYRICS_FX_JSON],
                rotation = prefs[LYRICS_3D_ROTATION],
                waveSpeed = prefs[LYRICS_3D_WAVE_SPEED],
                shadowDepth = prefs[LYRICS_3D_SHADOW_DEPTH],
                bassReact = prefs[LYRICS_BASS_REACT],
            )
        }
        .distinctUntilChanged()
        .map { raw ->
            raw.json
                ?.let { s -> runCatching { json.decodeFromString<LyricsFxSettings>(s) }.getOrNull() }
                ?.clamped()
                ?: LyricsFxSettings(
                    rotationDegrees = raw.rotation ?: 12f,
                    waveSpeed = raw.waveSpeed ?: 1f,
                    shadowDepth = raw.shadowDepth ?: 0.7f,
                    bassReact = raw.bassReact ?: 0.8f,
                ).clamped()
        }

    suspend fun setLyricsFx(settings: LyricsFxSettings) {
        val clamped = settings.clamped()
        dataStore.edit { it[LYRICS_FX_JSON] = json.encodeToString(clamped) }
    }

    /**
     * The visual settings that follow the music. Cleaned on the way in and out
     * ([tf.monochrome.android.domain.model.VisualLinkCodec]): a link to a
     * setting this version does not know is dropped, and every range is clamped
     * into its setting's own.
     */
    val visualLinks: Flow<List<tf.monochrome.android.domain.model.VisualLink>> = dataStore.data
        .map { it[VISUAL_LINKS_JSON] }
        .distinctUntilChanged()
        .map { tf.monochrome.android.domain.model.VisualLinkCodec.decode(it) }

    suspend fun setVisualLinks(links: List<tf.monochrome.android.domain.model.VisualLink>) {
        val clean = tf.monochrome.android.domain.model.VisualLinkCodec.sanitize(links)
        dataStore.edit { it[VISUAL_LINKS_JSON] = tf.monochrome.android.domain.model.VisualLinkCodec.encode(clean) }
    }

    /** Every music link paused at once (Music links › the top switch). */
    val musicLinksPaused: Flow<Boolean> = dataStore.data
        .map { it[MUSIC_LINKS_PAUSED] ?: false }
        .distinctUntilChanged()

    suspend fun setMusicLinksPaused(paused: Boolean) {
        dataStore.edit { it[MUSIC_LINKS_PAUSED] = paused }
    }

    /** The look before the last theme pack, as a pack, or null when there is nothing to undo. */
    val themePackUndo: Flow<String?> = dataStore.data
        .map { it[THEME_PACK_UNDO_JSON] }
        .distinctUntilChanged()

    suspend fun setThemePackUndo(json: String?) {
        dataStore.edit {
            if (json != null) it[THEME_PACK_UNDO_JSON] = json else it.remove(THEME_PACK_UNDO_JSON)
        }
    }

    /**
     * How the world globe's outlines react to the music. Same shape as the
     * lyrics blob above — one JSON key, decoded lazily, and clamped on the way
     * both in and out so a hand-edited or future-versioned value can never hand
     * the renderer an amplitude it will draw the Earth inside out with.
     */
    val globeFx: Flow<tf.monochrome.android.domain.model.GlobeFxSettings> = dataStore.data
        .map { it[GLOBE_FX_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw
                ?.let { s ->
                    runCatching {
                        json.decodeFromString<tf.monochrome.android.domain.model.GlobeFxSettings>(s)
                    }.getOrNull()
                }
                ?.clamped()
                ?: tf.monochrome.android.domain.model.GlobeFxSettings()
        }

    suspend fun setGlobeFx(settings: tf.monochrome.android.domain.model.GlobeFxSettings) {
        dataStore.edit { it[GLOBE_FX_JSON] = json.encodeToString(settings.clamped()) }
    }

    /** User-saved Lyrics FX presets (empty until the user saves one). */
    val customLyricsFxPresets: Flow<List<tf.monochrome.android.domain.model.LyricsFxPreset>> =
        dataStore.data
            .map { it[LYRICS_FX_CUSTOM_PRESETS_JSON] }
            .distinctUntilChanged()
            .map { raw ->
                raw
                    ?.let { s ->
                        runCatching {
                            json.decodeFromString<List<tf.monochrome.android.domain.model.LyricsFxPreset>>(s)
                        }.getOrNull()
                    }
                    ?.map { it.copy(settings = it.settings.clamped()) }
                    ?: emptyList()
            }

    suspend fun setCustomLyricsFxPresets(presets: List<tf.monochrome.android.domain.model.LyricsFxPreset>) {
        dataStore.edit { it[LYRICS_FX_CUSTOM_PRESETS_JSON] = json.encodeToString(presets) }
    }

    /** Player-chrome (transport button) liquid-glass settings. */
    val playerGlass: Flow<tf.monochrome.android.domain.model.PlayerGlassSettings> = dataStore.data
        .map { it[PLAYER_GLASS_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw
                ?.let { s -> runCatching { json.decodeFromString<tf.monochrome.android.domain.model.PlayerGlassSettings>(s) }.getOrNull() }
                ?.clamped()
                ?: tf.monochrome.android.domain.model.PlayerGlassSettings.INITIAL
        }

    suspend fun setPlayerGlass(settings: tf.monochrome.android.domain.model.PlayerGlassSettings) {
        dataStore.edit { it[PLAYER_GLASS_JSON] = json.encodeToString(settings.clamped()) }
    }

    /** Mini-player glass settings (its own blob, same shape as [playerGlass]). */
    val miniPlayerGlass: Flow<tf.monochrome.android.domain.model.PlayerGlassSettings> = dataStore.data
        .map { it[MINI_PLAYER_GLASS_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw
                ?.let { s -> runCatching { json.decodeFromString<tf.monochrome.android.domain.model.PlayerGlassSettings>(s) }.getOrNull() }
                ?.clamped()
                ?: tf.monochrome.android.domain.model.PlayerGlassSettings.INITIAL
        }

    suspend fun setMiniPlayerGlass(settings: tf.monochrome.android.domain.model.PlayerGlassSettings) {
        dataStore.edit { it[MINI_PLAYER_GLASS_JSON] = json.encodeToString(settings.clamped()) }
    }

    /** The Wave Candy scope on the artwork and its kick punch. */
    val waveCandy: Flow<tf.monochrome.android.domain.model.WaveCandySettings> = dataStore.data
        .map { it[WAVE_CANDY_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw
                ?.let { s -> runCatching { json.decodeFromString<tf.monochrome.android.domain.model.WaveCandySettings>(s) }.getOrNull() }
                ?.clamped()
                ?: tf.monochrome.android.domain.model.WaveCandySettings.DEFAULT
        }

    suspend fun setWaveCandy(settings: tf.monochrome.android.domain.model.WaveCandySettings) {
        dataStore.edit { it[WAVE_CANDY_JSON] = json.encodeToString(settings.clamped()) }
    }

    /** The spectrum waterfall over the artwork: its depth, fade and angle. */
    val spectrumWaterfall: Flow<tf.monochrome.android.domain.model.SpectrumWaterfallSettings> = dataStore.data
        .map { it[SPECTRUM_WATERFALL_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw
                ?.let { s -> runCatching { json.decodeFromString<tf.monochrome.android.domain.model.SpectrumWaterfallSettings>(s) }.getOrNull() }
                ?.clamped()
                ?: tf.monochrome.android.domain.model.SpectrumWaterfallSettings.DEFAULT
        }

    suspend fun setSpectrumWaterfall(settings: tf.monochrome.android.domain.model.SpectrumWaterfallSettings) {
        dataStore.edit { it[SPECTRUM_WATERFALL_JSON] = json.encodeToString(settings.clamped()) }
    }

    /** The cover's 3D spectrogram: speed, camera, surface and pitch range. */
    val spectrogram3d: Flow<tf.monochrome.android.domain.model.Spectrogram3DSettings> = dataStore.data
        .map { it[SPECTROGRAM_3D_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw
                ?.let { s ->
                    runCatching { json.decodeFromString<tf.monochrome.android.domain.model.Spectrogram3DSettings>(s) }
                        .getOrNull()
                        // Sliders saved for the first renderer start again from the look as shipped.
                        ?.let { tf.monochrome.android.domain.model.Spectrogram3DSettings.fromSaved(s, it) }
                }
                ?.clamped()
                ?: tf.monochrome.android.domain.model.Spectrogram3DSettings.DEFAULT
        }

    suspend fun setSpectrogram3d(settings: tf.monochrome.android.domain.model.Spectrogram3DSettings) {
        dataStore.edit { it[SPECTROGRAM_3D_JSON] = json.encodeToString(settings.clamped()) }
    }

    /** Atmos renderer profile (mode / target layout / HRTF profile id). */
    val rendererProfile: Flow<tf.monochrome.android.domain.model.RendererProfile> = dataStore.data
        .map { it[RENDERER_PROFILE_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw
                ?.let { s -> runCatching { json.decodeFromString<tf.monochrome.android.domain.model.RendererProfile>(s) }.getOrNull() }
                ?.clamped()
                // "Render Atmos to speakers" has no switch any more (it could not
                // be tested, so the owner took it out): a profile saved with it on
                // must not leave a phone on a render nothing can turn off.
                ?.copy(speakerRender = false)
                ?: tf.monochrome.android.domain.model.RendererProfile.DEFAULT
        }

    suspend fun setRendererProfile(profile: tf.monochrome.android.domain.model.RendererProfile) {
        dataStore.edit { it[RENDERER_PROFILE_JSON] = json.encodeToString(profile.clamped()) }
    }

    /** Changes the saved profile in one step, so two pages changing it cannot undo each other. */
    suspend fun updateRendererProfile(
        change: (tf.monochrome.android.domain.model.RendererProfile) -> tf.monochrome.android.domain.model.RendererProfile,
    ) {
        dataStore.edit { prefs ->
            val saved = prefs[RENDERER_PROFILE_JSON]
                ?.let { s -> runCatching { json.decodeFromString<tf.monochrome.android.domain.model.RendererProfile>(s) }.getOrNull() }
                ?: tf.monochrome.android.domain.model.RendererProfile.DEFAULT
            prefs[RENDERER_PROFILE_JSON] = json.encodeToString(change(saved).clamped())
        }
    }

    /** The mixer's spatial map (off, at standard positions, until set). */
    val spatialPlacement: Flow<tf.monochrome.android.audio.dsp.spatial.SpatialPlacement> = dataStore.data
        .map { it[SPATIAL_PLACEMENT_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw
                ?.let { s -> runCatching { json.decodeFromString<tf.monochrome.android.audio.dsp.spatial.SpatialPlacement>(s) }.getOrNull() }
                ?: tf.monochrome.android.audio.dsp.spatial.SpatialPlacement.DEFAULT
        }

    suspend fun setSpatialPlacement(placement: tf.monochrome.android.audio.dsp.spatial.SpatialPlacement) {
        dataStore.edit { it[SPATIAL_PLACEMENT_JSON] = json.encodeToString(placement) }
    }

    /** User-saved Player Glass themes (empty until the user saves one). */
    val customPlayerGlassPresets: Flow<List<tf.monochrome.android.domain.model.PlayerGlassPreset>> =
        dataStore.data
            .map { it[PLAYER_GLASS_CUSTOM_PRESETS_JSON] }
            .distinctUntilChanged()
            .map { raw ->
                raw
                    ?.let { s ->
                        runCatching {
                            json.decodeFromString<List<tf.monochrome.android.domain.model.PlayerGlassPreset>>(s)
                        }.getOrNull()
                    }
                    ?.map { it.copy(settings = it.settings.clamped()) }
                    ?: emptyList()
            }

    suspend fun setCustomPlayerGlassPresets(presets: List<tf.monochrome.android.domain.model.PlayerGlassPreset>) {
        dataStore.edit { it[PLAYER_GLASS_CUSTOM_PRESETS_JSON] = json.encodeToString(presets) }
    }

    // ── Settings cloud-sync (export / import the allow-listed prefs) ─────────

    /** A tagged-JSON snapshot of only the [SETTINGS_SYNC_KEYS] prefs. */
    suspend fun exportSettingsJson(): String =
        SettingsSyncCodec.encode(syncSnapshotOf(dataStore.data.first()))

    /** The allow-listed subset of a Preferences snapshot, keyed by name. */
    private fun syncSnapshotOf(prefs: Preferences): Map<String, Any> =
        prefs.asMap()
            .filterKeys { it in SETTINGS_SYNC_KEYS }
            .mapKeys { it.key.name }
            .let { snapshot ->
                // The built-in rooms server's address carries a secret path: it
                // never leaves the device, and each device puts it back itself.
                if (API_SERVERS.name !in snapshot) snapshot
                else snapshot + (API_SERVERS.name to json.encodeToString(
                    tf.monochrome.android.data.api.BuiltInServer.withoutBuiltIn(savedApiServers(prefs), BuildConfig.BUILT_IN_ROOMS_SERVER),
                ))
            }

    /**
     * Apply a settings snapshot pulled from the cloud, in a single atomic edit.
     * Only keys on the allow-list are written (a hostile/stale blob can't set
     * excluded or unknown keys), and each is stored under a freshly reconstructed
     * key of the decoded value's type.
     *
     * Returns true when the snapshot held something an older build wrote that
     * was turned into what it means now, in the same edit ([applySyncedSettings]):
     * this device then holds values the cloud does not, and the caller pushes
     * them, or the next pull would bring the old ones back and turn them again.
     */
    suspend fun importSettingsJson(payload: String): Boolean {
        val decoded = SettingsSyncCodec.decode(payload)
        if (decoded.isEmpty()) return false
        var converted = false
        dataStore.edit { prefs -> converted = applySyncedSettings(prefs, decoded, spectrogram3dSupported) }
        return converted
    }

    /**
     * Emits the allow-listed settings snapshot whenever any synced pref changes.
     * The [SettingsSyncCoordinator] debounces this to push changes to the cloud.
     */
    val settingsSyncSnapshot: Flow<String> = dataStore.data.map { prefs ->
        SettingsSyncCodec.encode(syncSnapshotOf(prefs))
    }

    // --- Player appearance ---
    // No longer a setting of its own: Appearance › Dynamic Colors decides. A
    // stored "off" from the old switch is ignored, or it could not be undone.
    val playerDynamicColor: Flow<Boolean> = dataStore.data.map { true }
    suspend fun setPlayerDynamicColor(enabled: Boolean) {
        dataStore.edit { it[PLAYER_DYNAMIC_COLOR] = enabled }
    }

    // Full-screen blurred, stretched album-art background behind the player
    // (a blurred full-screen cover). ON by default — this also feeds the glass
    // shader's uBackdropMix, so the default liquid glass lenses real album
    // tones instead of the flat wash.
    // No longer a setting: the switch was removed from Settings, so a stored
    // "off" is ignored rather than left with no way back.
    val playerBlurredBackground: Flow<Boolean> = dataStore.data.map { true }
    /**
     * Whether the tab bar and the mini player take turns instead of stacking:
     * scrolled up shows the tabs alone, scrolled down the folded bar with the
     * mini player in it. Off by default, which keeps the stack.
     */
    val miniPlayerHideWithTabs: Flow<Boolean> = dataStore.data.map { it[MINI_PLAYER_HIDE_WITH_TABS] ?: false }
    suspend fun setMiniPlayerHideWithTabs(enabled: Boolean) {
        dataStore.edit { it[MINI_PLAYER_HIDE_WITH_TABS] = enabled }
    }
    suspend fun setPlayerBlurredBackground(enabled: Boolean) {
        dataStore.edit { it[PLAYER_BLURRED_BACKGROUND] = enabled }
    }

    /** Hide the status and navigation bars app-wide; a swipe reveals them. */
    val immersiveFullScreen: Flow<Boolean> =
        dataStore.data.map { it[IMMERSIVE_FULL_SCREEN] ?: false }
    suspend fun setImmersiveFullScreen(enabled: Boolean) {
        dataStore.edit { it[IMMERSIVE_FULL_SCREEN] = enabled }
    }

    // --- Discover ---
    val discoveryHeartedGenres: Flow<Set<String>> = dataStore.data.map {
        it[DISCOVERY_HEARTED_GENRES] ?: emptySet()
    }

    suspend fun toggleHeartedGenre(genreId: String) {
        dataStore.edit { prefs ->
            val current = prefs[DISCOVERY_HEARTED_GENRES] ?: emptySet()
            prefs[DISCOVERY_HEARTED_GENRES] =
                if (genreId in current) current - genreId else current + genreId
        }
    }

    /**
     * Radio stations kept from the globe, by radio-browser uuid.
     *
     * The uuid rather than the stream URL, because the URL is the part that
     * changes: a station that moves host keeps its identity in the directory,
     * and a favourite that stored the old address would quietly stop working.
     */
    val favouriteStations: Flow<Set<String>> = dataStore.data.map {
        it[FAVOURITE_STATIONS] ?: emptySet()
    }

    suspend fun toggleFavouriteStation(stationUuid: String) {
        dataStore.edit { prefs ->
            val current = prefs[FAVOURITE_STATIONS] ?: emptySet()
            prefs[FAVOURITE_STATIONS] =
                if (stationUuid in current) current - stationUuid else current + stationUuid
        }
    }

    /**
     * Genres played or opened from the map, most recent first.
     *
     * A newline-joined string rather than a `stringSet` because the order *is*
     * the data — a set would come back in whatever order DataStore felt like
     * and "recently listened to" would be a lie.
     */
    val discoveryRecentGenres: Flow<List<String>> = dataStore.data.map { prefs ->
        prefs[DISCOVERY_RECENT_GENRES].orEmpty().split("\n").filter { it.isNotBlank() }
    }

    suspend fun noteGenreVisited(genreId: String) {
        dataStore.edit { prefs ->
            val current = prefs[DISCOVERY_RECENT_GENRES].orEmpty()
                .split("\n").filter { it.isNotBlank() }
            prefs[DISCOVERY_RECENT_GENRES] =
                (listOf(genreId) + current.filterNot { it == genreId })
                    .take(MAX_RECENT_GENRES)
                    .joinToString("\n")
            // The recent list forgets past twelve; the explored set never does.
            prefs[DISCOVERY_EXPLORED_GENRES] = prefs[DISCOVERY_EXPLORED_GENRES].orEmpty() + genreId
        }
    }

    /**
     * Every genre opened or played from Discover or the map, uncapped — what
     * the genre galaxy lights up. [discoveryRecentGenres] is capped at twelve,
     * so a count taken from it would stop at twelve.
     */
    val discoveryExploredGenres: Flow<Set<String>> = dataStore.data.map { prefs ->
        // The recent list predates this set, so on an upgrade it holds visits
        // the set never saw. Counted in, or the galaxy opens at zero for
        // someone with a dozen genres behind them.
        prefs[DISCOVERY_EXPLORED_GENRES].orEmpty() +
            prefs[DISCOVERY_RECENT_GENRES].orEmpty().split("\n").filter { it.isNotBlank() }
    }

    /** Today's discovery as stored: the day it was picked for, and the genre. */
    val discoveryTodayPick: Flow<Pair<Long, String>?> = dataStore.data.map { prefs ->
        val raw = prefs[DISCOVERY_TODAY_PICK] ?: return@map null
        val day = raw.substringBefore('|').toLongOrNull() ?: return@map null
        val genre = raw.substringAfter('|', "").takeIf { it.isNotBlank() } ?: return@map null
        day to genre
    }

    suspend fun setDiscoveryTodayPick(day: Long, genreId: String) {
        dataStore.edit { it[DISCOVERY_TODAY_PICK] = "$day|$genreId" }
    }

    /** The newest release day the radar has shown, as an epoch day; null before the first. */
    val releaseRadarSeenThrough: Flow<Long?> = dataStore.data.map { it[RELEASE_RADAR_SEEN_THROUGH] }

    suspend fun setReleaseRadarSeenThrough(day: Long) {
        dataStore.edit { prefs ->
            // Only ever forward: a radar answered from an older cache must not
            // bring back badges for releases already seen.
            val current = prefs[RELEASE_RADAR_SEEN_THROUGH]
            if (current == null || day > current) prefs[RELEASE_RADAR_SEEN_THROUGH] = day
        }
    }

    /** The stored name of Discover's catalogue; empty when never chosen. */
    /** How the genre galaxy looks; the shipped look until the listener tunes it. */
    val galaxyVisuals: Flow<tf.monochrome.android.domain.model.GalaxyVisualSettings> = dataStore.data
        .map { it[GALAXY_VISUALS_JSON] }
        .distinctUntilChanged()
        .map { raw ->
            raw?.let {
                runCatching {
                    json.decodeFromString<tf.monochrome.android.domain.model.GalaxyVisualSettings>(it).clamped()
                }.getOrNull()
            } ?: tf.monochrome.android.domain.model.GalaxyVisualSettings.DEFAULT
        }

    suspend fun setGalaxyVisuals(settings: tf.monochrome.android.domain.model.GalaxyVisualSettings) {
        dataStore.edit { it[GALAXY_VISUALS_JSON] = json.encodeToString(settings.clamped()) }
    }

    /** Whether the genre map opens as the 3D galaxy; the flat map until the listener switches. */
    val genreMap3d: Flow<Boolean> = dataStore.data.map { it[GENRE_MAP_3D] ?: false }

    suspend fun setGenreMap3d(on: Boolean) {
        dataStore.edit { it[GENRE_MAP_3D] = on }
    }

    val discoveryService: Flow<String> = dataStore.data.map { it[DISCOVERY_SERVICE].orEmpty() }

    suspend fun setDiscoveryService(name: String) {
        dataStore.edit { it[DISCOVERY_SERVICE] = name }
    }

    val discoverySort: Flow<String> = dataStore.data.map { it[DISCOVERY_SORT].orEmpty() }

    suspend fun setDiscoverySort(id: String) {
        dataStore.edit { it[DISCOVERY_SORT] = id }
    }

    // --- Low performance mode ---
    // Deliberately NOT in SETTINGS_SYNC_KEYS: like frame rate and resolution
    // this is per-device tuning. A phone that needs the glass off shouldn't
    // turn it off on the user's tablet too.
    val disableAnimations: Flow<Boolean> = dataStore.data.map { it[DISABLE_ANIMATIONS] ?: false }
    val legacyPlayer: Flow<Boolean> = dataStore.data.map { it[LEGACY_PLAYER] ?: false }
    val disableLiquidGlass: Flow<Boolean> = dataStore.data.map { it[DISABLE_LIQUID_GLASS] ?: false }

    /**
     * The master switch. It owns no state of its own that the three below don't
     * already carry — it is stored only so the row can be read back without
     * recomputing, and it is kept true exactly while all three are true.
     */
    val lowPerformanceMode: Flow<Boolean> = dataStore.data.map { it[LOW_PERFORMANCE_MODE] ?: false }

    /** Everything the UI layer needs to know, as one value. */
    val lowPerformanceSettings: Flow<LowPerformanceSettings> = dataStore.data.map { prefs ->
        LowPerformanceSettings(
            disableAnimations = prefs[DISABLE_ANIMATIONS] ?: false,
            legacyPlayer = prefs[LEGACY_PLAYER] ?: false,
            disableLiquidGlass = prefs[DISABLE_LIQUID_GLASS] ?: false,
            renderQuality = RenderQuality.of(prefs[RENDER_QUALITY]),
        )
    }.distinctUntilChanged()

    /** Settings › System › Performance › Rendering quality. */
    val renderQuality: Flow<RenderQuality> = dataStore.data.map { RenderQuality.of(it[RENDER_QUALITY]) }

    suspend fun setRenderQuality(quality: RenderQuality) {
        dataStore.edit { it[RENDER_QUALITY] = quality.id }
    }

    suspend fun setLowPerformanceMode(enabled: Boolean) {
        dataStore.edit {
            it[LOW_PERFORMANCE_MODE] = enabled
            it[DISABLE_ANIMATIONS] = enabled
            it[LEGACY_PLAYER] = enabled
            it[DISABLE_LIQUID_GLASS] = enabled
        }
    }

    suspend fun setDisableAnimations(enabled: Boolean) =
        editLowPerformanceFlag(DISABLE_ANIMATIONS, enabled)

    suspend fun setLegacyPlayer(enabled: Boolean) =
        editLowPerformanceFlag(LEGACY_PLAYER, enabled)

    suspend fun setDisableLiquidGlass(enabled: Boolean) =
        editLowPerformanceFlag(DISABLE_LIQUID_GLASS, enabled)

    // Writing one of the three re-derives the master in the same transaction, so
    // the master switch can never disagree with the rows underneath it.
    private suspend fun editLowPerformanceFlag(
        key: Preferences.Key<Boolean>,
        enabled: Boolean,
    ) {
        dataStore.edit { prefs ->
            prefs[key] = enabled
            prefs[LOW_PERFORMANCE_MODE] = LowPerformanceSettings(
                disableAnimations = prefs[DISABLE_ANIMATIONS] ?: false,
                legacyPlayer = prefs[LEGACY_PLAYER] ?: false,
                disableLiquidGlass = prefs[DISABLE_LIQUID_GLASS] ?: false,
            ).allEnabled
        }
    }

    // --- Frame rate limit and FPS counter (Settings › System › Performance) ---
    // Per-device tuning like the switches above: not in SETTINGS_SYNC_KEYS.

    /** The most frames a second the app draws; [FrameRateLimit.MAX] (0) for every refresh. */
    val frameRateLimit: Flow<Int> = dataStore.data.map {
        (it[FRAME_RATE_LIMIT] ?: FrameRateLimit.MAX).let { fps ->
            if (fps in FrameRateLimit.CHOICES) fps else FrameRateLimit.MAX
        }
    }

    suspend fun setFrameRateLimit(fps: Int) {
        dataStore.edit { it[FRAME_RATE_LIMIT] = if (fps in FrameRateLimit.CHOICES) fps else FrameRateLimit.MAX }
    }

    val showFpsCounter: Flow<Boolean> = dataStore.data.map { it[SHOW_FPS_COUNTER] ?: false }

    suspend fun setShowFpsCounter(enabled: Boolean) {
        dataStore.edit { it[SHOW_FPS_COUNTER] = enabled }
    }

    /** On unless turned off: the frost's small backdrop (GlassFrostEffect). Off is Haze's own blur, for comparing. */
    val smallFrostBackdrop: Flow<Boolean> = dataStore.data.map { it[SMALL_FROST_BACKDROP] ?: true }

    suspend fun setSmallFrostBackdrop(enabled: Boolean) {
        dataStore.edit { it[SMALL_FROST_BACKDROP] = enabled }
    }

    // --- Clear all prefs (System) ---
    suspend fun clearAllData() {
        dataStore.edit { it.clear() }
    }
}
