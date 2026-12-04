package tf.tryptify.desktop.pages

import tf.monochrome.android.data.fonts.CapitalsOnly
import tf.monochrome.android.data.fonts.GoogleFonts
import java.io.File
import java.io.IOException

/**
 * Google Fonts as google-webfonts-helper answers, without the network: a
 * small catalogue, each family's details, and the app's own Inter for every
 * file (a family whose id starts "caps-" gets Inter without its small
 * letters, the shape of a capitals-only display font).
 */
internal class FontFixtures(
    /** Ids whose files do not come. */
    private val failing: Set<String> = emptySet(),
    /** Whether the catalogue can be had. */
    var online: Boolean = true,
) {
    val asked = ArrayList<String>()

    fun fetch(address: String, @Suppress("UNUSED_PARAMETER") limit: Int): ByteArray {
        synchronized(asked) { asked += address }
        if (!online) throw IOException("offline")
        return when {
            address == GoogleFonts.API -> CATALOG.toByteArray()
            address.startsWith(GoogleFonts.API + "/") -> {
                val id = address.removePrefix(GoogleFonts.API + "/").substringBefore('?')
                details(id).toByteArray()
            }
            address.startsWith("https://${GoogleFonts.FILE_HOST}/") -> {
                val id = address.substringAfter("/s/").substringBefore('/')
                if (id in failing) throw IOException("HTTP 503")
                if (id.startsWith("caps-")) capitals else inter
            }
            else -> throw IOException("not here: $address")
        }
    }

    private fun details(id: String): String {
        val family = FAMILIES.firstOrNull { it.first == id }?.second ?: throw IOException("HTTP 404")
        val variants = listOf("400", "700").joinToString(",") { w ->
            "{\"id\":\"${if (w == "400") "regular" else w}\",\"fontFamily\":\"'$family'\",\"fontStyle\":\"normal\"," +
                "\"fontWeight\":\"$w\",\"ttf\":\"https://${GoogleFonts.FILE_HOST}/s/$id/v1/$w.ttf\"}"
        }
        return "{\"id\":\"$id\",\"family\":\"$family\",\"subsets\":[\"latin\",\"latin-ext\"],\"variants\":[$variants]}"
    }

    companion object {
        val inter: ByteArray by lazy { File("../app/src/main/res/font/inter_regular.ttf").readBytes() }
        val capitals: ByteArray by lazy {
            CapitalsOnly.replaceTable(
                inter,
                "cmap",
                CapitalsOnly.writeCmap(CapitalsOnly.readCmap(inter)!!.filterKeys { !Character.isLowerCase(it) }),
            )!!
        }

        /** Id, name, category: in the catalogue's order of use. */
        val FAMILIES = listOf(
            Triple("roboto", "Roboto", "sans-serif"),
            Triple("open-sans", "Open Sans", "sans-serif"),
            Triple("montserrat", "Montserrat", "sans-serif"),
            Triple("playfair-display", "Playfair Display", "serif"),
            Triple("bebas-neue", "Bebas Neue", "display"),
            Triple("caps-display", "Caps Display", "display"),
            Triple("lobster", "Lobster", "display"),
            Triple("dancing-script", "Dancing Script", "handwriting"),
            Triple("fira-code", "Fira Code", "monospace"),
        )

        val CATALOG: String = FAMILIES.mapIndexed { i, (id, family, category) ->
            "{\"id\":\"$id\",\"family\":\"$family\",\"variants\":[\"regular\",\"700\",\"italic\"]," +
                "\"subsets\":[\"latin\",\"latin-ext\"],\"category\":\"$category\",\"popularity\":${i + 1}}"
        }.joinToString(",", "[", "]")
    }
}
