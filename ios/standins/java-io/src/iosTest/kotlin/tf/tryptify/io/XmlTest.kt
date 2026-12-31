package tf.tryptify.io

import java.io.ByteArrayInputStream
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXException

class XmlTest {
    private fun parse(xml: String, set: DocumentBuilderFactory.() -> Unit = {}) =
        DocumentBuilderFactory.newInstance().apply(set).newDocumentBuilder().parse(InputSource(StringReader(xml)))

    @Test
    fun lyricsAsTheyAreSent() {
        val doc = parse(
            """<?xml version="1.0" encoding="UTF-8"?><tt xmlns:ttm="u"><body><p begin="1.5"><span begin="1.5">Hey</span> """ +
                """<span ttm:role="x-bg">&amp; you</span><![CDATA[<x>]]></p></body></tt>""",
        )
        assertEquals("tt", doc.documentElement!!.tagName)
        val p = doc.getElementsByTagName("p").item(0) as Element
        assertEquals("1.5", p.getAttribute("begin"))
        assertEquals("", p.getAttribute("end"))
        assertEquals("Hey & you<x>", p.textContent)
        val kinds = (0 until p.childNodes.length).map { p.childNodes.item(it).nodeType }
        assertEquals(listOf(Node.ELEMENT_NODE, Node.TEXT_NODE, Node.ELEMENT_NODE, Node.CDATA_SECTION_NODE), kinds)
        assertEquals("x-bg", (p.childNodes.item(2) as Element).getAttribute("ttm:role"))
    }

    @Test
    fun whatIsNotXmlIsRefused() {
        for (bad in listOf("", "text", "<a>", "<a></b>", "<a b=c/>", "<a>&none;</a>", "<a/><b/>", "<a b='1' b='2'/>", "</a>", "<a><</a>")) {
            assertFailsWith<SAXException>(bad) { parse(bad) }
        }
        val noDoctype = "http://apache.org/xml/features/disallow-doctype-decl"
        assertEquals("v", parse("<!DOCTYPE a [<!ENTITY e 'v'>]><a>&e;</a>").documentElement!!.textContent)
        assertFailsWith<SAXException> { parse("<!DOCTYPE a><a/>") { setFeature(noDoctype, true) } }
        assertFailsWith<ParserConfigurationException> { DocumentBuilderFactory.newInstance().setFeature("no such", true) }
        val laughs = buildString {
            append("<!DOCTYPE a [<!ENTITY e0 'aaaaaaaaaa'>")
            for (i in 1..9) append("<!ENTITY e$i '" + "&e${i - 1};".repeat(10) + "'>")
            append("]><a>&e9;</a>")
        }
        assertFailsWith<SAXException> { parse(laughs) }
    }

    @Test
    fun theFileSaysItsEncoding() {
        val bytes = "<?xml version='1.0' encoding='windows-1251'?><a>".encodeToByteArray() + hex("cae8edee") + "</a>".encodeToByteArray()
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        assertEquals("Кино", doc.documentElement!!.textContent)
    }
}
