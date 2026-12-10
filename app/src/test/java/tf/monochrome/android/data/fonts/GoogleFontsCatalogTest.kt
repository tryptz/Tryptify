package tf.monochrome.android.data.fonts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * google-webfonts-helper's answers read into the Google Fonts browser: the
 * list, a family's files (Google's own server only), and the URL that asks
 * for every character set, so a file is never cut down to Latin.
 *
 * The JSON is trimmed from the service's real answers of 2026-12-04.
 */
class GoogleFontsCatalogTest {

    private val list = """
        [
          {"id":"roboto","family":"Roboto","variants":["100","regular","700","italic"],
           "subsets":["cyrillic","greek","latin","latin-ext","vietnamese"],"category":"sans-serif",
           "version":"v51","lastModified":"2026-02-19","popularity":1,"defSubset":"latin","defVariant":"regular"},
          {"id":"abel","family":"Abel","variants":["regular"],"subsets":["latin"],"category":"sans-serif","popularity":300},
          {"id":"noto-sans-jp","family":"Noto Sans JP","variants":["regular","700"],
           "subsets":["japanese","latin"],"category":"sans-serif","popularity":20},
          {"id":"caveat","family":"Caveat","variants":["regular"],"subsets":["latin"],"category":"handwriting"},
          {"id":"new-kind","family":"New Kind","variants":["regular"],"subsets":["latin"],"category":"something-new"},
          {"id":"../etc","family":"Sneaky","variants":["regular"],"subsets":["latin"],"category":"serif"},
          {"id":"nameless","variants":["regular"]},
          {"id":"roboto","family":"Roboto again","variants":["regular"],"category":"serif"}
        ]
    """.trimIndent()

    @Test
    fun `the list is every family A to Z with its kind, styles and subsets`() {
        val fonts = GoogleFontsCatalog.parseList(list)
        assertEquals(listOf("Abel", "Caveat", "New Kind", "Noto Sans JP", "Roboto"), fonts.map { it.family })
        val roboto = fonts.single { it.id == "roboto" }
        assertEquals(GoogleFontCategory.SANS_SERIF, roboto.category)
        assertEquals(4, roboto.styles)
        assertEquals(listOf("cyrillic", "greek", "latin", "latin-ext", "vietnamese"), roboto.subsets)
        assertEquals(1, roboto.popularity)
        assertEquals(GoogleFontCategory.HANDWRITING, fonts.single { it.id == "caveat" }.category)
        assertEquals(Int.MAX_VALUE, fonts.single { it.id == "caveat" }.popularity)
    }

    @Test
    fun `a kind Google adds later is Other, not an error`() {
        assertEquals(GoogleFontCategory.OTHER, GoogleFontsCatalog.parseList(list).single { it.id == "new-kind" }.category)
        assertEquals(GoogleFontCategory.OTHER, GoogleFontCategory.of(""))
        assertEquals(GoogleFontCategory.OTHER, GoogleFontCategory.of(null))
    }

    @Test
    fun `an entry with an odd id or no name is left out, and an id is listed once`() {
        val fonts = GoogleFontsCatalog.parseList(list)
        assertFalse(fonts.any { it.family == "Sneaky" })
        assertFalse(fonts.any { it.id == "nameless" })
        assertEquals(1, fonts.count { it.id == "roboto" })
    }

    @Test
    fun `anything but a list reads as no fonts`() {
        assertTrue(GoogleFontsCatalog.parseList("""{"error":"rate limited"}""").isEmpty())
        assertTrue(GoogleFontsCatalog.parseList("[]").isEmpty())
    }

    // What a server that is not itself answers with a 200: the parser throws
    // on each of these, and nothing above the catalog catches what it throws,
    // so each one ended the app when the browser was opened or a row tapped.
    private val notJson = listOf(
        "",
        "   \n",
        "<!DOCTYPE html>\n<html><head><title>Down for maintenance</title></head><body>Back soon</body></html>",
        "<html>",
        """[{"id":"roboto","family":"Roboto","variants":["regular"],""",
        """{"id":"roboto","variants":[{"id":"regular","ttf":"https://fonts.gstatic.com/s/roboto/v1/a.ttf"}""",
        "[}",
        "null",
        "502 Bad Gateway",
    )

