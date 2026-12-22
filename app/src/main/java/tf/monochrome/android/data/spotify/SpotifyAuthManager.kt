package tf.monochrome.android.data.spotify

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tf.monochrome.android.data.preferences.PreferencesManager
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Connecting a Spotify account with the listener's own dashboard app.
 *
 * The same three steps as Last.fm's handshake, with PKCE in place of a
 * shared secret:
 *
 *  1. [connect] saves a verifier and state, then opens Spotify's consent
 *     page in a Custom Tab.
 *  2. Spotify redirects to `tryptify://spotify-callback?code=…&state=…`,
 *     which MainActivity routes to [handleCallback].
 *  3. The code is traded for tokens, the profile is read, and the first
 *     full sync starts — connecting and syncing are one act, because a
 *     connected account with an empty library looks broken.
 *
 * The Client ID is checked before anything opens: a browser error page is
 * the hardest place to explain a dashboard mistake, so the mistakes that
 * can be caught here (no ID, a secret pasted instead) are answered here.
 */
@Singleton
class SpotifyAuthManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: PreferencesManager,
    private val api: SpotifyApi,
    private val syncService: SpotifySyncService,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val authLock = Mutex()

    val account: StateFlow<SpotifyAccount?> = preferences.spotifyAccount
        .stateIn(scope, SharingStarted.Eagerly, null)

    val clientId: StateFlow<String> = preferences.spotifyClientId
        .stateIn(scope, SharingStarted.Eagerly, "")

    val isConnected: StateFlow<Boolean> = preferences.spotifyAccount
        .map { it != null }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    fun setClientId(clientId: String) {
        scope.launch { preferences.setSpotifyClientId(clientId) }
    }

    fun connect(activityContext: Context) {
        scope.launch { authLock.withLock { openBrowser(activityContext) } }
    }

    private suspend fun openBrowser(activityContext: Context) {
        _errorMessage.value = null
        val clientId = preferences.spotifySession().clientId
        when {
            clientId.isBlank() -> {
                _errorMessage.value =
                    "Add your Spotify Client ID first — the setup above walks through it."
                return
            }
            !SpotifyOAuth.looksLikeClientId(clientId) -> {
                _errorMessage.value =
                    "That doesn't look like a Client ID (32 characters, letters and numbers). " +
                        "Copy it from your dashboard app's overview page — not the Client Secret."
                return
            }
        }
        val verifier = SpotifyOAuth.newVerifier()
        val state = SpotifyOAuth.newState()
        preferences.setSpotifyPendingAuth(verifier, state)
        _isConnecting.value = true
        withContext(Dispatchers.Main) {
            try {
                CustomTabsIntent.Builder().build().launchUrl(
                    activityContext,
                    SpotifyOAuth.authorizeUrl(
                        clientId,
                        state,
                        SpotifyOAuth.challenge(verifier),
                    ).toUri(),
                )
            } catch (e: Exception) {
                _isConnecting.value = false
                _errorMessage.value = "Could not open browser: ${e.message}"
            }
        }
    }

    /** Handle `tryptify://spotify-callback?…` from MainActivity. */
    fun handleCallback(uri: Uri) {
        val query = SpotifyOAuth.callbackQuery(uri.toString()) ?: return
        val state = SpotifyOAuth.parseQuery(query)["state"] ?: return
        // The exchange must survive rotation after the single-use verifier is claimed.
        scope.launch { authLock.withLock { finishSignIn(query, state) } }
    }

    private suspend fun finishSignIn(query: String, state: String) {
        val verifier = preferences.takeSpotifyVerifier(state) ?: return
        try {
            when (val callback = SpotifyOAuth.parseCallback(query, state)) {
                is SpotifyOAuth.Callback.Refused -> {
                    _errorMessage.value = callback.message
                }
                is SpotifyOAuth.Callback.Granted -> {
                    api.exchangeCode(callback.code, verifier)
                    val profile = api.profile()
                    preferences.setSpotifyAccount(profile)
                    _errorMessage.value = null
                    Log.d(TAG, "Spotify connected")
                    // The full sync is the point of connecting; it runs in
                    // the service's scope and reports through its progress.
                    syncService.syncNow()
                }
            }
        } catch (e: SpotifyApiException) {
            _errorMessage.value = e.message
            Log.w(TAG, "Spotify sign-in refused (${e.status})")
        } catch (e: Exception) {
            Log.w(TAG, "Spotify callback failed (${e.javaClass.simpleName})")
            _errorMessage.value = "Spotify connection failed: ${e.message}"
        } finally {
            _isConnecting.value = false
        }
    }

    /**
     * Disconnect: tokens and account are wiped from this phone. The synced
     * library stays — it is the listener's library now, and reconnecting
     * resumes syncing it. [forgetSyncedData] is the separate, explicit
     * "take the Spotify rows out" act.
     */
    suspend fun disconnect() = authLock.withLock {
        _isConnecting.value = false
        preferences.clearSpotifySession()
        _errorMessage.value = null
    }

    suspend fun forgetSyncedData() {
        syncService.forgetSyncedData()
    }

    fun clearError() {
        _errorMessage.value = null
    }

    /**
     * This build's signing-certificate SHA-1, as the dashboard's Android
     * section wants it: colon-separated hex. Read from the running build,
     * so a debug install shows the debug certificate and a release shows
     * the release one — each is a separate line in the dashboard.
     */
    fun signingSha1(): String? = runCatching {
        val packageManager = context.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNATURES,
            ).signatures
        }
        val first = signatures?.firstOrNull() ?: return null
        MessageDigest.getInstance("SHA-1").digest(first.toByteArray())
            .joinToString(":") { "%02X".format(it) }
    }.getOrNull()

    private companion object {
        const val TAG = "SpotifyAuth"
    }
}
