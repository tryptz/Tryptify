package tf.monochrome.android.data.youtube.potoken

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import java.io.IOException

/**
 * The provider set in the real NewPipeExtractor v0.27.1: extraction's first
 * player request is the one it makes with no provider, YouTube's visionOS
 * client without a token (v0.27 took the Android, iOS and embedded clients
 * out and fetches streams with visionOS alone), and the provider is never
 * asked: `setPoTokenProvider` does nothing until the extractor supports SABR.
 * The extractor talks to a recorder that answers the visitor-data call and
 * stops at the player request; no network.
 */
class PoTokenWiringTest {

    @After
    fun unset() {
        YoutubeStreamExtractor.setPoTokenProvider(null)
    }

    private class Recorder : Downloader() {
        val requests = mutableListOf<Request>()

        override fun execute(request: Request): Response {
            requests += request
            if ("/visitor_id" in request.url()) {
                return Response(200, "OK", emptyMap(), VISITOR_RESPONSE, request.url())
            }
            throw IOException("stopped at ${request.url()}")
        }
    }

    /** Which of its methods the extractor asked, around the real provider. */
    private class Spy(private val inner: PoTokenProvider) : PoTokenProvider {
        val asked = mutableListOf<String>()

        override fun getWebClientPoToken(videoId: String): PoTokenResult? =
            inner.getWebClientPoToken(videoId).also { asked += "web" }
    }

    /** The player request extraction of a video makes first, with [provider] set. */
    private fun playerRequest(provider: PoTokenProvider?): Request {
        val recorder = Recorder()
        NewPipe.init(recorder)
        YoutubeStreamExtractor.setPoTokenProvider(provider)
        try {
            ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=dQw4w9WgXcQ").fetchPage()
            fail("the recorder stops every player request")
        } catch (e: IOException) {
            // expected: stopped at the player request
        }
        return recorder.requests.last()
    }

    @Test
    fun `with the provider set, extraction asks the visionOS client first, without a token or the provider`() {
        val without = playerRequest(null)

        var webViewWork = 0
        val provider = Spy(
            PoTokenProviderImpl(
                newGenerator = { webViewWork++; error("no WebView in a test") },
                fetchVisitorData = { webViewWork++; "unused" },
                webViewSupported = { true },
                onMainThread = { false },
            ),
        )
        val with = playerRequest(provider)

        val body = String(with.dataToSend()!!)
        assertTrue(with.url(), "/youtubei/v1/player?" in with.url())
        assertTrue(body, "\"clientName\":\"VISIONOS\"" in body)
        // The rest of the address after t= is a random value and the id.
        assertEquals(without.url().substringBefore("&t="), with.url().substringBefore("&t="))
        assertFalse(body.contains("poToken"))
        assertEquals("v0.27.1 never asks the provider", emptyList<String>(), provider.asked)
        assertEquals(0, webViewWork)
    }

    private companion object {
        // Long enough for the extractor's "JSON response is too short" check.
        const val VISITOR_RESPONSE =
            """{"responseContext":{"visitorData":"CgtWaXNpdG9yRGF0YQ%3D%3D","serviceTrackingParams":[]}}"""
    }
}
