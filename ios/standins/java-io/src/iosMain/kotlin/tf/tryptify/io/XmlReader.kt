package tf.tryptify.io

import org.w3c.dom.Attr
import org.w3c.dom.CDATASection
import org.w3c.dom.Comment
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.w3c.dom.ProcessingInstruction
import org.w3c.dom.Text
import org.xml.sax.SAXParseException

/** XML 1.0 to a DOM. Strict: what is not well formed is a [SAXParseException], never a guess. */
internal class XmlReader(
    source: String,
    private val namespaces: Boolean,
    private val refuseDoctype: Boolean,
    private val coalescing: Boolean,
    private val dropComments: Boolean,
) {
    // Every line end reads as "\n", as the specification asks.
    private val s = (if (source.startsWith('\uFEFF')) source.substring(1) else source)
        .let { if ('\r' in it) it.replace("\r\n", "\n").replace('\r', '\n') else it }
    private var i = 0
    private val entities = HashMap<String, String>()
    private var expanded = 0L

    private fun fail(message: String, at: Int = i): Nothing {
        val to = minOf(at, s.length)
        val line = s.substring(0, to).count { it == '\n' } + 1
        throw SAXParseException(message, line, to - (s.lastIndexOf('\n', maxOf(0, to - 1)).takeIf { to > 0 } ?: -1))
    }

    private fun at(text: String) = s.startsWith(text, i)
    private fun space(): Boolean { val from = i; while (i < s.length && isSpace(s[i])) i++; return i > from }
    private fun need(text: String) { if (!at(text)) fail("\"$text\" was expected"); i += text.length }
    private fun until(end: String, what: String): String {
        val to = s.indexOf(end, i)
        if (to < 0) fail("$what does not end")
        val out = s.substring(i, to)
        i = to + end.length
        return out
    }

    private fun name(): String {
        val from = i
        if (i >= s.length || !isNameStart(s[i])) fail("a name was expected")
        while (i < s.length && isName(s[i])) i++
        return s.substring(from, i)
    }

    fun document(): Document {
        val doc = Document()
        if (at("<?xml") && i + 5 < s.length && isSpace(s[i + 5])) {
            i = (DECLARATION.matchAt(s, 0) ?: fail("The XML declaration is not well formed.")).range.last + 1
        }
        var seenType = false
        while (true) {
            space()
            if (i >= s.length) fail("Premature end of file.")
            when {
                at("<?") -> instruction(doc)
                at("<!--") -> comment(doc)
                at("<!DOCTYPE") -> {
                    if (refuseDoctype) fail("DOCTYPE is disallowed when the feature \"http://apache.org/xml/features/disallow-doctype-decl\" set to true.")
                    if (seenType) fail("a second DOCTYPE")
                    seenType = true
                    doctype()
                }
                at("<") -> if (i + 1 < s.length && isNameStart(s[i + 1])) break else fail("The markup in the document preceding the root element must be well-formed.")
                else -> fail("Content is not allowed in prolog.")
            }
        }
        tree(doc)
        while (true) {
            space()
            when {
                i >= s.length -> return doc
                at("<?") -> instruction(doc)
                at("<!--") -> comment(doc)
                else -> fail("Content is not allowed in trailing section.")
            }
        }
    }

    private fun instruction(parent: Node) {
        i += 2
        val target = name()
        if (target.equals("xml", ignoreCase = true)) fail("The processing instruction target matching \"[xX][mM][lL]\" is not allowed.")
        val data = if (space()) until("?>", "A processing instruction") else { need("?>"); "" }
        parent.add(ProcessingInstruction(target, data))
    }

    private fun comment(parent: Node) {
        i += 4
        val text = until("--", "A comment")
        need(">")
        if (!dropComments) parent.add(Comment(text))
    }

    /** Only the entities it declares in its own text are kept. */
    private fun doctype() {
        i += 9
        if (!space()) fail("a space was expected after DOCTYPE")
        name()
        while (i < s.length && s[i] != '[' && s[i] != '>') if (s[i] == '"' || s[i] == '\'') { val q = s[i++]; until(q.toString(), "A DOCTYPE") } else i++
        if (at("[")) {
            i++
            while (true) {
                space()
                when {
                    at("]") -> { i++; break }
                    at("<!--") -> { i += 4; until("--", "A comment"); need(">") }
                    at("<?") -> until("?>", "A processing instruction")
                    at("<!ENTITY") -> entity()
                    at("<!") -> declaration()
                    at("%") -> { i++; until(";", "A parameter entity") }
                    else -> fail("The internal subset of the DOCTYPE is not well formed.")
                }
            }
            space()
        }
        need(">")
    }

    private fun declaration() {
        while (i < s.length && s[i] != '>') if (s[i] == '"' || s[i] == '\'') { val q = s[i++]; until(q.toString(), "A declaration") } else i++
        need(">")
    }

    private fun entity() {
        i += 8
        space()
        if (at("%")) return declaration()
        val name = name()
        space()
        if (at("\"") || at("'")) {
            val quote = s[i++]
            val value = until(quote.toString(), "An entity")
            // The first declaration of a name is the one that counts.
            if (name !in entities) entities[name] = value
            space()
            need(">")
        } else {
            declaration()
        }
    }

    private class Open(val element: Element, val spaces: Map<String, String>)

    /** The root element and all in it, without recursion: depth is the file's to choose. */
    private fun tree(doc: Document) {
        val open = ArrayList<Open>()
        val text = StringBuilder()
        fun flush() {
            if (text.isNotEmpty()) {
                open.last().element.add(Text(text.toString()))
                text.setLength(0)
            }
        }
        do {
            when {
                i >= s.length -> fail("XML document structures must start and end within the same entity.")
                at("</") -> {
                    flush()
                    i += 2
                    val at = i
                    val name = name()
                    space()
                    need(">")
                    val top = open.removeAt(open.lastIndex)
                    if (top.element.tagName != name) {
                        fail("The element type \"${top.element.tagName}\" must be terminated by the matching end-tag \"</${top.element.tagName}>\".", at)
                    }
                }
                at("<!--") -> { if (!dropComments) flush(); comment(open.last().element) }
                at("<![CDATA[") -> {
                    i += 9
                    val data = until("]]>", "A CDATA section")
                    if (coalescing) { text.append(data) } else { flush(); open.last().element.add(CDATASection(data)) }
                }
                at("<?") -> { flush(); instruction(open.last().element) }
                at("<") -> {
                    if (open.isNotEmpty()) flush()
                    i++
                    val name = name()
                    val attrs = attributes()
                    val outer = open.lastOrNull()?.spaces ?: XML_SPACE
                    val spaces = if (namespaces) declared(outer, attrs) else outer
                    val closed = at("/>")
                    if (closed) i += 2 else need(">")
                    if (namespaces && name.contains(':') && name.substringBefore(':') !in spaces) {
                        fail("The prefix \"${name.substringBefore(':')}\" for element \"$name\" is not bound.")
                    }
                    val element = Element(name, attrs, if (namespaces) spaces else null)
                    (open.lastOrNull()?.element ?: doc).add(element)
                    if (!closed) open.add(Open(element, spaces))
                }
                at("&") -> { i++; reference(text, inAttribute = false, depth = 0) }
                else -> {
                    val from = i
                    while (i < s.length && s[i] != '<' && s[i] != '&') { legal(s[i]); i++ }
                    val piece = s.substring(from, i)
                    if ("]]>" in piece) fail("The character sequence \"]]>\" must not appear in content.")
                    text.append(piece)
                }
            }
        } while (open.isNotEmpty())
    }

    private fun declared(outer: Map<String, String>, attrs: List<Attr>): Map<String, String> {
        val own = attrs.filter { it.name == "xmlns" || it.name.startsWith("xmlns:") }
        return if (own.isEmpty()) outer else outer + own.associate { it.name.substringAfter(':', "") to it.value }
    }

    private fun attributes(): List<Attr> {
        var out: ArrayList<Attr>? = null
        while (true) {
            val spaced = space()
            if (i >= s.length) fail("A tag does not end")
            if (s[i] == '>' || at("/>")) return out ?: emptyList()
            if (!spaced) fail("a space was expected before an attribute")
            val name = name()
            space()
            need("=")
            space()
            if (!at("\"") && !at("'")) fail("Open quote is expected for attribute \"$name\".")
            val quote = s[i++]
            val value = StringBuilder()
            while (true) {
                if (i >= s.length) fail("The value of attribute \"$name\" does not end")
                val c = s[i]
                when {
                    c == quote -> { i++; break }
                    c == '<' -> fail("The value of attribute \"$name\" must not contain the '<' character.")
                    c == '&' -> { i++; reference(value, inAttribute = true, depth = 0) }
                    isSpace(c) -> { value.append(' '); i++ }
                    else -> { legal(c); value.append(c); i++ }
                }
            }
            val list = out ?: ArrayList<Attr>().also { out = it }
            if (list.any { it.name == name }) fail("Attribute \"$name\" was already specified.")
            list.add(Attr(name, value.toString()))
        }
    }

    private fun reference(to: StringBuilder, inAttribute: Boolean, depth: Int) {
        val end = s.indexOf(';', i)
        if (end < 0 || end == i) fail("The entity name must immediately follow the '&' in the entity reference.")
        val name = s.substring(i, end)
        append(name, to, inAttribute, depth)
        i = end + 1
    }

    private fun append(name: String, to: StringBuilder, inAttribute: Boolean, depth: Int) {
        if (name.startsWith("#")) {
            val cp = (if (name.startsWith("#x")) name.substring(2).toIntOrNull(16) else name.substring(1).toIntOrNull()) ?: -1
            val fine = cp == 9 || cp == 10 || cp == 13 || cp in 0x20..0xD7FF || cp in 0xE000..0xFFFD || cp in 0x10000..0x10FFFF
            if (!fine) fail("Character reference \"&$name\" is an invalid XML character.")
            java.nio.charset.appendCodePoint(to, cp)
            return
        }
        when (name) {
            "lt" -> to.append('<')
            "gt" -> to.append('>')
            "amp" -> to.append('&')
            "apos" -> to.append('\'')
            "quot" -> to.append('"')
            else -> {
                if (!isNameStart(name[0]) || !name.all(::isName)) fail("The entity name must immediately follow the '&' in the entity reference.")
                val value = entities[name] ?: fail("The entity \"$name\" was referenced, but not declared.")
                // An entity of entities can grow without end.
                expanded += value.length
                if (depth > 20 || expanded > 1_000_000) fail("Entities expand to too much text.")
                if ('<' in value) fail("Entity \"$name\" holds markup, which is not read.")
                var k = 0
                while (k < value.length) {
                    val c = value[k]
                    if (c != '&') { to.append(if (inAttribute && isSpace(c)) ' ' else c); k++; continue }
                    val end = value.indexOf(';', k)
                    if (end <= k + 1) fail("Entity \"$name\" is not well formed.")
                    append(value.substring(k + 1, end), to, inAttribute, depth + 1)
                    k = end + 1
                }
            }
        }
    }

    private fun legal(c: Char) {
        if (c < ' ' && c != '\t' && c != '\n' && c != '\r' || c == '\uFFFE' || c == '\uFFFF') {
            fail("An invalid XML character (Unicode: 0x${c.code.toString(16)}) was found.")
        }
    }

    private companion object {
        val DECLARATION = Regex(
            "<\\?xml\\s+version\\s*=\\s*(?:'1\\.[0-9]+'|\"1\\.[0-9]+\")" +
                "(?:\\s+encoding\\s*=\\s*(?:'[A-Za-z][A-Za-z0-9._-]*'|\"[A-Za-z][A-Za-z0-9._-]*\"))?" +
                "(?:\\s+standalone\\s*=\\s*(?:'(?:yes|no)'|\"(?:yes|no)\"))?\\s*\\?>",
        )
        val XML_SPACE = mapOf("xml" to "http://www.w3.org/XML/1998/namespace", "xmlns" to "http://www.w3.org/2000/xmlns/")

        fun isSpace(c: Char) = c == ' ' || c == '\t' || c == '\n' || c == '\r'
        fun isNameStart(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c == '_' || c == ':' || c.code >= 0x80 && (c.isLetter() || c.isSurrogate())
        fun isName(c: Char) = isNameStart(c) || c in '0'..'9' || c == '-' || c == '.' || c.code == 0xB7 ||
            c.code >= 0x80 && (c.isDigit() || c.category == CharCategory.NON_SPACING_MARK || c.category == CharCategory.COMBINING_SPACING_MARK)
    }
}
