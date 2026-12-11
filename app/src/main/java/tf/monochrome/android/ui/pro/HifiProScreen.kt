// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.ui.pro

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import tf.monochrome.android.BuildConfig
import tf.monochrome.android.R
import tf.monochrome.android.data.cloud.HifiProErrors
import tf.monochrome.android.data.cloud.HifiProStatus
import tf.monochrome.android.ui.mixer.GlassChoiceChip
import tf.monochrome.android.ui.navigation.LocalBottomChromeInset
import tf.monochrome.android.ui.navigation.Screen
import tf.monochrome.android.ui.navigation.navigateTool
import tf.monochrome.android.ui.navigation.popBackStackSafe
import tf.monochrome.android.ui.settings.openDonationUrl
import java.text.DateFormat
import java.text.NumberFormat
import java.time.Instant
import java.util.Currency
import java.util.Date

/**
 * Tryptify Stream (Home › Get Stream): the owner's TrypT HiFi API for $3.99 a month or
 * by a promo code, sold by Tryptify Cloud (tryptify-servers/cloud/src/hifi.ts).
 * Paying happens on the provider's page in the browser; coming back here asks
 * Cloud again, for about a minute after a checkout, since the payment reaches
 * Cloud a little after the buyer is back. With Tryptify Stream, TrypT HiFi is put
 * under Settings › Connections and its pass is kept fresh
 * ([tf.monochrome.android.data.cloud.HifiProAccess]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HifiProScreen(navController: NavController, viewModel: HifiProViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val connected by viewModel.connected.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val awaitingPayment by viewModel.awaitingPayment.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val redeemed by viewModel.redeemed.collectAsStateWithLifecycle()
    val openUrl by viewModel.openUrl.collectAsStateWithLifecycle()

    // On opening, and on coming back from the provider's page.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    LaunchedEffect(openUrl) {
        openUrl?.let { openDonationUrl(context, it); viewModel.urlOpened() }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.hifi_pro_title)) },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStackSafe() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = LocalBottomChromeInset.current)
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (BuildConfig.HIFI_PRO_TEST) Note(stringResource(R.string.hifi_pro_test_note), MaterialTheme.colorScheme.tertiaryContainer)
            Text(
                stringResource(R.string.hifi_pro_pitch),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            when {
                !signedIn -> SignInFirst { navController.navigateTool(Screen.Profile) }
                status == null && error == null -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
                // No answer at all: the error below, and a way to ask again.
                status == null -> OutlinedButton(onClick = viewModel::refresh) { Text(stringResource(R.string.action_retry)) }
                else -> {
                    val s = status!!
                    if (s.active) {
                        Active(s, connected, busy, onManage = viewModel::manage)
                    } else {
                        Buy(s, busy || awaitingPayment, onSubscribe = viewModel::subscribe)
                    }
                    CodeBox(busy, onRedeem = viewModel::redeem)
                }
            }
            if (awaitingPayment) Note(stringResource(R.string.hifi_pro_waiting_payment), MaterialTheme.colorScheme.secondaryContainer)
            if (redeemed) Note(stringResource(R.string.hifi_pro_code_done), MaterialTheme.colorScheme.secondaryContainer)
            error?.let { Note(errorText(it), MaterialTheme.colorScheme.errorContainer) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SignInFirst(onSignIn: () -> Unit) {
    Text(stringResource(R.string.hifi_pro_sign_in_first), style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onSignIn) { Text(stringResource(R.string.sign_in)) }
}

/** Not subscribed: the price, the ways to pay, and Subscribe. */
@Composable
private fun Buy(status: HifiProStatus, busy: Boolean, onSubscribe: (String?) -> Unit) {
    val providers = status.providers
    var picked by rememberSaveable(providers) { mutableStateOf(providers.firstOrNull { it.default }?.name ?: providers.firstOrNull()?.name) }
    Text(
        stringResource(R.string.hifi_pro_price, priceText(status.price)),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
    )
    if (providers.size > 1) {
        Text(stringResource(R.string.cloud_pay_with), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            providers.forEach { p ->
                GlassChoiceChip(
                    label = providerName(p.name),
                    selected = picked == p.name,
                    accent = MaterialTheme.colorScheme.primary,
                    onClick = { picked = p.name },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    Button(
        onClick = { onSubscribe(picked) },
        enabled = !busy && providers.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.hifi_pro_subscribe))
    }
    if (providers.isEmpty()) Text(stringResource(R.string.hifi_pro_err_not_set_up), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Has it: until when, from what, where TrypT HiFi now is, and cancelling. */
@Composable
private fun Active(status: HifiProStatus, connected: Boolean, busy: Boolean, onManage: () -> Unit) {
    val until = status.until?.let { runCatching { Instant.parse(it) }.getOrNull() }
    Text(
        when (activeLine(until, Instant.now())) {
            ActiveLine.FOREVER -> stringResource(R.string.hifi_pro_active_forever)
            ActiveLine.RENEWING -> stringResource(R.string.hifi_pro_active_renewing)
            ActiveLine.UNTIL ->
                stringResource(R.string.hifi_pro_active_until, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date.from(until!!)))
        },
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
    )
    if (status.source != "subscription") Text(stringResource(R.string.hifi_pro_from_code), style = MaterialTheme.typography.bodySmall)
    Text(
        // Said only once the server is there and answers, not as soon as Cloud says yes.
        stringResource(if (status.ready && connected) R.string.hifi_pro_in_connections else R.string.hifi_pro_not_ready),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (status.subscribed && status.manageable) {
        OutlinedButton(onClick = onManage, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.cloud_manage_subscription))
        }
    }
}

@Composable
private fun CodeBox(busy: Boolean, onRedeem: (String) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    Text(stringResource(R.string.hifi_pro_have_code), style = MaterialTheme.typography.titleSmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.take(40) },
            label = { Text(stringResource(R.string.hifi_pro_code_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onRedeem(code) }),
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { onRedeem(code) }, enabled = !busy && code.isNotBlank()) {
            Text(stringResource(R.string.hifi_pro_redeem))
        }
    }
}

@Composable
private fun Note(text: String, background: Color) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .background(background, RoundedCornerShape(12.dp))
            .padding(12.dp),
    )
}

