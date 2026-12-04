package tf.monochrome.android.data.fonts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * The Google Fonts catalogue and downloads, against answers shaped like
 * google-webfonts-helper's (gwfh.mranftl.com) and with no network: every
 * request goes to a stand-in that answers from here.
 */
class GoogleFontsTest {

    private val inter = File("../app/src/main/res/font/inter_regular.ttf").readBytes()
    private val capitals = CapitalsOnly.replaceTable(
        inter,
        "cmap",
        CapitalsOnly.writeCmap(CapitalsOnly.readCmap(inter)!!.filterKeys { !Character.isLowerCase(it) }),
    )!!

    private val catalog = """
        [
          {"id":"roboto","family":"Roboto","variants":["100","300","regular","italic","700","700italic"],
           "subsets":["cyrillic","latin","latin-ext"],"category":"sans-serif","version":"v47",
           "lastModified":"2025-01-01","popularity":1,"defSubset":"latin","defVariant":"regular"},
          {"id":"bebas-neue","family":"Bebas Neue","variants":["regular"],"subsets":["latin","latin-ext"],
           "category":"display","popularity":40},
          {"id":"noto-sans-roboto-like","family":"Noto Robo Sans","variants":["regular"],"subsets":["latin"],
           "category":"sans-serif","popularity":5},
          {"id":"italics-only","family":"Italics Only","variants":["italic"],"subsets":["latin"],"category":"serif"},
          {"id":"../../etc","family":"Escape","variants":["regular"],"subsets":["latin"],"category":"serif"},
          {"id":"no-name","family":"","variants":["regular"],"subsets":["latin"],"category":"serif"}
        ]
    """.trimIndent()

    /** A family's details as the helper answers them: each style with its files, [ttf] the TTF's address or none. */
    private fun details(id: String, family: String, vararg styles: Triple<String, String, String?>): String {
        val variants = styles.joinToString(",") { (weight, style, ttf) ->
            val files = buildList {
                add("\"woff2\":\"https://fonts.gstatic.com/s/x.woff2\"")
                if (ttf != null) add("\"ttf\":\"$ttf\"")
            }
            "{\"id\":\"$weight\",\"fontFamily\":\"'$family'\",\"fontStyle\":\"$style\",\"fontWeight\":\"$weight\"," +
                files.joinToString(",") + "}"
        }
        return "{\"id\":\"$id\",\"family\":\"$family\",\"subsets\":[\"latin\"],\"category\":\"display\"," +
            "\"version\":\"v1\",\"variants\":[$variants]}"
    }

    @Test
    fun `the catalogue keeps the families it can use`() {
        val fonts = GoogleFonts.parseCatalog(catalog)
        assertEquals(listOf("roboto", "bebas-neue", "noto-sans-roboto-like"), fonts.map { it.id })
        val roboto = fonts.first()
        assertEquals(listOf(100, 300, 400, 700), roboto.weights)
        assertEquals(1, roboto.popularity)
        assertEquals("sans-serif", roboto.category)
    }

    @Test
    fun `a variant's weight`() {
        assertEquals(400, GoogleFonts.weightOf("regular"))
        assertEquals(700, GoogleFonts.weightOf("700"))
        assertNull(GoogleFonts.weightOf("italic"))
        assertNull(GoogleFonts.weightOf("700italic"))
        assertNull(GoogleFonts.weightOf("950"))
        assertNull(GoogleFonts.weightOf("150"))
    }

    @Test
    fun `search puts names that start with the words first, then the most used`() {
        val fonts = GoogleFonts.parseCatalog(catalog)
        assertEquals(listOf("Roboto", "Noto Robo Sans"), GoogleFonts.search(fonts, "robo", null).map { it.family })
        assertEquals(listOf("Bebas Neue"), GoogleFonts.search(fonts, "", "display").map { it.family })
        assertEquals(listOf("Roboto", "Noto Robo Sans", "Bebas Neue"), GoogleFonts.search(fonts, "  ", null).map { it.family })
        assertTrue(GoogleFonts.search(fonts, "zzz", null).isEmpty())
    }

