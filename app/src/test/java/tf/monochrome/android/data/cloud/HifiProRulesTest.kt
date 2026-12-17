package tf.monochrome.android.data.cloud

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.data.api.ApiServer
import tf.monochrome.android.data.api.ApiService
import tf.monochrome.android.data.api.ProbeResult
import tf.monochrome.android.data.cloud.HifiProEntry.Outcome
import tf.monochrome.android.data.cloud.HifiProRules.Session
import tf.monochrome.android.data.cloud.HifiProRules.Signed

/**
 * What Tryptify Stream does with TrypT HiFi's place under Settings › Connections
 * ([HifiProEntry]) and when ([HifiProRules]): whose an entry is, what is
 * written and in which order, what a sign-out takes out, and what counts as
 * one. Each test is a fault that was found by reading the first build.
 */
class HifiProRulesTest {

    private val server = "https://hifi.example"
    private val pass = HifiProPass(pass = "hp2.payload.signature", expiresAt = "2026-12-11T12:00:00.000Z", server = server)
    private val catalogues = setOf(ApiService.QOBUZ, ApiService.DEEZER)
    private val now = 1_800_000_000_000L
    private val hour = 60 * 60_000L

    /** The phone, in memory, with everything written to it in order. */
    private class FakeStore(
        var marker: String? = null,
        var servers: List<ApiServer> = emptyList(),
        val keys: MutableMap<String, String> = mutableMapOf(),
    ) : HifiProStore {
        val written = mutableListOf<String>()

        override suspend fun marker(): String? = marker
        override suspend fun setMarker(url: String?) {
            marker = url
            written += "marker=$url"
        }
        override suspend fun servers(): List<ApiServer> = servers
        override suspend fun setServers(servers: List<ApiServer>) {
            this.servers = servers
            written += "servers=${servers.map { it.url }}"
        }
        override fun keyFor(url: String): String? = keys[url.lowercase()]
        override suspend fun setKey(url: String, key: String?) {
            if (key == null) keys.remove(url.lowercase()) else keys[url.lowercase()] = key
            written += "key=${key?.take(4)}"
        }
    }

    private var probes = 0
    private fun answering(services: Set<ApiService>): suspend (String) -> ProbeResult = { url ->
        probes++
        ProbeResult(url = url, services = services, reasons = emptyMap())
    }

    private fun use(store: FakeStore, probe: suspend (String) -> ProbeResult = answering(catalogues)): Outcome =
        runBlocking { HifiProEntry(store).use(pass, now, probe) }

    // ── Whose the entry is ──

    @Test
    fun `a first pass adds the server, the marker written before the pass`() {
        val store = FakeStore()
        assertEquals(Outcome.CONNECTED, use(store))
        assertEquals(server, store.marker)
        assertEquals(pass.pass, store.keys[server])
        assertEquals(listOf(server), store.servers.map { it.url })
        assertEquals(catalogues, store.servers.single().services)
        // A sign-out between the two writes must still find what to take
        // out, so the marker is there before the pass is.
        assertEquals(listOf("marker=$server", "key=hp2.", "servers=[$server]"), store.written)
    }

    @Test
    fun `a server that came with settings sync is taken as Tryptify Stream's`() {
        // A second phone, or a reinstall: the list is synced, the marker and
        // the pass are not. Left as "the listener's own", it never got a pass.
        val store = FakeStore(servers = listOf(ApiServer(server, catalogues)))
        assertEquals(Outcome.CONNECTED, use(store))
        assertEquals(server, store.marker)
        assertEquals(pass.pass, store.keys[server])
        assertEquals(1, store.servers.size)
        // What the other phone found on it is kept; it is not asked again.
        assertEquals(0, probes)
    }

    @Test
    fun `a pass left from before is Tryptify Stream's too`() {
        val store = FakeStore(servers = listOf(ApiServer(server, catalogues)), keys = mutableMapOf(server to "hp2.old.pass"))
        assertEquals(Outcome.CONNECTED, use(store))
        assertEquals(server, store.marker)
        assertEquals(pass.pass, store.keys[server])
    }

