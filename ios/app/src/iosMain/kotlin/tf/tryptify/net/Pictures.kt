package tf.tryptify.net

import android.net.Uri
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.map.Mapper
import coil3.network.NetworkFetcher
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.Options
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import okio.Buffer
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import tf.monochrome.android.data.net.CleartextPolicy
import tf.tryptify.android.AppContext
import tf.tryptify.jvm.*

/**
 * Covers over the network. As the phone's: plain http is refused for an
 * address that carries a sign-in, on every hop (CleartextPolicy).
 */
fun pictureNetwork(): NetworkFetcher.Factory = KtorNetworkFetcherFactory(httpClient = { pictures })

private val pictures: HttpClient by lazy {
    HttpClient(Darwin) {
        install(
            createClientPlugin("TryptifyPictureRules") {
                on(SendingRequest) { request, _ -> CleartextPolicy.requireForMedia(request.url.buildString()) }
            },
        )
        engine {
            configureSession {
                setTimeoutIntervalForRequest(30.0)
                setHTTPMaximumConnectionsPerHost(8)
                // Coil keeps the pictures itself.
                setURLCache(null)
            }
        }
    }
}

/**
 * Pictures from the phone's own names for places: a path or a file:// link
 * (which may be of a folder the listener picked, or of the app's container
 * before an update moved it), and content:// links.
 */
class PhoneFileFetcher private constructor(private val uri: coil3.Uri, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        if (uri.scheme == "content") {
            val bytes = AppContext.current.contentResolver.openInputStream(Uri.parse(uri.toString()))?.use { it.readBytes() } ?: return null
            return SourceFetchResult(ImageSource(Buffer().write(bytes), options.fileSystem), null, DataSource.DISK)
        }
        val path = FilePaths.real(uri.path ?: return null).toPath()
        return SourceFetchResult(ImageSource(path, FileSystem.SYSTEM), null, DataSource.DISK)
    }

    class Factory : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? = when (data.scheme) {
            "content" -> PhoneFileFetcher(data, options)
            null, "file" -> if (data.authority.isNullOrEmpty() && data.path?.startsWith("/") == true) PhoneFileFetcher(data, options) else null
            else -> null
        }
    }
}

/** A picture given as a File (the account's own): Coil knows Java's on the JVM only. */
class PhoneFileMapper : Mapper<java.io.File, coil3.Uri> {
    override fun map(data: java.io.File, options: Options): coil3.Uri = coil3.Uri(scheme = "file", path = data.absolutePath)
}
