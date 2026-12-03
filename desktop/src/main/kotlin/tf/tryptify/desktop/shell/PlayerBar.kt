package tf.tryptify.desktop.shell

import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tf.tryptify.desktop.player.PlayerController
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.str

/**
 * The player, across the foot of the window.
 *
 * Wide ([PlayerBarStyle.Full]) it is three zones of equal claim: the song on
 * the left, the transport over the seek bar in the middle, the volume and
 * the window's own buttons on the right. The middle stays in the middle of
 * the window whatever the song's name is long, which is where a hand goes
 * for it without looking. Narrow ([PlayerBarStyle.Mini]) it is the phone's
 * mini player: cover, name, play, next.
 */
@Composable
fun PlayerBar(
    player: PlayerController,
    style: PlayerBarStyle,
    heightDp: Int,
    fullScreen: Boolean,
    onCommand: (Command) -> Unit,
    modifier: Modifier = Modifier,
    panelOpen: Boolean = false,
    onTogglePanel: (() -> Unit)? = null,
    /** The song's picture, where it has one. */
    cover: ImageBitmap? = null,
) {
    // The phone's mini player is a bar of the frame's glass, and so is this.
    GlassPane(modifier.testTag("player-bar").fillMaxWidth().height(heightDp.dp), corner = minOf(heightDp.dp / 2, 30.dp)) {
        val scheme = MaterialTheme.colorScheme
        Row(
            Modifier.fillMaxSize().padding(horizontal = if (style == PlayerBarStyle.Full) 20.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (style == PlayerBarStyle.Full) {
                NowPlayingBlock(player, coverDp = 56, cover = cover, onCommand = onCommand, modifier = Modifier.weight(1f))
                Transport(player, onCommand, Modifier.weight(1.3f).widthIn(max = 640.dp))
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onTogglePanel != null) {
                        BarButton(
                            icon = Icons.AutoMirrored.Rounded.QueueMusic,
                            label = str(K.QUEUE),
                            tag = "bar-queue",
                            tint = if (panelOpen) scheme.primary else null,
                            onClick = onTogglePanel,
                        )
                    }
                    Volume(player, onCommand)
                    Spacer(Modifier.width(4.dp))
                    BarButton(
                        icon = if (fullScreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                        label = str(if (fullScreen) K.EXIT_FULLSCREEN else K.FULLSCREEN),
                        command = Command.FullScreen,
                        tag = "bar-fullscreen",
                        onClick = { onCommand(Command.FullScreen) },
                    )
                }
            } else {
                NowPlayingBlock(player, coverDp = 40, cover = cover, onCommand = onCommand, modifier = Modifier.weight(1f))
                PlayPauseButton(player, onCommand, sizeDp = 44)
                BarButton(
                    icon = appIcon("ic_glass_skip_next"),
                    label = str(K.NEXT),
                    command = Command.Next,
                    enabled = player.nowPlaying != null,
                    tag = "bar-next",
                    iconDp = GLASS_ICON_DP,
                    onClick = { onCommand(Command.Next) },
                )
            }
        }
    }
}

