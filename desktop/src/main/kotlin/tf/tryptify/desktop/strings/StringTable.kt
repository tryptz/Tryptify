package tf.tryptify.desktop.strings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import org.w3c.dom.Element
import java.util.IllegalFormatException
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The app's strings, on Windows: the same eight `strings.xml` the phone
 * ships, generated from `app/l10n/strings.tsv` and read from the classpath
 * as they are. One table for both, so a term cannot read one way on the
 * phone and another on the PC, and a string added for Windows goes through
 * the same eight columns as any other (`app/l10n/GLOSSARY.md`).
 *
 * The phone finds a string by a generated number (`R.string.tab_home`);
 * here it is found by its name, and `DesktopStringsTest` holds every name
 * the shell uses to all eight languages, which is what the generated number
 * gave at build time.
 */
class StringTable internal constructor(
    /** `en`, `de`, ... the language of this table. */
    val language: String,
    private val strings: Map<String, String>,
    private val plurals: Map<String, Map<String, String>>,
    private val fallback: StringTable?,
) {
    private val locale: Locale = Locale.forLanguageTag(if (language == "zh") "zh-CN" else language)

    fun has(key: String): Boolean = key in strings || fallback?.has(key) == true

    /** True when this language has [key] itself, not only English behind it. */
    fun hasOwn(key: String): Boolean = key in strings

    /** The text for [key]; a name nobody knows comes back marked, never blank. */
    operator fun get(key: String): String = strings[key] ?: fallback?.get(key) ?: "⟦$key⟧"

    /** [key] with its `%1$s`, `%2$d`... filled in. */
    fun format(key: String, vararg args: Any?): String = fill(get(key), args)

    /** The form of the plural [key] for [count], filled in with [args] (or with [count] alone). */
    fun plural(key: String, count: Int, vararg args: Any?): String {
        val forms = plurals[key] ?: return fallback?.plural(key, count, *args) ?: "⟦$key⟧"
        val one = when (language) {
            "fr" -> count == 0 || count == 1
            "ja", "zh" -> false
            else -> count == 1
        }
        val text = (if (one) forms["one"] else null) ?: forms["other"] ?: forms.values.first()
        return fill(text, if (args.isEmpty()) arrayOf(count) else args)
    }

    private fun fill(text: String, args: Array<out Any?>): String =
        try {
            String.format(locale, text, *args)
        } catch (_: IllegalFormatException) {
            text
        }

    companion object {
        /** Language to the phone's resource folder. */
        val FOLDERS: Map<String, String> = linkedMapOf(
            "en" to "values",
            "zh" to "values-zh-rCN",
            "ja" to "values-ja",
            "fr" to "values-fr",
            "es" to "values-es",
            "tr" to "values-tr",
            "de" to "values-de",
            "it" to "values-it",
        )

        private val cache = HashMap<String, StringTable>()

        /** The table for [language], English where it has no row. English for a language the app lacks. */
        @Synchronized
        fun load(language: String): StringTable {
            val lang = if (language in FOLDERS) language else "en"
            cache[lang]?.let { return it }
            val english = cache["en"] ?: parse("en", null).also { cache["en"] = it }
            return if (lang == "en") english else parse(lang, english).also { cache[lang] = it }
        }

        /** The table for the language Windows is set to. */
        fun forLocale(locale: Locale = Locale.getDefault()): StringTable = load(locale.language)

        private fun parse(language: String, fallback: StringTable?): StringTable {
            val path = "/${FOLDERS.getValue(language)}/strings.xml"
            val stream = StringTable::class.java.getResourceAsStream(path)
                ?: error("$path is not in the build: desktop/build.gradle.kts takes it from app/src/main/res")
            val factory = DocumentBuilderFactory.newInstance().apply {
                // Our own file, but a parser that fetches nothing is the right default.
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                isExpandEntityReferences = false
            }
            val root = stream.use { factory.newDocumentBuilder().parse(it).documentElement }
            val strings = HashMap<String, String>(4096)
            val plurals = HashMap<String, Map<String, String>>()
            var node = root.firstChild
            while (node != null) {
                if (node is Element) {
                    val name = node.getAttribute("name")
                    when (node.tagName) {
                        "string" -> strings[name] = unescape(node.textContent)
                        "plurals" -> {
                            val forms = HashMap<String, String>(2)
                            var item = node.firstChild
                            while (item != null) {
                                if (item is Element && item.tagName == "item") {
                                    forms[item.getAttribute("quantity")] = unescape(item.textContent)
                                }
                                item = item.nextSibling
                            }
                            plurals[name] = forms
                        }
                    }
                }
                node = node.nextSibling
            }
            return StringTable(language, strings, plurals, fallback)
        }

        /**
         * What Android makes of a string's text: the inverse of
         * `android_escape` in `app/l10n/generate_strings.py`.
         */
        fun unescape(raw: String): String {
            var s = raw
            if (s.length >= 2 && s.first() == '"' && s.last() == '"') s = s.substring(1, s.length - 1)
            if ('\\' !in s) return s
            val out = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (val n = s[i + 1]) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        else -> out.append(n) // \' \" \\ \@ \?
                    }
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }
    }
}

/** The strings of the language the app is shown in. */
val LocalStrings = staticCompositionLocalOf<StringTable> { StringTable.load("en") }

/** What the phone writes `stringResource(R.string.<key>)` for. */
@Composable
@ReadOnlyComposable
fun str(key: String): String = LocalStrings.current[key]

@Composable
@ReadOnlyComposable
fun str(key: String, vararg args: Any?): String = LocalStrings.current.format(key, *args)

