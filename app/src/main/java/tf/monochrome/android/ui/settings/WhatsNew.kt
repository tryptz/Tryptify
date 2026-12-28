package tf.monochrome.android.ui.settings

import androidx.annotation.StringRes
import tf.monochrome.android.BuildConfig
import tf.monochrome.android.R

/**
 * The "What's New" entries shown in About, and the version they belong to.
 *
 * Deliberately hand-written rather than generated from the changelog: the
 * changelog explains *how* something was fixed for whoever reads the diff,
 * and this has to say what changed for someone who just wants their music to
 * play. Two or three lines each, no jargon that isn't already on a settings
 * screen.
 *
 * When cutting a release, add a new [WhatsNewRelease] at the top with the new
 * versionCode. Anything with a versionCode above what the user has already
 * acknowledged is what the update notice offers them.
 */
/**
 * [section] groups consecutive entries under a heading of their own. Most
 * releases are a flat list of unrelated fixes and don't want one; a release
 * that carries a whole new page does, because reading eight lines about
 * Discover interleaved with download and equaliser notes tells you far less
 * than the same eight lines under a title saying what they are about.
 */
/**
 * Whether an entry is something that was not there before, something that
 * behaves differently, or something that is gone.
 *
 * A reader scanning release notes is usually answering one of three questions —
 * what can I do now, what moved, and where did that go — and a flat list makes
 * all three the same search. [heading] is what they are grouped under.
 *
 * Fixes live under [CHANGED]. Splitting them out reads as an apology list, and
 * from the outside "this works now" and "this works differently now" are the
 * same news: the thing does not do what it did.
 */
enum class WhatsNewKind(val heading: String, @StringRes val headingRes: Int) {
    NEW("New", R.string.whats_new_kind_new),
    CHANGED("Changed", R.string.whats_new_kind_changed),
    REMOVED("Removed", R.string.whats_new_kind_removed),
}

data class WhatsNewEntry(
    val title: String,
    val body: String,
    val section: String? = null,
    /**
     * Null means unclassified, and prints ahead of the groups exactly as this
     * list did before there were any. That is deliberate rather than a default
     * of [WhatsNewKind.CHANGED]: the releases already shipped were written as
     * one flat list, and filing a hundred of them after the fact would put a
     * confident label on a lot of guesses. New entries should set it.
     */
    val kind: WhatsNewKind? = null,
    /**
     * The same title and body in the listener's language, from strings.tsv,
     * or 0 for an entry written before the notes were translated: those show
     * the English above. Every release from 1.9.51 on has them (WhatsNewTest),
     * and the English here must read as the table's English row does.
     */
    @StringRes val titleRes: Int = 0,
    @StringRes val bodyRes: Int = 0,
)

data class WhatsNewRelease(
    val versionCode: Int,
    val versionName: String,
    val entries: List<WhatsNewEntry>,
)

object WhatsNew {

    /**
     * [section]'s heading in the listener's language, or 0 to print it as it
     * is written: the sections the translated releases use.
     */
    @StringRes
    fun sectionRes(section: String): Int = when (section) {
        YOUTUBE_SOUNDCLOUD -> R.string.whats_new_section_youtube_soundcloud
        PLAYBACK -> R.string.whats_new_section_playback
        PLAYLISTS -> R.string.whats_new_section_playlists
        CONNECTIONS -> R.string.whats_new_section_connections
        LIBRARY -> R.string.whats_new_section_library
        LYRICS -> R.string.whats_new_section_lyrics
        USB_DAC -> R.string.whats_new_section_usb_dac
        TRYPT_MANIA -> R.string.whats_new_section_trypt_mania
        MUSIC_LINKS -> R.string.whats_new_section_music_links
        SHARING -> R.string.whats_new_section_sharing
        WIDGET -> R.string.whats_new_section_widget
        PLAYER -> R.string.whats_new_section_player
        MIXER -> R.string.whats_new_section_mixer
        APP -> R.string.whats_new_section_app
        THEME_STORE -> R.string.whats_new_section_theme_store
        FONTS -> R.string.whats_new_section_fonts
        else -> 0
    }

    /** What travels between this device and the signed-in account, and when. */
    private const val ACCOUNT_SYNC = "Account sync"

    /** The app as a whole: the languages it speaks, the size of its download. */
    private const val APP = "The app"

    /** The one section heading in use — the Discover page and everything under it. */
    private const val DISCOVER = "Discover (Beta)"

    /** What a downloaded file carries once it is on disk. */
    private const val DOWNLOADS = "Downloads"

    /** The equalizer's master switch and the system-wide correction under it. */
    private const val EQUALIZER = "Equalizer"

    /** The world radio globe and everything hanging off it. */
    private const val GLOBE = "World radio"

    /** Browsing what is on the device: the song list, the folder tree. */
    private const val LIBRARY = "Library"

    /** The app's own surfaces — glass, themes, search. */
    private const val LOOK = "Look and feel"

    /** The servers the app talks to, under Settings › Connections. */
    private const val CONNECTIONS = "Connections"

    /** What Search looks in, and how it shows where each result came from. */
    private const val SEARCH = "Search and Deezer"

    /** TIDAL's own pages, playlists, lyrics and playback, from a HiFi API server. */
    private const val TIDAL = "TIDAL"

    /** Your own playlists and the songs they point at. */
    private const val PLAYLISTS = "Playlists"

    /** How a radio station picks what plays next. */
    private const val RADIO = "Radio"

    /** The DSP mixer, its buses and the presets that ship with it. */
    private const val MIXER = "Mixer"

    /** The pages you swipe between, their order and their visibility. */
    private const val PAGES = "Pages and order"

    /** The now-playing screen: its artwork, its transport and its dock. */
    private const val PLAYER = "Now playing"

    /** Where the sound goes after decoding, as the Audio Pipeline panel shows it. */
    private const val PIPELINE = "Audio pipeline"

    /** The playback speed panel and the two engines behind it. */
    private const val SPEED = "Speed and pitch"

    /** Talking to a USB DAC directly, over UAC2, instead of through Android. */
    private const val USB_DAC = "Exclusive USB DAC"

    /** Moving from one song to the next: crossfades and gapless. */
    private const val PLAYBACK = "Playback"

    /** Where lyrics come from, and what they are searched by. */
    private const val LYRICS = "Lyrics"

    /** The projectM visualizer, its preset browser and its rotation. */
    private const val VISUALIZER = "Visualizer"

    /** Settings and knobs that follow a part of the song, and the page that lists them. */
    private const val MUSIC_LINKS = "Music links"

    /** Songs and albums sent as tryptify.com links, and opened from them. */
    private const val SHARING = "Sharing"

    /** The two built-in song sources: YouTube on the phone, SoundCloud through Tryptify's server. */
    private const val YOUTUBE_SOUNDCLOUD = "YouTube and SoundCloud"

    /** The now playing widget on the home screen. */
    private const val WIDGET = "Home screen widget"

    /** Sharing a whole look, and taking someone else's. */
    private const val THEME_STORE = "Theme Store"

    /** The rhythm game in Library › Local, its charts, packs and rooms. */
    private const val TRYPT_MANIA = "Trypt Mania"

    /** The old-TV look over the whole app or the lyrics. */
    private const val CRT_EFFECT = "CRT effect"

    /** The Fonts page: the main font, its width and the typography table. */
    private const val FONTS = "Fonts"

    /** The account button and page, listening stats and achievements. */
    private const val STATS = "Account and stats"

    /** How late each output plays, and everything that waits for it. */
    private const val BLUETOOTH_SYNC = "Bluetooth sync"

    /** The listener's devices: what plays where, and moving it between them. */
    private const val CONNECT = "Tryptify Connect"

    /** The paid music storage, under Settings › Connections. */
    private const val CLOUD = "Tryptify Cloud"

