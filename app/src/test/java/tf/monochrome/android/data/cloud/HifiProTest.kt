package tf.monochrome.android.data.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.ui.pro.ActiveLine
import tf.monochrome.android.ui.pro.HifiProViewModel
import tf.monochrome.android.ui.pro.activeLine
import tf.monochrome.android.ui.pro.providerName
import java.io.File
import java.io.IOException

/**
 * Tryptify Stream's half of the contract with Cloud (`cloud/src/hifi.ts` in
 * tryptz/tryptify-servers): what `/v1/hifi` and `/v1/hifi/pass` answer, the
 * bodies sent, the error codes the page words, and when a pass is renewed.
 */
class HifiProTest {

    /** The app's own Json (AppModule.provideJson). */
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    private val contract = Json.parseToJsonElement(File("src/test/resources/server-contract/cloud.json").readText()).jsonObject
    private fun contractList(key: String) = contract.getValue(key).jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `the status decodes from what the server sends`() {
        val paying = json.decodeFromString<HifiProStatus>(
            """{"active":true,"until":"2027-01-09T12:00:00.000Z","source":"subscription","price":3.99,
               "subscribed":true,"manageable":true,
               "providers":[{"name":"paypal","default":true},{"name":"creem","default":false}],"ready":true}""",
        )
        assertTrue(paying.active && paying.subscribed && paying.manageable && paying.ready)
        assertEquals("2027-01-09T12:00:00.000Z", paying.until)
        assertEquals(listOf("paypal", "creem"), paying.providers.map { it.name })
        assertTrue(paying.providers[0].default)

        // A code for ever: active, no end, nothing to manage.
        val forever = json.decodeFromString<HifiProStatus>(
            """{"active":true,"until":null,"source":"code","price":3.99,"subscribed":false,"manageable":false,"providers":[],"ready":true}""",
        )
        assertTrue(forever.active)
        assertNull(forever.until)
        assertEquals("code", forever.source)

        // Nothing set up yet: every field missing still decodes, as "not active".
        val bare = json.decodeFromString<HifiProStatus>("{}")
        assertFalse(bare.active)
        assertTrue(bare.providers.isEmpty())
        assertFalse(bare.ready)
    }

    @Test
    fun `a pass decodes, and only the shape the server makes counts as one`() {
        val pass = json.decodeFromString<HifiProPass>(
            """{"pass":"hp2.eyJzdWIiOiJ1IiwiZXhwIjoxfQ.c2ln","expiresAt":"2026-12-10T12:00:00.000Z","server":"https://hifi.example"}""",
        )
        assertEquals("https://hifi.example", pass.server)
        assertEquals("2026-12-10T12:00:00.000Z", pass.expiresAt)
        // Cloud's clock is the answer's Date header, never a field of the body.
        assertNull(pass.serverTime)
        assertNull(json.decodeFromString<HifiProPass>("""{"pass":"hp2.a.b","expiresAt":"x","server":"y","serverTime":5}""").serverTime)

        // hp2 is what Cloud signs and TrypT HiFi checks; hp1 was retired, and
        // a listener's own password is never taken for a pass.
        assertTrue(HifiProRules.isPass(pass.pass))
        assertFalse(HifiProRules.isPass("hp1.eyJzdWIiOiJ1In0.c2ln"))
        assertFalse(HifiProRules.isPass("the server's password"))
        assertFalse(HifiProRules.isPass(null))
    }

    @Test
    fun `the bodies sent hold only fields the server reads`() {
        val read = contractList("bodyFields").toSet()
        fun fieldsOf(body: String) = Json.parseToJsonElement(body).jsonObject.keys

        val redeem = json.encodeToString(HifiProRedeemRequest("ABCD-EFGH-JKLM"))
        assertEquals("""{"code":"ABCD-EFGH-JKLM"}""", redeem)
        val checkout = json.encodeToString(HifiProCheckoutRequest("creem"))
        assertEquals("""{"provider":"creem"}""", checkout)
        for (body in listOf(redeem, checkout)) {
            assertTrue(fieldsOf(body).isNotEmpty())
            for (field in fieldsOf(body)) assertTrue("the server reads no \"$field\"", field in read)
        }
        // No choice: no field, and the server takes its default.
        assertEquals("{}", json.encodeToString(HifiProCheckoutRequest()))
    }

    @Test
    fun `every error code the page words is one the server sends`() {
        val sent = contractList("errors")
        for (code in HifiProErrors.ALL) assertTrue("server never sends $code", code in sent)
    }

