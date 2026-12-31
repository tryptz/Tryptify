package org.w3c.dom

class DOMException(val code: Short, message: String) : RuntimeException(message)

/** The part of the DOM that reads a document: nothing here is changed once it is parsed. */
abstract class Node internal constructor() {
    abstract val nodeName: String
    abstract val nodeType: Short
    open val nodeValue: String? get() = null
    var parentNode: Node? = null
        internal set
    internal val kids = ArrayList<Node>()
    val childNodes: NodeList get() = NodeList(kids)
    val firstChild: Node? get() = kids.firstOrNull()
    val lastChild: Node? get() = kids.lastOrNull()
    val nextSibling: Node? get() = parentNode?.kids?.let { it.getOrNull(it.indexOf(this) + 1) }
    val previousSibling: Node? get() = parentNode?.kids?.let { it.getOrNull(it.indexOf(this) - 1) }
    fun hasChildNodes(): Boolean = kids.isNotEmpty()
    open val attributes: NamedNodeMap? get() = null
    open val textContent: String?
        get() = buildString { kids.forEach { if (it.nodeType != COMMENT_NODE && it.nodeType != PROCESSING_INSTRUCTION_NODE) append(it.textContent.orEmpty()) } }

    internal fun add(node: Node) {
        node.parentNode = this
        kids.add(node)
    }

    companion object {
        const val ELEMENT_NODE: Short = 1
        const val ATTRIBUTE_NODE: Short = 2
        const val TEXT_NODE: Short = 3
        const val CDATA_SECTION_NODE: Short = 4
        const val ENTITY_REFERENCE_NODE: Short = 5
        const val ENTITY_NODE: Short = 6
        const val PROCESSING_INSTRUCTION_NODE: Short = 7
        const val COMMENT_NODE: Short = 8
        const val DOCUMENT_NODE: Short = 9
        const val DOCUMENT_TYPE_NODE: Short = 10
    }
}

class NodeList internal constructor(private val nodes: List<Node>) {
    val length: Int get() = nodes.size
    fun item(index: Int): Node = nodes.getOrNull(index) ?: throw IndexOutOfBoundsException("no node $index of ${nodes.size}")
}

class NamedNodeMap internal constructor(private val nodes: List<Attr>) {
    val length: Int get() = nodes.size
    fun item(index: Int): Node = nodes[index]
    fun getNamedItem(name: String): Node? = nodes.firstOrNull { it.name == name }
}

class Attr internal constructor(val name: String, val value: String) : Node() {
    override val nodeName: String get() = name
    override val nodeType: Short get() = ATTRIBUTE_NODE
    override val nodeValue: String get() = value
    override val textContent: String get() = value
}

abstract class CharacterData internal constructor(val data: String) : Node() {
    override val nodeValue: String get() = data
    override val textContent: String get() = data
}

open class Text internal constructor(data: String) : CharacterData(data) {
    override val nodeName: String get() = "#text"
    override val nodeType: Short get() = TEXT_NODE
}

class CDATASection internal constructor(data: String) : Text(data) {
    override val nodeName: String get() = "#cdata-section"
    override val nodeType: Short get() = CDATA_SECTION_NODE
}

class Comment internal constructor(data: String) : CharacterData(data) {
    override val nodeName: String get() = "#comment"
    override val nodeType: Short get() = COMMENT_NODE
}

class ProcessingInstruction internal constructor(val target: String, val data: String) : Node() {
    override val nodeName: String get() = target
    override val nodeType: Short get() = PROCESSING_INSTRUCTION_NODE
    override val nodeValue: String get() = data
    override val textContent: String get() = data
}

class Element internal constructor(val tagName: String, private val attrs: List<Attr>, private val spaces: Map<String, String>?) : Node() {
    override val nodeName: String get() = tagName
    override val nodeType: Short get() = ELEMENT_NODE
    override val attributes: NamedNodeMap get() = NamedNodeMap(attrs)

    /** Null unless the parser was asked to know of namespaces, as in the JDK. */
    val localName: String? get() = spaces?.let { tagName.substringAfter(':') }
    val prefix: String? get() = spaces?.let { tagName.substringBefore(':', "").ifEmpty { null } }
    val namespaceURI: String? get() = spaces?.get(tagName.substringBefore(':', ""))

    /** "" for an attribute that is not there: the DOM knows no null here. */
    fun getAttribute(name: String): String = attrs.firstOrNull { it.name == name }?.value ?: ""
    fun hasAttribute(name: String): Boolean = attrs.any { it.name == name }
    fun getAttributeNode(name: String): Attr? = attrs.firstOrNull { it.name == name }
    fun getAttributeNS(namespace: String?, local: String): String = attrs.firstOrNull {
        it.name.substringAfter(':') == local && it.name.substringBefore(':', "").let { p -> if (p.isEmpty()) null else spaces?.get(p) } == namespace
    }?.value ?: ""
    fun getElementsByTagName(name: String): NodeList = NodeList(below(this) { name == "*" || it.tagName == name })
    fun getElementsByTagNameNS(namespace: String?, local: String): NodeList =
        NodeList(below(this) { (local == "*" || it.localName == local) && (namespace == "*" || it.namespaceURI == namespace) })
}

class Document internal constructor() : Node() {
    override val nodeName: String get() = "#document"
    override val nodeType: Short get() = DOCUMENT_NODE
    override val textContent: String? get() = null
    val documentElement: Element? get() = kids.firstOrNull { it is Element } as Element?
    fun getElementsByTagName(name: String): NodeList = NodeList(below(this) { name == "*" || it.tagName == name })
    fun getElementsByTagNameNS(namespace: String?, local: String): NodeList =
        NodeList(below(this) { (local == "*" || it.localName == local) && (namespace == "*" || it.namespaceURI == namespace) })
}

/** The elements under [root] that [wanted] takes, in the document's order. */
private fun below(root: Node, wanted: (Element) -> Boolean): List<Node> {
    val out = ArrayList<Node>()
    fun walk(node: Node) {
        for (kid in node.kids) if (kid is Element) {
            if (wanted(kid)) out.add(kid)
            walk(kid)
        }
    }
    walk(root)
    return out
}
