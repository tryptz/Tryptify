package javax.xml.parsers

import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import org.w3c.dom.Document
import org.xml.sax.InputSource
import tf.tryptify.io.XmlReader

class ParserConfigurationException(message: String? = null) : Exception(message)

/**
 * XML read into a tree. The parser never opens anything but what it is given:
 * no DTD from outside and no external entity is ever loaded, whatever the
 * features say, so a feature that refuses them is taken and changes nothing.
 */
class DocumentBuilderFactory private constructor() {
    var isNamespaceAware: Boolean = false
    var isExpandEntityReferences: Boolean = true
    var isValidating: Boolean = false
    var isCoalescing: Boolean = false
    var isIgnoringComments: Boolean = false
    var isIgnoringElementContentWhitespace: Boolean = false
    var isXIncludeAware: Boolean = false
    private val features = HashMap<String, Boolean>()

    fun setFeature(name: String, value: Boolean) {
        if (name !in KNOWN) throw ParserConfigurationException("Feature '$name' is not recognized.")
        features[name] = value
    }
    fun getFeature(name: String): Boolean {
        if (name !in KNOWN) throw ParserConfigurationException("Feature '$name' is not recognized.")
        return features[name] ?: false
    }

    fun newDocumentBuilder(): DocumentBuilder {
        if (isValidating) throw ParserConfigurationException("No validating DocumentBuilder is available")
        return DocumentBuilder(isNamespaceAware, features[NO_DOCTYPE] == true, isCoalescing, isIgnoringComments)
    }

    companion object {
        private const val NO_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl"
        private val KNOWN = setOf(
            NO_DOCTYPE,
            "http://xml.org/sax/features/external-general-entities",
            "http://xml.org/sax/features/external-parameter-entities",
            "http://apache.org/xml/features/nonvalidating/load-external-dtd",
            "http://javax.xml.XMLConstants/feature/secure-processing",
            "http://xml.org/sax/features/namespaces",
        )

        fun newInstance(): DocumentBuilderFactory = DocumentBuilderFactory()
    }
}

class DocumentBuilder internal constructor(
    private val namespaces: Boolean,
    private val refuseDoctype: Boolean,
    private val coalescing: Boolean,
    private val dropComments: Boolean,
) {
    fun parse(input: InputStream): Document = parse(InputSource(input))
    fun parse(file: File): Document = FileInputStream(file).use { parse(it) }

    fun parse(source: InputSource): Document {
        val reader = source.characterStream
        val text = if (reader != null) {
            val out = StringBuilder()
            val chars = CharArray(8192)
            while (true) {
                val n = reader.read(chars, 0, chars.size)
                if (n < 0) break
                out.appendRange(chars, 0, n)
            }
            out.toString()
        } else {
            decode((source.byteStream ?: throw IllegalArgumentException("InputSource cannot be null")).readAllBytes(), source.encoding)
        }
        return XmlReader(text, namespaces, refuseDoctype, coalescing, dropComments).document()
    }

    /** By its mark, by what the caller said, or by its own first line; UTF-8 when nothing says. */
    private fun decode(bytes: ByteArray, told: String?): String {
        fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        val (charset, from) = when {
            at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> StandardCharsets.UTF_8 to 3
            at(0) == 0xFE && at(1) == 0xFF -> StandardCharsets.UTF_16BE to 2
            at(0) == 0xFF && at(1) == 0xFE -> StandardCharsets.UTF_16LE to 2
            told != null -> Charset.forName(told) to 0
            at(0) == 0x3C && at(1) == 0 -> StandardCharsets.UTF_16LE to 0
            at(0) == 0 && at(1) == 0x3C -> StandardCharsets.UTF_16BE to 0
            else -> {
                val head = StandardCharsets.ISO_8859_1.string(bytes, 0, minOf(bytes.size, 200))
                val name = if (head.startsWith("<?xml")) ENCODING.find(head.substringBefore("?>"))?.groupValues?.get(1) else null
                (if (name == null || name.startsWith("UTF-16", ignoreCase = true)) StandardCharsets.UTF_8 else Charset.forName(name)) to 0
            }
        }
        return charset.string(bytes, from, bytes.size - from)
    }

    private companion object {
        val ENCODING = Regex("""\sencoding\s*=\s*["']([A-Za-z0-9._-]+)["']""")
    }
}
