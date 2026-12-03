package tf.tryptify.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** The one thing to do on a page: a filled button, with every way in a row has ([ActionSurface]). */
@Composable
fun ShellButton(
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    command: Command? = null,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Tip(label, command, modifier) {
        ActionSurface(
            onActivate = onClick,
            shape = CircleShape,
            modifier = Modifier.height(40.dp).background(scheme.primary, CircleShape).testTag(tag),
        ) {
            Row(Modifier.align(Alignment.Center).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(label, style = MaterialTheme.typography.labelLarge, color = scheme.onPrimary, maxLines = 1)
            }
        }
    }
}