    @Test
    fun `a list that is not JSON reads as no fonts, without a throw`() {
        for (text in notJson) assertTrue(text, GoogleFontsCatalog.parseList(text).isEmpty())
    }

    @Test
    fun `a family's details that are not JSON read as no files, without a throw`() {
        for (text in notJson) assertTrue(text, GoogleFontsCatalog.parseFiles(text).isEmpty())
        assertTrue(GoogleFontsCatalog.parseFiles("[]").isEmpty())
        assertTrue(GoogleFontsCatalog.parseFiles("""{"variants":"none"}""").isEmpty())
    }

    @Test
    fun `a family whose fields are the wrong shape is still listed`() {
        val fonts = GoogleFontsCatalog.parseList(
            """[
              {"id":"roboto","family":"Roboto","popularity":{"rank":1},"variants":"regular","subsets":{"a":1},"category":["serif"]},
              {"id":"lora","family":"Lora","popularity":[2],"subsets":["latin",{"x":1},"Not A Subset"]},
              {"id":"inter","family":"Inter","popularity":null},
              {"id":"oswald","family":"Oswald","popularity":"many"},
              {"id":{"x":1},"family":"Odd"},
              "roboto", 7, null
            ]""",
        )
        assertEquals(listOf("Inter", "Lora", "Oswald", "Roboto"), fonts.map { it.family })
        assertTrue(fonts.all { it.popularity == Int.MAX_VALUE })
        assertEquals(listOf("latin"), fonts.first { it.id == "lora" }.subsets)
        assertEquals(0, fonts.first { it.id == "roboto" }.styles)
    }

    @Test
    fun `only an answer that will not change gives up on a preview`() {
        // Google has no such family cut that way.
        assertTrue(GoogleFontsCatalog.isLastingRefusal(400))
        assertTrue(GoogleFontsCatalog.isLastingRefusal(404))
        assertTrue(GoogleFontsCatalog.isLastingRefusal(403))
        // Asked too fast, or too slow: ask again later.
        assertFalse(GoogleFontsCatalog.isLastingRefusal(429))
        assertFalse(GoogleFontsCatalog.isLastingRefusal(408))
        // The server's own trouble.
        assertFalse(GoogleFontsCatalog.isLastingRefusal(500))
        assertFalse(GoogleFontsCatalog.isLastingRefusal(503))
        assertFalse(GoogleFontsCatalog.isLastingRefusal(200))
    }

    @Test
    fun `a family is asked for with every character set it has`() {
        val roboto = GoogleFontsCatalog.parseList(list).single { it.id == "roboto" }
        assertEquals(
            "https://gwfh.mranftl.com/api/fonts/roboto?subsets=cyrillic,greek,latin,latin-ext,vietnamese",
            GoogleFontsCatalog.detailsUrl(roboto),
        )
        val bare = roboto.copy(subsets = emptyList())
        assertEquals("https://gwfh.mranftl.com/api/fonts/roboto", GoogleFontsCatalog.detailsUrl(bare))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an id that is not the helper's never reaches a URL`() {
        GoogleFontsCatalog.detailsUrl(GoogleFont("../x", "X", GoogleFontCategory.SERIF, 1, emptyList(), 1))
    }

    private val details = """
        {"id":"roboto","family":"Roboto","subsets":["latin"],"category":"sans-serif",
         "variants":[
          {"id":"100","fontFamily":"'Roboto'","fontStyle":"normal","fontWeight":"100",
           "woff2":"https://fonts.gstatic.com/s/roboto/v51/a.woff2",
           "ttf":"https://fonts.gstatic.com/s/roboto/v51/KFOMCnqEu92Fr1ME7kSn66aGLdTylUAMQXC89YmC2DPNWubEbFmUiA8.ttf"},
          {"id":"regular","fontStyle":"normal","fontWeight":"400",
           "ttf":"https://fonts.gstatic.com/s/roboto/v51/b.ttf"},
          {"id":"700","ttf":"http://fonts.gstatic.com/s/roboto/v51/c.ttf"},
          {"id":"700italic","ttf":"https://evil.example/roboto.ttf"},
          {"id":"900","woff2":"https://fonts.gstatic.com/s/roboto/v51/d.woff2"},
          {"id":"regular","ttf":"https://fonts.gstatic.com/s/roboto/v51/b2.ttf"}
         ]}
    """.trimIndent()

