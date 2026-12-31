package android.graphics

import java.io.File
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.Typeface as SkTypeface
import tf.tryptify.jvm.readBytes

/** Android's `Typeface`: the phone's own fonts, or a file. */
class Typeface internal constructor(internal val skia: SkTypeface, val weight: Int, val style: Int) {
    val isBold: Boolean get() = style and BOLD != 0
    val isItalic: Boolean get() = style and ITALIC != 0

    /** A font of a file. [build] gives null when it is not one this phone can read. */
    class Builder(private val path: String) {
        private var weight = -1
        private var italic = -1
        private var index = 0

        constructor(path: File) : this(path.path)

        fun setWeight(weight: Int): Builder = apply { this.weight = weight }
        fun setItalic(italic: Boolean): Builder = apply { this.italic = if (italic) 1 else 0 }
        fun setTtcIndex(ttcIndex: Int): Builder = apply { index = ttcIndex }

        fun build(): Typeface? {
            val skia = load(path, index) ?: return null
            val heavy = if (weight > 0) weight else skia.fontStyle.weight.value
            val slanted = if (italic >= 0) italic == 1 else skia.isItalic
            return Typeface(skia, heavy, (if (heavy >= 600) BOLD else 0) or (if (slanted) ITALIC else 0))
        }
    }

    companion object {
        const val NORMAL = 0
        const val BOLD = 1
        const val ITALIC = 2
        const val BOLD_ITALIC = 3

        // The only names Apple gives its own fonts to an app by.
        private val SANS = listOf(".AppleSystemUIFont", "Helvetica Neue", "Helvetica")
        private val SERIFS = listOf(".AppleSystemUIFontSerif", "Times New Roman")
        private val MONO = listOf(".AppleSystemUIFontMonospaced", "Menlo", "Courier")

        val DEFAULT: Typeface by lazy { system(SANS, 400, false) }
        val DEFAULT_BOLD: Typeface by lazy { system(SANS, 700, false) }
        val SANS_SERIF: Typeface get() = DEFAULT
        val SERIF: Typeface by lazy { system(SERIFS, 400, false) }
        val MONOSPACE: Typeface by lazy { system(MONO, 400, false) }

        fun defaultFromStyle(style: Int): Typeface = create(null as String?, style)

        fun create(familyName: String?, style: Int): Typeface {
            val names = when (familyName) {
                null, "", "sans-serif", "sans-serif-medium", "sans-serif-light", "sans-serif-condensed" -> SANS
                "serif" -> SERIFS
                "monospace" -> MONO
                else -> listOf(familyName) + SANS
            }
            return system(names, if (style and BOLD != 0) 700 else 400, style and ITALIC != 0)
        }

        fun create(family: Typeface?, style: Int): Typeface =
            create(family, if (style and BOLD != 0) 700 else 400, style and ITALIC != 0)

        fun create(family: Typeface?, weight: Int, italic: Boolean): Typeface {
            require(weight in 1..1000) { "weight must be in range [1,1000], but got $weight" }
            val from = family ?: DEFAULT
            if (from.weight == weight && from.isItalic == italic) return from
            return system(listOf(from.skia.familyName) + SANS, weight, italic)
        }

        /** Throws when the file is not a font, as Android's does. */
        fun createFromFile(path: String?): Typeface =
            Builder(path!!).build() ?: throw RuntimeException("Font asset not found or cannot be read: $path")

        fun createFromFile(file: File?): Typeface = createFromFile(file!!.path)

        private fun system(names: List<String>, weight: Int, italic: Boolean): Typeface {
            val wanted = FontStyle(
                org.jetbrains.skia.FontWeight(weight),
                FontWidth.NORMAL,
                if (italic) FontSlant.ITALIC else FontSlant.UPRIGHT,
            )
            val skia = names.firstNotNullOfOrNull { FontMgr.default.matchFamilyStyle(it, wanted) }
                ?: FontMgr.default.legacyMakeTypeface("", wanted)
                ?: SkTypeface.makeEmpty()
            return Typeface(skia, weight, (if (weight >= 600) BOLD else 0) or (if (italic) ITALIC else 0))
        }

        /** From the file's bytes: CoreText reads a file only if its name ends as a font's does. */
        internal fun load(path: String, index: Int): SkTypeface? {
            val file = File(path)
            if (!file.isFile) return null
            val data = Data.makeFromBytes(file.readBytes())
            return try {
                FontMgr.default.makeFromData(data, index)
            } finally {
                data.close()
            }
        }
    }
}
