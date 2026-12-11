// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.data.cloud

import kotlinx.serialization.Serializable
import tf.monochrome.android.data.api.ApiServer
import tf.monochrome.android.data.api.ApiServers
import tf.monochrome.android.data.api.ProbeResult
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * What [HifiProAccess] decides, apart from what it reads and writes, so each
 * rule can be held by a test (HifiProRulesTest) with no phone.
 */
internal object HifiProRules {

    /** How a pass begins (tryptify-servers' cloud/src/hifi.ts, `PASS_PREFIX`). */
    const val PASS_PREFIX = "hp2."

    /** A new pass is asked for this long before the one in use ends. */
    const val PASS_RENEW_BEFORE_MS = 60 * 60_000L

    /** Without Tryptify Stream, Cloud is asked again this often (a payment made in a browser shows up by itself). */
    const val IDLE_CHECK_MS = 6 * 60 * 60_000L

    /** After a failure (no network, Cloud down), asked again this soon. */
    const val RETRY_MS = 15 * 60_000L

    /**
     * How long TrypT HiFi stays under Connections after Cloud first says HiFi
     * Pro is over. A renewal's payment arrives after the period it renews has
     * ended, so the first "over" is usually a payment on its way.
     */
    const val LAPSE_KEEP_MS = 24 * 60 * 60_000L

    /** No pass is taken to last longer than this, whatever the two clocks say. */
    const val MAX_PASS_MS = 25 * 60 * 60_000L

    /** A refused pass is answered with a new one at most this often. */
    const val REFUSAL_EVERY_MS = 60_000L

    fun isPass(key: String?): Boolean = key != null && key.startsWith(PASS_PREFIX)

    /**
     * Whether the key saved for TrypT HiFi is the listener's own password.
     * That, and not whether the server is in the list, says whose the entry
     * is: the list is synced between a listener's devices and the pass is
     * not, so a second phone finds the server listed with no key at all.
     */
    fun isListenersOwn(savedKey: String?): Boolean = !savedKey.isNullOrBlank() && !isPass(savedKey)

    // ── Who is signed in ──

    /** What Supabase says of the session. */
    enum class Session { AUTHENTICATED, NOT_AUTHENTICATED, INITIALIZING, REFRESH_FAILED }

    sealed interface Signed {
        data class In(val userId: String) : Signed
        data object Out : Signed
    }

    /**
     * Who is signed in, or null while that is not known: the saved session
     * still being read at launch, or a token that could not be renewed with
     * no network. Not known is never signed out, or every launch would take
     * TrypT HiFi out of Connections and put it back.
     *
     * [profileSeen]: the app has shown an account since it started. A session
     * with no profile after that is a sign-out whose goodbye never reached
     * Supabase.
     */
    fun signed(session: Session, sessionUser: String?, profileUser: String?, profileSeen: Boolean): Signed? = when (session) {
        Session.NOT_AUTHENTICATED -> Signed.Out
        Session.AUTHENTICATED -> when {
            profileUser != null -> Signed.In(profileUser)
            profileSeen -> Signed.Out
            sessionUser != null -> Signed.In(sessionUser)
            else -> null
        }
        Session.INITIALIZING, Session.REFRESH_FAILED -> null
    }

    // ── When to ask Cloud again ──

    /** When to ask for the next pass: [PASS_RENEW_BEFORE_MS] before [passEndsAt], never before [now]. */
    fun renewAt(passEndsAt: Long, now: Long): Long = maxOf(now, passEndsAt - PASS_RENEW_BEFORE_MS)

    fun retryAt(now: Long): Long = now + RETRY_MS

    /**
     * When a pass ends by this phone's clock. Counted from how long Cloud
     * gave it ([expiresAt] less [serverNow], the answer's own date) rather
     * than read off [expiresAt]: a phone whose clock is hours out would
     * otherwise renew hours late, or every quarter of an hour.
     */
    fun passEndsAt(expiresAt: String, serverNow: Long?, now: Long): Long {
        val ends = runCatching { Instant.parse(expiresAt).toEpochMilli() }.getOrNull() ?: return now
        if (serverNow == null) return ends
        return now + (ends - serverNow).coerceIn(0L, MAX_PASS_MS)
    }

