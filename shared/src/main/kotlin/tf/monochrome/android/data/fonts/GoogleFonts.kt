package tf.monochrome.android.data.fonts

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Google Fonts, through google-webfonts-helper (gwfh.mranftl.com): the
 * catalogue of every family, and a family's files. The helper answers with
 * plain JSON and links to each style's TTF on Google's own font host, which
 * is all this needs: no key, no sign-in, nothing about the listener sent.
 *
 * Shared, so the phone's Fonts page and the Windows window can both use it;
 * each keeps the files where its own fonts live.
 */
@Serializable
data class GoogleFont(
    val id: String,
    val family: String,
    val variants: List<String> = emptyList(),
    val subsets: List<String> = emptyList(),
    val category: String = "",
    /** 1 is the most used family. */
    val popularity: Int = Int.MAX_VALUE,
) {
    /** The upright weights it comes in: "regular" is 400, "700" is 700; italics are left out. */
    val weights: List<Int> get() = variants.mapNotNull(GoogleFonts::weightOf).distinct().sorted()
}

/** One style of a family, with its TTF's address. */
@Serializable
data class GoogleFontStyle(
    val id: String,
    val fontStyle: String = "normal",
    val fontWeight: String = "400",
    val ttf: String? = null,
)

@Serializable
data class GoogleFontDetails(
    val id: String,
    val family: String,
    val variants: List<GoogleFontStyle> = emptyList(),
)

/** A family on this device: its files by weight, and whether its small letters are drawn as capitals. */
data class DownloadedFont(
    val id: String,
    val family: String,
    val category: String,
    val files: Map<Int, File>,
    val capitalsOnly: Boolean,
)

object GoogleFonts {
    const val API = "https://gwfh.mranftl.com/api/fonts"

    /** The only host a font file is fetched from, whatever the catalogue says. */
    const val FILE_HOST = "fonts.gstatic.com"

    /** The catalogue is about half a megabyte; a font file is rarely over two. */
    const val MAX_CATALOG_BYTES = 8 * 1024 * 1024
    const val MAX_FILE_BYTES = 16 * 1024 * 1024

    /** The catalogue's categories, in the order a page lists them. */
    val CATEGORIES = listOf("sans-serif", "serif", "display", "handwriting", "monospace")

    private val ID = Regex("[a-z0-9][a-z0-9-]{0,79}")
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private const val INFO = "font.json"

    @Serializable
    private data class Info(val id: String, val family: String, val category: String = "", val capitalsOnly: Boolean = false)

    fun weightOf(variant: String): Int? = when {
        variant == "regular" -> 400
        variant.length == 3 && variant.all(Char::isDigit) -> variant.toInt().takeIf { it in 100..900 && it % 100 == 0 }
        else -> null
    }

    /** The catalogue's JSON as families: any entry without a usable id or name is left out. */
    fun parseCatalog(text: String): List<GoogleFont> =
        json.decodeFromString(ListSerializer(GoogleFont.serializer()), text)
            .filter { it.id.matches(ID) && it.family.isNotBlank() && it.weights.isNotEmpty() }

    fun parseDetails(text: String): GoogleFontDetails = json.decodeFromString(GoogleFontDetails.serializer(), text)

    /** The scripts a download asks for: Latin and Latin Extended where the family has them (Turkish needs the second). */
    fun subsetsOf(font: GoogleFont): List<String> =
        listOf("latin", "latin-ext").filter { it in font.subsets }.ifEmpty { font.subsets.take(1) }.ifEmpty { listOf("latin") }

    fun detailsAddress(font: GoogleFont): String = "$API/${font.id}?subsets=${subsetsOf(font).joinToString(",")}"

    /**
     * [fonts] matching [query] (in the family's name) and [category] (null:
     * all): names that start with the query first, then the most used.
     */
    fun search(fonts: List<GoogleFont>, query: String, category: String?): List<GoogleFont> {
        val q = query.trim()
        return fonts
            .filter { category == null || it.category == category }
            .filter { q.isEmpty() || it.family.contains(q, ignoreCase = true) }
            .sortedWith(compareBy({ q.isNotEmpty() && !it.family.startsWith(q, ignoreCase = true) }, { it.popularity }, { it.family }))
    }

