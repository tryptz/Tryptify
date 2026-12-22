package tf.monochrome.android.data.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Spotify handshake's plain parts: PKCE, the authorize address, the redirect, the refusals. */
class SpotifyOAuthTest {

    @Test
    fun `the PKCE challenge is the RFC 7636 test vector`() {
        // RFC 7636 appendix B.
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            SpotifyOAuth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun `a verifier is long enough and uses only unreserved characters`() {
        val verifier = SpotifyOAuth.newVerifier()
        assertTrue(verifier.length in 43..128)
        assertTrue(verifier.all { it.isLetterOrDigit() || it in "-._~" })
        assertFalse(verifier.contains('='))
    }

    @Test
    fun `the authorize address carries PKCE, state and read-only scopes`() {
        val url = SpotifyOAuth.authorizeUrl("abc123", "state-1", "challenge-1")
        assertTrue(url.startsWith("https://accounts.spotify.com/authorize?"))
        assertTrue("response_type=code" in url)
        assertTrue("client_id=abc123" in url)
        assertTrue("redirect_uri=tryptify%3A%2F%2Fspotify-callback" in url)
        assertTrue("state=state-1" in url)
        assertTrue("code_challenge_method=S256" in url)
        assertTrue("code_challenge=challenge-1" in url)
        for (scope in SpotifyOAuth.SCOPES) {
            assertTrue(scope, scope in url.replace("%20", " "))
        }
        assertFalse("app-remote-control" in url)
        assertFalse("playlist-modify" in url)
        assertFalse("user-modify-playback-state" in url)
    }

    @Test
    fun `a granted redirect gives its code only when the state matches`() {
        val granted = SpotifyOAuth.parseCallback("code=the-code&state=s1", "s1")
        assertEquals(SpotifyOAuth.Callback.Granted("the-code"), granted)

        val wrongState = SpotifyOAuth.parseCallback("code=the-code&state=other", "s1")
        assertTrue(wrongState is SpotifyOAuth.Callback.Refused)

        val noExpected = SpotifyOAuth.parseCallback("code=the-code&state=s1", null)
        assertTrue(noExpected is SpotifyOAuth.Callback.Refused)
    }

    @Test
    fun `declining on Spotify's page is refused in plain words`() {
        val refused = SpotifyOAuth.parseCallback("error=access_denied&state=s1", "s1")
        assertTrue(refused is SpotifyOAuth.Callback.Refused)
        assertTrue((refused as SpotifyOAuth.Callback.Refused).message.contains("didn't grant"))
    }

    @Test
    fun `a Client ID is 32 hex characters and a secret is not one`() {
        assertTrue(SpotifyOAuth.looksLikeClientId("0123456789abcdef0123456789abcdef"))
        assertTrue(SpotifyOAuth.looksLikeClientId(" 0123456789ABCDEF0123456789ABCDEF "))
        assertFalse(SpotifyOAuth.looksLikeClientId(""))
        assertFalse(SpotifyOAuth.looksLikeClientId("not-a-client-id"))
        assertFalse(SpotifyOAuth.looksLikeClientId("0123456789abcdef"))
    }

    @Test
    fun `dashboard mistakes are explained with their fix`() {
        assertTrue(
            SpotifyOAuth.explain(400, """{"error":"invalid_request","error_description":"Invalid redirect URI"}""")
                .contains("tryptify://spotify-callback"),
        )
        assertTrue(
            SpotifyOAuth.explain(403, """{"error":{"status":403,"message":"User not registered in the Developer Dashboard"}}""")
                .contains("User Management"),
        )
        assertTrue(
            SpotifyOAuth.explain(403, "premium required").contains("Premium"),
        )
        assertTrue(
            SpotifyOAuth.explain(400, """{"error":"invalid_client"}""").contains("Client ID"),
        )
        assertTrue(
            SpotifyOAuth.explain(400, """{"error":"invalid_grant"}""").contains("Disconnect"),
        )
        assertTrue(SpotifyOAuth.explain(429, "").contains("rate-limiting"))
    }

    @Test
    fun `only the registered redirect can carry a code and it is decoded once`() {
        val base = SpotifyOAuth.REDIRECT_URI
        for (bad in listOf("$base.evil", "$base:123", "$base/path", "$base@evil", "$base#fragment")) {
            assertEquals(null, SpotifyOAuth.callbackQuery("$bad?state=s&code=x"))
        }
        val query = SpotifyOAuth.callbackQuery("$base?code=A%2BB%26C%3DD&state=s")
        assertEquals(SpotifyOAuth.Callback.Granted("A+B&C=D"), SpotifyOAuth.parseCallback(query, "s"))
    }

    @Test
    fun `duplicates and malformed escapes do not select a sign-in attempt`() {
        for (q in listOf("state=s&state=t&code=x", "state=s&code=x&code=y", "state=s&code=%ZZ")) {
            assertTrue(SpotifyOAuth.parseCallback(q, "s") is SpotifyOAuth.Callback.Refused)
            assertTrue(SpotifyOAuth.parseQuery(q).isEmpty())
        }
    }
}
