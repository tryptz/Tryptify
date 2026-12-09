// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.ui.pro

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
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
 * The HiFi Pro page: the listener's status, the ways to pay, a promo code,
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

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** The last thing that went wrong, as a code the page words ([HifiProErrors], or "network"). */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** A code just went through: the page says so once. */
    private val _redeemed = MutableStateFlow(false)
    val redeemed: StateFlow<Boolean> = _redeemed.asStateFlow()

    /** A page to open in the browser (a checkout or the provider's portal), once. */
    private val _openUrl = MutableStateFlow<String?>(null)
    val openUrl: StateFlow<String?> = _openUrl.asStateFlow()

    /**
     * Asks Cloud again: on opening the page, and on coming back from paying.
     * With no answer yet and none now (no network, or a Cloud without HiFi
     * Pro), the page says so instead of spinning.
     */
    fun refresh() {
        if (!signedIn.value) return
        viewModelScope.launch {
            val status = access.refresh()
            if (status == null && _error.value == null) _error.value = "network"
            if (status != null && _error.value == "network") _error.value = null
        }
    }

    fun subscribe(provider: String?) = work {
        cloud.hifiCheckoutUrl(provider).onSuccess { _openUrl.value = it }.onFailure { fail(it) }
    }

    fun manage() = work {
        cloud.hifiPortalUrl().onSuccess { _openUrl.value = it }.onFailure { fail(it) }
    }

    fun redeem(code: String) {
        if (code.isBlank()) return
        work {
            cloud.hifiRedeem(code.trim())
                .onSuccess {
                    _redeemed.value = true
                    access.refresh()
                }
                .onFailure { fail(it) }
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
        /** What the page says for [e]: one of [HifiProErrors]' codes, else "network" or "error". */
        fun errorCodeOf(e: Throwable): String = when {
            e is CloudError.NotSetUp -> HifiProErrors.NOT_SET_UP
            e is CloudError.Network -> "network"
            HifiProErrors.codeOf(e) in HifiProErrors.ALL -> HifiProErrors.codeOf(e)!!
            else -> "error"
        }
    }
}
