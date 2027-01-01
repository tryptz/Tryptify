package tf.tryptify.glass

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tf.monochrome.android.R
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.ui.components.LocalGlassGround
import tf.monochrome.android.ui.components.MiniBarAction
import tf.monochrome.android.ui.components.MiniPlayerContent
import tf.monochrome.android.ui.components.TakeoverRow
import tf.monochrome.android.ui.navigation.AppTab
import tf.monochrome.android.ui.navigation.TabBarHeight
import tf.monochrome.android.ui.navigation.TabSlot
import tf.monochrome.android.ui.player.LocalPlayerGlass
import tf.monochrome.android.ui.theme.MonoDimens

// The app's two bars on Apple's glass (AppleGlass.kt). What stands on them is
// the app's own, as it is where its glass is off: whole glyphs, since there is
// no slab of ours to cut them out of. The phone's files call these at the top
// of their glass path (ios/port/edits: GlassTabBar, MiniPlayer).

/** The phone's GlassTabBar: the pill, and each round button beside it. */
@Composable
internal fun AppleTabBar(
    tabs: List<AppTab>,
    selected: AppTab?,
    onSelect: (AppTab) -> Unit,
    accent: Color,
    modifier: Modifier,
    showLabels: Boolean,
    painters: List<Painter>,
    glyphTop: Dp,
    sources: List<MutableInteractionSource>,
) = Pane(modifier.height(TabBarHeight), TabBarHeight / 2, ground = null) {
    Row(Modifier.fillMaxSize()) {
        tabs.forEachIndexed { i, tab ->
            TabSlot(
                tab = tab,
                painter = painters[i],
                selected = tab == selected,
                accent = accent,
                showLabel = showLabels,
                glyphTop = glyphTop,
                carved = false,
                interactionSource = sources[i],
                onClick = { onSelect(tab) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The phone's MiniPlayer, with its song. */
@Composable
internal fun AppleMiniPlayer(
    track: Track,
    isPlaying: Boolean,
    progressProvider: () -> Float,
    onPlayPauseClick: () -> Unit,
    onSkipNextClick: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    swipes: Modifier,
    blendMillis: Int,
    userTrackChanges: Int,
    progressHeight: Dp,
    ground: Color?,
) = Pane(modifier.fillMaxWidth().height(miniHeight(progressHeight)), MiniCorner, ground) {
    Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = onClick).then(swipes)) {
        MiniPlayerContent(track, progressProvider, blendMillis, userTrackChanges, showProgress = progressHeight > 0.dp) {
            Control(
                painterResource(if (isPlaying) R.drawable.ic_glass_pause else R.drawable.ic_glass_play),
                stringResource(if (isPlaying) R.string.action_pause else R.string.action_play),
                onPlayPauseClick,
            )
            Control(painterResource(R.drawable.ic_glass_skip_next), stringResource(R.string.action_skip_next), onSkipNextClick)
        }
    }
}

/** The same bar while a screen has it for controls of its own. */
@Composable
internal fun AppleTakeoverBar(actions: List<MiniBarAction>, progressHeight: Dp, modifier: Modifier, swipes: Modifier, ground: Color?) =
    Pane(modifier.fillMaxWidth().height(miniHeight(progressHeight)), MiniCorner, ground) {
        Box(Modifier.fillMaxSize().then(swipes)) {
            TakeoverRow(actions, progressHeight) { _, action ->
                IconButton(onClick = action.onClick, enabled = action.enabled) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = action.label,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (action.enabled) 1f else 0.38f),
                    )
                }
            }
        }
    }

@Composable
private fun Control(painter: Painter, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(painter, contentDescription = label, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurface)
    }
}

/** Dark or light by the page it floats over, and tinted only with a colour the listener chose. */
@Composable
private fun Pane(modifier: Modifier, corner: Dp, ground: Color?, content: @Composable () -> Unit) {
    val page = LocalGlassGround.current ?: ground ?: MaterialTheme.colorScheme.background
    val tint = LocalPlayerGlass.current.tintColor
    AppleGlass(modifier, corner, dark = page.luminance() <= 0.5f, tint = if (tint != 0) Color(tint) else null, content = content)
}

/** The phone's MiniCorner, private there. */
private val MiniCorner = 16.dp

/** As tall as the phone's bar: its progress line, and a 48dp control in the row's padding. */
private fun miniHeight(progressHeight: Dp): Dp = progressHeight + MonoDimens.spacingSm * 2 + 48.dp