@Composable
private fun errorText(code: String): String = when (code) {
    HifiProErrors.BAD_CODE -> stringResource(R.string.hifi_pro_err_bad_code)
    HifiProErrors.CODE_USED_UP -> stringResource(R.string.hifi_pro_err_used_up)
    HifiProErrors.CODE_ALREADY_REDEEMED -> stringResource(R.string.hifi_pro_err_redeemed)
    HifiProErrors.TOO_MANY_TRIES -> stringResource(R.string.hifi_pro_err_tries)
    HifiProErrors.ALREADY_SUBSCRIBED -> stringResource(R.string.hifi_pro_err_subscribed)
    HifiProErrors.CHECKOUT_PENDING -> stringResource(R.string.hifi_pro_err_checkout_pending)
    HifiProErrors.NOT_SET_UP, HifiProErrors.NO_HIFI -> stringResource(R.string.hifi_pro_err_not_set_up)
    HifiProErrors.NOT_ALLOWED -> stringResource(R.string.hifi_pro_err_not_allowed)
    HifiProViewModel.SIGNED_OUT -> stringResource(R.string.hifi_pro_sign_in_first)
    HifiProViewModel.SERVER -> stringResource(R.string.cloud_error_not_set_up)
    "network", "error" -> stringResource(R.string.hifi_pro_err_network)
    // A code this build has no words for: Cloud's own, as the Cloud page shows it.
    else -> stringResource(R.string.cloud_error_other, code)
}

/** What the page says of how long Tryptify Stream is on. */
internal enum class ActiveLine { FOREVER, UNTIL, RENEWING }

/**
 * How the page words [until], the date Cloud says Tryptify Stream is paid up to,
 * for a listener who has it. For a day past that date Cloud still says it is
 * on, while the renewal's payment arrives: a date already gone is then never
 * shown ("on until yesterday" reads as a mistake), the renewal is named.
 */
internal fun activeLine(until: Instant?, now: Instant): ActiveLine = when {
    until == null -> ActiveLine.FOREVER
    until.isAfter(now) -> ActiveLine.UNTIL
    else -> ActiveLine.RENEWING
}

/** [price] in US dollars, written the phone's way ("$3.99", "3,99 $US"). */
internal fun priceText(price: Double): String =
    NumberFormat.getCurrencyInstance().apply { currency = Currency.getInstance("USD") }.format(price)

/** A provider as people know it. */
internal fun providerName(name: String): String = when (name) {
    "paypal" -> "PayPal"
    "creem" -> "Creem"
    else -> name.replaceFirstChar { it.uppercase() }
}
