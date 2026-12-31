package org.xml.sax

import java.io.InputStream
import java.io.Reader

open class SAXException(message: String? = null, cause: Throwable? = null) : Exception(message, cause)

class SAXParseException(message: String?, val lineNumber: Int, val columnNumber: Int) :
    SAXException("$message (line $lineNumber, column $columnNumber)")

class SAXNotRecognizedException(message: String? = null) : SAXException(message)
class SAXNotSupportedException(message: String? = null) : SAXException(message)

class InputSource private constructor(var characterStream: Reader?, var byteStream: InputStream?) {
    constructor(reader: Reader) : this(reader, null)
    constructor(stream: InputStream) : this(null, stream)

    var encoding: String? = null
}