    @Test
    fun `a download asks for Latin and Latin Extended`() {
        val roboto = GoogleFonts.parseCatalog(catalog).first()
        assertEquals(listOf("latin", "latin-ext"), GoogleFonts.subsetsOf(roboto))
        assertEquals("https://gwfh.mranftl.com/api/fonts/roboto?subsets=latin,latin-ext", GoogleFonts.detailsAddress(roboto))
        assertEquals(listOf("cyrillic"), GoogleFonts.subsetsOf(GoogleFont("a", "A", subsets = listOf("cyrillic"))))
        assertEquals(listOf("latin"), GoogleFonts.subsetsOf(GoogleFont("a", "A")))
    }

    @Test
    fun `font files come from Google's font host only`() {
        assertTrue(GoogleFonts.isFontFile("https://fonts.gstatic.com/s/roboto/v47/x.ttf"))
        assertTrue(GoogleFonts.isFontFile("https://fonts.gstatic.com:443/s/x.ttf"))
        assertFalse(GoogleFonts.isFontFile("http://fonts.gstatic.com/s/x.ttf"))
        assertFalse(GoogleFonts.isFontFile("https://fonts.gstatic.com.example.com/s/x.ttf"))
        assertFalse(GoogleFonts.isFontFile("https://user@fonts.gstatic.com/s/x.ttf"))
        assertFalse(GoogleFonts.isFontFile("https://fonts.gstatic.com:8443/s/x.ttf"))
        assertFalse(GoogleFonts.isFontFile("https://192.168.1.1/s/x.ttf"))
        assertFalse(GoogleFonts.isFontFile("file:///etc/passwd"))
        assertFalse(GoogleFonts.isFontFile("not an address"))
    }

    @Test
    fun `a family's files are its upright styles`() {
        val d = GoogleFonts.parseDetails(
            details(
                "x", "X",
                Triple("400", "normal", "https://fonts.gstatic.com/s/x/400.ttf"),
                Triple("400", "italic", "https://fonts.gstatic.com/s/x/400i.ttf"),
                Triple("700", "normal", "https://evil.example.com/700.ttf"),
                Triple("900", "normal", null),
                Triple("300", "normal", "https://fonts.gstatic.com/s/x/300.ttf"),
            ),
        )
        assertEquals(mapOf(400 to "https://fonts.gstatic.com/s/x/400.ttf", 300 to "https://fonts.gstatic.com/s/x/300.ttf"), GoogleFonts.filesOf(d))
    }

    @Test
    fun `a download keeps each weight, and reads back`() = withRoot { root ->
        val font = GoogleFont("roboto", "Roboto", listOf("regular", "700"), listOf("latin"), "sans-serif", 1)
        val asked = ArrayList<String>()
        val got = GoogleFonts.download(font, root) { address, _ ->
            asked += address
            when (address) {
                GoogleFonts.detailsAddress(font) -> details(
                    "roboto", "Roboto",
                    Triple("400", "normal", "https://fonts.gstatic.com/s/r/400.ttf"),
                    Triple("700", "normal", "https://fonts.gstatic.com/s/r/700.ttf"),
                ).toByteArray()
                else -> inter
            }
        }
        assertEquals(3, asked.size)
        assertEquals("Roboto", got.family)
        assertEquals(setOf(400, 700), got.files.keys)
        assertFalse(got.capitalsOnly)
        assertEquals(File(root, "roboto/400.ttf").canonicalFile, got.files.getValue(400).canonicalFile)
        assertTrue(inter.contentEquals(got.files.getValue(700).readBytes()))
        assertEquals(listOf(got), GoogleFonts.downloaded(root))
        assertEquals(listOf("roboto"), root.list()!!.toList())
        GoogleFonts.delete(root, "roboto")
        assertTrue(GoogleFonts.downloaded(root).isEmpty())
    }

