package tf.tryptify.jvm

import android.content.Context
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import androidx.savedstate.SavedState
import androidx.savedstate.read
import tf.tryptify.android.AppContext

// What Android has on types that Compose has here too, and that every one of
// the phone's files sees.

/** Android's Bundle, as a screen's arguments are read. */
fun SavedState.getString(key: String): String? = read { if (contains(key) && !isNull(key)) getStringOrNull(key) else null }
fun SavedState.getInt(key: String): Int = read { getIntOrNull(key) } ?: 0
fun SavedState.getLong(key: String): Long = read { getLongOrNull(key) } ?: 0L
fun SavedState.getBoolean(key: String): Boolean = read { getBooleanOrNull(key) } ?: false

val NavController.context: Context get() = AppContext.current

/** A dialog that lays itself out under the system's bars. */
fun DialogProperties(
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    usePlatformDefaultWidth: Boolean = true,
    decorFitsSystemWindows: Boolean,
): DialogProperties = DialogProperties(
    dismissOnBackPress = dismissOnBackPress,
    dismissOnClickOutside = dismissOnClickOutside,
    usePlatformDefaultWidth = usePlatformDefaultWidth,
    usePlatformInsets = decorFitsSystemWindows,
)
