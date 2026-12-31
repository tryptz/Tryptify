package tf.tryptify.res

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Locale
import kotlin.concurrent.Volatile
import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages
import tf.tryptify.jvm.format

/** Android's Resources.NotFoundException, for a layer that cannot name that class. */
open class ResourceNotFoundException(message: String) : RuntimeException(message)

/**
 * The app's resources by R's numbers: what Android's Resources and
 * AssetManager stand on. Any thread may ask. A language's words are read once
 * and kept, so a lookup is two steps into a list.
 */
object Res {
    /** The words of each language, read the first time it is shown. */
    private val tables = Language.entries.map { language ->
        lazy {
            val name = "strings/${language.code}.bin"
            StringTable.parse(Bundle.bytes(name).decodeToString(), ResourceTable.FINGERPRINT, name)
        }
    }

    private class Shown(val asked: String?, choice: LanguageChoice) {
        val language = choice.language
        val locale: Locale = Locale.forLanguageTag(choice.tag)
    }

    private fun phoneTags(): List<String> = NSLocale.preferredLanguages.map { it.toString() }

    // iOS restarts an app when the phone's language changes, so once is enough.
    private val phone by lazy { Shown(null, chooseLanguage(phoneTags())) }

    /** Compose state: every text drawn through [string] is drawn again when it changes. */
    private var chosen: Shown? by mutableStateOf(null)

    private val shown: Shown get() = chosen ?: phone

    /**
     * The language the listener picked in the app, as a tag (`de`, `zh-CN`),
     * or null for the phone's. Setting it also moves [Locale.getDefault], as
     * Android does, so numbers are written that language's way.
     */
    var languageTag: String?
        get() = chosen?.asked
        set(value) {
            val tag = value?.takeIf { it.isNotBlank() }
            if (tag == chosen?.asked) return
            // The phone's own list follows the picked one, as on Android: a
            // tag the app has no words for falls to the next, not to English.
            val next = tag?.let { Shown(it, chooseLanguage(listOf(it) + phoneTags())) }
            Locale.setDefault((next ?: phone).locale)
            chosen = next
        }

    /** The locale the app shows: the language picked, or the phone's that it has. */
    val locale: Locale get() = shown.locale

    // --- Strings

    /** The words as they are, with no formatting: a `%` in them stays. */
    fun string(id: Int): String {
        val index = if (id ushr 16 == ResourceTable.STRING ushr 16) {
            (id and 0xFFFF).takeIf { it < ResourceTable.STRINGS }
        } else {
            ResourceTable.androidStrings.indexOf(id).takeIf { it >= 0 }?.plus(ResourceTable.STRINGS)
        }
        return index?.let { words().string(it) } ?: throw notFound("String", id)
    }

    fun string(id: Int, vararg args: Any?): String = shown.let { format(it.locale, string(id), args) }

    fun quantityString(id: Int, quantity: Int): String {
        val now = shown
        val index = index(ResourceTable.PLURALS, id)
        return index?.let { tables[now.language.ordinal].value.plural(it, now.language.quantity(quantity)) }
            ?: throw notFound("Plural", id)
    }

    fun quantityString(id: Int, quantity: Int, vararg args: Any?): String =
        shown.let { format(it.locale, quantityString(id, quantity), args) }

    private fun words(): StringTable = tables[shown.language.ordinal].value

    private fun format(locale: Locale, text: String, args: Array<out Any?>): String =
        String.format(locale, text, *args)

    // --- Assets

    /** Opens a file of the assets folder. A missing one throws [FileNotFoundException]. */
    fun openAsset(path: String): InputStream = AssetStream(Bundle.data("assets/$path"))

    fun listAssets(path: String): Array<String> =
        if (path.split('/').any { it == ".." }) emptyArray() else Bundle.list("assets/$path")

    /** Where an asset is on the phone, for a player or C++ that opens files by path. */
    fun assetPath(path: String): String = Bundle.path("assets/$path")

    // --- Drawables, colours, fonts

    /** The name in R, without the file's ending. */
    fun drawableName(id: Int): String = drawableFile(id).substringBefore('.')

    /** The file as it is in res: a vector's XML (its colours written out), or a PNG or WebP. */
    fun drawableBytes(id: Int): ByteArray = Bundle.bytes("drawable/${drawableFile(id)}")

    /** Whether [drawableBytes] is XML, a vector or a shape, and not a picture. */
    fun isDrawableXml(id: Int): Boolean = drawableFile(id).endsWith(".xml")

    fun color(id: Int): Int =
        index(ResourceTable.COLOR, id)?.let { ResourceTable.colors.getOrNull(it) }
            ?: ResourceTable.androidColors[id]
            ?: throw notFound("Color", id)

    fun fontBytes(id: Int): ByteArray = Bundle.bytes("font/${fontFile(id)}")

    internal fun fontFile(id: Int): String =
        index(ResourceTable.FONT, id)?.let { ResourceTable.fonts.getOrNull(it) } ?: throw notFound("Font", id)

    private fun drawableFile(id: Int): String =
        index(ResourceTable.DRAWABLE, id)?.let { ResourceTable.drawables.getOrNull(it) } ?: throw notFound("Drawable", id)

    // Replaced whole, never changed: two threads at once cost one decode, no lock.
    @Volatile private var decoded: Map<Int, Any> = emptyMap()

    private inline fun <T : Any> kept(id: Int, make: () -> T): T {
        @Suppress("UNCHECKED_CAST")
        (decoded[id] as T?)?.let { return it }
        return make().also { decoded = decoded + (id to it) }
    }

    /** A vector drawable. Any other kind throws [IllegalArgumentException], as Compose on Android. */
    fun vector(id: Int): ImageVector {
        require(isDrawableXml(id)) { "${drawableFile(id)} is a picture, not a vector" }
        return kept(id) { parseVector(drawableBytes(id).decodeToString()) }
    }

    /** A PNG or WebP drawable, decoded once and kept: the app has three small ones. */
    fun bitmap(id: Int): ImageBitmap {
        require(!isDrawableXml(id)) { "${drawableFile(id)} is not a picture" }
        return kept(id) { drawableBytes(id).decodeToImageBitmap() }
    }

    private fun index(first: Int, id: Int): Int? = if (id ushr 16 == first ushr 16) id and 0xFFFF else null

    private fun notFound(kind: String, id: Int) = ResourceNotFoundException("$kind resource ID #0x${id.toUInt().toString(16)}")
}