    @Test
    fun `a capitals-only family is saved with small letters as its capitals`() = withRoot { root ->
        val font = GoogleFont("caps", "Caps", listOf("regular"), listOf("latin"), "display")
        val got = GoogleFonts.download(font, root) { address, _ ->
            if (address.startsWith(GoogleFonts.API)) {
                details("caps", "Caps", Triple("400", "normal", "https://fonts.gstatic.com/s/c/400.ttf")).toByteArray()
            } else {
                capitals
            }
        }
        assertTrue(got.capitalsOnly)
        val map = CapitalsOnly.readCmap(got.files.getValue(400).readBytes())!!
        assertEquals(map['A'.code], map['a'.code])
        assertTrue(GoogleFonts.downloaded(root).single().capitalsOnly)
    }

    @Test
    fun `a download that fails leaves nothing behind`() = withRoot { root ->
        val font = GoogleFont("roboto", "Roboto", listOf("regular", "700"), listOf("latin"))
        val detailsJson = details(
            "roboto", "Roboto",
            Triple("400", "normal", "https://fonts.gstatic.com/s/r/400.ttf"),
            Triple("700", "normal", "https://fonts.gstatic.com/s/r/700.ttf"),
        ).toByteArray()
        // The second file does not come.
        expectFailure {
            GoogleFonts.download(font, root) { address, _ ->
                when {
                    address.startsWith(GoogleFonts.API) -> detailsJson
                    address.endsWith("700.ttf") -> throw IOException("HTTP 503")
                    else -> inter
                }
            }
        }
        assertTrue(root.list().orEmpty().joinToString(), root.list().orEmpty().isEmpty())
        // A page in a font's place.
        expectFailure {
            GoogleFonts.download(font, root) { address, _ -> if (address.startsWith(GoogleFonts.API)) detailsJson else "<html>".toByteArray() }
        }
        assertTrue(root.list().orEmpty().isEmpty())
        // No file the catalogue may be fetched from.
        expectFailure {
            GoogleFonts.download(font, root) { _, _ ->
                details("roboto", "Roboto", Triple("400", "normal", "https://evil.example.com/x.ttf")).toByteArray()
            }
        }
        assertTrue(root.list().orEmpty().isEmpty())
    }

    @Test
    fun `a family downloaded before is replaced whole`() = withRoot { root ->
        val font = GoogleFont("roboto", "Roboto", listOf("regular"), listOf("latin"))
        File(root, "roboto").mkdirs()
        File(root, "roboto/900.ttf").writeBytes(inter)
        GoogleFonts.download(font, root) { address, _ ->
            if (address.startsWith(GoogleFonts.API)) {
                details("roboto", "Roboto", Triple("400", "normal", "https://fonts.gstatic.com/s/r/400.ttf")).toByteArray()
            } else {
                inter
            }
        }
        assertEquals(setOf(400), GoogleFonts.downloaded(root).single().files.keys)
    }

    @Test
    fun `only a folder a download made is read, and only its own name is deleted`() = withRoot { root ->
        val dir = File(root, "roboto").apply { mkdirs() }
        File(dir, "400.ttf").writeBytes(inter)
        // No note of what it is: not one of these.
        assertNull(GoogleFonts.read(dir))
        // A note that names another folder.
        File(dir, "font.json").writeText("""{"id":"other","family":"Other"}""")
        assertNull(GoogleFonts.read(dir))
        File(dir, "font.json").writeText("""{"id":"roboto","family":"Roboto","category":"sans-serif"}""")
        assertNotNull(GoogleFonts.read(dir))
        // An id that is not one cannot reach outside the folder.
        val outside = File(root.parentFile, "${root.name}-keep").apply { mkdirs() }
        try {
            GoogleFonts.delete(root, "../${outside.name}")
            assertTrue(outside.exists())
        } finally {
            outside.deleteRecursively()
        }
        try {
            GoogleFonts.download(GoogleFont("../x", "X", listOf("regular")), root) { _, _ -> throw AssertionError("fetched") }
            fail("a bad id was downloaded")
        } catch (_: IllegalArgumentException) {
        }
    }

    private fun expectFailure(block: () -> Unit) {
        try {
            block()
            fail("it did not fail")
        } catch (_: IOException) {
        }
    }

    private fun withRoot(block: (File) -> Unit) {
        val root = Files.createTempDirectory("google-fonts").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