    /** Whether [address] is a font file on Google's font host, over https. */
    fun isFontFile(address: String): Boolean = runCatching {
        val uri = URI(address)
        uri.scheme == "https" && uri.host == FILE_HOST && uri.userInfo == null && (uri.port == -1 || uri.port == 443)
    }.getOrDefault(false)

    /** The upright styles to fetch, one per weight, each a TTF on Google's host. */
    fun filesOf(details: GoogleFontDetails): Map<Int, String> =
        details.variants
            .filter { it.fontStyle == "normal" }
            .mapNotNull { style ->
                val weight = style.fontWeight.toIntOrNull()?.takeIf { it in 100..900 } ?: return@mapNotNull null
                val ttf = style.ttf?.takeIf(::isFontFile) ?: return@mapNotNull null
                weight to ttf
            }
            .toMap()

    /** Fetches the catalogue. Throws [IOException] when it cannot be had. */
    fun catalog(fetch: (String, Int) -> ByteArray = ::httpGet): List<GoogleFont> =
        parseCatalog(fetch(API, MAX_CATALOG_BYTES).decodeToString())

    /**
     * Fetches [font]'s upright styles into [root]/<id>/ as `<weight>.ttf`.
     * A family with no small letters has them drawn as its capitals
     * ([CapitalsOnly]). The files go to a folder of their own first and
     * take the family's place only when every one has arrived, so a
     * download that fails half way leaves nothing behind.
     */
    fun download(font: GoogleFont, root: File, fetch: (String, Int) -> ByteArray = ::httpGet): DownloadedFont {
        require(font.id.matches(ID)) { "not a family id: ${font.id}" }
        val details = parseDetails(fetch(detailsAddress(font), MAX_CATALOG_BYTES).decodeToString())
        val files = filesOf(details)
        if (files.isEmpty()) throw IOException("${font.family} has no files to download")
        root.mkdirs()
        val part = File(root, ".${font.id}.part").apply { deleteRecursively(); mkdirs() }
        try {
            var capitalsOnly = false
            for ((weight, address) in files) {
                val bytes = fetch(address, MAX_FILE_BYTES)
                if (CapitalsOnly.readCmap(bytes) == null) throw IOException("${font.family} $weight is not a font")
                val drawn = CapitalsOnly.withLowercaseAsCapitals(bytes)
                if (drawn != null) capitalsOnly = true
                File(part, "$weight.ttf").writeBytes(drawn ?: bytes)
            }
            File(part, INFO).writeText(
                json.encodeToString(Info.serializer(), Info(font.id, font.family, font.category, capitalsOnly)),
            )
            val target = File(root, font.id)
            target.deleteRecursively()
            if (!part.renameTo(target)) throw IOException("could not keep ${font.family}")
            return read(target) ?: throw IOException("could not read ${font.family} back")
        } finally {
            part.deleteRecursively()
        }
    }

    /** The families downloaded under [root], by name. */
    fun downloaded(root: File): List<DownloadedFont> =
        root.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.mapNotNull(::read).sortedBy { it.family.lowercase() }

    /** The family in [dir], or null when it is not one this downloaded. */
    fun read(dir: File): DownloadedFont? = runCatching {
        val info = json.decodeFromString(Info.serializer(), File(dir, INFO).readText())
        if (info.id != dir.name || !info.id.matches(ID)) return null
        val files = dir.listFiles().orEmpty()
            .mapNotNull { f -> f.name.removeSuffix(".ttf").toIntOrNull()?.takeIf { f.name.endsWith(".ttf") && it in 100..900 }?.let { it to f } }
            .toMap()
        if (files.isEmpty()) return null
        DownloadedFont(info.id, info.family, info.category, files, info.capitalsOnly)
    }.getOrNull()

    fun delete(root: File, id: String) {
        if (id.matches(ID)) File(root, id).deleteRecursively()
    }

    /** A GET over https, at most [limit] bytes; anything but 200 is an [IOException]. */
    fun httpGet(address: String, limit: Int): ByteArray {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "Tryptify")
            val code = connection.responseCode
            if (code != 200) throw IOException("HTTP $code")
            if (connection.contentLengthLong > limit) throw IOException("too large")
            connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > limit) throw IOException("too large")
                }
                return out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }
}
