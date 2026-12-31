package tf.tryptify.jvm

/** A table of runs from code point 0: where each run starts, and its value. */
private class Runs(text: String, letters: Int, decode: (String) -> Int) {
    private val starts: IntArray
    private val values: ByteArray

    init {
        val found = ArrayList<Int>()
        val kinds = ArrayList<Byte>()
        var at = 0
        var codePoint = 0
        while (at < text.length) {
            kinds.add(decode(text.substring(at, at + letters)).toByte())
            found.add(codePoint)
            at += letters
            var length = 0
            while (at < text.length && (text[at] in '0'..'9' || text[at] in 'a'..'z')) length = length * 36 + text[at++].digitToInt(36)
            codePoint += length
        }
        starts = found.toIntArray()
        values = kinds.toByteArray()
    }

    operator fun get(codePoint: Int): Int {
        var low = 0
        var high = starts.size - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (starts[middle] <= codePoint) low = middle else high = middle - 1
        }
        return values[low].toInt()
    }
}

private const val CATEGORY_SIGNS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ*+-/="
private val categories by lazy { Runs(CATEGORY_RUNS, 1) { CATEGORY_SIGNS.indexOf(it[0]) } }
private val scripts by lazy { Runs(SCRIPT_RUNS, 2) { (it[0] - 'A') * 26 + (it[1] - 'A') } }

/** The static side of java.lang.Character, with Java's own tables (UnicodeTables.kt). */
object Character {
    const val UNASSIGNED: Byte = 0
    const val UPPERCASE_LETTER: Byte = 1
    const val LOWERCASE_LETTER: Byte = 2
    const val TITLECASE_LETTER: Byte = 3
    const val MODIFIER_LETTER: Byte = 4
    const val OTHER_LETTER: Byte = 5
    const val NON_SPACING_MARK: Byte = 6
    const val ENCLOSING_MARK: Byte = 7
    const val COMBINING_SPACING_MARK: Byte = 8
    const val DECIMAL_DIGIT_NUMBER: Byte = 9
    const val LETTER_NUMBER: Byte = 10
    const val OTHER_NUMBER: Byte = 11
    const val SPACE_SEPARATOR: Byte = 12
    const val LINE_SEPARATOR: Byte = 13
    const val PARAGRAPH_SEPARATOR: Byte = 14
    const val CONTROL: Byte = 15
    const val FORMAT: Byte = 16
    const val PRIVATE_USE: Byte = 18
    const val SURROGATE: Byte = 19
    const val DASH_PUNCTUATION: Byte = 20
    const val START_PUNCTUATION: Byte = 21
    const val END_PUNCTUATION: Byte = 22
    const val CONNECTOR_PUNCTUATION: Byte = 23
    const val OTHER_PUNCTUATION: Byte = 24
    const val MATH_SYMBOL: Byte = 25
    const val CURRENCY_SYMBOL: Byte = 26
    const val MODIFIER_SYMBOL: Byte = 27
    const val OTHER_SYMBOL: Byte = 28
    const val INITIAL_QUOTE_PUNCTUATION: Byte = 29
    const val FINAL_QUOTE_PUNCTUATION: Byte = 30

    const val MIN_RADIX = 2
    const val MAX_RADIX = 36
    const val MIN_CODE_POINT = 0
    const val MAX_CODE_POINT = 0x10FFFF
    const val MIN_SUPPLEMENTARY_CODE_POINT = 0x10000

    fun getType(codePoint: Int): Int = if (isValidCodePoint(codePoint)) categories[codePoint] else 0
    fun getType(ch: Char): Int = categories[ch.code]

    fun isValidCodePoint(codePoint: Int): Boolean = codePoint in 0..MAX_CODE_POINT
    fun isSupplementaryCodePoint(codePoint: Int): Boolean = codePoint in MIN_SUPPLEMENTARY_CODE_POINT..MAX_CODE_POINT
    fun charCount(codePoint: Int): Int = if (codePoint >= MIN_SUPPLEMENTARY_CODE_POINT) 2 else 1

