package tf.monochrome.android.data.youtube

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import tf.monochrome.android.BuildConfig
import tf.monochrome.android.data.cloud.CloudError
import tf.monochrome.android.data.cloud.CloudRepository
import tf.monochrome.android.data.scxyt.ScxytBackend
import tf.monochrome.android.data.scxyt.ScxytClient
import tf.monochrome.android.data.scxyt.ScxytError
import tf.monochrome.android.data.scxyt.ScxytSource
import tf.monochrome.android.data.scxyt.ScxytStream
import tf.monochrome.android.data.scxyt.ScxytTrack

/**
 * YouTube on iPhone goes through the server, as SoundCloud does everywhere:
 * the extractor the Android app searches with is a Java library. So it takes
 * the Tryptify sign-in, and when YouTube turns the server away the song says
 * so ([ScxytError.Blocked]). The name is the phone's, which the source that
 * splits the two services asks for.
 */
@Singleton
class YoutubeOnDevice @Inject constructor(
    private val cloud: CloudRepository,
    http: HttpClient,
    json: Json,
) : ScxytBackend {
    private val client = ScxytClient(BuildConfig.SCXYT_URL, json, GetOnly(http), ::token)

    override suspend fun search(query: String, source: ScxytSource, limit: Int): List<ScxytTrack> = client.search(query, source, limit)

    /** The server's signed link: there is no file on the phone. */
    override suspend fun prepare(id: String): ScxytStream = client.prepare(id)

    private suspend fun token(stale: String?): String = try {
        cloud.bearer(stale)
    } catch (e: CloudError.SignedOut) {
        throw ScxytError.SignedOut()
    } catch (e: CloudError) {
        throw ScxytError.Network(e)
    }

    private class GetOnly(private val http: HttpClient) : ScxytClient.Transport {
        override suspend fun get(url: String, token: String, timeoutMs: Long): ScxytClient.Reply {
            val res = http.get(url) {
                bearerAuth(token)
                timeout { requestTimeoutMillis = timeoutMs; socketTimeoutMillis = timeoutMs }
            }
            return ScxytClient.Reply(res.status.value, res.bodyAsText())
        }

        override suspend fun post(url: String, token: String, body: File?, contentType: String?, timeoutMs: Long): ScxytClient.Reply =
            throw UnsupportedOperationException("previews are made through ScxytRepository")
    }
}
