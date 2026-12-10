package tf.monochrome.android.data.fonts

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Google Fonts' own five kinds of type, and a sixth for anything new. */
enum class GoogleFontCategory(val apiName: String) {
    SANS_SERIF("sans-serif"),
    SERIF("serif"),
    DISPLAY("display"),
    HANDWRITING("handwriting"),
    MONOSPACE("monospace"),
    OTHER("");

    companion object {
        fun of(apiName: String?): GoogleFontCategory = entries.firstOrNull { it.apiName == apiName && it != OTHER } ?: OTHER
    }
}

/** A family of Google Fonts, as google-webfonts-helper lists it. */
data class GoogleFont(
    /** The helper's id: lowercase letters, digits and dashes ("noto-sans-jp"). */
    val id: String,
    /** The family's name ("Noto Sans JP"). */
    val family: String,
    val category: GoogleFontCategory,
    /** How many weights and slopes it comes in. */
    val styles: Int,
    /** Its character sets ("latin", "cyrillic"…): every one is asked for, so the files are whole. */
    val subsets: List<String>,
    /** Google's rank, 1 the most used. */
    val popularity: Int,
)

/** One weight or slope of a family, as a TrueType file on Google's font server. */
data class GoogleFontFile(val variant: String, val url: String)

/**
 * Reading google-webfonts-helper (gwfh.mranftl.com), the open index of Google
 * Fonts that hands out each family's files as plain TrueType, which the font
 * library takes as it takes a picked file.
 *
 * Two calls: the list of every family, and one family's files. The files are
 * Google's own (fonts.gstatic.com); nothing else is ever downloaded, whatever
 * the answer says. A family is asked for with every character set it has:
 * asked for Latin alone, the server answers with a file cut down to Latin
 * (Roboto: 229 characters instead of 927).
 *
 * Pure, so `GoogleFontsCatalogTest` holds it without a phone or a network.
 */
object GoogleFontsCatalog {
    const val API = "https://gwfh.mranftl.com/api/fonts"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** An id or a subset as the helper writes them; anything else never reaches a URL. */
    private val SAFE = Regex("[a-z0-9][a-z0-9-]{0,99}")

    fun isSafeName(text: String): Boolean = SAFE.matches(text)

    /**
     * [text] as JSON, or null when it is not: a page of HTML from a server
     * that is down for repairs, an empty body, an answer cut short. The
     * parser throws on those, and nothing above here catches what it throws,
     * so the app would have ended on a helper's bad day.
     */
    private fun parse(text: String): kotlinx.serialization.json.JsonElement? =
        runCatching { json.parseToJsonElement(text) }.getOrNull()

    /**
     * Every family, A to Z by name; an entry missing its id or name, or with
     * an odd id, is left out. Anything that is not the list reads as no fonts.
     */
    fun parseList(text: String): List<GoogleFont> {
        val root = parse(text) as? JsonArray ?: return emptyList()
        return root.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = o.string("id")?.takeIf(::isSafeName) ?: return@mapNotNull null
            val family = o.string("family")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            GoogleFont(
                id = id,
                family = family,
                category = GoogleFontCategory.of(o.string("category")),
                styles = (o["variants"] as? JsonArray)?.size ?: 0,
                subsets = (o["subsets"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull }
                    .filter(::isSafeName),
                popularity = (o["popularity"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull ?: Int.MAX_VALUE,
            )
        }.distinctBy { it.id }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.family })
    }

    /** Where one family's files are listed, with every character set it has. */
    fun detailsUrl(font: GoogleFont): String {
        require(isSafeName(font.id)) { "not a font id: ${font.id}" }
        val subsets = font.subsets.filter(::isSafeName)
        return if (subsets.isEmpty()) "$API/${font.id}" else "$API/${font.id}?subsets=${subsets.joinToString(",")}"
    }

    /**
     * A family's TrueType files, one per weight and slope; those not on
     * Google's font server are dropped. Anything that is not a family's
     * details reads as no files.
     */
    fun parseFiles(text: String): List<GoogleFontFile> {
        val root = parse(text) as? JsonObject ?: return emptyList()
        val variants = root["variants"] as? JsonArray ?: return emptyList()
        return variants.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val variant = o.string("id")?.takeIf(::isSafeName) ?: return@mapNotNull null
            val url = o.string("ttf")?.takeIf(::isFontFileUrl) ?: return@mapNotNull null
            GoogleFontFile(variant, url)
        }.distinctBy { it.variant }
    }

    /** Only Google's own font server, over https. */
    fun isFontFileUrl(url: String): Boolean {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        return uri.scheme == "https" && uri.host == "fonts.gstatic.com" && uri.port == -1 && uri.userInfo == null
    }

    /** Google's own stylesheet service, which cuts a font down to the letters asked for. */
    const val PREVIEW_CSS = "https://fonts.googleapis.com/css2"

    /**
     * The stylesheet for a row's preview: [font] cut down to the letters of
     * its own name, a few kilobytes where the whole family is hundreds. Asked
     * without a browser's user agent, Google answers with TrueType, which
     * Android draws as it is.
     */
    fun previewCssUrl(font: GoogleFont): String {
        val name = encode(font.family)
        return "$PREVIEW_CSS?family=$name&text=$name"
    }

    /**
     * Whether an answer of [status] to a preview's request will be the same
     * next time: Google has no such family cut that way (a 400, a 404). A
     * server asking for patience (408, 429) or in trouble (5xx) may answer
     * differently in a minute, and so may no answer at all.
     */
    fun isLastingRefusal(status: Int): Boolean = status in 400..499 && status != 408 && status != 429

    /** The preview file the stylesheet points at: the first url() on Google's font server. */
    fun parsePreviewCss(css: String): String? =
        Regex("""url\(\s*['"]?([^'")\s]+)['"]?\s*\)""").findAll(css)
            .map { it.groupValues[1] }
            .firstOrNull(::isFontFileUrl)

    private fun encode(text: String): String =
        java.net.URLEncoder.encode(text, Charsets.UTF_8.name()).replace("+", "%20")

    /** The name a downloaded file is kept under until the library has read it. */
    fun fileName(font: GoogleFont, file: GoogleFontFile): String = "${font.id}-${file.variant}.ttf"

    private fun JsonObject.string(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
}