/**
 * The names of the strings the Windows shell uses that are its own (the
 * rest are named where they are used: a tab by `Section`, a shortcut by
 * `Command`). `DesktopStringsTest` reads this list.
 */
object K {
    const val NOT_PORTED_TITLE = "desktop_not_ported_title"
    const val NOT_PORTED_BODY = "desktop_not_ported_body"
    const val PREVIEW_NOTE = "desktop_preview_note"
    const val SHORTCUTS = "desktop_shortcuts"
    const val SHORTCUT_FOCUS_HINT = "desktop_shortcut_focus_hint"
    const val FORWARD = "desktop_forward"
    const val INPUT = "desktop_input"
    const val TOUCH_ON = "desktop_touch_on"
    const val TOUCH_OFF = "desktop_touch_off"
    const val TOUCH_TEST = "desktop_touch_test"
    const val TOUCH_TEST_HINT = "desktop_touch_test_hint"
    const val TOUCH_CONTACTS = "desktop_touch_contacts"
    const val OPEN_FILES = "desktop_open_files"
    const val FILES_TITLE = "desktop_files_title"
    const val FILES_HINT = "desktop_files_hint"
    const val FILE_UNPLAYABLE = "desktop_file_unplayable"
    const val NO_SOUND_DEVICE = "desktop_no_sound_device"
    const val MILKDROP = "desktop_milkdrop"
    const val MILKDROP_PREPARING = "desktop_milkdrop_preparing"
    const val MILKDROP_UNAVAILABLE = "desktop_milkdrop_unavailable"
    const val NEXT_PRESET = "preset_next"
    const val PREVIOUS_PRESET = "preset_previous"
    const val THEME_CODE_COPIED = "desktop_theme_code_copied"
    const val PRESETS = "visualizer_presets_title"
    const val SPECTROGRAM_3D = "settings_spectrogram_3d"

    // The phone's own, used here under the same names.
    const val PLAY = "action_play"
    const val PAUSE = "action_pause"
    const val NEXT = "action_next"
    const val PREVIOUS = "action_previous"
    const val BACK = "action_back"
    const val MUTE = "action_mute"
    const val UNMUTE = "action_unmute"
    const val VOLUME = "dac_volume"
    const val QUEUE = "queue"
    const val NOW_PLAYING = "now_playing"
    const val UP_NEXT = "up_next"
    const val QUEUE_EMPTY = "queue_empty"
    const val FULLSCREEN = "action_fullscreen"
    const val EXIT_FULLSCREEN = "action_exit_fullscreen"
    const val NOT_PLAYING = "not_playing"
    const val SETTINGS = "settings"
    const val APPEARANCE = "settings_tab_appearance"
    const val ABOUT = "settings_tab_about"
    const val FONTS = "fonts_title"
    const val FONTS_ALL = "fonts_filter_all"
    const val FONTS_IN_USE = "fonts_in_use"
    const val DOWNLOAD = "action_download"
    const val DELETE = "action_delete"
    const val RETRY = "action_retry"
    const val GF_SEARCH = "fonts_google_search"
    const val GF_CAT_SANS_SERIF = "fonts_google_cat_sans_serif"
    const val GF_CAT_SERIF = "fonts_google_cat_serif"
    const val GF_CAT_DISPLAY = "fonts_google_cat_display"
    const val GF_CAT_HANDWRITING = "fonts_google_cat_handwriting"
    const val GF_CAT_MONOSPACE = "fonts_google_cat_monospace"
    const val GF_DOWNLOADING = "fonts_google_downloading"
    const val GF_USE = "fonts_google_use"
    const val GF_FAILED = "fonts_google_failed"
    const val GF_LOADING = "fonts_google_loading"
    const val GF_OFFLINE = "fonts_google_offline"
    const val GF_MORE = "fonts_google_more"
    const val GF_NO_MATCH = "fonts_google_no_match"
    const val GF_CAPITALS = "fonts_google_capitals"
    const val GF_WEIGHTS = "fonts_google_weights"
    const val GF_CREDIT = "fonts_google_credit"
    const val GF_YOURS = "fonts_google_yours"
    const val GF_BUILT_IN = "fonts_google_built_in"
    const val GF_TITLE = "fonts_google_title"
    const val COLOR_THEME = "settings_color_theme"
    const val VERSION_LINE = "settings_version_line"
    const val CLOSE = "action_close"
    const val SEARCH = "tab_search"

    val all: List<String> = listOf(
        NOT_PORTED_TITLE, NOT_PORTED_BODY, PREVIEW_NOTE, SHORTCUTS, SHORTCUT_FOCUS_HINT, FORWARD, INPUT,
        TOUCH_ON, TOUCH_OFF, TOUCH_TEST, TOUCH_TEST_HINT, TOUCH_CONTACTS,
        OPEN_FILES, FILES_TITLE, FILES_HINT, FILE_UNPLAYABLE, NO_SOUND_DEVICE,
        MILKDROP, MILKDROP_PREPARING, MILKDROP_UNAVAILABLE, NEXT_PRESET, PREVIOUS_PRESET, PRESETS, SPECTROGRAM_3D, THEME_CODE_COPIED,
        PLAY, PAUSE, NEXT, PREVIOUS, BACK, MUTE, UNMUTE, VOLUME, QUEUE, NOW_PLAYING, UP_NEXT, QUEUE_EMPTY,
        FULLSCREEN, EXIT_FULLSCREEN,
        NOT_PLAYING, SETTINGS, APPEARANCE, ABOUT, COLOR_THEME, VERSION_LINE, CLOSE, SEARCH,
    )
}
