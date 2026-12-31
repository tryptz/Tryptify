package java.util

import kotlin.concurrent.Volatile
import platform.Foundation.NSLocale
import platform.Foundation.countryCode
import platform.Foundation.currentLocale
import platform.Foundation.localizedStringForCountryCode
import platform.Foundation.localizedStringForLanguageCode
import platform.Foundation.localizedStringForLocaleIdentifier
import platform.Foundation.localizedStringForScriptCode
import platform.Foundation.preferredLanguages

/** java.util.Locale. Its names and separators come from iOS, which has them from the same source as Android (CLDR). */
class Locale private constructor(
    language: String,
    script: String,
    country: String,
    variant: String,
    @Suppress("UNUSED_PARAMETER") whole: Unit,
) {
    constructor(language: String) : this(language, "", "", "", Unit)
    constructor(language: String, country: String) : this(language, "", country, "", Unit)
    constructor(language: String, country: String, variant: String) : this(language, "", country, variant, Unit)

    val language: String = language.lowercase()
    val script: String = script.lowercase().replaceFirstChar { it.uppercaseChar() }
    val country: String = country.uppercase()
    val variant: String = variant

    /** The same place and language for iOS's own classes. ROOT is the invariant one. */
    val nsLocale: NSLocale by lazy {
        NSLocale(localeIdentifier = if (this.language.isEmpty() && this.country.isEmpty()) "en_US_POSIX" else identifier())
    }

    private fun identifier(): String = buildString {
        append(this@Locale.language.ifEmpty { "und" })
        if (this@Locale.script.isNotEmpty()) append('-').append(this@Locale.script)
        if (this@Locale.country.isNotEmpty()) append('_').append(this@Locale.country)
    }

    fun toLanguageTag(): String = buildString {
        append(this@Locale.language.ifEmpty { "und" })
        if (this@Locale.script.isNotEmpty()) append('-').append(this@Locale.script)
        if (this@Locale.country.isNotEmpty()) append('-').append(this@Locale.country)
        if (this@Locale.variant.isNotEmpty()) append('-').append(this@Locale.variant.replace('_', '-'))
    }

    val displayLanguage: String get() = getDisplayLanguage(getDefault())
    val displayCountry: String get() = getDisplayCountry(getDefault())
    val displayScript: String get() = getDisplayScript(getDefault())
    val displayName: String get() = getDisplayName(getDefault())

    /** In [inLocale]'s language; the code itself when it has no name there. */
    fun getDisplayLanguage(inLocale: Locale): String =
        if (language.isEmpty()) "" else inLocale.nsLocale.localizedStringForLanguageCode(language) ?: language

    fun getDisplayCountry(inLocale: Locale): String =
        if (country.isEmpty()) "" else inLocale.nsLocale.localizedStringForCountryCode(country) ?: country

    fun getDisplayScript(inLocale: Locale): String =
        if (script.isEmpty()) "" else inLocale.nsLocale.localizedStringForScriptCode(script) ?: script

    fun getDisplayName(inLocale: Locale): String =
        if (language.isEmpty() && country.isEmpty()) "" else inLocale.nsLocale.localizedStringForLocaleIdentifier(identifier())

    override fun toString(): String = buildString {
        append(this@Locale.language)
        if (this@Locale.country.isNotEmpty() || (this@Locale.language.isNotEmpty() && (this@Locale.variant.isNotEmpty() || this@Locale.script.isNotEmpty()))) {
            append('_').append(this@Locale.country)
        }
        if (this@Locale.variant.isNotEmpty()) append('_').append(this@Locale.variant)
        if (this@Locale.script.isNotEmpty()) {
            if (this@Locale.variant.isEmpty()) append('_')
            append('#').append(this@Locale.script)
        }
    }

    override fun equals(other: Any?): Boolean = other is Locale && other.language == language && other.script == script &&
        other.country == country && other.variant == variant

    override fun hashCode(): Int = ((language.hashCode() * 31 + script.hashCode()) * 31 + country.hashCode()) * 31 + variant.hashCode()

    class Builder {
        private var language = ""
        private var script = ""
        private var region = ""
        private var variant = ""

        fun setLanguage(language: String?): Builder = apply {
            this.language = language.orEmpty().also { part(it.isEmpty() || (it.length in 2..8 && it.all(::isAsciiLetter)), it) }
        }
        fun setScript(script: String?): Builder = apply {
            this.script = script.orEmpty().also { part(it.isEmpty() || isScript(it), it) }
        }
        fun setRegion(region: String?): Builder = apply {
            this.region = region.orEmpty().also { part(it.isEmpty() || isRegion(it), it) }
        }
        fun setVariant(variant: String?): Builder = apply { this.variant = variant.orEmpty() }
        fun setLocale(locale: Locale): Builder = apply {
            language = locale.language
            script = locale.script
            region = locale.country
            variant = locale.variant
        }
        fun setLanguageTag(languageTag: String?): Builder = setLocale(forLanguageTag(languageTag.orEmpty()))
        fun build(): Locale = Locale(language, script, region, variant, Unit)

        private fun part(good: Boolean, text: String) {
            if (!good) throw IllformedLocaleException("Ill-formed: $text")
        }
    }

    companion object {
        val ROOT = Locale("", "")
        val ENGLISH = Locale("en")
        val US = Locale("en", "US")
        val UK = Locale("en", "GB")
        val FRENCH = Locale("fr")
        val FRANCE = Locale("fr", "FR")
        val GERMAN = Locale("de")
        val GERMANY = Locale("de", "DE")
        val ITALIAN = Locale("it")
        val JAPANESE = Locale("ja")
        val JAPAN = Locale("ja", "JP")
        val KOREAN = Locale("ko")
        val CHINESE = Locale("zh")
        val SIMPLIFIED_CHINESE = Locale("zh", "CN")
        val TRADITIONAL_CHINESE = Locale("zh", "TW")

        @Volatile
        private var chosen: Locale? = null

        /** The phone's first language and its region, until [setDefault]. Kept: iOS restarts the app when they change. */
        fun getDefault(): Locale {
            chosen?.let { return it }
            // The app's own languages do not come into it: this is what the
            // listener set for the phone, as on Android.
            val first = (NSLocale.preferredLanguages.firstOrNull() as? String)?.let(::forLanguageTag) ?: US
            val made = if (first.country.isNotEmpty()) {
                first
            } else {
                Locale(first.language, first.script, NSLocale.currentLocale.countryCode.orEmpty(), first.variant, Unit)
            }
            chosen = made
            return made
        }

        fun setDefault(newLocale: Locale) { chosen = newLocale }

        /** What can be read of a tag from its start; a tag that makes no sense is ROOT, as Java has it. */
        fun forLanguageTag(languageTag: String): Locale {
            val parts = languageTag.split('-', '_')
            var at = 0
            val language = parts[0].takeIf { it.length in 2..8 && it.all(::isAsciiLetter) } ?: return ROOT
            at++
            // "zh-yue": an extended language says more than Java keeps.
            while (at < parts.size && at <= 3 && language.length <= 3 && parts[at].length == 3 && parts[at].all(::isAsciiLetter)) at++
            var script = ""
            if (at < parts.size && isScript(parts[at])) script = parts[at++]
            var region = ""
            if (at < parts.size && isRegion(parts[at])) region = parts[at++]
            val variants = ArrayList<String>()
            while (at < parts.size && isVariant(parts[at])) variants += parts[at++]
            return Locale(if (language.equals("und", ignoreCase = true)) "" else language, script, region, variants.joinToString("_"), Unit)
        }

        private fun isAsciiLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
        private fun isScript(s: String) = s.length == 4 && s.all(::isAsciiLetter)
        private fun isRegion(s: String) = (s.length == 2 && s.all(::isAsciiLetter)) || (s.length == 3 && s.all { it in '0'..'9' })
        private fun isVariant(s: String) = (s.length in 5..8 && s.all { isAsciiLetter(it) || it in '0'..'9' }) ||
            (s.length == 4 && s[0] in '0'..'9')
    }
}

class IllformedLocaleException(message: String? = null) : RuntimeException(message)
