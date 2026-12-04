package tf.tryptify.desktop.strings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.tryptify.desktop.pages.SettingsCategory
import tf.tryptify.desktop.shell.Command
import tf.tryptify.desktop.shell.Section
import java.util.Locale

/**
 * The shell finds a string by its name, where the phone has a generated
 * number that would not compile for a name that is gone. This is that check:
 * every name the shell uses, in every language the app has.
 */
class DesktopStringsTest {

    private val used: List<String> =
        (K.all + Section.entries.map { it.labelKey } + Command.entries.map { it.labelKey } +
            SettingsCategory.entries.map { it.labelKey } + tf.tryptify.desktop.pages.GlassKnobs.stringKeys +
                tf.tryptify.desktop.pages.SpectrogramKnobs.stringKeys + tf.tryptify.desktop.pages.LyricsKnobs.stringKeys +
                tf.tryptify.desktop.pages.MilkDropKnobs.stringKeys + tf.tryptify.desktop.shell.PresetBrowserStrings.stringKeys).distinct()

    @Test
    fun `all eight languages load`() {
        assertEquals(listOf("en", "zh", "ja", "fr", "es", "tr", "de", "it"), StringTable.FOLDERS.keys.toList())
        for (language in StringTable.FOLDERS.keys) {
            val table = StringTable.load(language)
            assertEquals(language, table.language)
            assertTrue("$language has no strings", table.hasOwn("tab_home"))
        }
    }

    @Test
    fun `every string the shell uses is in every language`() {
        val missing = ArrayList<String>()
        for (language in StringTable.FOLDERS.keys) {
            val table = StringTable.load(language)
            for (key in used) if (!table.hasOwn(key)) missing += "$language: $key"
        }
        assertTrue("not in app/l10n/strings.tsv: $missing", missing.isEmpty())
    }

    @Test
    fun `no string the shell uses is blank or still escaped`() {
        for (language in StringTable.FOLDERS.keys) {
            val table = StringTable.load(language)
            for (key in used) {
                val text = table[key]
                assertTrue("$language $key is blank", text.isNotBlank())
                assertFalse("$language $key kept a backslash: $text", "\\'" in text || "\\\"" in text || "\\n" in text)
            }
        }
    }

    @Test
    fun `the placeholders are filled in every language`() {
        for (language in StringTable.FOLDERS.keys) {
            val table = StringTable.load(language)
            val contacts = table.format(K.TOUCH_CONTACTS, 3)
            assertTrue("$language: $contacts", "3" in contacts && "%" !in contacts)
            val off = table.format(K.TOUCH_OFF, "reason")
            assertTrue("$language: $off", "reason" in off && "%" !in off)
            val version = table.format(K.VERSION_LINE, "1.2.3")
            assertTrue("$language: $version", "1.2.3" in version)
        }
    }

    @Test
    fun `a language the app lacks is English, and a name nobody knows shows as one`() {
        assertEquals("en", StringTable.load("pt").language)
        assertEquals("en", StringTable.forLocale(Locale.forLanguageTag("ko-KR")).language)
        assertEquals("de", StringTable.forLocale(Locale.GERMANY).language)
        assertEquals("zh", StringTable.forLocale(Locale.SIMPLIFIED_CHINESE).language)
        val table = StringTable.load("de")
        assertFalse(table.has("no_such_string_anywhere"))
        assertEquals("⟦no_such_string_anywhere⟧", table["no_such_string_anywhere"])
    }

    @Test
    fun `the words are the phone's`() {
        val en = StringTable.load("en")
        assertEquals("Home", en["tab_home"])
        assertEquals("Library", en["tab_library"])
        assertEquals("Settings", en["settings"])
        assertEquals("Bibliothek", StringTable.load("de")["tab_library"])
    }

    @Test
    fun `Android's escapes come off`() {
        assertEquals("it's", StringTable.unescape("it\\'s"))
        assertEquals("say \"hi\"", StringTable.unescape("say \\\"hi\\\""))
        assertEquals("a\nb", StringTable.unescape("a\\nb"))
        assertEquals("a\tb", StringTable.unescape("a\\tb"))
        assertEquals("@handle", StringTable.unescape("\\@handle"))
        assertEquals("what?", StringTable.unescape("what\\?"))
        assertEquals("back\\slash", StringTable.unescape("back\\\\slash"))
        assertEquals(" kept ", StringTable.unescape("\" kept \""))
        assertEquals("plain", StringTable.unescape("plain"))
        assertEquals("", StringTable.unescape(""))
    }

    @Test
    fun `a line break in the table is a line break here`() {
        // queue_empty is two lines in app/l10n/strings.tsv.
        assertEquals("Queue is empty.\nPlay some music to get started.", StringTable.load("en")[K.QUEUE_EMPTY])
    }

    @Test
    fun `a plural takes the form its language uses`() {
        val en = StringTable.load("en")
        val one = en.plural("cloud_upload_queued_n", 1)
        val many = en.plural("cloud_upload_queued_n", 5)
        assertTrue(one, "1 song " in one)
        assertTrue(many, "5 songs " in many)
        // French counts zero as one.
        val fr = StringTable.load("fr")
        assertEquals(fr.plural("cloud_upload_queued_n", 1).replace("1", "0"), fr.plural("cloud_upload_queued_n", 0))
        assertEquals("⟦no_such_plural⟧", en.plural("no_such_plural", 2))
    }
}
