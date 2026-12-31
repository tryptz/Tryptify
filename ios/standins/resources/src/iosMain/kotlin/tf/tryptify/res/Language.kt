package tf.tryptify.res

/** Where a count falls in a plural, in the order a strings file gives the forms. */
internal enum class Quantity { ZERO, ONE, TWO, FEW, MANY, OTHER }

/**
 * Which of the app's languages a listener gets, as Android works it out from
 * the values-* folders. [code] is the strings file's name.
 */
internal enum class Language(val code: String) {
    EN("en"), ZH("zh"), JA("ja"), FR("fr"), ES("es"), TR("tr"), DE("de"), IT("it");

    /**
     * CLDR's plural rules for a whole number. Android counts without the sign,
     * so -1 is one. The arithmetic is in Long: Int.MIN_VALUE has no positive.
     */
    fun quantity(count: Int): Quantity {
        val n = if (count < 0) -count.toLong() else count.toLong()
        val millions = n != 0L && n % 1_000_000L == 0L
        return when (this) {
            ZH, JA -> Quantity.OTHER
            EN, DE, TR -> if (n == 1L) Quantity.ONE else Quantity.OTHER
            FR -> if (n <= 1L) Quantity.ONE else if (millions) Quantity.MANY else Quantity.OTHER
            ES, IT -> if (n == 1L) Quantity.ONE else if (millions) Quantity.MANY else Quantity.OTHER
        }
    }

    companion object {
        /**
         * The app's language for a tag like `de-AT` or `zh-Hans-SG`, or null.
         * Chinese is by script: the app has the simplified one, and a reader
         * of the traditional one does not get it.
         */
        fun of(tag: String): Language? {
            val parts = tag.split('-', '_')
            val language = parts[0].lowercase()
            if (language != "zh") return entries.firstOrNull { it.code == language }
            var script: String? = null
            var region: String? = null
            for (part in parts.drop(1)) {
                if (part.length == 1) break // an extension: what follows is no region
                if (part.length == 4 && script == null) script = part.lowercase()
                if (part.length == 2 && region == null) region = part.uppercase()
            }
            val traditional = if (script != null) script == "hant" else region in TRADITIONAL
            return if (traditional) null else ZH
        }

        private val TRADITIONAL = setOf("TW", "HK", "MO")
    }
}

/** The language shown, and the [tag] numbers and dates are written for. */
internal data class LanguageChoice(val tag: String, val language: Language)

/**
 * The choice among [tags], the most wanted first. Android moves the first one
 * the app has to the front; with none, the words are English and the numbers
 * still the listener's.
 */
internal fun chooseLanguage(tags: List<String>): LanguageChoice {
    for (tag in tags) Language.of(tag)?.let { return LanguageChoice(tag, it) }
    return LanguageChoice(tags.firstOrNull() ?: "en-US", Language.EN)
}
