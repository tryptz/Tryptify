package android.graphics.fonts

import android.graphics.Typeface
import java.io.File
import java.io.IOException

/** Android's `Font`: one font of a file, kept only to ask whether the phone can read it. */
class Font private constructor(val file: File?, internal val skia: org.jetbrains.skia.Typeface) {
    class Builder(private val file: File) {
        private var index = 0
        fun setTtcIndex(ttcIndex: Int): Builder = apply { index = ttcIndex }

        /** Throws an [IOException] when the file is not a font this phone can read. */
        fun build(): Font {
            val skia = Typeface.load(file.path, index) ?: throw IOException("Failed to read font contents")
            return Font(file, skia)
        }
    }
}