    /** An HTTP `Date` header as epoch millis, or null. */
    fun httpDate(header: String?): Long? = header?.let {
        runCatching { ZonedDateTime.parse(it.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
    }

    /**
     * Whether Cloud has to be asked for a pass: not while the one saved has
     * more than [PASS_RENEW_BEFORE_MS] left and the server is under
     * Connections with something found on it.
     */
    fun needsPass(passEndsAt: Long, now: Long, savedKey: String?, listedWithServices: Boolean): Boolean =
        !isPass(savedKey) || !listedWithServices || passEndsAt - now <= PASS_RENEW_BEFORE_MS

    data class Lapse(
        /** TrypT HiFi stays under Connections for now. */
        val keep: Boolean,
        /** Since when Cloud has said "over" while it is kept; 0 once it is not. */
        val lapsedSince: Long,
        val nextCheckAt: Long,
    )

    /**
     * Cloud says Tryptify Stream is not on. While this phone still [holding] its
     * entry, it is kept for [LAPSE_KEEP_MS] from the first such answer and
     * Cloud is asked again soon; after that it goes.
     */
    fun onInactive(holding: Boolean, lapsedSince: Long, now: Long): Lapse {
        if (!holding) return Lapse(keep = false, lapsedSince = 0L, nextCheckAt = now + IDLE_CHECK_MS)
        // A clock put back would otherwise keep it for ever.
        val since = if (lapsedSince in 1..now) lapsedSince else now
        return if (now - since < LAPSE_KEEP_MS) Lapse(keep = true, lapsedSince = since, nextCheckAt = retryAt(now))
        else Lapse(keep = false, lapsedSince = 0L, nextCheckAt = now + IDLE_CHECK_MS)
    }

    /**
     * Whether a 401 is one to answer with a new pass: the request carried a
     * pass ([sentKey], so it went to TrypT HiFi and nowhere else), and it is
     * not already the second try.
     */
    fun mayAnswerRefusal(sentKey: String?, isRetry: Boolean): Boolean = isPass(sentKey) && !isRetry

    /** Whether a pass TrypT HiFi refused may be answered by asking Cloud for another now. */
    fun mayRenewAfterRefusal(lastAt: Long, now: Long): Boolean = now - lastAt >= REFUSAL_EVERY_MS || now < lastAt
}

/**
 * What [HifiProAccess] keeps between launches
 * ([tf.monochrome.android.data.preferences.PreferencesManager.hifiProState]):
 * device-local, never synced. With it Home says "Stream" before Cloud has
 * answered, and a pass with hours left is not asked for again.
 */
@Serializable
internal data class HifiProSaved(
    /** The account it is for; another account never uses it. */
    val user: String,
    val status: HifiProStatus? = null,
    /** When the pass in use ends, epoch millis by this phone's clock; 0 with none. */
    val passEndsAt: Long = 0L,
    /** Since when Cloud has said Tryptify Stream is over while the entry is kept; 0 when it has not. */
    val lapsedSince: Long = 0L,
)

/** What [HifiProEntry] reads and writes on the phone; an interface so its rules run in a test. */
internal interface HifiProStore {
    /** The server Tryptify Stream put under Connections; null when it put none. */
    suspend fun marker(): String?
    suspend fun setMarker(url: String?)
    suspend fun servers(): List<ApiServer>
    suspend fun setServers(servers: List<ApiServer>)

    /** The access key saved for [url]'s origin, a pass or a password; null with none. */
    fun keyFor(url: String): String?
    suspend fun setKey(url: String, key: String?)
}

/**
 * TrypT HiFi's place under Settings › Connections for a Tryptify Stream subscriber:
 * the entry, the pass that is its access key, and the marker saying Tryptify Stream
 * put it there.
 */
internal class HifiProEntry(private val store: HifiProStore) {

    enum class Outcome {
        /** Under Connections with the pass, and something was found on it. */
        CONNECTED,

        /** The pass is saved, but the server said nothing of what it serves: asked again soon. */
        NO_SERVICES,

        /** The listener has this server with a password of their own: left as it is. */
        LISTENERS_OWN,

        /** Cloud named an address that is none. */
        BAD_ADDRESS,
    }

    /**
     * [pass] as TrypT HiFi's access key, and the server under Connections.
     * [probe] asks a server what it serves.
     */
    suspend fun use(pass: HifiProPass, now: Long, probe: suspend (String) -> ProbeResult): Outcome {
        val address = ApiServers.normalizeUrl(pass.server) ?: return Outcome.BAD_ADDRESS
        val marker = store.marker()
        // TrypT HiFi moved: the entry at its old address goes.
        if (marker != null && !marker.equals(address, ignoreCase = true)) forget(marker)
        val listed = store.servers().firstOrNull { it.url.equals(address, ignoreCase = true) }
        // The entry as it is listed, so the marker and the key are found under its own spelling.
        val url = listed?.url ?: address
        if (HifiProRules.isListenersOwn(store.keyFor(url))) {
            // Theirs from here on, the marker too, or Tryptify Stream's end would take their server out.
            if (store.marker() != null) store.setMarker(null)
            return Outcome.LISTENERS_OWN
        }
        // The marker before the pass: a sign-out landing between the two then
        // still finds what to take out.
        store.setMarker(url)
        store.setKey(url, pass.pass)
        if (listed != null && listed.services.isNotEmpty()) return Outcome.CONNECTED
        // Not listed, or listed with nothing found on it: asked now, with the
        // pass. An answer of nothing (a timeout, the server restarting) is
        // never kept as what the server serves.
        val found = probe(url)
        if (found.services.isEmpty()) return Outcome.NO_SERVICES
        // Read again: settings sync or the listener may have changed the list
        // while the server was asked.
        val current = store.servers()
        store.setServers(
            if (current.any { it.url.equals(url, ignoreCase = true) }) {
                current.map {
                    if (it.url.equals(url, ignoreCase = true)) it.copy(services = found.services, checkedAt = now, stemDevice = found.stemDevice)
                    else it
                }
            } else {
                current + ApiServer(url = url, services = found.services, checkedAt = now, stemDevice = found.stemDevice)
            },
        )
        return Outcome.CONNECTED
    }

    /** Tryptify Stream is over, or the listener signed out: its pass and the server it added go. */
    suspend fun end() {
        store.marker()?.let { forget(it) }
    }

    /** Whether the entry Tryptify Stream added is under Connections with something found on it. */
    suspend fun connected(): Boolean {
        val marker = store.marker() ?: return false
        return store.servers().any { it.url.equals(marker, ignoreCase = true) && it.services.isNotEmpty() }
    }

    // The marker goes last: stopped half way, the next call finishes the job.
    private suspend fun forget(url: String) {
        store.setKey(url, null)
        val servers = store.servers()
        val kept = servers.filterNot { it.url.equals(url, ignoreCase = true) }
        if (kept.size != servers.size) store.setServers(kept)
        store.setMarker(null)
    }
}
