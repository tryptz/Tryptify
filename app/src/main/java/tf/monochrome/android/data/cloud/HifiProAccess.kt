// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.data.cloud

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tf.monochrome.android.data.api.ApiServer
import tf.monochrome.android.data.api.ApiServerAccess
import tf.monochrome.android.data.api.ApiServerProber
import tf.monochrome.android.data.api.ApiServers
import tf.monochrome.android.data.auth.SupabaseAuthManager
import tf.monochrome.android.data.preferences.PreferencesManager
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps a HiFi Pro subscriber's TrypT HiFi working (tryptify-servers'
 * cloud/src/hifi.ts, trypt-hifi's lib/hifi-pass.ts).
 *
 * While the listener is signed in and has HiFi Pro, it asks Cloud for a pass
 * and keeps it as TrypT HiFi's access key ([ApiServerAccess], the place a
 * server's password goes: device-local, never synced, sent only to that
 * server's origin), puts the server under Settings › Connections, and asks for
 * the next pass before this one ends ([PASS_RENEW_BEFORE_MS]). When HiFi Pro
 * ends, or the listener signs out, the pass goes, and the server too if HiFi
 * Pro is what put it there ([PreferencesManager.hifiProServer]). A server the
 * listener added by hand, with a password of their own, is never touched.
 *
 * The clock is checked every [CHECK_EVERY_MS] rather than slept on until the
 * pass's end: a sleeping phone does not count the time it sleeps, so a long
 * wait would wake past the pass's end.
 */
@Singleton
class HifiProAccess @Inject constructor(
    private val cloud: CloudRepository,
    private val auth: SupabaseAuthManager,
    private val access: ApiServerAccess,
    private val prober: ApiServerProber,
    private val preferences: PreferencesManager,
) {
    private val _status = MutableStateFlow<HifiProStatus?>(null)

    /** The last status Cloud gave; null before the first answer, or signed out. */
    val status: StateFlow<HifiProStatus?> = _status.asStateFlow()

    private val lock = Mutex()

    /** When the pass in use ends, epoch millis; 0 with none. */
    @Volatile private var passEndsAt = 0L

    /** When to ask Cloud again, epoch millis. */
    @Volatile private var nextCheckAt = 0L

    fun start(scope: CoroutineScope) {
        scope.launch {
            auth.userProfile.map { it?.id }.distinctUntilChanged().collectLatest { userId ->
                if (userId == null) {
                    lock.withLock { endAccess() }
                    _status.value = null
                    return@collectLatest
                }
                nextCheckAt = 0L
                while (true) {
                    if (System.currentTimeMillis() >= nextCheckAt) refresh()
                    delay(CHECK_EVERY_MS)
                }
            }
        }
    }

    /**
     * Asks Cloud now and brings the pass and the server in line with what it
     * says. Called on a schedule, and by the HiFi Pro page after a payment
     * or a code.
     */
    suspend fun refresh(): HifiProStatus? = lock.withLock {
        val status = cloud.hifiStatus().getOrElse { e ->
            Log.w(TAG, "status: ${e.javaClass.simpleName}")
            nextCheckAt = retryAt(System.currentTimeMillis())
            return@withLock _status.value
        }
        _status.value = status
        if (!status.active || !status.ready) {
            endAccess()
            nextCheckAt = System.currentTimeMillis() + IDLE_CHECK_MS
            return@withLock status
        }
        val pass = cloud.hifiPass().getOrElse { e ->
            Log.w(TAG, "pass: ${e.javaClass.simpleName}")
            nextCheckAt = retryAt(System.currentTimeMillis())
            return@withLock status
        }
        usePass(pass)
        passEndsAt = runCatching { Instant.parse(pass.expiresAt).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
        nextCheckAt = renewAt(passEndsAt, System.currentTimeMillis())
        status
    }

    /** [pass] as TrypT HiFi's key, and the server under Connections, unless it is the listener's own. */
    private suspend fun usePass(pass: HifiProPass) {
        val url = ApiServers.normalizeUrl(pass.server) ?: return
        val ours = preferences.hifiProServer.first()
        val listed = preferences.apiServers.first().firstOrNull { it.url.equals(url, ignoreCase = true) }
        // Listed already, and not by HiFi Pro: the listener's own, with their
        // own password. Leave it as it is.
        if (listed != null && ours != listed.url) return
        if (ours != null && ours != url) forget(ours)
        access.set(url, pass.pass)
        if (listed == null) {
            val probe = prober.probe(url)
            preferences.setApiServers(
                preferences.apiServers.first() +
                    ApiServer(url = url, services = probe.services, checkedAt = System.currentTimeMillis(), stemDevice = probe.stemDevice),
            )
        }
        preferences.setHifiProServer(url)
    }

    /** HiFi Pro is over (or signed out): its pass and the server it added go. */
    private suspend fun endAccess() {
        passEndsAt = 0L
        preferences.hifiProServer.first()?.let { forget(it) }
    }

    private suspend fun forget(url: String) {
        access.set(url, null)
        preferences.setApiServers(preferences.apiServers.first().filterNot { it.url.equals(url, ignoreCase = true) })
        preferences.setHifiProServer(null)
    }

    companion object {
        private const val TAG = "HifiPro"

        /** How often the clock is looked at. */
        const val CHECK_EVERY_MS = 15 * 60_000L

        /** A new pass is asked for this long before the one in use ends. */
        const val PASS_RENEW_BEFORE_MS = 60 * 60_000L

        /** Without HiFi Pro, Cloud is asked again this often (a payment made in a browser shows up by itself). */
        const val IDLE_CHECK_MS = 6 * 60 * 60_000L

        /** After a failure (no network, Cloud down), asked again this soon. */
        const val RETRY_MS = 15 * 60_000L

        /** When to ask for the next pass: [PASS_RENEW_BEFORE_MS] before [passEndsAt], never before [now]. */
        fun renewAt(passEndsAt: Long, now: Long): Long = maxOf(now, passEndsAt - PASS_RENEW_BEFORE_MS)

        fun retryAt(now: Long): Long = now + RETRY_MS
    }
}
