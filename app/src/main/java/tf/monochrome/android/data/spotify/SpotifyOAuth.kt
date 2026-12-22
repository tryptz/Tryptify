package tf.monochrome.android.data.spotify

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * The Spotify sign-in handshake, as plain functions: PKCE, the authorize
 * address, what comes back on the redirect, and Spotify's refusals in words
 * a listener can act on. No Android and no network here, so the whole shape
 * is unit-tested; [SpotifyAuthManager] is the part that opens the browser
 * and trades the code.
 *
 * The credentials are the listener's own, registered in Spotify's Developer
 * Dashboard — the same arrangement as the Last.fm key above it in
 * Connections, and for the same reason with a twist: one shared Client ID
 * would cap every Tryptify listener at Spotify's five-user Development Mode
 * limit, while each listener's own app has exactly one user, themselves.
 * Only the Client ID is asked for. The Client Secret never leaves the
 * dashboard: PKCE is what proves this app started the handshake.
 */
object SpotifyOAuth {

    /** Where Spotify sends the browser back; pasted into the dashboard app. */
    const val REDIRECT_URI = "tryptify://spotify-callback"

    /** Where a listener registers their app. */
    const val DASHBOARD_URL = "https://developer.spotify.com/dashboard"

    /**
     * Read-only, and only what the library sync reads: playlists (private
     * and collaborative), liked songs and saved albums, followed artists,
     * top tracks/artists, recently played, and the profile itself. No
     * playback, no modifying, no App Remote — TrypT does the playing.
     */
    val SCOPES = listOf(
        "playlist-read-private",
        "playlist-read-collaborative",
        "user-library-read",
        "user-follow-read",
        "user-top-read",
        "user-read-recently-played",
        "user-read-private",
    )

    private const val AUTHORIZE_URL = "https://accounts.spotify.com/authorize"
    const val TOKEN_URL = "https://accounts.spotify.com/api/token"
    const val API_BASE = "https://api.spotify.com/v1"

    /** A dashboard Client ID is 32 hex characters; anything else is a paste gone wrong. */
    fun looksLikeClientId(value: String): Boolean =
        value.trim().matches(Regex("[0-9a-fA-F]{32}"))

    /** A fresh PKCE verifier: 64 characters of the unreserved set, from 48 random bytes. */
    fun newVerifier(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(48)
        random.nextBytes(bytes)
        return base64Url(bytes)
    }

    /** The S256 challenge for [verifier]: base64url of its SHA-256, unpadded. */
    fun challenge(verifier: String): String =
        base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    /** A fresh state value, compared on the way back so a stray redirect is refused. */
    fun newState(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return base64Url(bytes)
    }

    fun authorizeUrl(clientId: String, state: String, codeChallenge: String): String {
        val params = listOf(
            "response_type" to "code",
            "client_id" to clientId.trim(),
            "redirect_uri" to REDIRECT_URI,
            "scope" to SCOPES.joinToString(" "),
            "state" to state,
            "code_challenge_method" to "S256",
            "code_challenge" to codeChallenge,
        )
        return AUTHORIZE_URL + "?" + params.joinToString("&") { (k, v) -> "$k=${encode(v)}" }
    }

    /** Only accept our registered redirect, before Android decodes query delimiters. */
    fun callbackQuery(uri: String): String? {
        if (!uri.startsWith("$REDIRECT_URI?") || '#' in uri) return null
        return uri.substringAfter('?')
    }

    /** What the redirect carried back. */
    sealed interface Callback {
        data class Granted(val code: String) : Callback
        data class Refused(val message: String) : Callback
    }

    /**
     * Reads `tryptify://spotify-callback?...` against the [expectedState]
     * saved when the browser was opened. A state that does not match is a
     * redirect this app did not ask for, and its code is not traded.
     */
    fun parseCallback(query: String?, expectedState: String?): Callback {
        val params = parseQuery(query)
        val state = params["state"]
        if (expectedState.isNullOrBlank() || state != expectedState) {
            return Callback.Refused(
                "That Spotify redirect didn't match the sign-in this app started, so it was ignored. " +
                    "Tap Connect Spotify and finish in the browser that opens.",
            )
        }
        val error = params["error"]
        if (!error.isNullOrBlank()) {
            return Callback.Refused(
                if (error == "access_denied") {
                    "Spotify didn't grant access. Try connecting again and agree on Spotify's page."
                } else {
                    "Spotify refused the sign-in. Try connecting again."
                },
            )
        }
        val code = params["code"]
        if (code.isNullOrBlank()) {
            return Callback.Refused("Spotify sent no sign-in code back. Try connecting again.")
        }
        return Callback.Granted(code)
    }

    fun parseQuery(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        val params = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val name = decode(pair.substring(0, eq)) ?: return emptyMap()
            val value = decode(pair.substring(eq + 1)) ?: return emptyMap()
            if (params.put(name, value) != null) return emptyMap()
        }
        return params
    }

    /**
     * Spotify's refusals, in the order a listener can do something about
     * them. [status] is the HTTP status, [body] the answer's text; the
     * dashboard mistakes (redirect, allowlist, Premium) each name the fix,
     * because Spotify's own wording names none of them.
     */
    fun explain(status: Int, body: String): String {
        val text = body.lowercase()
        return when {
            "redirect" in text ->
                "Spotify refused the redirect address. In your dashboard app's Settings, " +
                    "add exactly $REDIRECT_URI as a Redirect URI, save, then connect again."
            "not registered" in text || "allowlist" in text || "user not" in text && status == 403 ->
                "This Spotify account is not on your dashboard app's user list. In the dashboard, " +
                    "open your app, then User Management, and add the name and email of the " +
                    "Spotify account you sign in with."
            "premium" in text ->
                "Spotify wants the dashboard app's owner on Premium. The account that created " +
                    "the app in the Developer Dashboard needs an active Premium subscription."
            "invalid_client" in text ->
                "Spotify doesn't recognise that Client ID. Copy it again from your dashboard " +
                    "app's overview page — the Client ID, not the Client Secret."
            "invalid_grant" in text ->
                "Spotify's sign-in has expired or was revoked. Disconnect Spotify here and connect again."
            status == 401 ->
                "Spotify signed this app out. Disconnect Spotify here and connect again."
            status == 403 ->
                "Spotify refused that request (403). If you just created the dashboard app, " +
                    "check its User Management list holds your account, then sync again."
            status == 429 ->
                "Spotify is rate-limiting this app. Wait a minute and sync again; " +
                    "what already synced stays in your library."
            else ->
                "Spotify answered $status. Sync again in a moment; " +
                    "what already synced stays in your library."
        }
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    private fun decode(value: String): String? =
        runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrNull()
}