    @Test
    fun `a server with the listener's own password is never touched`() {
        val store = FakeStore(servers = listOf(ApiServer(server, catalogues)), keys = mutableMapOf(server to "their password"))
        assertEquals(Outcome.LISTENERS_OWN, use(store))
        assertNull(store.marker)
        assertEquals("their password", store.keys[server])
        assertTrue(store.written.isEmpty())

        // The end of Tryptify Stream leaves it where it is.
        runBlocking { HifiProEntry(store).end() }
        assertEquals(listOf(server), store.servers.map { it.url })
        assertEquals("their password", store.keys[server])
    }

    @Test
    fun `a password typed over Tryptify Stream's entry makes it the listener's`() {
        val store = FakeStore(marker = server, servers = listOf(ApiServer(server, catalogues)), keys = mutableMapOf(server to "their password"))
        assertEquals(Outcome.LISTENERS_OWN, use(store))
        assertNull(store.marker)
        runBlocking { HifiProEntry(store).end() }
        assertEquals(1, store.servers.size)
        assertEquals("their password", store.keys[server])
    }

    @Test
    fun `the entry is found under the spelling it is listed with`() {
        val listed = "https://HiFi.example"
        val store = FakeStore(servers = listOf(ApiServer(listed, catalogues)))
        assertEquals(Outcome.CONNECTED, use(store))
        assertEquals(listed, store.marker)
        assertEquals(1, store.servers.size)
        runBlocking { HifiProEntry(store).end() }
        assertTrue(store.servers.isEmpty())
        assertTrue(store.keys.isEmpty())
    }

    // ── What the server serves ──

    @Test
    fun `a server that answers nothing is not listed, and is asked again`() {
        val store = FakeStore()
        assertEquals(Outcome.NO_SERVICES, use(store, answering(emptySet())))
        // Nothing that would sit under Connections looking set up.
        assertTrue(store.servers.isEmpty())
        // The pass and the marker stay, so the next try is asked with it and a sign-out clears it.
        assertEquals(server, store.marker)
        assertEquals(pass.pass, store.keys[server])

        assertEquals(Outcome.CONNECTED, use(store))
        assertEquals(2, probes)
        assertEquals(catalogues, store.servers.single().services)
    }

    @Test
    fun `an entry listed with nothing found is asked again`() {
        val store = FakeStore(marker = server, servers = listOf(ApiServer(server)), keys = mutableMapOf(server to "hp2.old.pass"))
        assertEquals(Outcome.NO_SERVICES, use(store, answering(emptySet())))
        assertEquals(Outcome.CONNECTED, use(store))
        assertEquals(2, probes)
        assertEquals(catalogues, store.servers.single().services)
        assertEquals(now, store.servers.single().checkedAt)
    }

    @Test
    fun `an entry with its services is not asked again`() {
        val store = FakeStore(marker = server, servers = listOf(ApiServer(server, catalogues)), keys = mutableMapOf(server to "hp2.old.pass"))
        assertEquals(Outcome.CONNECTED, use(store))
        assertEquals(0, probes)
        assertEquals(pass.pass, store.keys[server])
    }

    @Test
    fun `a server listed while it was being asked is not listed twice`() {
        // Settings sync landing during the probe used to leave two entries.
        val store = FakeStore()
        val other = ApiServer("https://other.example", setOf(ApiService.TIDAL))
        val outcome = use(store) { url ->
            store.servers = listOf(other, ApiServer(url))
            ProbeResult(url = url, services = catalogues, reasons = emptyMap())
        }
        assertEquals(Outcome.CONNECTED, outcome)
        assertEquals(listOf(other.url, server), store.servers.map { it.url })
        assertEquals(catalogues, store.servers.last().services)
        // The listener's order and their other servers are as they were.
        assertEquals(other, store.servers.first())
    }

    @Test
    fun `an address that is none changes nothing`() {
        val store = FakeStore()
        val outcome = runBlocking { HifiProEntry(store).use(pass.copy(server = "not an address"), now, answering(catalogues)) }
        assertEquals(Outcome.BAD_ADDRESS, outcome)
        assertTrue(store.written.isEmpty())
    }

    // ── The end ──

    @Test
    fun `the end takes out the pass and the entry, and only those`() {
        val other = ApiServer("https://other.example", setOf(ApiService.TIDAL))
        val store = FakeStore(servers = listOf(other), keys = mutableMapOf(other.url to "theirs"))
        use(store)
        runBlocking { HifiProEntry(store).end() }
        assertNull(store.marker)
        assertEquals(listOf(other), store.servers)
        assertEquals(mapOf(other.url to "theirs"), store.keys.toMap())
    }