@Composable
private fun NowPlayingBlock(
    player: PlayerController,
    coverDp: Int,
    cover: ImageBitmap?,
    onCommand: (Command) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val song = player.nowPlaying
    // The song is the way to its own page, as the phone's mini player is the way to the player.
    Box(modifier, contentAlignment = Alignment.CenterStart) {
    Tip(str(K.NOW_PLAYING), Command.NowPlaying) {
    ActionSurface(
        onActivate = { onCommand(Command.NowPlaying) },
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.testTag("bar-song"),
    ) {
    Row(Modifier.padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(coverDp.dp).clip(RoundedCornerShape(6.dp)).background(scheme.onSurface.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            if (cover != null) {
                Image(cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().testTag("bar-cover"))
            } else {
                // No cover: the app's own mark, quietly.
                AppMark(color = scheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size((coverDp * 0.5f).dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                text = song?.title ?: str(K.NOT_PLAYING),
                style = MaterialTheme.typography.bodyMedium,
                color = if (song != null) scheme.onSurface else scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (song != null) {
                Text(
                    text = song.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    }
    }
    }
}

@Composable
private fun Transport(player: PlayerController, onCommand: (Command) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val song = player.nowPlaying
    val has = song != null
    Column(modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BarButton(
                appIcon("ic_glass_skip_previous"),
                str(K.PREVIOUS),
                Command.Previous,
                enabled = has,
                tag = "bar-previous",
                iconDp = GLASS_ICON_DP,
            ) { onCommand(Command.Previous) }
            PlayPauseButton(player, onCommand, sizeDp = 40)
            BarButton(appIcon("ic_glass_skip_next"), str(K.NEXT), Command.Next, enabled = has, tag = "bar-next", iconDp = GLASS_ICON_DP) {
                onCommand(Command.Next)
            }
        }
        Row(Modifier.fillMaxWidth().height(SLIDER_HEIGHT_DP.dp), verticalAlignment = Alignment.CenterVertically) {
            val duration = song?.durationMillis ?: 0L
            // While a hand is on the bar the song plays on; it jumps when the hand lets go.
            var scrub by remember { mutableStateOf<Float?>(null) }
            val played = if (duration > 0) (player.positionMillis.toFloat() / duration).coerceIn(0f, 1f) else 0f
            val shown = scrub ?: played
            Text(
                clock((shown * duration).toLong()),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.testTag("bar-position"),
            )
            ShellSlider(
                value = shown,
                onValueChange = { scrub = it },
                onRelease = { commit ->
                    val to = scrub
                    scrub = null
                    if (commit && to != null) player.seekTo(to)
                },
                enabled = has && duration > 0,
                keyStep = if (duration > 0) PlayerController.SEEK_STEP_MILLIS.toFloat() / duration else 0.05f,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp).testTag("bar-seek"),
            )
            Text(clock(duration), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Volume(player: PlayerController, onCommand: (Command) -> Unit) {
    val silent = player.muted || player.volume == 0f
    BarButton(
        icon = if (silent) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
        label = str(if (player.muted) K.UNMUTE else K.MUTE),
        command = Command.Mute,
        tag = "bar-mute",
        onClick = { onCommand(Command.Mute) },
    )
    Tip(str(K.VOLUME)) {
        ShellSlider(
            value = if (player.muted) 0f else player.volume,
            onValueChange = { player.changeVolume(it) },
            keyStep = PlayerController.VOLUME_STEP,
            modifier = Modifier
                .width(124.dp)
                // A notch of the wheel is a step of the volume keys.
                .onWheel { steps -> player.changeVolume(player.volume + steps * PlayerController.VOLUME_STEP) }
                .testTag("bar-volume"),
        )
    }
}

@Composable
private fun PlayPauseButton(player: PlayerController, onCommand: (Command) -> Unit, sizeDp: Int) {
    val playing = player.playing
    // The phone's play button: a disc of glass, the glyph in the accent.
    GlassIconButton(
        icon = appIcon(if (playing) "ic_glass_pause" else "ic_glass_play"),
        label = str(if (playing) K.PAUSE else K.PLAY),
        onClick = { onCommand(Command.PlayPause) },
        command = Command.PlayPause,
        enabled = player.nowPlaying != null,
        tag = "bar-play",
        sizeDp = sizeDp,
        iconDp = (sizeDp * 0.8f).toInt(),
        tint = MaterialTheme.colorScheme.primary,
    )
}

@Composable
internal fun BarButton(
    icon: ImageVector,
    label: String,
    command: Command? = null,
    enabled: Boolean = true,
    tag: String? = null,
    tint: Color? = null,
    iconDp: Int = 22,
    onClick: () -> Unit,
) {
    Tip(label, command) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(40.dp).focusRing(CircleShape).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        ) {
            if (tint != null && enabled) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(iconDp.dp))
            } else {
                Icon(icon, contentDescription = label, modifier = Modifier.size(iconDp.dp))
            }
        }
    }
}

/**
 * The phone's transport icons (`ic_glass_play` and the rest) draw their shape
 * in the middle half of their box, for the phone's large round buttons. At
 * the 22 dp of an ordinary icon the triangle is 10 dp, a dot.
 */
private const val GLASS_ICON_DP = 30

/** `3:07`, `1:02:45`. */
internal fun clock(millis: Long): String {
    val total = (millis / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
