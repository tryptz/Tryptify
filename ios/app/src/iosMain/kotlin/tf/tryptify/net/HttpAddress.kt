package tf.tryptify.net

import io.ktor.http.URLParserException
import io.ktor.http.URLProtocol
import io.ktor.http.Url

/** The parts of an http or https address, as OkHttp gives them. */
class HttpAddress(val scheme: String, val host: String, val port: Int)

/** Null for anything that is not a whole http:// or https:// address, as OkHttp's own. */
fun String.toHttpUrlOrNull(): HttpAddress? {
    val text = trim()
    val scheme = text.substringBefore(':', "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    // OkHttp reads "http:/host", "http:\\host" and "http:host" as "http://host".
    val rest = text.substring(scheme.length + 1).trimStart('/', '\\')
    if (rest.isEmpty()) return null
    val url = try {
        Url("$scheme://$rest")
    } catch (_: URLParserException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    val host = url.host.lowercase()
    if (host.isEmpty() || host.any { it <= ' ' || it in "%<>\"{}|^`\\" }) return null
    val port = if (url.specifiedPort == 0) URLProtocol.byName.getValue(scheme).defaultPort else url.specifiedPort
    if (port !in 1..65535) return null
    return HttpAddress(scheme, host, port)
}