    @Test
    fun `the end clears a pass whose entry never reached the list`() {
        // A sign-out while the server was still being asked: the pass was
        // saved, the entry not yet. It used to stay on the phone.
        val store = FakeStore()
        use(store, answering(emptySet()))
        assertEquals(pass.pass, store.keys[server])
        runBlocking { HifiProEntry(store).end() }
        assertTrue(store.keys.isEmpty())
        assertNull(store.marker)
    }

    @Test
    fun `with nothing of Tryptify Stream's the end writes nothing`() {
        val store = FakeStore(servers = listOf(ApiServer(server, catalogues)))
        runBlocking { HifiProEntry(store).end() }
        assertTrue(store.written.isEmpty())
        assertEquals(1, store.servers.size)
    }

    @Test
    fun `a server that moved takes the old entry with it`() {
        val old = "https://old.example"
        val store = FakeStore(marker = old, servers = listOf(ApiServer(old, catalogues)), keys = mutableMapOf(old to "hp2.old.pass"))
        assertEquals(Outcome.CONNECTED, use(store))
        assertEquals(listOf(server), store.servers.map { it.url })
        assertEquals(mapOf(server to pass.pass), store.keys.toMap())
        assertEquals(server, store.marker)
    }

    @Test
    fun `connected means listed by Tryptify Stream with something found`() {
        val entry = { store: FakeStore -> runBlocking { HifiProEntry(store).connected() } }
        assertFalse(entry(FakeStore()))
        assertFalse(entry(FakeStore(marker = server)))
        assertFalse(entry(FakeStore(marker = server, servers = listOf(ApiServer(server)))))
        assertTrue(entry(FakeStore(marker = server, servers = listOf(ApiServer(server, catalogues)))))
    }

    // ── Who is signed in ──

    @Test
    fun `a session not yet known is never a sign-out`() {
        // Every launch starts here; taken for a sign-out, it took the server
        // and the pass out and put them back, each time.
        assertNull(HifiProRules.signed(Session.INITIALIZING, null, null, profileSeen = false))
        // No network at launch and a token too old to use: still not a sign-out.
        assertNull(HifiProRules.signed(Session.REFRESH_FAILED, null, null, profileSeen = false))
        assertNull(HifiProRules.signed(Session.REFRESH_FAILED, null, "user", profileSeen = true))
        assertNull(HifiProRules.signed(Session.INITIALIZING, null, "user", profileSeen = true))
    }

    @Test
    fun `signed in is the session's account, signed out is Supabase's word or the app's`() {
        // The session is back before the app has published the profile.
        assertEquals(Signed.In("user"), HifiProRules.signed(Session.AUTHENTICATED, "user", null, profileSeen = false))
        assertEquals(Signed.In("user"), HifiProRules.signed(Session.AUTHENTICATED, "user", "user", profileSeen = true))
        assertNull(HifiProRules.signed(Session.AUTHENTICATED, null, null, profileSeen = false))

        assertEquals(Signed.Out, HifiProRules.signed(Session.NOT_AUTHENTICATED, null, null, profileSeen = false))
        assertEquals(Signed.Out, HifiProRules.signed(Session.NOT_AUTHENTICATED, null, "user", profileSeen = true))
        // Signed out in the app while Supabase could not be told: out all the same.
        assertEquals(Signed.Out, HifiProRules.signed(Session.AUTHENTICATED, "user", null, profileSeen = true))
    }

    // ── When Cloud is asked ──

    @Test
    fun `a pass with hours left is not asked for again`() {
        val ends = now + 10 * hour
        assertFalse(HifiProRules.needsPass(ends, now, "hp2.a.b", listedWithServices = true))
        // Within the hour before its end, or past it.
        assertTrue(HifiProRules.needsPass(now + hour, now, "hp2.a.b", listedWithServices = true))
        assertTrue(HifiProRules.needsPass(now - hour, now, "hp2.a.b", listedWithServices = true))
        assertTrue(HifiProRules.needsPass(0L, now, "hp2.a.b", listedWithServices = true))
        // No pass on the phone, or the server not under Connections yet.
        assertTrue(HifiProRules.needsPass(ends, now, null, listedWithServices = true))
        assertTrue(HifiProRules.needsPass(ends, now, "their password", listedWithServices = true))
        assertTrue(HifiProRules.needsPass(ends, now, "hp2.a.b", listedWithServices = false))
    }

