package tf.monochrome.android.performance

import androidx.compose.runtime.compositionLocalOf

/**
 * What the PC can afford. The phone measures itself at start and sorts into
 * three tiers (its file of this name); a PC that runs Windows 10 or 11 has
 * a GPU the glass's blur is nothing to, so this build starts at the top one.
 * "Remove liquid glass" is the setting for a machine where that is wrong.
 */
val LocalPerformanceProfile = compositionLocalOf { PerformanceProfile.forTier(DeviceTier.HIGH) }
