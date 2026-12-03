package tf.monochrome.android.ui.glyph

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Whether the whole app is drawn through a TV (Settings › Appearance ›
 * CRT effect, [appTvShaderRuns]), so a screen does not add its own on top.
 */
val LocalAppTvShader = staticCompositionLocalOf { false }