    fun isLetter(codePoint: Int): Boolean = getType(codePoint) in 1..5
    fun isLetter(ch: Char): Boolean = isLetter(ch.code)
    fun isDigit(codePoint: Int): Boolean = getType(codePoint) == 9
    fun isDigit(ch: Char): Boolean = isDigit(ch.code)
    fun isLetterOrDigit(codePoint: Int): Boolean = getType(codePoint).let { it in 1..5 || it == 9 }
    fun isLetterOrDigit(ch: Char): Boolean = isLetterOrDigit(ch.code)
    fun isUpperCase(ch: Char): Boolean = ch.isUpperCase()
    fun isLowerCase(ch: Char): Boolean = ch.isLowerCase()
    fun toUpperCase(ch: Char): Char = ch.uppercaseChar()
    fun toLowerCase(ch: Char): Char = ch.lowercaseChar()
    fun isISOControl(codePoint: Int): Boolean = codePoint in 0..0x1F || codePoint in 0x7F..0x9F
    fun isISOControl(ch: Char): Boolean = isISOControl(ch.code)

    /** Java's white space: the separators that may break a line, and the controls that move along it. */
    fun isWhitespace(codePoint: Int): Boolean = when (codePoint) {
        in 0x09..0x0D, in 0x1C..0x1F -> true
        0xA0, 0x2007, 0x202F -> false
        else -> getType(codePoint) in 12..14
    }
    fun isWhitespace(ch: Char): Boolean = isWhitespace(ch.code)
    fun isSpaceChar(ch: Char): Boolean = getType(ch) in 12..14

    fun isSurrogate(ch: Char): Boolean = ch.isSurrogate()
    fun isHighSurrogate(ch: Char): Boolean = ch.isHighSurrogate()
    fun isLowSurrogate(ch: Char): Boolean = ch.isLowSurrogate()
    fun isSurrogatePair(high: Char, low: Char): Boolean = high.isHighSurrogate() && low.isLowSurrogate()
    fun toCodePoint(high: Char, low: Char): Int = ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000

    fun toChars(codePoint: Int): CharArray = when {
        codePoint in 0..0xFFFF -> charArrayOf(codePoint.toChar())
        isValidCodePoint(codePoint) -> charArrayOf(
            (0xD800 + ((codePoint - 0x10000) shr 10)).toChar(),
            (0xDC00 + ((codePoint - 0x10000) and 0x3FF)).toChar(),
        )
        else -> throw IllegalArgumentException("Not a valid Unicode code point: 0x${codePoint.toUInt().toString(16).uppercase()}")
    }

    fun codePointAt(seq: CharSequence, index: Int): Int {
        val first = seq[index]
        if (first.isHighSurrogate() && index + 1 < seq.length && seq[index + 1].isLowSurrogate()) return toCodePoint(first, seq[index + 1])
        return first.code
    }

    /** The digit's value, or -1. */
    fun digit(ch: Char, radix: Int): Int = if (radix in MIN_RADIX..MAX_RADIX) ch.digitToIntOrNull(radix) ?: -1 else -1
    fun digit(codePoint: Int, radix: Int): Int = if (codePoint in 0..0xFFFF) digit(codePoint.toChar(), radix) else -1
    fun forDigit(digit: Int, radix: Int): Char =
        if (radix in MIN_RADIX..MAX_RADIX && digit in 0 until radix) digit.digitToChar(radix).lowercaseChar() else '\u0000'