    @Test
    fun `a pass's end is counted from how long Cloud gave it`() {
        val expires = "2026-12-11T12:00:00.000Z"
        val expiresAt = java.time.Instant.parse(expires).toEpochMilli()
        val cloudNow = expiresAt - 24 * hour
        // A phone two hours slow: the pass still has a day, by the phone's own clock.
        val slow = cloudNow - 2 * hour
        assertEquals(slow + 24 * hour, HifiProRules.passEndsAt(expires, cloudNow, slow))
        // A phone a day fast does not think the pass has ended already.
        val fast = cloudNow + 24 * hour
        assertEquals(fast + 24 * hour, HifiProRules.passEndsAt(expires, cloudNow, fast))
        // Cloud sent no date: the time it named, as before.
        assertEquals(expiresAt, HifiProRules.passEndsAt(expires, null, slow))
        // Never longer than a pass lasts, and never in the past.
        assertEquals(now + HifiProRules.MAX_PASS_MS, HifiProRules.passEndsAt(expires, expiresAt - 90 * 24 * hour, now))
        assertEquals(now, HifiProRules.passEndsAt(expires, expiresAt + hour, now))
        // A time that cannot be read: renewed at the next look.
        assertEquals(now, HifiProRules.passEndsAt("soon", cloudNow, now))
    }

    @Test
    fun `an answer's date is read, and anything else is none`() {
        assertEquals(
            java.time.Instant.parse("2026-12-10T12:00:00Z").toEpochMilli(),
            HifiProRules.httpDate("Thu, 10 Dec 2026 12:00:00 GMT"),
        )
        assertNull(HifiProRules.httpDate(null))
        assertNull(HifiProRules.httpDate("yesterday"))
    }

    @Test
    fun `Tryptify Stream said over keeps the server for a day, asked again soon`() {
        // A renewal's payment arrives after the period has ended. The first
        // "over" used to take the server out and wait six hours.
        val first = HifiProRules.onInactive(holding = true, lapsedSince = 0L, now = now)
        assertTrue(first.keep)
        assertEquals(now, first.lapsedSince)
        assertEquals(now + HifiProRules.RETRY_MS, first.nextCheckAt)

        val later = HifiProRules.onInactive(holding = true, lapsedSince = now, now = now + 23 * hour)
        assertTrue(later.keep)
        assertEquals(now, later.lapsedSince)

        val over = HifiProRules.onInactive(holding = true, lapsedSince = now, now = now + 24 * hour)
        assertFalse(over.keep)
        assertEquals(0L, over.lapsedSince)
        assertEquals(now + 24 * hour + HifiProRules.IDLE_CHECK_MS, over.nextCheckAt)

        // Never had it: nothing to keep, and no hurry.
        val none = HifiProRules.onInactive(holding = false, lapsedSince = 0L, now = now)
        assertFalse(none.keep)
        assertEquals(now + HifiProRules.IDLE_CHECK_MS, none.nextCheckAt)

        // A clock put back does not keep it for ever: the day starts again from now.
        val back = HifiProRules.onInactive(holding = true, lapsedSince = now + 48 * hour, now = now)
        assertEquals(now, back.lapsedSince)
    }

    @Test
    fun `a refused pass is answered once, and not for a password`() {
        assertTrue(HifiProRules.mayAnswerRefusal("hp2.a.b", isRetry = false))
        // The request that went again with the new pass and was refused again stops there.
        assertFalse(HifiProRules.mayAnswerRefusal("hp2.a.b", isRetry = true))
        // A 401 from a server with a password, or from one sent no key at all.
        assertFalse(HifiProRules.mayAnswerRefusal("their password", isRetry = false))
        assertFalse(HifiProRules.mayAnswerRefusal(null, isRetry = false))

        // However many requests are refused, Cloud is asked once a minute at most.
        assertTrue(HifiProRules.mayRenewAfterRefusal(lastAt = 0L, now = now))
        assertFalse(HifiProRules.mayRenewAfterRefusal(lastAt = now, now = now + 30_000L))
        assertTrue(HifiProRules.mayRenewAfterRefusal(lastAt = now, now = now + 60_000L))
    }
}