    @Test
    fun `a family's files are its TrueType files on Google's server, once a style`() {
        val files = GoogleFontsCatalog.parseFiles(details)
        assertEquals(listOf("100", "regular"), files.map { it.variant })
        assertEquals("https://fonts.gstatic.com/s/roboto/v51/b.ttf", files[1].url)
    }

    @Test
    fun `only https from fonts gstatic com is a font file`() {
        assertTrue(GoogleFontsCatalog.isFontFileUrl("https://fonts.gstatic.com/s/abel/v18/x.ttf"))
        assertFalse(GoogleFontsCatalog.isFontFileUrl("http://fonts.gstatic.com/s/abel/v18/x.ttf"))
        assertFalse(GoogleFontsCatalog.isFontFileUrl("https://fonts.gstatic.com.evil.example/x.ttf"))
        assertFalse(GoogleFontsCatalog.isFontFileUrl("https://user@fonts.gstatic.com/x.ttf"))
        assertFalse(GoogleFontsCatalog.isFontFileUrl("https://fonts.gstatic.com:8443/x.ttf"))
        assertFalse(GoogleFontsCatalog.isFontFileUrl("not a url"))
    }

    @Test
    fun `a downloaded file is named after the family and the style`() {
        val roboto = GoogleFontsCatalog.parseList(list).single { it.id == "roboto" }
        assertEquals("roboto-700italic.ttf", GoogleFontsCatalog.fileName(roboto, GoogleFontFile("700italic", "u")))
    }

    @Test
    fun `a row's preview asks for the family cut down to the letters of its name`() {
        val jp = GoogleFont("noto-sans-jp", "Noto Sans JP", GoogleFontCategory.SANS_SERIF, 9, listOf("japanese"), 20)
        assertEquals(
            "https://fonts.googleapis.com/css2?family=Noto%20Sans%20JP&text=Noto%20Sans%20JP",
            GoogleFontsCatalog.previewCssUrl(jp),
        )
        val odd = jp.copy(family = "M+ & Co")
        assertEquals(
            "https://fonts.googleapis.com/css2?family=M%2B%20%26%20Co&text=M%2B%20%26%20Co",
            GoogleFontsCatalog.previewCssUrl(odd),
        )
    }

    @Test
    fun `the preview file is the stylesheet's url on Google's font server`() {
        // Google's answer of 2026-12-04, as it comes without a browser's user agent.
        val css = """
            @font-face {
              font-family: 'Noto Sans JP';
              font-style: normal;
              font-weight: 400;
              src: url(https://fonts.gstatic.com/l/font?kit=-F6jfjtqLzI2JPCgQBnw7HFyzSD-AsregP8VFBEj75vA3JR19pDEANAJNtM&skey=72472b0eb8793570&v=v57) format('truetype');
            }
        """.trimIndent()
        assertEquals(
            "https://fonts.gstatic.com/l/font?kit=-F6jfjtqLzI2JPCgQBnw7HFyzSD-AsregP8VFBEj75vA3JR19pDEANAJNtM&skey=72472b0eb8793570&v=v57",
            GoogleFontsCatalog.parsePreviewCss(css),
        )
        assertEquals(
            "https://fonts.gstatic.com/x.ttf",
            GoogleFontsCatalog.parsePreviewCss("src: url('https://evil.example/x.ttf'); src: url(\"https://fonts.gstatic.com/x.ttf\")"),
        )
        assertEquals(null, GoogleFontsCatalog.parsePreviewCss("/* Font family not found */"))
    }
}
