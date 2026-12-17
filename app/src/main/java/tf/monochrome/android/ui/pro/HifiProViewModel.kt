// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.ui.pro

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tf.monochrome.android.data.cloud.CloudError
import tf.monochrome.android.data.cloud.CloudRepository
import tf.monochrome.android.data.cloud.HifiProAccess
import tf.monochrome.android.data.cloud.HifiProErrors
import tf.monochrome.android.data.cloud.HifiProStatus
import javax.inject.Inject

/**
 * The Tryptify Stream page: the listener's status, the ways to pay, a promo code,
 * and the provider's page to cancel. Every change goes through
 * [HifiProAccess.refresh], which also brings TrypT HiFi's pass and its place
 * under Connections in line.
 */
@HiltViewModel
class HifiProViewModel @Inject constructor(
    private val cloud: CloudRepository,
    private val access: HifiProAccess,
) : ViewModel() {

    val signedIn: StateFlow<Boolean> = cloud.user.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, cloud.user.value != null)

    val status: StateFlow<HifiProStatus?> = access.status

    /** TrypT HiFi is under Connections and answers; false while Tryptify Stream is on but the server is not there yet. */
    val connected: StateFlow<Boolean> = access.connected

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /**
     * A checkout was opened and its payment has not shown up yet. The
     * provider tells Cloud a little after the buyer is back, so Cloud is
     * asked a few times, and Subscribe waits: a second tap would open a
     * second checkout for something already paid.
     */
    private val _awaitingPayment = MutableStateFlow(false)
    val awaitingPayment: StateFlow<Boolean> = _awaitingPayment.asStateFlow()

    /** The last thing that went wrong, as a code the page words ([errorCodeOf]). */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** A code just went through: the page says so once. */
    private val _redeemed = MutableStateFlow(false)
    val redeemed: StateFlow<Boolean> = _redeemed.asStateFlow()

    /** A page to open in the browser (a checkout or the provider's portal), once. */
    private val _openUrl = MutableStateFlow<String?>(null)
    val openUrl: StateFlow<String?> = _openUrl.asStateFlow()

    /** A checkout went to the browser; the next return to the page waits for its payment. */
    private var checkoutOpened = false
    private var paymentWait: Job? = null

    /**
     * Asks Cloud again: on opening the page, and on coming back from paying.
     * With no answer yet and none now (no network, or a Cloud without HiFi
     * Pro), the page says so instead of spinning.
     */
    fun refresh() {
        if (!signedIn.value) return
        if (checkoutOpened) {
            checkoutOpened = false
            awaitPayment()
            return
        }
        viewModelScope.launch { ask() }
    }

    private suspend fun ask(): HifiProStatus? {
        val status = access.refresh()
        val failure = access.lastFailure?.let(::errorCodeOf)
        when {
            // No network with a status kept from before is nothing to report:
            // the page shows what it knows.
            failure != null && (status == null || failure != "network") -> if (_error.value == null) _error.value = failure
            failure == null && _error.value == "network" -> _error.value = null
            status == null && _error.value == null -> _error.value = "network"
        }
        return status
    }

    private fun awaitPayment() {
        if (paymentWait?.isActive == true) return
        _awaitingPayment.value = true
        paymentWait = viewModelScope.launch {
            try {
                repeat(PAYMENT_ASKS) {
                    if (ask()?.active == true) return@launch
                    delay(PAYMENT_ASK_EVERY_MS)
                }
            } finally {
                _awaitingPayment.value = false
            }
        }
    }

    fun subscribe(provider: String?) = work {
        cloud.hifiCheckoutUrl(provider)
            .onSuccess {
                checkoutOpened = true
                _openUrl.value = it
            }
            // A refusal says the page is behind (paid already, another way to pay now): read it again.
            .onFailure { fail(it); access.refresh() }
    }

    fun manage() = work {
        cloud.hifiPortalUrl().onSuccess { _openUrl.value = it }.onFailure { fail(it) }
    }

    fun redeem(code: String) {
        if (code.isBlank()) return
        work {
            cloud.hifiRedeem(code.trim())
                .onSuccess { _redeemed.value = true }
                .onFailure { fail(it) }
            // After a failure too: a code whose answer was lost on the way
            // back went through all the same, and the page would go on
            // offering to sell what the listener now has.
            access.refresh()
        }
    }

    fun urlOpened() {
        _openUrl.value = null
    }

    fun dismissMessages() {
        _error.value = null
        _redeemed.value = false
    }

    private fun work(block: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        _error.value = null
        _redeemed.value = false
        viewModelScope.launch {
            try {
                block()
            } finally {
                _busy.value = false
            }
        }
    }

    private fun fail(e: Throwable) {
        _error.value = errorCodeOf(e)
    }

    companion object {
        /** After a checkout, Cloud is asked this many times, this far apart: about a minute. */
        const val PAYMENT_ASKS = 20
        const val PAYMENT_ASK_EVERY_MS = 3_000L

        /** Signed out, or the session ended: the page asks for a sign-in. */
        const val SIGNED_OUT = "signed_out"

        /** Cloud or the payment provider is not answering as it should: nothing the listener did. */
        const val SERVER = "server"

        /** Cloud's codes for "not the listener's doing, try later". */
        private val SERVER_CODES = setOf("bad_provider", "billing_unreachable")

        /**
         * What the page says for [e]: one of [HifiProErrors]' codes,
         * "network", [SIGNED_OUT] or [SERVER]; any other code Cloud sent, as
         * it is, to be shown as Cloud's own word; else "error".
         */
        fun errorCodeOf(e: Throwable): String {
            val code = HifiProErrors.codeOf(e)
            return when {
                e is CloudError.NotSetUp -> HifiProErrors.NOT_SET_UP
                e is CloudError.Network -> "network"
                e is CloudError.SignedOut -> SIGNED_OUT
                code == null -> "error"
                code in HifiProErrors.ALL -> code
                code in SERVER_CODES || code.startsWith("http_5") -> SERVER
                else -> code
            }
        }
    }
}
