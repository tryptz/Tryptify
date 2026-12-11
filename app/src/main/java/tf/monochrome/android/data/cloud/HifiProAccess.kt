// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.data.cloud

import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import tf.monochrome.android.data.api.ApiServer
import tf.monochrome.android.data.api.ApiServerAccess
import tf.monochrome.android.data.api.ApiServerProber
import tf.monochrome.android.data.auth.SupabaseAuthManager
import tf.monochrome.android.data.preferences.PreferencesManager
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps a Tryptify Stream subscriber's TrypT HiFi working (tryptify-servers'
 * cloud/src/hifi.ts, trypt-hifi's lib/hifi-pass.ts).
 *
 * While the listener is signed in and has Tryptify Stream, it asks Cloud for a pass
 * and keeps it as TrypT HiFi's access key ([ApiServerAccess], the place a
 * server's password goes: device-local, never synced, sent only to that
 * server's origin), puts the server under Settings › Connections, and asks for
 * the next pass before this one ends. When Tryptify Stream has been over for a day,
 * or the listener signs out, the pass goes, and the server too if Tryptify Stream is
 * what put it there ([PreferencesManager.hifiProServer]). A server the
 * listener has with a password of their own is never touched. The rules
 * themselves are [HifiProRules] and [HifiProEntry].
 *
 * Signed out means Supabase said so, or the listener signed out in the app.
 * A session still being read at launch, or one that could not be renewed
 * with no network, changes nothing: the pass saved is used until it ends.
 *
 * The clock is checked every [CHECK_EVERY_MS] rather than slept on until the
 * pass's end: a sleeping phone does not count the time it sleeps, so a long
 * wait would wake past the pass's end. For the same reason it is checked when
 * the app comes to the front, and a pass TrypT HiFi refuses is renewed there
 * and then ([renewAfterRefusal]).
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

    /**
     * The last status Cloud gave, the one kept from the last launch until it
     * answers; null with none, or signed out.
     */
    val status: StateFlow<HifiProStatus?> = _status.asStateFlow()

    private val _connected = MutableStateFlow(false)

    /** TrypT HiFi is under Connections and answers, by Tryptify Stream's pass or the listener's own password. */
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    /** Why Cloud's last answer was none; null once it has answered. For the page to word. */
    @Volatile var lastFailure: Throwable? = null
        private set

    private val lock = Mutex()
    private val entry = HifiProEntry(PhoneStore())
    private val codec = Json { ignoreUnknownKeys = true }

    /** Ends the wait between two looks at the clock. */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    // Read and written under [lock].
    private var saved: HifiProSaved? = null
    private var loaded = false
    private var lastRefusalAt = 0L

    /** When to ask Cloud again, epoch millis. */
    @Volatile private var nextCheckAt = 0L

    /** The server is being asked what it serves, under [lock]: a refusal now is not answered with another pass. */
    @Volatile private var probing = false

    fun start(scope: CoroutineScope) {
        scope.launch {
            lock.withLock { load() }
            who().collectLatest { signed ->
                when (signed) {
                    HifiProRules.Signed.Out -> lock.withLock { endAccess() }
                    is HifiProRules.Signed.In -> {
                        // Another account's Tryptify Stream is never this one's.
                        lock.withLock { if (saved.let { it != null && it.user != signed.userId }) endAccess() }
                        nextCheckAt = 0L
                        while (true) {
                            if (System.currentTimeMillis() >= nextCheckAt) refresh()
                            withTimeoutOrNull(CHECK_EVERY_MS) { wake.receive() }
                        }
                    }
                }
            }
        }
        // The app coming to the front: a phone that slept past the pass's end
        // asks now, not at the end of a wait it has barely begun.
        scope.launch(Dispatchers.Main) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) wake.trySend(Unit) },
            )
        }
    }

    /**
     * Asks Cloud now and brings the pass and the server in line with what it
     * says. Called on a schedule, and by the Tryptify Stream page after a payment
     * or a code.
     */
    suspend fun refresh(): HifiProStatus? = lock.withLock { refreshLocked(newPass = false) }

    /**
     * TrypT HiFi refused a request that carried [sent] as its pass (ended
     * while the phone slept, or not renewed in time). Asks Cloud for another,
     * once however many requests were refused together, and says whether
     * there is a different pass to send the request again with. Blocks its
     * caller for as long as Cloud takes.
     */
    suspend fun renewAfterRefusal(sent: String): Boolean {
        if (probing) return false
        return withTimeoutOrNull(REFUSAL_WAIT_MS) {
            lock.withLock {
                val server = preferences.hifiProServer.first() ?: return@withLock false
                val renewed = { access.passwordFor(server).let { HifiProRules.isPass(it) && it != sent } }
                // Another refused request got here first.
                if (renewed()) return@withLock true
                val now = System.currentTimeMillis()
                if (!HifiProRules.mayRenewAfterRefusal(lastRefusalAt, now)) return@withLock false
                lastRefusalAt = now
                refreshLocked(newPass = true)
                renewed()
            }
        } ?: false
    }

    /** Who is signed in, each time that changes; nothing while it is not known ([HifiProRules.signed]). */
    private fun who(): Flow<HifiProRules.Signed> {
        var profileSeen = false
        return combine(auth.supabase.auth.sessionStatus, auth.userProfile) { session, profile ->
            if (profile != null) profileSeen = true
            when (session) {
                is SessionStatus.Authenticated ->
                    HifiProRules.signed(HifiProRules.Session.AUTHENTICATED, session.session.user?.id, profile?.id, profileSeen)
                is SessionStatus.NotAuthenticated ->
                    HifiProRules.signed(HifiProRules.Session.NOT_AUTHENTICATED, null, profile?.id, profileSeen)
                is SessionStatus.RefreshFailure ->
                    HifiProRules.signed(HifiProRules.Session.REFRESH_FAILED, null, profile?.id, profileSeen)
                else -> HifiProRules.signed(HifiProRules.Session.INITIALIZING, null, profile?.id, profileSeen)
            }
        }.filterNotNull().distinctUntilChanged()
    }

    /** The account Cloud is being asked as. */
    private fun currentUser(): String? =
        runCatching { auth.supabase.auth.currentUserOrNull()?.id }.getOrNull() ?: auth.userProfile.value?.id

    /** [newPass]: ask for a pass even while the one saved has hours left. */
    private suspend fun refreshLocked(newPass: Boolean): HifiProStatus? {
        load()
        val user = currentUser() ?: return _status.value
        val now = System.currentTimeMillis()
        val status = cloud.hifiStatus().getOrElse { e ->
            Log.w(TAG, "status: ${e.javaClass.simpleName}")
            lastFailure = e
            nextCheckAt = retryAt(now)
            return _status.value
        }
        lastFailure = null
        // The account changed while Cloud was asked: the answer is the other one's.
        if (currentUser() != user) return _status.value
        _status.value = status
        var state = (saved?.takeIf { it.user == user } ?: HifiProSaved(user)).copy(status = status)

        if (!status.active || !status.ready) {
            val lapse = HifiProRules.onInactive(holding = preferences.hifiProServer.first() != null, state.lapsedSince, now)
            if (!lapse.keep) entry.end()
            save(state.copy(lapsedSince = lapse.lapsedSince, passEndsAt = if (lapse.keep) state.passEndsAt else 0L))
            _connected.value = entry.connected()
            nextCheckAt = lapse.nextCheckAt
            return status
        }
        state = state.copy(lapsedSince = 0L)

        val server = preferences.hifiProServer.first()
        if (!newPass && !HifiProRules.needsPass(state.passEndsAt, now, server?.let { access.passwordFor(it) }, entry.connected())) {
            save(state)
            _connected.value = true
            nextCheckAt = renewAt(state.passEndsAt, now)
            return status
        }
        val pass = cloud.hifiPass().getOrElse { e ->
            Log.w(TAG, "pass: ${e.javaClass.simpleName}")
            save(state)
            nextCheckAt = retryAt(now)
            return status
        }
        if (currentUser() != user) return _status.value
        // The pass's life is counted from when Cloud handed it over, not from after the server was asked.
        val endsAt = HifiProRules.passEndsAt(pass.expiresAt, pass.serverTime, System.currentTimeMillis())
        probing = true
        val outcome = try {
            entry.use(pass, System.currentTimeMillis()) { prober.probe(it) }
        } finally {
            probing = false
        }
        val after = System.currentTimeMillis()
        when (outcome) {
            HifiProEntry.Outcome.CONNECTED, HifiProEntry.Outcome.NO_SERVICES -> {
                save(state.copy(passEndsAt = endsAt))
                // A server that said nothing of what it serves is asked again soon, not in a day.
                nextCheckAt = if (outcome == HifiProEntry.Outcome.CONNECTED) renewAt(endsAt, after) else minOf(renewAt(endsAt, after), retryAt(after))
            }
            // Nothing of Tryptify Stream's to renew: looked at again as often as without it.
            HifiProEntry.Outcome.LISTENERS_OWN, HifiProEntry.Outcome.BAD_ADDRESS -> {
                save(state.copy(passEndsAt = 0L))
                nextCheckAt = after + IDLE_CHECK_MS
            }
        }
        _connected.value = outcome == HifiProEntry.Outcome.CONNECTED || outcome == HifiProEntry.Outcome.LISTENERS_OWN
        return status
    }

    /** Signed out, or another account: the pass, the server Tryptify Stream added and what was kept all go. */
    private suspend fun endAccess() {
        load()
        entry.end()
        save(null)
        _status.value = null
        _connected.value = false
    }

    /** What the last launch kept, once: Home says "Stream" from it before Cloud has answered. */
    private suspend fun load() {
        if (loaded) return
        saved = preferences.hifiProState.first()?.let { runCatching { codec.decodeFromString(HifiProSaved.serializer(), it) }.getOrNull() }
        loaded = true
        _status.value = saved?.status
        _connected.value = entry.connected()
    }

    private suspend fun save(state: HifiProSaved?) {
        if (state == saved) return
        saved = state
        preferences.setHifiProState(state?.let { codec.encodeToString(HifiProSaved.serializer(), it) })
    }

    /** [HifiProEntry]'s phone: the marker and the list in the preferences, the key in [ApiServerAccess]. */
    private inner class PhoneStore : HifiProStore {
        override suspend fun marker(): String? = preferences.hifiProServer.first()
        override suspend fun setMarker(url: String?) = preferences.setHifiProServer(url)
        override suspend fun servers(): List<ApiServer> = preferences.apiServers.first()
        override suspend fun setServers(servers: List<ApiServer>) = preferences.setApiServers(servers)
        override fun keyFor(url: String): String? = access.passwordFor(url)
        override suspend fun setKey(url: String, key: String?) = access.set(url, key)
    }

    companion object {
        private const val TAG = "HifiPro"

        /** How often the clock is looked at. */
        const val CHECK_EVERY_MS = 15 * 60_000L

        /** A new pass is asked for this long before the one in use ends. */
        const val PASS_RENEW_BEFORE_MS = HifiProRules.PASS_RENEW_BEFORE_MS

        /** Without Tryptify Stream, Cloud is asked again this often (a payment made in a browser shows up by itself). */
        const val IDLE_CHECK_MS = HifiProRules.IDLE_CHECK_MS

        /** After a failure (no network, Cloud down), asked again this soon. */
        const val RETRY_MS = HifiProRules.RETRY_MS

        /** How long a refused request waits for the new pass before it gives up. */
        private const val REFUSAL_WAIT_MS = 20_000L

        /** When to ask for the next pass: [PASS_RENEW_BEFORE_MS] before [passEndsAt], never before [now]. */
        fun renewAt(passEndsAt: Long, now: Long): Long = HifiProRules.renewAt(passEndsAt, now)

        fun retryAt(now: Long): Long = HifiProRules.retryAt(now)
    }
}
