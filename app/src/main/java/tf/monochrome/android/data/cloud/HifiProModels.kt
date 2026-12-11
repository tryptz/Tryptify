// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.data.cloud

import kotlinx.serialization.Serializable

/**
 * Tryptify Stream (tryptify-servers/cloud/src/hifi.ts): the owner's TrypT HiFi API,
 * for $3.99 a month or by a promo code, sold by Cloud beside its storage
 * plans and never in their place. What `GET /v1/hifi` answers.
 *
 * [active] is the whole answer to "is it on". [until] is the date paid up
 * to, and for a day after it Cloud still says active while the renewal's
 * payment arrives: a date in the past then, never to be read as "over".
 */
@Serializable
data class HifiProStatus(
    val active: Boolean = false,
    /** When it ends, ISO-8601; null for ever, or while not active. */
    val until: String? = null,
    /** "subscription", "code" or "forever"; null while not active. */
    val source: String? = null,
    /** The monthly price the listener is shown, in US dollars. */
    val price: Double = 3.99,
    /** Paying now: a second checkout would charge twice. */
    val subscribed: Boolean = false,
    /** The provider's page to cancel or change it can be opened. */
    val manageable: Boolean = false,
    /** The ways to pay, the default first. */
    val providers: List<HifiProProvider> = emptyList(),
    /** Passes can be made (the server's secret and TrypT HiFi's address are set). */
    val ready: Boolean = false,
)

@Serializable
data class HifiProProvider(val name: String, val default: Boolean = false)

/**
 * What `POST /v1/hifi/pass` answers: the pass TrypT HiFi takes as its access
 * key in place of its password, when it stops working, and the server it is
 * for. A device secret, like a server's password: never synced, never logged.
 */
@Serializable
data class HifiProPass(
    val pass: String,
    val expiresAt: String,
    val server: String,
    /**
     * Cloud's clock when it answered (the answer's `Date` header), epoch
     * millis; null when it sent none. Not part of the answer's body.
     */
    @kotlinx.serialization.Transient val serverTime: Long? = null,
)

@Serializable
internal data class HifiProCheckoutRequest(val provider: String? = null)

@Serializable
internal data class HifiProRedeemRequest(val code: String)

/** The errors Tryptify Stream's routes send, by the code in their body (cloud.json in the server contract). */
object HifiProErrors {
    const val BAD_CODE = "bad_code"
    const val CODE_USED_UP = "code_used_up"
    const val CODE_ALREADY_REDEEMED = "code_already_redeemed"
    const val TOO_MANY_TRIES = "too_many_tries"
    const val ALREADY_SUBSCRIBED = "already_subscribed"

    /** A checkout was started with another provider a moment ago; Cloud holds the second back. */
    const val CHECKOUT_PENDING = "checkout_pending"
    const val NO_HIFI = "no_hifi"

    /** Only from the test Worker a test build talks to: the account is not one of its testers. */
    const val NOT_ALLOWED = "not_allowed"
    const val NOT_SET_UP = "hifi_not_set_up"

    val ALL = listOf(BAD_CODE, CODE_USED_UP, CODE_ALREADY_REDEEMED, TOO_MANY_TRIES, ALREADY_SUBSCRIBED, CHECKOUT_PENDING, NO_HIFI, NOT_ALLOWED, NOT_SET_UP)

    /** The code [e] carries, when it is one the server words itself. */
    fun codeOf(e: Throwable): String? = (e as? CloudError.Server)?.code
}
