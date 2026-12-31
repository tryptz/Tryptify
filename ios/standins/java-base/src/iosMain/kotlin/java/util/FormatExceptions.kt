package java.util

open class IllegalFormatException(message: String?) : IllegalArgumentException(message)
class UnknownFormatConversionException(val conversion: String) : IllegalFormatException("Conversion = '$conversion'")
class MissingFormatArgumentException(val formatSpecifier: String) : IllegalFormatException("Format specifier '$formatSpecifier'")
class MissingFormatWidthException(val formatSpecifier: String) : IllegalFormatException(formatSpecifier)
class IllegalFormatPrecisionException(val precision: Int) : IllegalFormatException(precision.toString())
class IllegalFormatFlagsException(val flags: String) : IllegalFormatException("Flags = '$flags'")
class DuplicateFormatFlagsException(val flags: String) : IllegalFormatException("Flags = '$flags'")
class IllegalFormatCodePointException(val codePoint: Int) : IllegalFormatException("Code point = 0x${codePoint.toString(16)}")
class FormatFlagsConversionMismatchException(val flags: String, val conversion: Char) :
    IllegalFormatException("Conversion = $conversion, Flags = $flags")
class IllegalFormatConversionException(val conversion: Char, type: String) : IllegalFormatException("$conversion != $type")
