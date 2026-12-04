package tf.monochrome.android.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import java.io.File

/**
 * The lyric font: the file at [path], or null when it is missing or
 * unreadable. The phone's (`AppFontFamily.kt`) also reads a variable font's
 * axes; here the file is taken as the one face it opens as.
 */
fun loadImportedFontFamily(path: String): FontFamily? = runCatching {
    File(path).takeIf { it.isFile }?.let { FontFamily(Font(it)) }
}.getOrNull()
