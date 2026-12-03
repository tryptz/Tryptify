package tf.monochrome.android.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset

/**
 * How the device is tilted, for the glass's light. A phone reads its
 * gravity sensor (its file of this name); a PC on a desk is level.
 */
@Composable
internal fun rememberGravityTilt(): State<Offset> = NoTilt