    /** In Java's order, which the table's numbers follow (tools/UnicodeTables.java prints it). */
    enum class UnicodeScript {
            COMMON, LATIN, GREEK, CYRILLIC, ARMENIAN, HEBREW, ARABIC, SYRIAC, THAANA, DEVANAGARI, BENGALI,
            GURMUKHI, GUJARATI, ORIYA, TAMIL, TELUGU, KANNADA, MALAYALAM, SINHALA, THAI, LAO, TIBETAN, MYANMAR,
            GEORGIAN, HANGUL, ETHIOPIC, CHEROKEE, CANADIAN_ABORIGINAL, OGHAM, RUNIC, KHMER, MONGOLIAN,
            HIRAGANA, KATAKANA, BOPOMOFO, HAN, YI, OLD_ITALIC, GOTHIC, DESERET, INHERITED, TAGALOG, HANUNOO,
            BUHID, TAGBANWA, LIMBU, TAI_LE, LINEAR_B, UGARITIC, SHAVIAN, OSMANYA, CYPRIOT, BRAILLE, BUGINESE,
            COPTIC, NEW_TAI_LUE, GLAGOLITIC, TIFINAGH, SYLOTI_NAGRI, OLD_PERSIAN, KHAROSHTHI, BALINESE,
            CUNEIFORM, PHOENICIAN, PHAGS_PA, NKO, SUNDANESE, BATAK, LEPCHA, OL_CHIKI, VAI, SAURASHTRA,
            KAYAH_LI, REJANG, LYCIAN, CARIAN, LYDIAN, CHAM, TAI_THAM, TAI_VIET, AVESTAN, EGYPTIAN_HIEROGLYPHS,
            SAMARITAN, MANDAIC, LISU, BAMUM, JAVANESE, MEETEI_MAYEK, IMPERIAL_ARAMAIC, OLD_SOUTH_ARABIAN,
            INSCRIPTIONAL_PARTHIAN, INSCRIPTIONAL_PAHLAVI, OLD_TURKIC, BRAHMI, KAITHI, MEROITIC_HIEROGLYPHS,
            MEROITIC_CURSIVE, SORA_SOMPENG, CHAKMA, SHARADA, TAKRI, MIAO, CAUCASIAN_ALBANIAN, BASSA_VAH,
            DUPLOYAN, ELBASAN, GRANTHA, PAHAWH_HMONG, KHOJKI, LINEAR_A, MAHAJANI, MANICHAEAN, MENDE_KIKAKUI,
            MODI, MRO, OLD_NORTH_ARABIAN, NABATAEAN, PALMYRENE, PAU_CIN_HAU, OLD_PERMIC, PSALTER_PAHLAVI,
            SIDDHAM, KHUDAWADI, TIRHUTA, WARANG_CITI, AHOM, ANATOLIAN_HIEROGLYPHS, HATRAN, MULTANI,
            OLD_HUNGARIAN, SIGNWRITING, ADLAM, BHAIKSUKI, MARCHEN, NEWA, OSAGE, TANGUT, MASARAM_GONDI, NUSHU,
            SOYOMBO, ZANABAZAR_SQUARE, HANIFI_ROHINGYA, OLD_SOGDIAN, SOGDIAN, DOGRA, GUNJALA_GONDI, MAKASAR,
            MEDEFAIDRIN, ELYMAIC, NANDINAGARI, NYIAKENG_PUACHUE_HMONG, WANCHO, YEZIDI, CHORASMIAN, DIVES_AKURU,
            KHITAN_SMALL_SCRIPT, VITHKUQI, OLD_UYGHUR, CYPRO_MINOAN, TANGSA, TOTO, KAWI, NAG_MUNDARI, UNKNOWN;

        companion object {
            private val all = entries.toTypedArray()

            fun of(codePoint: Int): UnicodeScript {
                require(isValidCodePoint(codePoint)) { "Not a valid Unicode code point: 0x${codePoint.toUInt().toString(16).uppercase()}" }
                return all[scripts[codePoint]]
            }
        }
    }

    /** The blocks the app and lyrics care about. [of] is null for a character in any other. */
    class UnicodeBlock private constructor(private val name: String, private val range: IntRange) {
        override fun toString(): String = name