    /** Newest first. */
    val releases: List<WhatsNewRelease> = listOf(
        WhatsNewRelease(
            versionCode = 222,
            versionName = "1.9.62",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    title = "Ask for music",
                    body = "Ask Discover for a song, artist, mood or mix, in English or French. Your daily mix, Fresh finds and On repeat are ready to play.",
                    titleRes = R.string.whats_new_1962_ask_title,
                    bodyRes = R.string.whats_new_1962_ask_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    title = "A bigger genre map",
                    body = "It opens as a flat 2D map, with the 3D galaxy one tap away. More than 1,900 genres, each with its top songs. Pick the years too, such as 1972 to 1997.",
                    titleRes = R.string.whats_new_1962_map_title,
                    bodyRes = R.string.whats_new_1962_map_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    title = "Your Spotify library",
                    body = "Sync your likes, playlists and albums under Settings › Connections (needs Spotify Premium), or import an export file without signing in.",
                    titleRes = R.string.whats_new_1962_spotify_title,
                    bodyRes = R.string.whats_new_1962_spotify_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    title = "Music keeps going",
                    body = "Related songs play when your queue ends. Exclusive USB DAC mode no longer goes silent, and Qobuz and Deezer songs that failed to start now play.",
                    titleRes = R.string.whats_new_1962_playback_title,
                    bodyRes = R.string.whats_new_1962_playback_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    title = "Smoother Trypt Mania",
                    body = "Arrows glide smoothly, and start with the music after a pause, a seek or a loop.",
                    titleRes = R.string.whats_new_1962_mania_title,
                    bodyRes = R.string.whats_new_1962_mania_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    title = "Better MilkDrop",
                    body = "Tap Random preset for a new look. Motion is smoother, and memory no longer builds up when the preset changes.",
                    titleRes = R.string.whats_new_1962_milkdrop_title,
                    bodyRes = R.string.whats_new_1962_milkdrop_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    title = "Easier to read",
                    body = "Text is clear on every card, sheet and menu, in all themes.",
                    titleRes = R.string.whats_new_1962_readable_title,
                    bodyRes = R.string.whats_new_1962_readable_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.REMOVED,
                    title = "Last.fm charts",
                    body = "Last.fm now asks for a paid account to read its charts, so they are gone. Scrobbling to your own account stays.",
                    titleRes = R.string.whats_new_1962_lastfm_title,
                    bodyRes = R.string.whats_new_1962_lastfm_body,
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 207,
            versionName = "1.9.61",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    title = "Speed & pitch",
                    body = "Adjust BPM, semitones and pitch correction during playback",
                    titleRes = R.string.widget_speed_name,
                    bodyRes = R.string.widget_speed_desc,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = APP,
                    title = "Tryptify Stream",
                    body = "Get Stream, left of Settings on Home: the TrypT HiFi API for \$3.99 a month, paid with PayPal or Creem, or by a promo code. TrypT HiFi is then added under Settings › Connections by itself, and the web player on tryptify.com unlocks it too.",
                    titleRes = R.string.whats_new_199_hifipro_title,
                    bodyRes = R.string.whats_new_199_hifipro_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = FONTS,
                    title = "A Google Fonts browser",
                    body = "Settings › Fonts › Google Fonts lists every family, by category, with search. Each name is drawn in its own font, and a tap adds the whole family while the list stays open. Fonts that come with the app are marked In library.",
                    titleRes = R.string.whats_new_199_googlefonts_title,
                    bodyRes = R.string.whats_new_199_googlefonts_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Colours for the 3D spectrogram",
                    body = "The 3D spectrogram's Colours: the album's, as before, or Heat, Fire, Ice, Neon, Rainbow, Mono, or a Custom gradient of up to five colours. Peak height now goes up to 500%.",
                    titleRes = R.string.whats_new_199_colours_title,
                    bodyRes = R.string.whats_new_199_colours_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MUSIC_LINKS,
                    title = "Music links on the 3D spectrogram",
                    body = "Nine of the 3D spectrogram's sliders, Peak height among them, can follow the music. Link one from the note after its value, a hold on its row, or the Music links page.",
                    titleRes = R.string.whats_new_199_spectrogram_links_title,
                    bodyRes = R.string.whats_new_199_spectrogram_links_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CONNECTIONS,
                    title = "Discord status without a token",
                    body = "Settings › Connections › Discord shows what you play through the Discord app on your phone, with no token to paste: the song, its cover, a time bar and a Play on Tryptify button. Through the Discord app is on by default.",
                    titleRes = R.string.whats_new_199_discord_title,
                    bodyRes = R.string.whats_new_199_discord_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Songs from a service that is gone",
                    body = "A liked or playlisted song from a service Tryptify no longer has plays only if downloaded, and is otherwise skipped, never swapped for another song with its number. It is marked Unavailable; a playlist's Repair looks for it on TIDAL, Qobuz and Deezer.",
                    titleRes = R.string.whats_new_199_retired_title,
                    bodyRes = R.string.whats_new_199_retired_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Album art from your own services",
                    body = "Find album art looks on TIDAL, then Qobuz, then Deezer, through your servers under Settings › Connections. A lyric theme is now called Soft Focus.",
                    titleRes = R.string.whats_new_199_sources_title,
                    bodyRes = R.string.whats_new_199_sources_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "The cover's views in one row",
                    body = "The cover's views are one row of names, Off, Spectrum, Wave and 3D, that never moves and lights each one that is on. A tap turns one on or off; the setting of the one on the cover sits under the row.",
                    titleRes = R.string.whats_new_199_cover_row_title,
                    bodyRes = R.string.whats_new_199_cover_row_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "3D behind the player, beside Spectrum or Wave",
                    body = "3D is a switch of its own: it plays behind the whole player, along the bottom of the screen, alone or with Spectrum or Wave on the cover. The Behind the player switch in Settings is gone.",
                    titleRes = R.string.whats_new_199_behind_title,
                    bodyRes = R.string.whats_new_199_behind_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = FONTS,
                    title = "Fonts in a tidy grid",
                    body = "Settings › Fonts shows two sections, Built in and Your fonts, as even tiles in two columns. Hold one of your fonts to delete it.",
                    titleRes = R.string.whats_new_199_fonts_grid_title,
                    bodyRes = R.string.whats_new_199_fonts_grid_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LYRICS,
                    title = "Fonts shown in their own font",
                    body = "In Player Visuals Studio › Lyrics › Font, each font's name is drawn in that font.",
                    titleRes = R.string.whats_new_199_lyrics_fonts_title,
                    bodyRes = R.string.whats_new_199_lyrics_fonts_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "The whole queue comes back",
                    body = "When Android closed the app, a long queue came back as only the 300 songs around the one playing. Now the whole queue is saved, however long it is.",
                    titleRes = R.string.whats_new_199_queue_title,
                    bodyRes = R.string.whats_new_199_queue_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = YOUTUBE_SOUNDCLOUD,
                    title = "Updated YouTube support",
                    body = "YouTube songs are searched and fetched with a newer version of NewPipe's extractor. If a YouTube song stops playing, send a log from Settings › System › Send logs.",
                    titleRes = R.string.whats_new_199_youtube_title,
                    bodyRes = R.string.whats_new_199_youtube_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = TRYPT_MANIA,
                    title = "Sturdier RAR imports",
                    body = "StepMania packs in .rar files are opened with libarchive 3.8.11, which fixes faults in how RAR and RAR5 archives are read.",
                    titleRes = R.string.whats_new_199_rar_title,
                    bodyRes = R.string.whats_new_199_rar_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = APP,
                    title = "Google sign-in on a stable library",
                    body = "Signing in with Google now uses the stable release of Android's sign-in library instead of a test version.",
                    titleRes = R.string.whats_new_199_signin_title,
                    bodyRes = R.string.whats_new_199_signin_body,
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 198,
            versionName = "1.9.60",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "Lyrics from the left, and soft focus",
                    body = "Player Visuals Studio › Lyrics › Typography: start every line from the left instead of the middle, and let the lines away from the sung one go soft and dim.",
                    titleRes = R.string.whats_new_196_lyrics_left_title,
                    bodyRes = R.string.whats_new_196_lyrics_left_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "A light transition for the god rays",
                    body = "Player Visuals Studio › Lyrics › God rays: the light fades on and off and glides from word to word over a time you set. Its switch turns the fade off without losing that time.",
                    titleRes = R.string.whats_new_196_light_title,
                    bodyRes = R.string.whats_new_196_light_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "God rays can keep shining between words",
                    body = "Player Visuals Studio › Lyrics › God rays › When a word ends: Fade out, or Keep shining until the next word starts. The light transition is now at the top of the section.",
                    titleRes = R.string.whats_new_196_word_end_title,
                    bodyRes = R.string.whats_new_196_word_end_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "A “Soft Focus” lyric theme",
                    body = "A new theme among the presets on Player Visuals Studio's Lyrics tab.",
                    titleRes = R.string.whats_new_196_soft_focus_theme_title,
                    bodyRes = R.string.whats_new_196_soft_focus_theme_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "Previews sing whole lyrics",
                    body = "Player Visuals Studio and a theme’s page in the Theme Store play made-up lyrics through the real lyric view, word by word, so the highlight, god rays and transitions show as in the player. A playing song’s own lyrics still come first in the Studio.",
                    titleRes = R.string.whats_new_196_preview_lyrics_title,
                    bodyRes = R.string.whats_new_196_preview_lyrics_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "The visualizer can stay under the lyrics",
                    body = "Player Visuals Studio › Lyrics › Visualizer under the lyrics: the Lyrics view keeps the cover’s Spectrum, Wave Candy or 3D spectrogram along the bottom, with the lyrics on top.",
                    titleRes = R.string.whats_new_196_vis_under_lyrics_title,
                    bodyRes = R.string.whats_new_196_vis_under_lyrics_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "Lyrics by AI, on your phone",
                    body = "Player ⋮ › Edit lyrics › Lyrics by AI: a Whisper model listens to the song on your phone. Write with AI writes the words it hears, each one timed; Sync with AI times the lyrics you have. The song never leaves the phone. Check what it writes.",
                    titleRes = R.string.whats_new_196_ai_lyrics_title,
                    bodyRes = R.string.whats_new_196_ai_lyrics_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "Stamp words at a slower speed",
                    body = "In the lyrics editor's Words mode, Speed while stamping words plays the song at 0.75×, 0.5× or 0.25×, its pitch kept, so each word is easier to hit. Your own speed setting is not changed.",
                    titleRes = R.string.whats_new_196_stamp_speed_title,
                    bodyRes = R.string.whats_new_196_stamp_speed_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = THEME_STORE,
                    title = "Liked and Saved in the Theme Store",
                    body = "Two more lists beside Popular, New and Mine: the themes you liked, and the ones you saved with the bookmark on a theme’s page, to come back to later. Both follow your account.",
                    titleRes = R.string.whats_new_196_store_lists_title,
                    bodyRes = R.string.whats_new_196_store_lists_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Binaural Room, a mixer effect",
                    body = "The Atmos headphone room for any song: add it from the FX Chain, under Space. On the master of a surround mix or the 9.1.6 upmix it is one room for the whole mix, each channel at its own speaker.",
                    titleRes = R.string.whats_new_196_binaural_room_title,
                    bodyRes = R.string.whats_new_196_binaural_room_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Ten Binaural Room presets",
                    body = "Ten presets for the Binaural Room, in the mixer and on the Crossfeed page: six real set-ups, from Studio Monitors to a Concert Hall, each ringing as such a room does, and four that enlarge the space. All play at the same loudness.",
                    titleRes = R.string.whats_new_196_room_presets_title,
                    bodyRes = R.string.whats_new_196_room_presets_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Swipe the cover to see the next song",
                    body = "As you swipe, the next or previous song's cover slides in beside the playing one.",
                    titleRes = R.string.whats_new_196_swipe_title,
                    bodyRes = R.string.whats_new_196_swipe_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "The player follows your other device",
                    body = "While this phone plays nothing and another of your devices plays, the player shows that song: its cover, lyrics and time. Its controls steer that device, and the Tryptify Connect panel sets its volume.",
                    titleRes = R.string.whats_new_196_connect_follow_title,
                    bodyRes = R.string.whats_new_196_connect_follow_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "A 3D spectrogram on the cover",
                    body = "The cover’s visualizer button has a third view: your music as water in the album’s colours, with shadows and light glowing through its swells. Under the lyrics, the words being sung light it. Player Visuals Studio › Visualizer tunes it.",
                    titleRes = R.string.whats_new_196_spectrogram_title,
                    bodyRes = R.string.whats_new_196_spectrogram_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Scratch the 3D spectrogram like a record",
                    body = "On the cover, hold a finger on the 3D spectrogram or drag it sideways: the song stops and the sound follows your finger, backwards too. Let go and it plays on from there. Bend, in its settings, curves the water round like half a record.",
                    titleRes = R.string.whats_new_196_scratch_title,
                    bodyRes = R.string.whats_new_196_scratch_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYLISTS,
                    title = "Reorder a playlist's songs",
                    body = "Reorder, in a playlist's ⋮ menu, puts a handle on every song: drag one to its new place. Each drop is saved at once, and Done or Back leaves the mode.",
                    titleRes = R.string.whats_new_196_reorder_title,
                    bodyRes = R.string.whats_new_196_reorder_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYLISTS,
                    title = "Import M3U playlists",
                    body = "Library › Playlists › New playlist › File now reads .m3u and .m3u8 files. Their songs are found in the music on this device, even if the list was written on a computer; songs that aren't here are left out.",
                    titleRes = R.string.whats_new_196_m3u_title,
                    bodyRes = R.string.whats_new_196_m3u_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYLISTS,
                    title = "Export a playlist as M3U",
                    body = "Export as M3U, in a playlist's ⋮ menu, saves it as an .m3u file wherever you choose, for other players or another device. It lists the songs that are files on this device; songs that only stream are left out.",
                    titleRes = R.string.whats_new_196_m3u_export_title,
                    bodyRes = R.string.whats_new_196_m3u_export_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = USB_DAC,
                    title = "Release the DAC from Quick Settings",
                    body = "A new tile pauses the music and hands the DAC to other apps in one tap; another tap takes it back. Add it in Settings › Audio, under Exclusive USB DAC.",
                    titleRes = R.string.whats_new_196_dac_tile_title,
                    bodyRes = R.string.whats_new_196_dac_tile_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = USB_DAC,
                    title = "Surround through the exclusive USB DAC",
                    body = "A 5.1 or 7.1 mix now stays surround on a multichannel USB interface or AVR in exclusive mode. A mix narrower than the device plays in its first channels. Settings › Audio shows the device's channels. Not yet tried on a multichannel device.",
                    titleRes = R.string.whats_new_196_dac_surround_title,
                    bodyRes = R.string.whats_new_196_dac_surround_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "System-wide AutoEQ from Quick Settings",
                    body = "A new tile turns System-wide AutoEQ on and off over any app, and shows the headphones it corrects for. Add it in Settings › Equalizer, under System-wide AutoEQ.",
                    titleRes = R.string.whats_new_196_system_eq_tile_title,
                    bodyRes = R.string.whats_new_196_system_eq_tile_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "Exact system-wide EQ with Shizuku",
                    body = "A new option under System-wide AutoEQ plays other apps through your real parametric correction, each ear its own. It needs the Shizuku app running and Android 13 or newer; without it the standard system-wide EQ carries on.",
                    titleRes = R.string.whats_new_196_shizuku_peq_title,
                    bodyRes = R.string.whats_new_196_shizuku_peq_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "The player's menu is the song menu",
                    body = "The player's ⋮ now opens the same menu a song has in every list, so liking, Track info, Trypt Mania and the queue are there too. The player's own actions (shuffle, repeat, lyrics, visuals, settings) are at the end.",
                    titleRes = R.string.whats_new_196_player_menu_title,
                    bodyRes = R.string.whats_new_196_player_menu_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "System-wide AutoEQ: each ear, and it stays on",
                    body = "With 2-channel calibration, the right ear now gets its own curve in other apps too. The correction keeps running with Tryptify closed, a limiter steps in if a boost would clip, and music through the exclusive USB DAC is corrected too.",
                    titleRes = R.string.whats_new_196_system_eq_title,
                    bodyRes = R.string.whats_new_196_system_eq_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "Atmos on headphones: a 15.1.12 virtual room",
                    body = "On headphones, Atmos objects and beds now play from 27 virtual speakers and an LFE around you, in a room. Settings › Audio › Atmos Renderer Configuration has how much room there is, and the switch.",
                    titleRes = R.string.whats_new_196_atmos_room_title,
                    bodyRes = R.string.whats_new_196_atmos_room_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "The Atmos room in 3D, and yours to shape",
                    body = "The Atmos page opens on the room in 3D: speakers light as they play, and a drag turns it. Under Room, pick a measured room or set My room's width, depth, height and damping. Trapezoid panning and an Ear tuner are new there too.",
                    titleRes = R.string.whats_new_196_atmos_3d_title,
                    bodyRes = R.string.whats_new_196_atmos_3d_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Atmos mixes are decoded as they were mixed",
                    body = "Three in four of a stream's object updates were being missed, so objects moved late and bled into each other. Every update is read now, the surround channels are turned back into phase, and objects are no longer 3 dB quiet.",
                    titleRes = R.string.whats_new_196_atmos_decode_title,
                    bodyRes = R.string.whats_new_196_atmos_decode_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Atmos shows its objects, not “6 ch”",
                    body = "An Atmos stream is a 5.1 core with the objects inside it. The Audio pipeline sheet and the Atmos Renderer Configuration page now count the objects and say whether they are playing, and the room map shows each one where the mix puts it.",
                    titleRes = R.string.whats_new_196_atmos_objects_title,
                    bodyRes = R.string.whats_new_196_atmos_objects_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "Save, import and export your rooms",
                    body = "My room › Size and shape: Save preset keeps the room you set under a name, a tap brings it back, and Export and Import pass one on as a small file.",
                    titleRes = R.string.whats_new_196_atmos_rooms_title,
                    bodyRes = R.string.whats_new_196_atmos_rooms_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "AutoEQ with no connection",
                    body = "The download icon in the headphone list saves every measurement to the phone, so the list and AutoEQ work with no connection. Its dialog says how big the download is first.",
                    titleRes = R.string.whats_new_196_offline_eq_title,
                    bodyRes = R.string.whats_new_196_offline_eq_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "A ? on the Atmos page",
                    body = "The ? in the Atmos page's top bar says what each part of the page does, in a few plain lines, and a good way to start.",
                    titleRes = R.string.whats_new_196_atmos_help_title,
                    bodyRes = R.string.whats_new_196_atmos_help_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "Room on the Crossfeed page",
                    body = "Crossfeed is now Off, Crossfeed or Room: the mixer's Binaural Room on its own, with an HRTF of its own, an LFE that keeps the bass out of the room, and a 2D or 3D view. Hold Crossfeed in the player's Audio tools. It is kept when the app restarts.",
                    titleRes = R.string.whats_new_196_crossfeed_room_title,
                    bodyRes = R.string.whats_new_196_crossfeed_room_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "A tidier Atmos page",
                    body = "Its settings are in headed sections. The downmix and TIDAL switches are on Settings › Audio alone, with Downmix preamp and LFE low-pass, and Render Atmos to speakers is gone.",
                    titleRes = R.string.whats_new_196_atmos_page_title,
                    bodyRes = R.string.whats_new_196_atmos_page_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Atmos on headphones: a studio reference head",
                    body = "The built-in HRTF is now the Neumann KU100, measured at the University of York, with finer directions and sound from straight overhead.",
                    titleRes = R.string.whats_new_196_atmos_head_title,
                    bodyRes = R.string.whats_new_196_atmos_head_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "AutoEQ presets keep their headphone",
                    body = "Loading a preset puts its headphone and curves back in the picker and on the graph, with no network. The headphone search also ignores spaces and punctuation and forgives a typo.",
                    titleRes = R.string.whats_new_196_preset_headphone_title,
                    bodyRes = R.string.whats_new_196_preset_headphone_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Bigger rooms from the database",
                    body = "Browse room database downloads rooms of up to 512 MB, with their progress, and lists only real rooms.",
                    titleRes = R.string.whats_new_196_room_any_size_title,
                    bodyRes = R.string.whats_new_196_room_any_size_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Your server's covers in the notification",
                    body = "Songs from your music server played from their copy on the phone, Tryptify Cloud included, show their cover in the notification, on the lock screen and over Bluetooth.",
                    titleRes = R.string.whats_new_196_server_covers_title,
                    bodyRes = R.string.whats_new_196_server_covers_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = APP,
                    title = "Rendering quality",
                    body = "Settings › System › Performance: Balanced and Fast draw the glass and the lyrics' light smaller and scale them up, for more frames a second and less heat. High is as before.",
                    titleRes = R.string.whats_new_196_render_quality_title,
                    bodyRes = R.string.whats_new_196_render_quality_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = APP,
                    title = "Send logs",
                    body = "Settings › System › Send logs sends the app's log once to Tryptify's developer, with a note if you like. A dialog first says what leaves the phone. It needs a sign-in.",
                    titleRes = R.string.whats_new_196_send_logs_title,
                    bodyRes = R.string.whats_new_196_send_logs_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = APP,
                    title = "Live log",
                    body = "The debug log's Live log chip sends the log to your own account as it is written, for someone helping you. It is off at every start and stops after 30 minutes.",
                    titleRes = R.string.whats_new_196_live_log_title,
                    bodyRes = R.string.whats_new_196_live_log_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = APP,
                    title = "The version shows its build",
                    body = "Settings › About: the version line shows the build's commit beside the version number, to quote in a report.",
                    titleRes = R.string.whats_new_196_version_build_title,
                    bodyRes = R.string.whats_new_196_version_build_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = SHARING,
                    title = "Share a file from your phone",
                    body = "Share link on a file that came from TIDAL, Qobuz or Deezer finds that song in the catalogue and shares it.",
                    titleRes = R.string.whats_new_196_share_file_title,
                    bodyRes = R.string.whats_new_196_share_file_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = SHARING,
                    title = "A shared preview starts where you are",
                    body = "Share link on the song that is playing sends the moment you are at, and the preview Discord plays starts there.",
                    titleRes = R.string.whats_new_196_share_start_title,
                    bodyRes = R.string.whats_new_196_share_start_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LYRICS,
                    title = "The god rays follow the singing",
                    body = "They stay off until the first word is sung, and with word-timed lyrics they go out when the sung word ends instead of resting on it.",
                    titleRes = R.string.whats_new_196_rays_sung_title,
                    bodyRes = R.string.whats_new_196_rays_sung_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LYRICS,
                    title = "Lyric letters are no longer cut off",
                    body = "A letter that moves past the text with the beat, the wave or the curve is drawn all the way to the screen's edge. Edge margin moves the text only.",
                    titleRes = R.string.whats_new_196_letters_title,
                    bodyRes = R.string.whats_new_196_letters_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LYRICS,
                    title = "Lyrics with god rays draw faster",
                    body = "The rays' soft shafts are drawn at half size and scaled up, a quarter of the pixels, so the lyric view is much lighter to draw with them on. The light on the letters is as sharp as before.",
                    titleRes = R.string.whats_new_196_rays_faster_title,
                    bodyRes = R.string.whats_new_196_rays_faster_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LYRICS,
                    title = "The first lyric line waits in its place",
                    body = "Through a song’s intro the first line waits where the sung line will be, clear, with the lines below it dimmed. It sat in the middle of the screen with every line equally bright.",
                    titleRes = R.string.whats_new_196_intro_title,
                    bodyRes = R.string.whats_new_196_intro_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "Low bands sit where their knob says",
                    body = "In the mixer's EQs, Filter and the low cuts of Reverb, Delay, Misstortion and Disperser, a band below a thousandth of the sample rate was moved up. A mix with a band that low now sounds as it was set.",
                    titleRes = R.string.whats_new_196_low_bands_title,
                    bodyRes = R.string.whats_new_196_low_bands_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "A cleaner 9.1.6 upmix",
                    body = "The mixer preset Atmos Upmix 9.1.6 now reads the song in eight bands, so a voice stays in the centre while wide highs go around you. Before the preset's own bus effects, it folds back to stereo as the song itself.",
                    titleRes = R.string.whats_new_196_upmix_title,
                    bodyRes = R.string.whats_new_196_upmix_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "Solo keeps the centre and surrounds",
                    body = "In the mixer, a solo no longer silences the centre, LFE and surrounds of a 5.1 or Atmos song. And the Atmos Upmix 9.1.6 preset no longer stops songs from starting.",
                    titleRes = R.string.whats_new_196_solo_title,
                    bodyRes = R.string.whats_new_196_solo_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "TIDAL downloads show their covers",
                    body = "TIDAL songs on the Downloads screen had no cover. They show their album's cover now.",
                    titleRes = R.string.whats_new_196_download_covers_title,
                    bodyRes = R.string.whats_new_196_download_covers_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Your folders, read by the app",
                    body = "With folders picked, a new file shows up without waiting for Android to index it, and a file that moves keeps its likes, playlists, history and edits. The library is read again once after the update.",
                    titleRes = R.string.whats_new_196_library_folders_title,
                    bodyRes = R.string.whats_new_196_library_folders_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "A new tag reader",
                    body = "Tags and covers are read by the app's own reader. WMA tags are read in this build, and old tags not written in UTF-8 are read by your phone's languages.",
                    titleRes = R.string.whats_new_196_tag_reader_title,
                    bodyRes = R.string.whats_new_196_tag_reader_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Your own files are not TIDAL songs",
                    body = "Go to album on a liked or playlisted file of your own said “HTTP 404”, and its source read TIDAL. It reads Local now. A TIDAL song queued from Search had the same 404.",
                    titleRes = R.string.whats_new_196_local_not_tidal_title,
                    bodyRes = R.string.whats_new_196_local_not_tidal_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = USB_DAC,
                    title = "The DAC waits for Android to let go",
                    body = "The exclusive DAC is no longer taken while Android is still playing to it, so a song may wait a few seconds to start. If it is already playing, after 8 seconds it goes through Android until the next pause.",
                    titleRes = R.string.whats_new_196_dac_wait_title,
                    bodyRes = R.string.whats_new_196_dac_wait_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = SHARING,
                    title = "Sharing an album waits for its preview",
                    body = "Sharing an album now says it is getting the album ready, and opens the share sheet once Discord can show its preview, 50 seconds at most.",
                    titleRes = R.string.whats_new_196_album_share_title,
                    bodyRes = R.string.whats_new_196_album_share_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "Frosted menus and sheets, and faster",
                    body = "The song menu and the player's Audio pipeline, Speed and Tryptify Connect sheets are frosted glass. While one is open, the player under it holds still, so a menu no longer slows the app down.",
                    titleRes = R.string.whats_new_196_frosted_title,
                    bodyRes = R.string.whats_new_196_frosted_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = APP,
                    title = "About half the size to download",
                    body = "The app is about 60 MB instead of 112. It no longer installs on Intel-based Chromebooks and emulators; phones are not affected.",
                    titleRes = R.string.whats_new_196_smaller_title,
                    bodyRes = R.string.whats_new_196_smaller_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = APP,
                    title = "The Studio's Visualizer tab is a menu",
                    body = "Player Visuals Studio › Visualizer lists Spectrum waterfall, Wave Candy, 3D spectrogram and MilkDrop. Each opens a page of its own, with its preview kept at the top while the settings scroll under it.",
                    titleRes = R.string.whats_new_196_visualizer_menu_title,
                    bodyRes = R.string.whats_new_196_visualizer_menu_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = APP,
                    title = "Discover no longer uses up TIDAL's searches",
                    body = "One Discover page could use every search TIDAL allows a server in a day, and search then failed for everyone on it. Discover asks for far fewer now, and at most four at once.",
                    titleRes = R.string.whats_new_196_discover_searches_title,
                    bodyRes = R.string.whats_new_196_discover_searches_body,
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 196,
            versionName = "1.9.51",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = YOUTUBE_SOUNDCLOUD,
                    title = "YouTube and SoundCloud, built in",
                    body = "Search them with their own chips, then play or download their songs. YouTube runs on your phone with no sign-in; SoundCloud works with your Tryptify sign-in.",
                    titleRes = R.string.whats_new_1951_youtube_title,
                    bodyRes = R.string.whats_new_1951_youtube_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = SHARING,
                    title = "Share link",
                    body = "In a song's or the player's menu and on an album's page: a tryptify.com link that plays in anyone's Tryptify, on any service they have. Links shared from TrypT-hifi play here too.",
                    titleRes = R.string.whats_new_1951_share_link_title,
                    bodyRes = R.string.whats_new_1951_share_link_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = SHARING,
                    title = "Share YouTube and SoundCloud songs",
                    body = "Share link works for them too: signed in, Discord shows the cover with a play button. A shared song none of your services has, or a SoundCloud link opened signed out, plays from YouTube.",
                    titleRes = R.string.whats_new_1951_share_youtube_title,
                    bodyRes = R.string.whats_new_1951_share_youtube_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "Continue into the next list",
                    body = "When a playlist, album or folder ends, the next one on the screen you opened it from plays, and Previous goes back a list. It's on by default (Settings › Audio › Playback), and your playlists can now be sorted.",
                    titleRes = R.string.whats_new_1951_next_list_title,
                    bodyRes = R.string.whats_new_1951_next_list_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "ReplayGain is back",
                    body = "It evens songs out to the loudness you pick, -23 to -8 LUFS, without clipping, and measures untagged songs as they play. In Settings › Audio › Audio processing, and as a switch in the player's audio panel.",
                    titleRes = R.string.whats_new_1951_replaygain_title,
                    bodyRes = R.string.whats_new_1951_replaygain_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "More from your music server",
                    body = "It counts your plays, stars what you like and sends its own lyrics, and Library › My server lists its playlists and liked songs. On mobile data it can stream a smaller MP3.",
                    titleRes = R.string.whats_new_1951_my_server_title,
                    bodyRes = R.string.whats_new_1951_my_server_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Edit a song's info",
                    body = "In a local song's ⋮ menu, Edit info fixes its title, artist, album and more. Tryptify keeps the edit and leaves the file as it is; Last.fm gets it from the song's next play.",
                    titleRes = R.string.whats_new_1951_edit_info_title,
                    bodyRes = R.string.whats_new_1951_edit_info_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "Your files' own lyrics first",
                    body = "The .lrc beside a song and lyrics in its tags come first, and show offline. LRC files that read wrong, LRCLib's included, now read right.",
                    titleRes = R.string.whats_new_1951_file_lyrics_title,
                    bodyRes = R.string.whats_new_1951_file_lyrics_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = TRYPT_MANIA,
                    title = "Chart your own songs",
                    body = "Trypt Mania › Generate charts charts a song on Tryptify's server: your first song is free, then minute packs from $2.99. A server of your own stays free.",
                    titleRes = R.string.whats_new_1951_charting_title,
                    bodyRes = R.string.whats_new_1951_charting_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = TRYPT_MANIA,
                    title = "Trypt Mania through your DAC and DSP",
                    body = "The game plays through your USB DAC and the DSP engine, with AutoEQ, the Oxford Inflator and ReplayGain in its own Settings › Audio. Motion blur, off by default, can trail the notes and the gliding lyrics.",
                    titleRes = R.string.whats_new_1951_tm_dac_title,
                    bodyRes = R.string.whats_new_1951_tm_dac_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = TRYPT_MANIA,
                    title = "Auto play and race your best",
                    body = "In Player options › Judge, Auto play plays the run for you and is never saved, and Race your best puts your best run of the chart beside you as a score.",
                    titleRes = R.string.whats_new_1951_tm_auto_race_title,
                    bodyRes = R.string.whats_new_1951_tm_auto_race_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MUSIC_LINKS,
                    title = "Music links presets",
                    body = "Save every link on the Music links page under a name, load a set back in one tap with Undo, and share one as a file.",
                    titleRes = R.string.whats_new_1951_link_presets_title,
                    bodyRes = R.string.whats_new_1951_link_presets_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = WIDGET,
                    title = "A glass home screen widget",
                    body = "Flat see-through glass with the cover and a play button, in three resizable sizes. Set its look in Settings › Appearance › Home screen widget, with a live preview.",
                    titleRes = R.string.whats_new_1951_widget_title,
                    bodyRes = R.string.whats_new_1951_widget_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = USB_DAC,
                    title = "DACs with one clock stay exclusive",
                    body = "A USB DAC that runs only 48 and 96 kHz, like the Nothing Ear (1), plays CD-rate songs in exclusive mode, resampled to its nearest rate. Rates it takes stay bit-perfect.",
                    titleRes = R.string.whats_new_1951_one_clock_dac_title,
                    bodyRes = R.string.whats_new_1951_one_clock_dac_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Lighter on battery and memory",
                    body = "Less CPU while music plays, less memory and smoother screens, and a USB DAC wakes the phone far less, resting its stream while paused.",
                    titleRes = R.string.whats_new_1951_lighter_title,
                    bodyRes = R.string.whats_new_1951_lighter_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "A wider title in the player",
                    body = "The song's title now runs the whole width, out to the heart, with the artist and the heart on the line under it.",
                    titleRes = R.string.whats_new_1951_player_title_title,
                    bodyRes = R.string.whats_new_1951_player_title_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "A cleaner Oxford Compressor",
                    body = "With a fast release it no longer distorts bass: steady tones keep a steady gain, while drums still recover quickly.",
                    titleRes = R.string.whats_new_1951_compressor_title,
                    bodyRes = R.string.whats_new_1951_compressor_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Scrobbled under the right artist",
                    body = "A local song from a label's compilation or a various-artists album is now played and sent to Last.fm under its own artist, not the album artist. Albums still group by album artist.",
                    titleRes = R.string.whats_new_1951_scrobble_artist_title,
                    bodyRes = R.string.whats_new_1951_scrobble_artist_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = TRYPT_MANIA,
                    title = "Generated charts follow the song",
                    body = "Verses are sparser than choruses, the loudest parts burst into faster steps on Hard and Challenge, and the arrows change pattern as the song goes. Generate a chart again to get the new one.",
                    titleRes = R.string.whats_new_1951_tm_charts_title,
                    bodyRes = R.string.whats_new_1951_tm_charts_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = TRYPT_MANIA,
                    title = "A run ends with its song",
                    body = "After the last note the song plays to its end (tap to skip), then stripes sweep across and fade to black before your results.",
                    titleRes = R.string.whats_new_1951_tm_run_end_title,
                    bodyRes = R.string.whats_new_1951_tm_run_end_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = TRYPT_MANIA,
                    title = "Tap to sync counts every tap",
                    body = "The Bluetooth sync test counts your taps from the first one, and no longer reads a whole click off, so wireless headphones get the right offset.",
                    titleRes = R.string.whats_new_1951_tap_sync_title,
                    bodyRes = R.string.whats_new_1951_tap_sync_body,
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = TRYPT_MANIA,
                    title = "Pack music and pictures stay",
                    body = "Your pack and your imported packs now keep to separate folders, so stopping Your pack no longer takes the imported packs' music and pictures with it, and pack pictures no longer vanish when space runs low.",
                    titleRes = R.string.whats_new_1951_pack_folders_title,
                    bodyRes = R.string.whats_new_1951_pack_folders_body,
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 195,
            versionName = "1.9.5",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CONNECT,
                    title = "Your devices, together",
                    body = "Signed in, your phone and tryptify.com/player see each other. The Devices button in the player lists them, and a tap moves the music there at the same second, queue and all.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CONNECT,
                    title = "Follow the other device",
                    body = "While your phone is quiet and another device plays, the mini player shows that song with its progress running in step, and its buttons steer it. The Connect panel has a seek bar.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CONNECT,
                    title = "One plays at a time",
                    body = "When another of your devices starts playing, this one pauses.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Select on every song list",
                    body = "Select, in a song's ⋮ menu, now works on the Local page, My server, local albums, artists and genres, and search results from your phone or server. On a genre chart, hold a row.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "My server's songs, and its search",
                    body = "Library › My server has a Songs chip beside Albums and Artists, and a search that asks your server as you type.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Your StepMania packs, as songs",
                    body = "Settings › Library › Music folders › Add StepMania packs: songs of packs linked from a folder play like any other, with their chart's title, artist and picture, each pack an album. Trypt Mania lists each once, charted.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Select all",
                    body = "The selection bar has Select all on playlists, albums, artists, Favorites, Downloads, folders, search, Discover shelves and genre charts. It hides once every song is picked.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CLOUD,
                    title = "Upload a whole selection",
                    body = "Select songs that are files on your phone, then the cloud button on the selection bar sends them all to Tryptify Cloud: one message when they're queued, one when they're done.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CLOUD,
                    title = "Plans from 10 GB to 10 TB",
                    body = "Mini, 10 GB for \$1.29 a month, and Pro, Ultra and Xtra for 1, 3 and 10 TB, beside Lite, Plus and Max. The free trial gives up to 20 GB.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CONNECTIONS,
                    title = "A password for your server",
                    body = "A TrypT HiFi server can ask for a password. Give it under the address in Settings › Connections › Add API. It stays on this phone and is never synced.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = APP,
                    title = "A frame rate limit",
                    body = "Settings › System › Performance › Frame rate limit: Max, 30, 45, 60, 90 or 120 frames a second for the app, its animations, Trypt Mania and the visualizer. Lower saves battery and heat.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = APP,
                    title = "An FPS counter",
                    body = "In the same place: the frames drawn each second, the display's refresh rate and the limit, in the top corner over everything.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = TRYPT_MANIA,
                    title = "A song too big to share goes smaller",
                    body = "In a room or a party, a song over the server's limit is turned into Opus at 320 kbps before it goes up, with its progress on the queue row.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "Reset on every lyrics slider",
                    body = "In Player Visuals Studio's Lyrics tab, a slider moved off its default shows a reset button after its value. One tap puts it back.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = TRYPT_MANIA,
                    title = "Add a chart server",
                    body = "No chart server is built in any more. Trypt Mania's charts, and lyrics timed by ear, use a server you add under Settings › Connections.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = CLOUD,
                    title = "Tryptify Cloud folds under its title",
                    body = "In Settings › Connections, tap Tryptify Cloud to open its plans, storage and uploads.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = CLOUD,
                    title = "Pay with PayPal or Creem",
                    body = "Above the plans, pick PayPal or Creem to pay with; PayPal is picked first. Manage or cancel subscription opens whichever one you pay through. A subscription you already have renews as before.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = THEME_STORE,
                    title = "Store cards show the lyrics and player",
                    body = "A card in the Theme Store shows the lyrics and the player from a theme's picture. The theme's own page still shows it whole.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = APP,
                    title = "Safer with your sign-ins",
                    body = "Plain http:// goes only to servers on your own network, logs hide sign-ins, and Android backups leave every sign-in out.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = APP,
                    title = "A new first-run setup",
                    body = "Six short steps, all optional: permissions, music folders, where your music comes from, your account, what Tryptify can do, and a summary. No folder is needed: without one, the whole phone is scanned.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = CRT_EFFECT,
                    title = "The CRT effect is lighter",
                    body = "Its CRT look does about half the work for the same picture, so it no longer drops frames over the app or Trypt Mania.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LYRICS,
                    title = "The letter wave moves under the CRT",
                    body = "With the CRT effect over the whole app, the sung line's letter wave froze, and its speed did nothing. It moves again, linked to the music or not.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = VISUALIZER,
                    title = "The visualizer keeps drawing",
                    body = "Leaving the player and coming back left the visualizer frozen, or showing the cover alone. It carries on now, paused or playing.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Search bars float over their lists",
                    body = "On the Local and My server pages, an open search bar takes the header's place and the list scrolls up under its glass, as on the Search tab.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = ACCOUNT_SYNC,
                    title = "Saved songs keep their service",
                    body = "Liked and playlist songs sync with the service they're from, so on a new phone or on tryptify.com a Qobuz or Deezer song plays from there, not TIDAL. Songs saved from this version on.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.REMOVED,
                    section = CONNECTIONS,
                    title = "Spotify sign-in",
                    body = "Connecting a Spotify account, and its picker of your own playlists, are gone; a saved sign-in is deleted. Import a playlist by its link (the first 100 songs), or through Exportify for private ones, Liked Songs and longer ones.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 194,
            versionName = "1.9.4",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = TRYPT_MANIA,
                    title = "A rhythm game on your own music",
                    body = "Trypt Mania, in Library › Local, plays your songs by StepMania's rules and in its look. Charts are made for you on the built-in chart server, and Multiplayer plays the same chart with friends in a room.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = TRYPT_MANIA,
                    title = "Charts, packs and a map editor",
                    body = "Chart any MP3 or FLAC, import StepMania packs or browse StepMania Online, and chart by hand in the Map editor. Your charts are saved as a pack StepMania and ITGmania can play.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = TRYPT_MANIA,
                    title = "Points that grow with your combo",
                    body = "Each step is worth more the longer your combo, as in osu!: the 26th is worth twice the first, and a miss starts it over. The game plays over your player's own background.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = TRYPT_MANIA,
                    title = "A live scoreboard and a shared song",
                    body = "In a room, everyone's score runs down the side, cards sliding as places change, and the host can send the song to anyone who doesn't have it.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CRT_EFFECT,
                    title = "The app through an old TV",
                    body = "Settings › Appearance › CRT effect draws every screen, or only the lyrics, as Scanlines, CRT, CRT-Royale and more, with a curved tube, a bezel and presets of your own. Android 13 and later.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CRT_EFFECT,
                    title = "Zoom, and themes that carry it",
                    body = "A Zoom slider from 60% to 120% sizes the picture on the tube, to frame the curve or fill the corners. A theme can carry your CRT effect too.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = FONTS,
                    title = "A typography table",
                    body = "Settings › Fonts gives each of 15 kinds of text its own font, weight, size, width and spacing. The Width slider makes every letter narrower or wider, and a font imported as several files is one font with all its weights.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = FONTS,
                    title = "Orbitron",
                    body = "A wide, squared-off display font is built in, every weight from Regular to Black. Latin letters only.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MUSIC_LINKS,
                    title = "Effects that move with the music",
                    body = "Sliders on every tab of Player Visuals Studio, the CRT effect's too, can follow the kick, vocals, snare, hi-hats or a range you pick. Tap the ♪ beside a slider, or press and hold it, and choose Move with the music.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MUSIC_LINKS,
                    title = "Mixer knobs that move with the music",
                    body = "Press and hold a smooth knob in the mixer's effects and choose Move with the music. You hear the link while you shape it, and Cancel puts the knob back. Links are saved with the mix and its presets.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MUSIC_LINKS,
                    title = "Every link on one page",
                    body = "Music links, from the ♪ at the top of Player Visuals Studio, lists every link with pause, change and remove, and one switch that pauses them all.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = THEME_STORE,
                    title = "Share your look",
                    body = "Settings › Theme Store. Share your colours, lyrics, glass, font, visualizers, maps and music links as one theme, in the store or only by its code. Nothing personal goes with it. Needs an account.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = THEME_STORE,
                    title = "Try someone else's",
                    body = "Every theme previews live on the real player before you use it, and has a switch for each part, so you can keep your own font or colours. Your look before is saved for a one-tap undo.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = EQUALIZER,
                    title = "Your EQ on a Nothing Ear",
                    body = "Export to Nothing Ear, on the EQ screen, fits your EQ into the earbuds' eight bands as a QR code. Scan it in Nothing X under Equalizer › Advanced, and the earbuds play it without the app.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = BLUETOOTH_SYNC,
                    title = "Bluetooth sync for the whole app",
                    body = "Settings › Audio › Bluetooth sync. Measure it once per device with Trypt Mania's tap test, and the lyrics, the visuals, the visualizer and the game all wait for your headphones.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Open songs from other apps",
                    body = "Pick Tryptify to open an audio file from a file manager, a chat or Downloads and it plays. Add to library, on the pill or in the player's menu, keeps it in Music/Tryptify.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Your library as a galaxy",
                    body = "Library galaxy, under Folders in Library, shows every artist on your phone as a star beside their genre, their albums as planets and their tracks as moons. It works offline.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Albums in orbit",
                    body = "An artist's first album orbits nearest and each later one further out. Albums you play a lot glow brighter. Tap a moon to play it; long-press a star to list every album and track.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Short tracks in your library",
                    body = "A library scan no longer leaves out tracks under 30 seconds, so intros, interludes and skits are in your albums. Over the whole phone, a short clip on its own, like a voice note, stays out; in folders you pick, every length comes in.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Track info",
                    body = "A song's menu (its ⋮) has Track info: its file's format, sample rate, bit depth and bitrate, and every tag in it, ready to copy. The menu itself is glass.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Choose a song row's badges",
                    body = "Settings › Appearance › Song row badges turns off the source, quality, format, download and length marks on every song list, one by one or all at once, so a song's artist and album get the whole line.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Hold a song to hear it",
                    body = "Press and hold a song in any list to hear up to 25 seconds of it, from its drop when one is known; let go and it stops. Choosing several songs now starts from Select in a song's ⋮ menu.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYLISTS,
                    title = "Import a Spotify playlist from its link",
                    body = "In Create playlist, paste a Spotify playlist link: it shows the playlist's cover, name and length, then imports it. No file and no account needed; without one, Spotify shares a playlist's first 100 songs.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYLISTS,
                    title = "Exportify inside the app",
                    body = "For a private playlist, Liked Songs or one over 100 songs, Create playlist opens Exportify inside the app. Sign in with any Spotify account, Free included, tap Export, and the playlist comes straight into your library.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DISCOVER,
                    title = "Search the galaxy",
                    body = "A search button on both galaxies finds a genre, by any of its names, or an artist, and flies there.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DISCOVER,
                    title = "One sky, two galaxies",
                    body = "Your library galaxy sits in the genre galaxy's sky. Switch between them from the title bar and the view stays where it was.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = DISCOVER,
                    title = "Galaxy and Timeline are two pills",
                    body = "The panel at the bottom of the map is now two glass pills. Surprise me is in the title bar, and how much you have explored is under the title.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = DISCOVER,
                    title = "A stronger zoom",
                    body = "A pinch zooms further, starts at once, and stays on the planet you are zooming toward. Tapping a planet or a star brings it closer.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "Glass Visualizer and Waveform buttons",
                    body = "They are real glass now, like Timer, Sound, Speed and Mixer above them.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "BPM at the right tempo",
                    body = "The Speed panel's BPM no longer reads hardcore and most DnB at half, or slow songs at double, and goes up to 250. A song on your phone with a BPM tag shows its tag at once.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "Panels read in light themes",
                    body = "With dynamic colour in a light theme, the Speed panel, the audio tools and the preset browser had dark text on dark glass and lost their outlines. Their text is light and their pills show.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LYRICS,
                    title = "Lyrics for songs named by number",
                    body = "Untagged songs named like \"2-05 Song\" or \"CD1 - 05 - Song\" are searched without the number, and no longer get \"01\" or \"CD1\" as their artist. Refresh the library once to fix songs already scanned.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LYRICS,
                    title = "Lyrics for compilations",
                    body = "Songs on a Various Artists album are searched under their own artist, so they find their lyrics.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LYRICS,
                    title = "The right lyrics for your own files",
                    body = "Songs on your phone are no longer looked up on TIDAL by a made-up number, which could bring back another song's lyrics.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Blends need gapless",
                    body = "Blend between tracks only runs with Gapless playback on. With it off, each song plays on its own from start to end, and the blend slider is greyed out.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "No blends in exclusive mode",
                    body = "With Exclusive USB DAC on, the blend slider is greyed out: a blend mixes two songs, and exclusive mode is the bit-perfect path. Songs play one at a time, gapless with Gapless playback on, and your blend comes back when it is off.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = USB_DAC,
                    title = "More DACs in exclusive mode",
                    body = "Exclusive mode now drives DACs that run in USB Audio 3.0's basic mode, like some USB-C headphone adapters, which Android always puts in that mode. They play at 48 kHz, in 24-bit.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = USB_DAC,
                    title = "DACs at their full output",
                    body = "The DAC's own volume is unmuted and set to full when a song starts, so only the app's volume turns it down. The DAC card shows it as HW vol 0 dB.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = USB_DAC,
                    title = "One volume bar",
                    body = "The player no longer has a DAC volume bar of its own. The volume keys bring up the DAC's bar at the top of the screen everywhere, the player included.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = USB_DAC,
                    title = "No full-volume burst between songs",
                    body = "A song change could play a moment of noise at the DAC's full volume, whatever the volume was set to. Samples that aren't audio are now held to the volume set, and a crossfade's outgoing song gets Samsung's 16-bit fix too.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = USB_DAC,
                    title = "DACs that refused every song",
                    body = "Some DACs, a USB-C headphone adapter among them, were turned away with \"no alt setting matches\" whatever played. A song at a rate the DAC can't take now says so, and plays through Android instead.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.REMOVED,
                    section = USB_DAC,
                    title = "USB DAC bit-perfect routing",
                    body = "It pointed Android's output at a USB DAC, still through Android's own mixer. Exclusive USB DAC is the bit-perfect path, so it is the one switch now.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LYRICS,
                    title = "Lyrics timed word by word",
                    body = "Songs without word-timed lyrics are timed on the server after 15 seconds of play (Settings › Appearance › Server lyrics), and Player ⋮ › Edit lyrics lets you stamp each line or word yourself.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = STATS,
                    title = "Listening stats and achievements",
                    body = "Account › Listening stats: glass cards, charts of how you listen, your Trypt Mania play and achievements to chase. The account button shows your own picture, and you pick your own username.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "Lighter lists",
                    body = "Song rows, tiles, folders and cards are plain Material 3 surfaces instead of the old frosted glass, and titles are SemiBold over Regular descriptions.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = EQUALIZER,
                    title = "Precision AutoEQ's targets and filters",
                    body = "Targets are pills under its graph, and under them each filter has a chip and pills for its type, frequency, gain and Q. Drag a dot on the graph to pick it.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = EQUALIZER,
                    title = "The preamp turns bass and treble down too",
                    body = "With the AutoEQ correction off, the Preamp did nothing and a bass boost played at full level. It now applies whenever the correction or a tone knob changes the sound.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.REMOVED,
                    section = BLUETOOTH_SYNC,
                    title = "Separate delay sliders",
                    body = "The lyrics' Bluetooth delay and the visualizer's audio delay are the one Bluetooth sync now. Your value carried over.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.REMOVED,
                    section = LOOK,
                    title = "The Now Playing group in Settings",
                    body = "Its rows repeated settings found elsewhere: View Mode is a tap on the artwork, and the player's tint follows Appearance › Dynamic Colors.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 193,
            versionName = "1.9.3",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LOOK,
                    title = "Liquid glass",
                    body = "The mini player, nav bar, search bars and panels bend what is behind them at their rounded edges, the way real glass does, and stay clear across the middle.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LOOK,
                    title = "New glass themes",
                    body = "Float, Opal, Ripple, Glint, Blurred and Frosted Ripple, tuned on device, then Clear, Tinted and Tilt, after iOS, and Pure, Droplet, Prism, Bubble, Mercury, Ice, Halo, Aurora, Dusk and Holo. Float is the new starting look; glass you tuned yourself is kept.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LOOK,
                    title = "Shadows under the bars",
                    body = "The nav bar and the mini player cast the same drop shadow as the play button, from the shadow depth, softness and tint in Player Visuals Studio.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LOOK,
                    title = "A font browser",
                    body = "Settings › Fonts draws every font in its own letters and previews it on your own text before you use it. Imports are checked first, named after the font, and never overwrite another.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Glass play button and dock",
                    body = "The play button and the action dock bend the album art behind them too.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "God rays on the lyrics",
                    body = "Light streams out of the line being sung, or from a light behind the lyrics that the letters block, and runs on down the screen under the player's glass. Aim it in Player Visuals Studio › Lyrics, under or over the letters. Off until you turn it on.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Lyrics in any glass",
                    body = "The letters can be made of any of the player's glass: roundness, depth, motion, reflection, gloss, tilt, light angle, edge and frost, or Match player glass to copy it. With god rays on, the letters catch their light.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Nine new lyric looks",
                    body = "Sunburst, Cathedral, Eclipse, Daybreak, Searchlight, Spotlight, Crepuscular, Mercury and Sea Glass, in Player Visuals Studio. Your own look and the presets you had stay as they were.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "A Lyrics button on the legacy player",
                    body = "The legacy player has a Lyrics button beside Timer, Mixer/FX and Playlist, lit while the lyrics show. It used to be in the Audio tools panel only.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "More karaoke lyrics",
                    body = "Every lyrics source is asked at once, with lrc.red, LyricsPlus and the AMLL library added, and word-by-word timing wins over line timing. NetEase finds lyrics again.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Bigger lyrics",
                    body = "Lyric text goes up to 64 sp in Player Visuals Studio › Lyrics. Long words stay whole instead of breaking between two letters.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DISCOVER,
                    title = "Today's discovery",
                    body = "One genre a day, next to the ones you play and new to you, with Play, Radio and Keep. Beside it, the genre of the day with the start of its history.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DISCOVER,
                    title = "Choose TIDAL, Qobuz or Deezer",
                    body = "A switch at the top of Discover picks the service every shelf, chart and pick comes from.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DISCOVER,
                    title = "Swipe to discover",
                    body = "15 songs a day, one card at a time, each playing as it comes up. Right keeps it in Liked songs, left skips it. While the deck is open the mini player holds skip, undo and keep.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DISCOVER,
                    title = "Release radar",
                    body = "New releases from the artists you play most, from the last 60 days, with a NEW badge on what came out since your last visit.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DISCOVER,
                    title = "The genre map is a galaxy",
                    body = "All 771 genres are stars you can fly through in 3D, around a black hole, with god rays and gas that moves with the music. Lay it out by family, or as a timeline spiral with the oldest music at the core.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DISCOVER,
                    title = "Planets and moons",
                    body = "Stop on a genre and its top artists orbit as planets, their tracks as moons. Tap a moon to play it, long-press a star to play it and list its system, and turn the phone sideways for full screen.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DISCOVER,
                    title = "Tune the galaxy",
                    body = "A button on the map opens its look: sky, core, rays, motion, music and stars, each change showing as you make it. Reset puts it back as it ships.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYLISTS,
                    title = "Repair and regenerate playlists",
                    body = "Repair relinks songs whose id plays a different song. Regenerate finds every song again on TIDAL, Qobuz or Deezer. Downloaded songs, and songs with no sure match, are left alone.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "One clean glass edge",
                    body = "Glass edges catch the light as one rim at the edge, instead of a second bright line inside it that made a pane look like two layers.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "Mini player matches the nav bar",
                    body = "The mini player's glass takes the nav bar's colour rather than the album's, so the two read as one piece of glass. Its text and cover still follow the album.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Titles from file names",
                    body = "Settings › Library can name local songs after their files instead of their title tags, for files whose tags are wrong or shared. Renaming a file then renames the song.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Better folder browsing",
                    body = "Sort folders by name, songs or newest file, and songs by file name, year, date, format, quality or size; the choice sticks. Tap the path to jump up, and Play or Shuffle a folder with everything inside it.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = TIDAL,
                    title = "Dolby Atmos badge",
                    body = "TIDAL songs and albums with a Dolby Atmos mix carry the badge, and the player shows it while that mix plays. The TIDAL Dolby Atmos switch is in Settings › Audio now too.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYBACK,
                    title = "Play alongside other apps",
                    body = "Settings › Audio can keep music playing under a game or a video, instead of pausing whenever another app makes a sound.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = USB_DAC,
                    title = "A volume for USB DACs",
                    body = "With a USB DAC in exclusive mode the player has a glass volume bar, and the volume keys bring one up anywhere in the app, or Android's own panel with the screen off. Unmuting goes back to where you were.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = EQUALIZER,
                    title = "AutoEQ per device",
                    body = "An AutoEQ preset can follow your headphones: give it to the speaker, wired, Bluetooth or USB, or to one device by name, with the devices button on the preset. It switches when they connect. AutoEQ off can be given too.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DOWNLOADS,
                    title = "Dolby Atmos downloads",
                    body = "TIDAL's download quality can be Dolby Atmos: a track with an Atmos mix downloads it as an untouched .m4a, and the rest as Hi-Res FLAC.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DOWNLOADS,
                    title = "Artist and album folders",
                    body = "Downloads to a folder you picked are filed as Artist / Album / 01. Title, with one cover.jpg per album and tags other players can group by.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = APP,
                    title = "Crash reports you can switch off",
                    body = "A crash or freeze, even one deep in the audio engine, is saved to Downloads as a .log file to attach to a bug report. Settings › System › Diagnostics can turn that off.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "Song titles get the whole line",
                    body = "Song rows are laid out like Library › Local: the title has its line to itself, with the artist, album, source and quality under it. Like a song from its menu or the player.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "Low performance mode draws flat",
                    body = "With Remove liquid glass on, the nav bar is Android's own Material 3 bar, with Search in it, and the mini player and every pane are flat surfaces. They used to turn see-through, and the page showed through the nav bar.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "Every pill and button is real glass",
                    body = "Chips, filters, presets and Discover's pills were faint flat slabs. They are the UI panels glass from Player Visuals Studio now, and follow its sliders.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "Text that reads on the glass",
                    body = "Light text on dark glass and dark text on light glass, worked out from the glass itself rather than from the theme.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "Glass buttons spring back",
                    body = "A tapped pill or button could stay half swollen. Every press settles back now.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "A soft shadow under the lyrics",
                    body = "The lyrics' shadow falls on the background under each line, soft and away from the light, instead of a dark copy stuck to every letter. Shadow depth sets how dark and how soft.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "The Studio preview beats with the song",
                    body = "Player Visuals Studio's preview of the song playing pulses with the song itself, as the player does, and is still while it is paused. The sample line, with no song behind it, keeps its steady beat.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "The legacy player fills the screen",
                    body = "With Legacy player on in Settings › System › Performance, the controls sit at the bottom of the screen and the album art is as big as it fits, instead of a small cover over a band of empty space. Lyrics get the full width.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "Lyrics keep time at any speed",
                    body = "Away from 1x, lyrics drifted ahead or behind and the karaoke highlight skipped syllables. They stay with the song now, Bluetooth delay included.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "The lyrics sheet follows your settings",
                    body = "It uses your lyric font, size and Bluetooth delay instead of the defaults.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "A shorter Studio",
                    body = "Each slider in Player Visuals Studio is one compact row, with its explanation a tap away, so the Lyrics tab is far shorter.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = DISCOVER,
                    title = "Less pinned above the feed",
                    body = "Sort scrolls with the feed, and Genre map and World radio are cards between the shelves, so the first shelf starts higher.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = RADIO,
                    title = "Radio settings that make sense",
                    body = "Pick Familiar, Balanced or Adventurous, then fine-tune three dials and three switches, instead of eleven numbered sliders. Stations you never tuned play exactly as before.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = TIDAL,
                    title = "TIDAL playlists open",
                    body = "A TIDAL playlist from search opened empty. It loads now, hundreds of songs at a time, ready to play, though it can't be edited here.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = TIDAL,
                    title = "More than songs in TIDAL search",
                    body = "Artists, albums and playlists show up in TIDAL search, artist pages have their name, picture and similar artists, and TIDAL's own lyrics and radio work.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = TIDAL,
                    title = "TIDAL songs stop skipping",
                    body = "On a server signed in with your own TIDAL account, every song skipped to the next instead of playing. They play now.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Quality per service",
                    body = "TIDAL, Qobuz and Deezer each stream and download in a quality of their own, named in their own terms: AAC or MP3, CD or Hi-Res FLAC. A Streaming | Download switch picks which you are setting.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Skipping songs no longer crashes",
                    body = "Skipping from one song to the next, most often in a Dolby Atmos or surround playlist, could close the app.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = USB_DAC,
                    title = "USB DACs start quiet",
                    body = "A DAC in exclusive mode starts at −24 dB every time and fades in, instead of at full volume. Volume works at 24 and 32 bits now too, and moves smoothly without clicks.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = USB_DAC,
                    title = "DAC volume stays with the DAC",
                    body = "The volume keys on a DAC no longer turn down the app's own volume, which left everything quiet afterwards with no way back up. That volume is set back to full once.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "The mixer opens on smaller phones",
                    body = "On some smaller screens, like a Galaxy A35, opening the mixer closed the app. Its knobs shrink to fit now.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PIPELINE,
                    title = "16-bit FLAC plays cleanly on hi-res output",
                    body = "On some phones a 16-bit FLAC on the hi-res output played as loud static at double speed, because the decoder said float and wrote 16-bit. It is caught and read as 16-bit now.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = DOWNLOADS,
                    title = "Downloads opens at once",
                    body = "It said there were no downloads for a few seconds before showing them. Songs you put in the download folder yourself now show their own titles, artists and covers.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = DOWNLOADS,
                    title = "Hi-Res downloads fall back to CD",
                    body = "When TIDAL sends a Hi-Res song in pieces your server can't join into one file, it downloads as CD FLAC instead of failing.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = DOWNLOADS,
                    title = "No broken files left behind",
                    body = "A download that fails partway no longer leaves half a file in your folder, and names starting with a dot (.38 Special) no longer hide songs from other players.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Singles stay with their album",
                    body = "A song downloaded on its own, next to the album it is from, no longer shows up as a second copy of that album. Rescan the library to regroup it.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Rescans run to the end",
                    body = "Rescan Library and the Library tab's refresh keep going after you leave the screen, instead of stopping halfway.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Folders keep up with your files",
                    body = "Songs you add, delete or move in your library folders show up by themselves, including changes made while the app was closed. A rescan now also finds new songs Android had not noticed.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Folders play in their real order",
                    body = "Songs in a folder go in album, disc and track order, and files without track numbers in file-name order, instead of alphabetically by title.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = APP,
                    title = "Album and artist pages stop crashing",
                    body = "Opening an album or an artist, especially one opened before, could close the app.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = APP,
                    title = "Less battery in the background",
                    body = "Visualizers, music analysis and the glass's tilt sensor stop while the app is hidden or the screen is off.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = ACCOUNT_SYNC,
                    title = "Your plays reach your account",
                    body = "Songs played with the screen off were not saved to your account, so your listening stats missed most of them. They are now, and plays that never made it go up the next time you open the app.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = ACCOUNT_SYNC,
                    title = "Less background data",
                    body = "Changing the visualizer's preset no longer saves your settings to your account each time. The preset on screen stays on this phone; your favourite presets and rotation still sync.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 192,
            versionName = "1.9.2",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = APP,
                    title = "Seven languages",
                    body = "English, Chinese, Japanese, French, Spanish, Turkish and German. Settings › Appearance › Language, or Android's app languages on 13 and later.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PAGES,
                    title = "Glass nav bar",
                    body = "Home, Library, Search and two pages you choose, in a glass bar. Scroll down and the mini player folds in.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PAGES,
                    title = "New Home, Library and Search",
                    body = "Home shows Recently Played and Liked Songs. Library switches sections with chips. Search is its own page.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PAGES,
                    title = "Pick the nav bar's buttons",
                    body = "The two between Home and Library can be Discover, World radio, Playlists, Local, Favorites or Downloads. Settings › Library › Nav bar.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PAGES,
                    title = "Nav bar or mini player",
                    body = "Turn on Hide mini player when the nav bar shows (Settings › Library › Nav bar): scroll up for the nav bar, down for the player. Tap the page you're on in the bar to bring the player back.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Spectrum waterfall",
                    body = "Older lines of the spectrum recede behind what you hear now. Lines, Ridgeline, Heat or Neon, in Player Visuals Studio.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Glass and Legacy spectrum",
                    body = "Glass draws the spectrum as one line of liquid glass over the cover. Legacy brings back the filled spectrum from before the waterfall.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Spectrum analysis",
                    body = "Live average, Live max, Average or Max, with knobs for the averaging time and overlap, and the line in the album's colour or one you pick.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Wave Candy on the cover",
                    body = "An FL-style oscilloscope along the bottom of the art: stereo or mono, neon or shadow. Settings › Equalizer.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "Kick punch",
                    body = "The cover jumps on every kick drum. Strength and sensitivity in the Wave Candy settings.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = SEARCH,
                    title = "Deezer",
                    body = "Search Deezer's songs, albums and artists when an API serves it.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = SEARCH,
                    title = "Source tags everywhere",
                    body = "Every song, album and artist shows its catalog, and the player says \"via\" when it plays from another.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = DOWNLOADS,
                    title = "Deezer in full",
                    body = "Deezer songs play and download in full from Deezer, in FLAC or MP3 320.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = CONNECTIONS,
                    title = "One list of APIs",
                    body = "Add any server once; Tryptify finds out which catalogs it serves.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Route any bus to any bus",
                    body = "Up to 48 buses, with cables, send knobs, and loops greyed out.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Atmos Upmix 9.1.6",
                    body = "A preset that spreads stereo into 9.1.6 surround.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = SPEED,
                    title = "BPM",
                    body = "Each song's tempo is measured once and then holds. Tap the BPM to measure again, long-press it to type the song's tempo. Set speed in BPM, multiplier or semitones.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = SPEED,
                    title = "Turntable bend",
                    body = "Push the bar under the BPM to bend the tempo smoothly, with a click per beat.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = USB_DAC,
                    title = "Crossfades on a USB DAC",
                    body = "Crossfade works while Tryptify drives your DAC, across sample rates.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = APP,
                    title = "31 MB smaller",
                    body = "The visualizer's presets were packed into the app twice.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "Smoother spectrum",
                    body = "The waterfall no longer slows the player down.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "Visual Studio in one tap",
                    body = "Its chip in Settings opens the Studio straight away.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = VISUALIZER,
                    title = "No more visualizer crashes",
                    body = "Presets that use pictures Tryptify doesn't ship no longer crash the app. A preset that crashes your phone is flagged and skipped; clear the flags in the Studio's visualizer settings.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = SEARCH,
                    title = "Cleaner search",
                    body = "Source filters cover every result type, the bar no longer hides them, and albums open from their own catalog.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PAGES,
                    title = "Steadier navigation",
                    body = "A fast double back no longer blanks the screen, and local songs open their own artist and album.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "Mastering-style presets",
                    body = "Master at 0 dB with a limiter last. Tap a strip to select, again to open.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = SPEED,
                    title = "Clearer speed panel",
                    body = "Same-shape buttons, values between − and +.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "Smoother crossfades",
                    body = "No dropouts as a fade starts, and speed and pitch carry through.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYBACK,
                    title = "TIDAL asks before Qobuz",
                    body = "When TIDAL can't play a song, you choose whether Qobuz does.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Better WAVs",
                    body = "Float and 8-bit WAVs play right, tags and covers show, rows say \"WAV 24/48\", and \"Artist ~ Title\" names fill the artist.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.REMOVED,
                    section = SPEED,
                    title = "Nightcore button",
                    body = "Use 1.10x with Preserve pitch off.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.REMOVED,
                    section = CONNECTIONS,
                    title = "Catalog picker and URL fields",
                    body = "Replaced by the API list.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 191,
            versionName = "1.9.1",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Up to 16 buses",
                    body = "Add buses with +, long-press to remove.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Surround across the mixer",
                    body = "5.1, 7.1.4 and 9.1.6 tracks get a bus per channel group.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Place every channel",
                    body = "Drag surround channels around a room map; on headphones you hear them there.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Drag the effect graphs",
                    body = "Pull EQ bands, knees and tails by hand; double-tap to reset.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Five presets per effect",
                    body = "Mastering-safe presets first, creative ones after.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "Every channel, every effect",
                    body = "Mixer and EQs keep up to 16 channels.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "New knobs and cards",
                    body = "Ticks, default marks, themed, with labelled graphs.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "Five effects fixed",
                    body = "Pitch Shifter, Tape Stop, Dynamics, Resonator and Stereo behave.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "No more 6 dB drop",
                    body = "The mixer is level with the mixer off.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "Cleaner oversampling",
                    body = "Linear-phase 2x/4x that stays in time with the dry signal.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = MIXER,
                    title = "Unbreakable mixer",
                    body = "No setting can blow up an effect or crash a saved mix.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = SPEED,
                    title = "Speed everywhere",
                    body = "Works on hi-res, hi-res Bluetooth and Atmos.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PIPELINE,
                    title = "Bluetooth explained",
                    body = "The pipeline panel shows the Bluetooth link and spatial audio.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 190,
            versionName = "1.9.0",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = ACCOUNT_SYNC,
                    title = "Deleted things stay deleted",
                    body = "Unliking a track, deleting a playlist or taking a song out of one " +
                        "could undo itself on the next launch, because the delete never " +
                        "reached your account. Each change is now held until your account " +
                        "confirms it.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = ACCOUNT_SYNC,
                    title = "Changes made offline catch up",
                    body = "Favourites, playlists, and EQ and mixer presets edited without a " +
                        "connection are sent once you are back online. Before, favourites and " +
                        "playlists only went up when you pressed Sync, and presets got one try.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = ACCOUNT_SYNC,
                    title = "Devices no longer wipe each other's settings",
                    body = "Saving settings from one device used to erase every setting it " +
                        "did not have itself. Each device now only adds or changes what it " +
                        "touched, and a setting changed offline is not undone at the next launch.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = ACCOUNT_SYNC,
                    title = "Signing in keeps trying to restore your settings",
                    body = "If fetching your settings fails, the app retries instead of " +
                        "carrying on with the device's own, which could then overwrite the " +
                        "copy saved to your account.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = ACCOUNT_SYNC,
                    title = "Waiting changes stay with their account",
                    body = "A change that has not gone through yet is only ever sent to the " +
                        "account it was made under. Switching accounts before it does will " +
                        "not hand it to the other one.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = DOWNLOADS,
                    title = "Downloaded FLACs carry their own tags",
                    body = "Title, album, track and disc number, album artist, year and genre " +
                        "are written into every downloaded FLAC, so players like Auxio or " +
                        "Symfonium file it under the right album, in order.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = DOWNLOADS,
                    title = "Cover art is inside the file",
                    body = "Each downloaded track has its album cover embedded, as well as " +
                        "saved beside it. TIDAL downloads were getting no cover at all and " +
                        "get one now.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 189,
            versionName = "1.8.9",
            entries = listOf(
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = USB_DAC,
                    title = "Exclusive USB DAC output actually works now",
                    body = "UAC2 exclusive mode was already in the app, but it never " +
                        "delivered what it promised. Tryptify now drives the DAC itself, " +
                        "so audio skips Android's mixer and its resampler entirely. The " +
                        "DAC runs at the file's own rate and gets the samples untouched.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = USB_DAC,
                    title = "24-bit and hi-res reach the DAC",
                    body = "Up to 96 kHz at 24-bit, packed into whatever subslot width the " +
                        "device asks for. Everything was being flattened to 16-bit before.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = USB_DAC,
                    title = "The mixer and EQ run on 24-bit files",
                    body = "On a 24-bit or 32-bit track the whole DSP chain used to drop " +
                        "out with no sign of it: the mixer, both EQs, the spectrum and the " +
                        "visualizer's audio all stopped while the music kept playing. They " +
                        "run on those files now.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = USB_DAC,
                    title = "Speed and pitch work over the DAC",
                    body = "Semitone shift, and varispeed where pitch rides the tempo the " +
                        "way a record does. Both took effect everywhere except the DAC.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "The headphones button shows the audio pipeline",
                    body = "What is happening to the track, stage by stage: its format, the " +
                        "decoder, the rates in and out, the DSP, and where it lands.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PLAYER,
                    title = "The glass bends your artwork through it",
                    body = "With Blurred Album Background on, the transport, the dock and " +
                        "the panels refract the cover itself rather than a tint standing in " +
                        "for it. The mini player carries it too, along the whole bar.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = VISUALIZER,
                    title = "MilkDrop can play behind the music, not instead of it",
                    body = "The ambient visualizer draws the preset into the album " +
                        "background, over the blurred cover and under the controls, rather " +
                        "than replacing the artwork.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = VISUALIZER,
                    title = "Preset controls on the player",
                    body = "Back, browse and next sit across the artwork while the ambient " +
                        "visualizer is running, and fade out once you stop using them. Tap " +
                        "the artwork to bring them back.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = MIXER,
                    title = "Wide Stage joins the shipped presets",
                    body = "A wider image without the hollow middle that usually comes with " +
                        "it.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = PAGES,
                    title = "Home is the list of pages, and World radio is one of them",
                    body = "Pick a page instead of swiping to it. World radio has its own " +
                        "page now, and Next moves down the city's stations.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.NEW,
                    section = LIBRARY,
                    title = "Browse by album artist, composer or year",
                    body = "Local opens on a list of those instead of five swipes. Drag the " +
                        "scrollbar to move through a big library, and the track playing is " +
                        "coloured in the list.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = PLAYER,
                    title = "Changing track no longer freezes the audio",
                    body = "Every track change was loading the whole file into memory " +
                        "looking for cover art. On a large WAV that stalled playback for " +
                        "seconds at a time.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "The glass is smooth again",
                    body = "The artwork behind it was being sampled as flat blocks of " +
                        "colour, worst on the mini player and the Audio tools sheet.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LOOK,
                    title = "Visual Studio is a settings page of its own",
                    body = "Glass, themes and the player's look live together, and colour " +
                        "transitions no longer run for seconds.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = VISUALIZER,
                    title = "The Visualizer chip turns the ambient one on and off",
                    body = "It used to hand you the square visualizer on the second tap, " +
                        "and leave the ambient setting switched off behind it.",
                ),
                WhatsNewEntry(
                    kind = WhatsNewKind.CHANGED,
                    section = LIBRARY,
                    title = "Folders show your music, and open where it is",
                    body = "Clear All Downloads says what it will delete, and sending a " +
                        "file works for music on your phone.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 188,
            versionName = "1.8.8",
            entries = listOf(
                WhatsNewEntry(
                    section = PAGES,
                    title = "Every page is in one list you can reorder",
                    body = "Settings › Library › Page Order holds all seven pages you swipe " +
                        "between, Discover included, and any of them can go anywhere in the " +
                        "sequence.",
                ),
                WhatsNewEntry(
                    section = PAGES,
                    title = "Hide the pages you don't use",
                    body = "A hidden page drops out of the swipe but keeps its slot, so " +
                        "switching it back on puts it where it was. The last page showing " +
                        "can't be hidden.",
                ),
                WhatsNewEntry(
                    section = PAGES,
                    title = "Your order carries over",
                    body = "An upgrade keeps the pages as you were seeing them, with Home and " +
                        "Discover in front. Each page has its own scroll position now, so those " +
                        "reset once.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "The glass stopped flashing",
                    body = "A band of light used to slide across every glass surface every few " +
                        "seconds. It is gone. The face swell, the edge shimmer and the glint " +
                        "all stay.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "Lists read as an even column",
                    body = "Every list lays its rows out at one height, at whatever text size " +
                        "you set. A wrapped subtitle used to make a single row taller than its " +
                        "neighbours.",
                ),
                WhatsNewEntry(
                    section = EQUALIZER,
                    title = "The master switch says it covers AutoEQ",
                    body = "\"Enable Equalizer\" is now \"Enable AutoEQ/Equalizer\". The one " +
                        "switch has always been the master for the headphone correction as much " +
                        "as for the bands.",
                ),
                WhatsNewEntry(
                    section = EQUALIZER,
                    title = "System-wide AutoEQ says what it costs",
                    body = "It sits under the equalizer's switch now, marked Beta. It hands " +
                        "other apps a coarser version of your correction, and some devices " +
                        "ignore it entirely.",
                ),
                WhatsNewEntry(
                    section = EQUALIZER,
                    title = "Turning the equalizer off turns that off too",
                    body = "Switching the equalizer off used to leave the system-wide effect " +
                        "attached and running across the whole device.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 187,
            versionName = "1.8.7",
            entries = listOf(
                WhatsNewEntry(
                    section = SPEED,
                    title = "Pitch moved the tone controls, not the music",
                    body = "Setting a pitch did nothing to the notes. The shifter was left out " +
                        "of the audio chain for any track that started at zero, so the buttons " +
                        "wrote a number nothing read, and what you heard was the EQ sliding " +
                        "beside it. It works from the first press now.",
                ),
                WhatsNewEntry(
                    section = SPEED,
                    title = "Two pitch engines, and one is for drums",
                    body = "Smooth resolves a note to a fraction of a hertz and softens attacks. " +
                        "Punchy splices in the time domain, so a kick stays a kick and pads can " +
                        "go phasey. Which suits a record is yours to pick, with Fast, Balanced " +
                        "and High beneath it.",
                ),
                WhatsNewEntry(
                    section = SPEED,
                    title = "Pitch playback stopped stuttering",
                    body = "The engine did a whole analysis block in one audio callback and " +
                        "almost nothing in the next, which is the one shape a deadline cannot " +
                        "absorb. The work is spread across calls now, and Balanced does a third " +
                        "less of it per hop.",
                ),
                WhatsNewEntry(
                    section = SPEED,
                    title = "Speed reads in the unit you set it in",
                    body = "Setting a speed in semitones and seeing it come back as 1.19x meant " +
                        "doing the conversion in your head to check it had taken. The readout " +
                        "leads with whichever unit you chose, and the other still follows " +
                        "underneath.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "The player lays out sideways",
                    body = "Turning the phone squeezed the artwork into a sliver between the top " +
                        "bar and the controls. A short, wide window gets a desktop-player row " +
                        "instead: cover on the left, everything else beside it, both sized to " +
                        "the space rather than stretched into it.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "The dock and the play button are glass",
                    body = "They were coloured shapes laid over the artwork, their cut-out icons " +
                        "opening onto the raw picture. They blur what is behind them now, the " +
                        "cover and the reactive glow moving through them as it pulses, and the " +
                        "frost fades in rather than snapping on.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "The panes are glass, not slabs",
                    body = "Create playlist, Import playlist and the preset browser were flat " +
                        "panels. A dialog opens a window of its own and cannot blur the one " +
                        "underneath, so they are drawn inside the player's window instead, " +
                        "where the glass can actually be made.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "The player's \u22EE carries the track, not the view",
                    body = "It held Circular art, Visualizer and Equalizer, all a tap away " +
                        "elsewhere, while adding the playing track to a playlist or sending the " +
                        "file needed a list. Those two are in the menu now, beside Go to album " +
                        "and Download.",
                ),
                WhatsNewEntry(
                    section = VISUALIZER,
                    title = "Nine thousand presets you can find",
                    body = "The browser was one flat list. It has drawers now: by category, or " +
                        "by author, since a Milkdrop preset is named for whoever made it and " +
                        "Geiss looks like Geiss. Plus search, favourites, and a back button " +
                        "that walks up a level.",
                ),
                WhatsNewEntry(
                    section = VISUALIZER,
                    title = "Preset rotation has an Off, and it stays put",
                    body = "Two switches each claimed the job, so there was no single answer to " +
                        "\"stop changing my preset\". It is one choice now, Off, On a timer, or " +
                        "Each track, and it stops coming back as the timer every time you " +
                        "relaunch.",
                ),
                WhatsNewEntry(
                    section = VISUALIZER,
                    title = "It stops rolling past the preset you picked",
                    body = "Choosing a preset the timer had already moved past could do nothing " +
                        "at all, and skipping a track with the visualizer closed queued a " +
                        "change that fired the moment you reopened it, landing on something you " +
                        "never chose.",
                ),
                WhatsNewEntry(
                    title = "Playlist exports that actually import",
                    body = "The importer read one file: Exportify's Spotify CSV. A UTF-16 " +
                        "export with tabs came back as gibberish, and Spotify's own " +
                        "byte-order mark hid the title column. Spotify, Soundiiz, " +
                        "TuneMyMusic and tab-separated exports all load now.",
                ),
                WhatsNewEntry(
                    title = "AutoEQ could install no correction at all",
                    body = "A headphone profile could end up applying nothing. Not a cramped " +
                        "curve, silence: the measured response was flat to six decimal places. " +
                        "A late redesign was overwriting the built curve with the empty one it " +
                        "had started from.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 186,
            versionName = "1.8.6",
            entries = listOf(
                WhatsNewEntry(
                    section = SPEED,
                    title = "Change key without changing tempo",
                    body = "The speed panel gains a Pitch control that moves a track up or down " +
                        "in semitones and leaves the tempo exactly where it was — up to two " +
                        "octaves either way. It costs about a third of a second of delay, so it " +
                        "only switches on when you move it off zero.",
                ),
                WhatsNewEntry(
                    section = SPEED,
                    title = "Speed in semitones, if you'd rather",
                    body = "A unit toggle at the top of the panel. In semitones it steps whole " +
                        "intervals, so every speed it can reach is in tune; in multipliers it " +
                        "stays a free slider. Whichever you pick leads the readout and the other " +
                        "follows underneath, so you can always see both.",
                ),
                WhatsNewEntry(
                    section = SPEED,
                    title = "A speed panel with one control on it",
                    body = "It offered four ways to set the same number at once — a slider, a " +
                        "stepper, five preset chips and a Nightcore pill — and ran most of the " +
                        "screen. Now it's the one control that matches the unit you chose, and " +
                        "the panel is about half the height.",
                ),
                WhatsNewEntry(
                    section = SPEED,
                    title = "Playing faster doesn't sound harsh any more",
                    body = "Speeding a track up folded everything above the top of your hearing " +
                        "back down into it as a metallic whistle over the cymbals. A 15 kHz tone " +
                        "at double speed came through 3 dB under full scale; it is now 108 dB " +
                        "under.",
                ),
                WhatsNewEntry(
                    section = SPEED,
                    title = "Speeds you can actually tune to",
                    body = "The sliders rounded to hundredths, which is nowhere near fine enough " +
                        "to land on a musical interval — most of the scale was audibly out of " +
                        "tune, the worst by a seventh of a semitone. Every semitone is now the " +
                        "exact ratio it should be.",
                ),
                WhatsNewEntry(
                    section = SPEED,
                    title = "AutoEQ follows the pitch",
                    body = "With preserve-pitch off, a speed change dragged your headphone " +
                        "correction off the resonances it was measured against and cut a hole in " +
                        "clean sound beside them. It now moves with the music, sliding along as " +
                        "you drag the control.",
                ),
                WhatsNewEntry(
                    section = SPEED,
                    title = "Push the panel down to close it",
                    body = "It slid up from the bottom edge and could only be dismissed by " +
                        "tapping the sliver of screen above it or pressing Back. It follows your " +
                        "finger down now, and closes on a flick.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "Rows play the genre, not its name",
                    body = "The Neoclassical row was \"Neoclassical Cello\" and production " +
                        "filler, because it searched the catalogue for the word. A row is built " +
                        "from what people play in a genre now — its charted records and its " +
                        "most-played artists — and it says which.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "It opens on what it already found",
                    body = "What the feed learned is kept between sessions instead of thrown " +
                        "away when you close the app, and tapping back onto a genre you just " +
                        "left is instant rather than a full rebuild. Pull down to refresh when " +
                        "you do want new music.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "Rows appear as they're ready",
                    body = "A page used to wait for its slowest shelf and then arrive all at " +
                        "once. Each row now lands in its own slot as it resolves, and \"For " +
                        "you\" leads with your liked tracks, which need no connection at all.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "Opening the tab no longer closes the app",
                    body = "The first launch of Discover could take the whole app down. It " +
                        "doesn't, and a test now holds the class in the shape that prevents it.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "Full screen",
                    body = "Settings › System › Display gains a Full screen switch: the " +
                        "notification bar and the gesture bar go away app-wide, the way they do " +
                        "in a game, and a swipe in from an edge brings them back for a moment. " +
                        "Every screen grows into the space on its own.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "The mixer is made of the same glass as the app",
                    body = "Its channel strips were drawn on their own flat panels. They use the " +
                        "app's glass now, with the artwork behind them, like every other surface.",
                ),
                WhatsNewEntry(
                    title = "Your EQ profiles and mixer presets follow your account",
                    body = "AutoEQ profiles, parametric EQ profiles and mixer presets now travel " +
                        "with you instead of living and dying on one device — the two things in " +
                        "the app that take longest to build by hand. Whichever copy you edited " +
                        "most recently wins.",
                ),
                WhatsNewEntry(
                    title = "Your library comes back on its own",
                    body = "A signed-in device restores its own playlists, favourites and mixes " +
                        "at launch. They were saved to your account all along and only came back " +
                        "if you found the Sync button, so an empty Playlists tab could sit there " +
                        "for weeks.",
                ),
                WhatsNewEntry(
                    title = "Settings that did nothing are gone",
                    body = "Four switches stored a preference and changed nothing: Confirm " +
                        "Before Clearing Queue, Scan on App Open, Minimum Track Duration and " +
                        "Background Scan Interval. Show Explicit Badges was one of them, and " +
                        "works now instead.",
                ),
                WhatsNewEntry(
                    title = "The remote radio planner is gone",
                    body = "It pointed at a server that no longer exists. Radio is unchanged — " +
                        "the ranking has always run on your device, from the same eleven " +
                        "weights, which are all still there.",
                ),
                WhatsNewEntry(
                    title = "The mini player stops covering Oxford's controls",
                    body = "CLIP 0 dB, BAND SPLIT and EFFECT IN sit at the foot of the fader " +
                        "column on the Compressor and Inflator tabs, and the mini player was " +
                        "drawn over them.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 185,
            versionName = "1.8.5",
            entries = listOf(
                WhatsNewEntry(
                    section = GLOBE,
                    title = "Land and sea stop swapping places",
                    body = "Turning the globe used to flip it inside out for a frame or two — " +
                        "the sea filling in and the continents punched out of it — several " +
                        "times a second. It looked like the theme flickering. It doesn't happen " +
                        "any more, from any angle.",
                ),
                WhatsNewEntry(
                    section = GLOBE,
                    title = "Searching the globe finds things again",
                    body = "Typing a station, city or country came back with nothing at all: the " +
                        "search ran, and had nowhere to put what it found. The countries, cities " +
                        "and stations are back under the box.",
                ),
                WhatsNewEntry(
                    section = GLOBE,
                    title = "Continents you can actually see",
                    body = "Land is filled rather than outlined, so there's no guessing which " +
                        "side of a coast is which, and the borders glow in your theme's colour. " +
                        "The city you're listening to pulses so you can find it on the disc.",
                ),
                WhatsNewEntry(
                    section = GLOBE,
                    title = "The station list scrolls on the first try",
                    body = "It used to take two or three attempts before a drag was recognised. " +
                        "The globe underneath was swallowing them.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "Pick your own colours",
                    body = "Settings › Appearance gains a Custom colors switch: choose an accent " +
                        "and a background and the whole app is built from them, overriding the " +
                        "theme above. Light or dark is decided by the background you pick, and " +
                        "text is kept readable on whatever you choose.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "A light version of every theme",
                    body = "All fifteen themes now have a light variant, on your choice of two " +
                        "papers — crisp white, or a warm off-white with less glare. Every one is " +
                        "checked for contrast rather than eyeballed, so nothing comes out grey " +
                        "on grey.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "One search bar, everywhere",
                    body = "Every screen's search is the same bar now, opened from the icon in " +
                        "the top bar. It floats over the page rather than pushing it down, hides " +
                        "nothing when it appears, and the list slides under the glass as you " +
                        "scroll.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "Search your settings",
                    body = "A search in Settings that knows where everything lives — type " +
                        "\"crossfade\", \"scrobble\" or \"battery\" and tap the result to land on " +
                        "the setting itself, scrolled into view, whichever tab or sub-screen it " +
                        "is on.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "Glass gives under your finger",
                    body = "Press anything made of glass and it swells where you touched it, " +
                        "the way the player's transport always has. Buttons, bars and cards used " +
                        "to either do nothing or shrink like a flat rectangle.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "Glass you can see through",
                    body = "Search bars, settings rows and the mini player were sitting on solid " +
                        "panels that defeated the point of them. The panels are gone, every " +
                        "screen runs under the mini player, and the blur behind the glass is of " +
                        "the page rather than a flat colour.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "Let the album repaint the whole app",
                    body = "Dynamic Colors gains \"Tint the menus too\": the cover sets the " +
                        "accent and background everywhere, not just the player. A second switch " +
                        "keeps your theme's background if you only want the accent to move.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "Set how fast the colours change",
                    body = "A slider under Light paper, in seconds, for how long the album's " +
                        "colours take to cross over on a track change — from instant to eight " +
                        "seconds. Left alone it keeps step with Blend Between Tracks as before.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "The home bar stops disappearing",
                    body = "On a light theme the gesture pill was drawn dark against the black " +
                        "foot of the player and vanished into it. The player sets the system " +
                        "bars from its own background now, top and bottom judged separately.",
                ),
                WhatsNewEntry(
                    section = LOOK,
                    title = "The speed panel frosts what's behind it",
                    body = "It was the last pane in the player painting a flat slab instead of " +
                        "blurring the artwork — it was drawn in a window of its own, where there " +
                        "was nothing to blur. It sits on the player now, and frosts it.",
                ),
                WhatsNewEntry(
                    title = "A spinning record on Discord",
                    body = "The \"Listening to\" card now turns the album art as a disc, once per " +
                        "bar at the track's own tempo, instead of drawing a spectrum across the " +
                        "sleeve.",
                ),
                WhatsNewEntry(
                    title = "Your own files show their artwork on Discord",
                    body = "A track ripped from a CD showed no cover at all, because there was " +
                        "no address Discord could fetch it from. The artwork is uploaded now, " +
                        "the same way the animation is.",
                ),
                WhatsNewEntry(
                    title = "The mixer stops resetting itself",
                    body = "Settings would quietly revert to an earlier state when the track " +
                        "changed. They stay put now, and there's a reset button for when you " +
                        "actually want defaults back.",
                ),
                WhatsNewEntry(
                    title = "Top 100 opens where you are",
                    body = "Tapping it on the genre panel expands the chart in place, with " +
                        "artwork, rather than taking you to a separate page.",
                ),
            ),
        ),
        WhatsNewRelease(
            versionCode = 184,
            versionName = "1.8.4",
            entries = listOf(
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "Discover is its own tab, and it's in beta",
                    body = "It used to be a couple of rows buried in Home. It's now the place " +
                        "you go to look for something new, and every shelf says why it's there. " +
                        "Beta because the genre data behind it is young and can be wrong.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "Type any of 771 genres",
                    body = "A search box that knows what you meant — dnb, d&b, liquid, phonk, " +
                        "and a typo like \"hardstlye\" still lands on hardstyle. The row under " +
                        "it changes as you type, instead of a fixed list you scroll past.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "Moods you can stack",
                    body = "Pick more than one — Late night and Focus together draw from both, " +
                        "not from the sliver where they overlap. Anything in the mix you don't " +
                        "want can be dropped, and it comes back when you change moods.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "The genre map",
                    body = "Every genre as one picture, linked to its neighbours. Dots are sized " +
                        "by how many people listen, so the big scenes read as big — or switch " +
                        "the weighting to age, and the map becomes a picture of when things began.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "The same map, laid out by year",
                    body = "One tap moves every genre to where it belongs in time, oldest left, " +
                        "newest right, along a curve. Zoom in far enough and the axis goes from " +
                        "decades to single years.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "A Top 100 for any genre",
                    body = "Over the last 7 days, 30 days, 6 months or year. Built from what " +
                        "people are actually listening to, and cross-checked against MusicBrainz " +
                        "so the artists in it really belong to the genre.",
                ),
                WhatsNewEntry(
                    section = DISCOVER,
                    title = "Tapping a genre plays that genre",
                    body = "It used to search the catalogue for the genre's name, which is " +
                        "exactly the query machine-made filler is built to win — ask for hard " +
                        "techno, get a track called \"Hard Techno\". It plays the charts now.",
                ),
                WhatsNewEntry(
                    title = "Show what you're playing on Discord",
                    body = "A \"Listening to\" card with the track, artist, album art and a live " +
                        "progress bar. Off by default, and it needs your Discord token — read " +
                        "what the setting says about that before switching it on.",
                ),
                WhatsNewEntry(
                    title = "Connect Last.fm in a browser",
                    body = "Connecting used to ask for a session key — something no listener " +
                        "has, and nothing in the app could produce. Tap Last.fm, approve it on " +
                        "Last.fm's own page, and it comes straight back connected.",
                ),
                WhatsNewEntry(
                    title = "Your own files play first",
                    body = "Tap a song anywhere and it plays the copy already on your device " +
                        "instead of streaming it — including tracks you downloaded, which used " +
                        "to re-stream from every screen but Downloads.",
                ),
                WhatsNewEntry(
                    title = "Gapless playback actually works",
                    body = "The toggle had never been connected to anything: it saved your " +
                        "choice and nothing read it. The next track is now made ready while the " +
                        "current one plays, so on-device files and Qobuz run straight on.",
                ),
                WhatsNewEntry(
                    title = "Blend between tracks",
                    body = "One slider in Settings decides what happens between songs. At zero " +
                        "they run straight into each other with no gap; add time and they " +
                        "overlap, one fading out as the next fades in.",
                ),
                WhatsNewEntry(
                    title = "Songs start faster",
                    body = "Playback begins after a quarter of the buffering it used to need, " +
                        "and Qobuz tracks now start as soon as the first audio arrives instead " +
                        "of waiting for the whole file to download.",
                ),
                WhatsNewEntry(
                    title = "Qobuz plays from Qobuz",
                    body = "Only the first track of a Qobuz album was actually coming from " +
                        "Qobuz — every song after it was fetched from the wrong service, which " +
                        "could fail outright or play a different recording.",
                ),
                WhatsNewEntry(
                    title = "Tracks no longer stall at the start",
                    body = "A song would sometimes load and then sit at 0:00 until you pressed " +
                        "play, most often the first time you heard it. It now starts on its own.",
                ),
                WhatsNewEntry(
                    title = "A song tapped straight after opening the app plays",
                    body = "Tap one before playback had finished connecting and nothing " +
                        "happened at all — no sound, no error, nothing to retry. The tap now " +
                        "waits the moment it needs instead of being dropped.",
                ),
                WhatsNewEntry(
                    title = "A slow track is no longer skipped past",
                    body = "A song that took a moment to load could be given up on within " +
                        "milliseconds and the queue would run on through it. It now gets a few " +
                        "seconds to come good, and a blend waits for it rather than fading the " +
                        "previous song out into silence.",
                ),
                WhatsNewEntry(
                    title = "Download as many as you like",
                    body = "Downloads are a proper queue now — send it fifty tracks and three " +
                        "transfer at a time under one notification. Queueing more than one at " +
                        "once used to be able to take the app down.",
                ),
                WhatsNewEntry(
                    title = "You can see what's already downloaded",
                    body = "Song rows show a ring with a down arrow when the track is on your " +
                        "device, in Library, playlists, albums, artists, Home and search. " +
                        "Unlike the progress spinner, it is still there after a restart.",
                ),
                WhatsNewEntry(
                    title = "Auto-download liked songs",
                    body = "Turn it on in Settings › Downloads and every song you like from " +
                        "then on is saved for offline. Songs you liked earlier are left alone, " +
                        "so switching it on never kicks off a huge download.",
                ),
                WhatsNewEntry(
                    title = "Crossfeed for headphones",
                    body = "A new toggle in the audio tools sheet sends a little of each " +
                        "channel to the far ear, the way speakers do, softening hard-panned " +
                        "old mixes. Long-press the row to set the speaker angle or pick a " +
                        "classic network.",
                ),
                WhatsNewEntry(
                    title = "Cleaner effects, and a louder ladder filter",
                    body = "The Inflator and Compressor gain an Off / 2x / 4x anti-alias " +
                        "control. The ladder filter is 25 dB cleaner and 6 dB louder — it had " +
                        "been throwing away half its level — so old ladder presets may want " +
                        "pulling down.",
                ),
                WhatsNewEntry(
                    title = "ReplayGain is gone",
                    body = "It never did anything: the mode had no control anywhere in the app, " +
                        "so volume matching sat switched off on every track. It is removed " +
                        "rather than left there looking functional. Nothing sounds different.",
                ),
                WhatsNewEntry(
                    title = "Search and sort any list of tracks",
                    body = "Playlists, album and artist pages, Liked Songs and every local " +
                        "library screen share one toolbar. Play, shuffle, select and Download " +
                        "All all follow what is on screen rather than what the filter hides.",
                ),
                WhatsNewEntry(
                    title = "A track menu wherever there are tracks",
                    body = "Local album, artist, genre, folder, Songs and Downloads rows gain " +
                        "the menu they never had: play next, add to playlist, go to album or " +
                        "artist, share the file.",
                ),
                WhatsNewEntry(
                    title = "Ten fonts, built in",
                    body = "The font library used to be empty until you found a .ttf yourself. " +
                        "Ten typefaces now ship with the app, from Space Grotesk and Manrope to " +
                        "JetBrains Mono, and the list folds away when you are not picking one.",
                ),
                WhatsNewEntry(
                    title = "Settings you can find things in",
                    body = "Instances, Scrobbling and Account merge into Connections, Appearance " +
                        "and Interface become one tab, and Playback, Equalizer, Library and " +
                        "Downloads each hold what belongs to them. Every tab looks the same now.",
                ),
                WhatsNewEntry(
                    title = "The player changes colour at the speed the music does",
                    body = "The background, the accents, the blurred backdrop and the album art " +
                        "itself now cross into the next track across your blend time, so nothing " +
                        "repaints while the previous song is still playing. Skip by hand and it " +
                        "still changes at once.",
                ),
                WhatsNewEntry(
                    title = "Tap the artwork to play",
                    body = "Album art in a song row plays the song instead of opening the album, " +
                        "and the artist and album links are harder to hit by accident.",
                ),
                WhatsNewEntry(
                    title = "Lighter to move around",
                    body = "The player rebuilt itself four times a second for the clock alone, " +
                        "long lists redrew from any change downwards, and screens kept working " +
                        "in the background. Scrolling and navigation are smoother for it.",
                ),
            ),
        ),
        // Written after the fact, from the commits between the 1.8.1 and 1.8.3
        // releases. 1.8.3 shipped without notes — the entry above it was written
        // to cover "the whole cycle that produced 1.8.4", which is all 1.8.4
        // work, so none of this was ever described anywhere a listener looks.
        WhatsNewRelease(
            versionCode = 183,
            versionName = "1.8.3",
            entries = listOf(
                WhatsNewEntry(
                    title = "Correct each ear separately",
                    body = "AutoEQ gains a stereo mode: pick a measurement for the left ear and " +
                        "another for the right, and tune the bands per side. The preamp stays " +
                        "shared, so it still guards both ears' headroom rather than letting one " +
                        "side clip.",
                ),
                WhatsNewEntry(
                    title = "Import an EqualizerAPO profile",
                    body = "Point it at a .txt from EqualizerAPO or AutoEq and it becomes bands " +
                        "you can edit. Anything it has to clamp or skip is listed before you " +
                        "commit, and handing it a measurement curve by mistake sends you to the " +
                        "right importer instead of failing.",
                ),
                WhatsNewEntry(
                    title = "Surround folds down properly",
                    body = "Multichannel music played in stereo used the ITU BS.775 fold, which " +
                        "pulls the surrounds toward the middle. It uses a fixed hard-pan matrix " +
                        "now, so the sides stay at the sides — and 16-channel 9.1.6 tracks are " +
                        "understood.",
                ),
                WhatsNewEntry(
                    title = "See what each effect is doing",
                    body = "Every plugin in the FX chain draws its own visualisation from a live " +
                        "tap of the audio passing through it, so a compressor shows its gain " +
                        "reduction and a filter shows its curve rather than a row of numbers.",
                ),
                WhatsNewEntry(
                    title = "One tip button",
                    body = "Stripe donations are gone. There is a single Ko-fi button in " +
                        "Settings instead.",
                ),
            ),
        ),
    )

    /** The release the app is currently running, if it has notes. */
    val current: WhatsNewRelease? get() = releases.firstOrNull()

    /**
     * Releases the user hasn't acknowledged yet — everything newer than
     * [seenVersionCode]. Empty when they're up to date.
     */
    fun unseen(seenVersionCode: Int): List<WhatsNewRelease> =
        releases.filter { it.versionCode > seenVersionCode }

    /**
     * Whether the update notice should appear.
     *
     * Someone upgrading has never written this preference either, so there is
     * no way to tell them apart from a fresh install by the stored value
     * alone. Showing it to both is the safe side of that: a new user sees one
     * dismissible bar describing the app they just installed, whereas the
     * other choice silently hides the notes from every existing user on the
     * upgrade this exists for.
     */
    fun shouldNotify(seenVersionCode: Int, neverShow: Boolean): Boolean {
        if (neverShow) return false
        return unseen(seenVersionCode).isNotEmpty()
    }

    /** The versionCode to record once the notes have been read or dismissed. */
    val currentVersionCode: Int get() = BuildConfig.VERSION_CODE
}
