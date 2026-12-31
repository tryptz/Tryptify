package android.webkit

import platform.UniformTypeIdentifiers.UTType

/**
 * Android's table of types and endings for what the app handles, then iOS's
 * own for the rest. The first ending of a type is the one it is saved under,
 * the first type of an ending is the one it is read as.
 */
class MimeTypeMap private constructor() {
    fun hasMimeType(mimeType: String?): Boolean = getExtensionFromMimeType(mimeType) != null
    fun hasExtension(extension: String?): Boolean = getMimeTypeFromExtension(extension) != null

    fun getMimeTypeFromExtension(extension: String?): String? {
        val ending = extension?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        typeOf[ending]?.let { return it }
        return UTType.typeWithFilenameExtension(ending)?.preferredMIMEType
    }

    fun getExtensionFromMimeType(mimeType: String?): String? {
        val type = mimeType?.lowercase()?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        endingOf[type]?.let { return it }
        if (type == "application/octet-stream" || '*' in type) return null
        return UTType.typeWithMIMEType(type)?.preferredFilenameExtension
    }

    companion object {
        private val one = MimeTypeMap()
        fun getSingleton(): MimeTypeMap = one

        fun getFileExtensionFromUrl(url: String?): String {
            val name = url?.substringBefore('#')?.substringBefore('?')?.substringAfterLast('/') ?: return ""
            // Android gives up on a name with anything else in it.
            if (name.isEmpty() || !name.all { it.isLetterOrDigit() && it.code < 0x80 || it in "_-!.~'()*%" }) return ""
            return name.substringAfterLast('.', "")
        }

        /** The type of a file by its name, or null. */
        internal fun typeOfName(name: String): String? = one.getMimeTypeFromExtension(name.substringAfterLast('/').substringAfterLast('.', ""))

        private val table = listOf(
            "audio/mpeg" to "mp3 mpga mpega mp2 mp1", "audio/mp4" to "m4a m4b m4p f4a", "audio/flac" to "flac", "audio/x-flac" to "flac",
            "audio/aac" to "aac", "audio/ogg" to "ogg oga spx", "audio/opus" to "opus", "audio/x-wav" to "wav", "audio/wav" to "wav",
            "audio/x-aiff" to "aif aiff aifc", "audio/aiff" to "aiff", "audio/x-ms-wma" to "wma", "audio/x-matroska" to "mka",
            "audio/x-ape" to "ape", "audio/x-wavpack" to "wv", "audio/x-musepack" to "mpc", "audio/x-dsf" to "dsf", "audio/x-dff" to "dff",
            "audio/x-tta" to "tta", "audio/x-tak" to "tak", "audio/basic" to "au snd", "audio/amr" to "amr", "audio/x-caf" to "caf",
            "audio/x-pn-realaudio" to "ra ram rm", "audio/midi" to "mid midi kar rmi", "audio/x-mpegurl" to "m3u m3u8",
            "audio/x-scpls" to "pls", "audio/ac3" to "ac3", "audio/eac3" to "ec3 eac3", "audio/alac" to "alac",
            "video/mp4" to "mp4 m4v f4v mp4v", "video/x-matroska" to "mkv", "video/webm" to "webm", "video/quicktime" to "mov qt",
            "video/x-msvideo" to "avi", "video/mpeg" to "mpeg mpg mpe", "video/3gpp" to "3gp 3gpp",
            "image/jpeg" to "jpg jpeg jpe", "image/png" to "png", "image/webp" to "webp", "image/gif" to "gif", "image/bmp" to "bmp",
            "image/heic" to "heic", "image/heif" to "heif", "image/svg+xml" to "svg", "image/avif" to "avif",
            "text/plain" to "txt text log conf", "text/html" to "html htm", "text/css" to "css", "text/xml" to "xml",
            "text/comma-separated-values" to "csv", "text/csv" to "csv", "application/lrc" to "lrc",
            "application/json" to "json", "application/zip" to "zip", "application/rar" to "rar", "application/vnd.rar" to "rar",
            "application/x-7z-compressed" to "7z", "application/x-tar" to "tar", "application/gzip" to "gz", "application/x-xz" to "xz",
            "application/pdf" to "pdf", "application/javascript" to "js", "font/ttf" to "ttf", "font/otf" to "otf", "font/collection" to "ttc",
            "font/woff" to "woff", "font/woff2" to "woff2", "application/x-ogg" to "ogg", "application/ogg" to "ogg",
        ).map { (type, endings) -> type to endings.split(' ') }

        private val endingOf: Map<String, String> = HashMap<String, String>().also { map ->
            for ((type, endings) in table) if (type !in map) map[type] = endings[0]
        }
        private val typeOf: Map<String, String> = HashMap<String, String>().also { map ->
            for ((type, endings) in table) for (ending in endings) if (ending !in map) map[ending] = type
        }
    }
}

object URLUtil {
    fun isValidUrl(url: String?): Boolean =
        !url.isNullOrEmpty() && (isNetworkUrl(url) || url.startsWith("file:") || url.startsWith("content:") || url.startsWith("data:") ||
            url.startsWith("about:") || url.startsWith("javascript:"))

    fun isNetworkUrl(url: String?): Boolean = isHttpUrl(url) || isHttpsUrl(url)
    fun isHttpUrl(url: String?): Boolean = url?.startsWith("http://", ignoreCase = true) == true
    fun isHttpsUrl(url: String?): Boolean = url?.startsWith("https://", ignoreCase = true) == true

    /** The name a download is saved under: the server's, or the link's, with the ending its type has. */
    fun guessFileName(url: String?, contentDisposition: String?, mimeType: String?): String {
        var name = contentDisposition?.let { dispositionName(it) }?.substringAfterLast('/')
        if (name.isNullOrEmpty()) {
            val path = android.net.Uri.decode(url.orEmpty()).substringBefore('?')
            if (!path.endsWith("/")) name = path.substringAfterLast('/', "").ifEmpty { null }
        }
        val file = name ?: "downloadfile"
        val types = MimeTypeMap.getSingleton()
        val dot = file.lastIndexOf('.')
        if (dot < 0) {
            val ending = types.getExtensionFromMimeType(mimeType)
            return file + when {
                ending != null -> ".$ending"
                mimeType?.lowercase()?.startsWith("text/") == true -> if (mimeType.equals("text/html", ignoreCase = true)) ".html" else ".txt"
                else -> ".bin"
            }
        }
        // An ending that is of another type than the server says is replaced, where one is known.
        if (mimeType != null) {
            val own = types.getMimeTypeFromExtension(file.substring(dot + 1))
            if (own != null && !own.equals(mimeType, ignoreCase = true)) {
                types.getExtensionFromMimeType(mimeType)?.let { return file.substring(0, dot) + "." + it }
            }
        }
        return file
    }

    private val PLAIN = Regex("""attachment;\s*filename\s*=\s*("?)([^"]*)\1\s*$""", RegexOption.IGNORE_CASE)
    private val EXTENDED = Regex("""filename\*\s*=\s*(?:UTF-8|ISO-8859-1)''([^;]+)""", RegexOption.IGNORE_CASE)

    private fun dispositionName(disposition: String): String? =
        EXTENDED.find(disposition)?.let { android.net.Uri.decode(it.groupValues[1].trim()) } ?: PLAIN.find(disposition)?.groupValues?.get(2)
}