        companion object {
            val BASIC_LATIN = UnicodeBlock("BASIC_LATIN", 0x0000..0x007F)
            val LATIN_1_SUPPLEMENT = UnicodeBlock("LATIN_1_SUPPLEMENT", 0x0080..0x00FF)
            val LATIN_EXTENDED_A = UnicodeBlock("LATIN_EXTENDED_A", 0x0100..0x017F)
            val LATIN_EXTENDED_B = UnicodeBlock("LATIN_EXTENDED_B", 0x0180..0x024F)
            val COMBINING_DIACRITICAL_MARKS = UnicodeBlock("COMBINING_DIACRITICAL_MARKS", 0x0300..0x036F)
            val GREEK = UnicodeBlock("GREEK", 0x0370..0x03FF)
            val CYRILLIC = UnicodeBlock("CYRILLIC", 0x0400..0x04FF)
            val HEBREW = UnicodeBlock("HEBREW", 0x0590..0x05FF)
            val ARABIC = UnicodeBlock("ARABIC", 0x0600..0x06FF)
            val DEVANAGARI = UnicodeBlock("DEVANAGARI", 0x0900..0x097F)
            val THAI = UnicodeBlock("THAI", 0x0E00..0x0E7F)
            val HANGUL_JAMO = UnicodeBlock("HANGUL_JAMO", 0x1100..0x11FF)
            val GENERAL_PUNCTUATION = UnicodeBlock("GENERAL_PUNCTUATION", 0x2000..0x206F)
            val CJK_RADICALS_SUPPLEMENT = UnicodeBlock("CJK_RADICALS_SUPPLEMENT", 0x2E80..0x2EFF)
            val CJK_SYMBOLS_AND_PUNCTUATION = UnicodeBlock("CJK_SYMBOLS_AND_PUNCTUATION", 0x3000..0x303F)
            val HIRAGANA = UnicodeBlock("HIRAGANA", 0x3040..0x309F)
            val KATAKANA = UnicodeBlock("KATAKANA", 0x30A0..0x30FF)
            val BOPOMOFO = UnicodeBlock("BOPOMOFO", 0x3100..0x312F)
            val HANGUL_COMPATIBILITY_JAMO = UnicodeBlock("HANGUL_COMPATIBILITY_JAMO", 0x3130..0x318F)
            val KATAKANA_PHONETIC_EXTENSIONS = UnicodeBlock("KATAKANA_PHONETIC_EXTENSIONS", 0x31F0..0x31FF)
            val CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A = UnicodeBlock("CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A", 0x3400..0x4DBF)
            val CJK_UNIFIED_IDEOGRAPHS = UnicodeBlock("CJK_UNIFIED_IDEOGRAPHS", 0x4E00..0x9FFF)
            val HANGUL_SYLLABLES = UnicodeBlock("HANGUL_SYLLABLES", 0xAC00..0xD7AF)
            val CJK_COMPATIBILITY_IDEOGRAPHS = UnicodeBlock("CJK_COMPATIBILITY_IDEOGRAPHS", 0xF900..0xFAFF)
            val HALFWIDTH_AND_FULLWIDTH_FORMS = UnicodeBlock("HALFWIDTH_AND_FULLWIDTH_FORMS", 0xFF00..0xFFEF)
            val CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B = UnicodeBlock("CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B", 0x20000..0x2A6DF)

            private val all = arrayOf(
                BASIC_LATIN, LATIN_1_SUPPLEMENT, LATIN_EXTENDED_A, LATIN_EXTENDED_B, COMBINING_DIACRITICAL_MARKS, GREEK,
                CYRILLIC, HEBREW, ARABIC, DEVANAGARI, THAI, HANGUL_JAMO, GENERAL_PUNCTUATION, CJK_RADICALS_SUPPLEMENT,
                CJK_SYMBOLS_AND_PUNCTUATION, HIRAGANA, KATAKANA, BOPOMOFO, HANGUL_COMPATIBILITY_JAMO,
                KATAKANA_PHONETIC_EXTENSIONS, CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A, CJK_UNIFIED_IDEOGRAPHS, HANGUL_SYLLABLES,
                CJK_COMPATIBILITY_IDEOGRAPHS, HALFWIDTH_AND_FULLWIDTH_FORMS, CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B,
            )

            fun of(c: Char): UnicodeBlock? = of(c.code)
            fun of(codePoint: Int): UnicodeBlock? {
                var low = 0
                var high = all.size - 1
                while (low <= high) {
                    val middle = (low + high) ushr 1
                    val block = all[middle]
                    if (codePoint < block.range.first) high = middle - 1 else if (codePoint > block.range.last) low = middle + 1 else return block
                }
                return null
            }
        }
    }
}
