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
import tf.monochrome.android.ui.pro.HifiProViewModel
import tf.monochrome.android.ui.pro.providerName
import java.io.File
import java.io.IOException

/**
 * HiFi Pro's half of the contract with Cloud (`cloud/src/hifi.ts` in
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
            """{"active":true,"until":"2027-01-09T12:00:00.000Z","source":"subscription","price":5.99,
               "subscribed":true,"manageable":true,
               "providers":[{"name":"paypal","default":true},{"name":"creem","default":false}],"ready":true}""",
        )
        assertTrue(paying.active && paying.subscribed && paying.manageable && paying.ready)
        assertEquals("2027-01-09T12:00:00.000Z", paying.until)
        assertEquals(listOf("paypal", "creem"), paying.providers.map { it.name })
        assertTrue(paying.providers[0].default)

        // A code for ever: active, no end, nothing to manage.
        val forever = json.decodeFromString<HifiProStatus>(
            """{"active":true,"until":null,"source":"code","price":5.99,"subscribed":false,"manageable":false,"providers":[],"ready":true}""",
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
    fun `a pass decodes, and the bodies sent use the fields the server reads`() {
        val pass = json.decodeFromString<HifiProPass>(
            """{"pass":"hp1.eyJzdWIiOiJ1In0.c2ln","expiresAt":"2026-12-10T12:00:00.000Z","server":"https://hifi.example"}""",
        )
        assertEquals("https://hifi.example", pass.server)
        assertTrue(pass.pass.startsWith("hp1."))

        assertEquals("""{"code":"ABCD-EFGH-JKLM"}""", json.encodeToString(HifiProRedeemRequest("ABCD-EFGH-JKLM")))
        assertEquals("""{"provider":"creem"}""", json.encodeToString(HifiProCheckoutRequest("creem")))
        // No choice: no field, and the server takes its default.
        assertEquals("{}", json.encodeToString(HifiProCheckoutRequest()))
        val fields = contractList("bodyFields")
        assertTrue("code" in fields)
        assertTrue("provider" in fields)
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
        // Payments not set up on the server reads as HiFi Pro not set up.
        assertEquals(HifiProErrors.NOT_SET_UP, HifiProViewModel.errorCodeOf(CloudError.of(503, """{"error":"billing_not_set_up"}""")))
        assertEquals("network", HifiProViewModel.errorCodeOf(CloudError.Network(IOException("offline"))))
        assertEquals("error", HifiProViewModel.errorCodeOf(CloudError.of(500, "<html>")))
        assertEquals("error", HifiProViewModel.errorCodeOf(IllegalStateException()))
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
    fun `providers are named as people know them`() {
        assertEquals("PayPal", providerName("paypal"))
        assertEquals("Creem", providerName("creem"))
        assertEquals("Stripe", providerName("stripe"))
    }
}