    @Test
    fun `a failure becomes the code the page words`() {
        assertEquals(HifiProErrors.BAD_CODE, HifiProViewModel.errorCodeOf(CloudError.of(404, """{"error":"bad_code"}""")))
        assertEquals(HifiProErrors.CODE_USED_UP, HifiProViewModel.errorCodeOf(CloudError.of(409, """{"error":"code_used_up"}""")))
        assertEquals(HifiProErrors.TOO_MANY_TRIES, HifiProViewModel.errorCodeOf(CloudError.of(429, """{"error":"too_many_tries"}""")))
        // Payments not set up on the server reads as Tryptify Stream not set up.
        assertEquals(HifiProErrors.NOT_SET_UP, HifiProViewModel.errorCodeOf(CloudError.of(503, """{"error":"billing_not_set_up"}""")))
        assertEquals("network", HifiProViewModel.errorCodeOf(CloudError.Network(IOException("offline"))))
        assertEquals("error", HifiProViewModel.errorCodeOf(IllegalStateException()))
    }

    @Test
    fun `a failure that is not the listener's doing is not worded as their network`() {
        // Paid already, by a subscription or a code for ever; and a checkout begun elsewhere.
        assertEquals(HifiProErrors.ALREADY_SUBSCRIBED, HifiProViewModel.errorCodeOf(CloudError.of(409, """{"error":"already_subscribed"}""")))
        assertEquals(HifiProErrors.CHECKOUT_PENDING, HifiProViewModel.errorCodeOf(CloudError.of(409, """{"error":"checkout_pending"}""")))
        // The session ended: a sign-in, not "check the connection".
        assertEquals(HifiProViewModel.SIGNED_OUT, HifiProViewModel.errorCodeOf(CloudError.of(401, """{"error":"signed_out"}""")))
        assertEquals(HifiProViewModel.SIGNED_OUT, HifiProViewModel.errorCodeOf(CloudError.of(401, "")))
        assertEquals(HifiProViewModel.SIGNED_OUT, HifiProViewModel.errorCodeOf(CloudError.SignedOut()))
        // Cloud or the provider at fault.
        assertEquals(HifiProViewModel.SERVER, HifiProViewModel.errorCodeOf(CloudError.of(500, "<html>")))
        assertEquals(HifiProViewModel.SERVER, HifiProViewModel.errorCodeOf(CloudError.of(502, """{"error":"billing_unreachable"}""")))
        assertEquals(HifiProViewModel.SERVER, HifiProViewModel.errorCodeOf(CloudError.of(400, """{"error":"bad_provider"}""")))
        // A code with no words here is passed on as Cloud's own.
        assertEquals("no_subscription", HifiProViewModel.errorCodeOf(CloudError.of(404, """{"error":"no_subscription"}""")))
        assertEquals("http_404", HifiProViewModel.errorCodeOf(CloudError.of(404, "<html>")))
    }

    @Test
    fun `a pass is renewed an hour before it ends, never in the past`() {
        val now = 1_000_000_000L
        val hour = 60 * 60_000L
        assertEquals(now + 23 * hour, HifiProAccess.renewAt(now + 24 * hour, now))
        // Less than an hour left, or already over: renew now.
        assertEquals(now, HifiProAccess.renewAt(now + 30 * 60_000L, now))
        assertEquals(now, HifiProAccess.renewAt(now - hour, now))
        assertEquals(now + HifiProAccess.RETRY_MS, HifiProAccess.retryAt(now))
    }

    @Test
    fun `a date paid up to that has passed is a renewal, never an end`() {
        // The day of grace: Cloud says active with the date already gone.
        val now = java.time.Instant.parse("2026-12-10T12:00:00Z")
        val grace = json.decodeFromString<HifiProStatus>(
            """{"active":true,"until":"2026-12-10T09:00:00.000Z","source":"subscription","subscribed":true,"ready":true}""",
        )
        assertTrue(grace.active)
        assertEquals(ActiveLine.RENEWING, activeLine(java.time.Instant.parse(grace.until), now))
        assertEquals(ActiveLine.UNTIL, activeLine(java.time.Instant.parse("2027-01-09T12:00:00.000Z"), now))
        assertEquals(ActiveLine.FOREVER, activeLine(null, now))
        // Active is the whole answer: the date takes no part in when a pass is asked for.
        assertFalse(HifiProRules.needsPass(now.toEpochMilli() + 10 * 3_600_000L, now.toEpochMilli(), "hp2.a.b", listedWithServices = true))
    }

    @Test
    fun `the test Worker's refusal has its own words`() {
        assertEquals(HifiProErrors.NOT_ALLOWED, HifiProViewModel.errorCodeOf(CloudError.of(403, """{"error":"not_allowed"}""")))
    }

    @Test
    fun `providers are named as people know them`() {
        assertEquals("PayPal", providerName("paypal"))
        assertEquals("Creem", providerName("creem"))
        assertEquals("Stripe", providerName("stripe"))
    }
}
