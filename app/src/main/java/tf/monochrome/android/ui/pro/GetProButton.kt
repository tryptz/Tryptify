// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.ui.pro

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tf.monochrome.android.R

/**
 * Home's top bar, left of Settings: "Get Stream", or "Stream" once the listener has
 * Tryptify Stream. Either way it opens the Tryptify Stream page.
 */
@Composable
fun GetProButton(onClick: () -> Unit, modifier: Modifier = Modifier, viewModel: HifiProViewModel = hiltViewModel()) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val active = status?.active == true
    TextButton(onClick = onClick, modifier = modifier, contentPadding = PaddingValues(horizontal = 10.dp)) {
        Text(
            stringResource(if (active) R.string.hifi_pro_short else R.string.hifi_pro_get),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
