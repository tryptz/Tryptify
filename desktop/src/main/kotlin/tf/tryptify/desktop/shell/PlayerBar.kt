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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tf.monochrome.android.domain.model.Album
import tf.monochrome.android.domain.model.Artist
import tf.monochrome.android.ui.components.MiniPlayer
import tf.monochrome.android.ui.navigation.LocalAppHaze
import tf.monochrome.android.ui.player.LocalPlayerGlass
import tf.monochrome.android.ui.theme.glassTint
import tf.tryptify.desktop.player.NowPlaying
import tf.tryptify.desktop.player.PlayerController
import tf.tryptify.desktop.player.coverAddress
import java.io.File
import tf.monochrome.android.domain.model.Track as MiniTrack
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
    /** The music file playing, whose tags hold [cover]. */
    coverFile: File? = null,
) {
    if (style == PlayerBarStyle.Mini && player.nowPlaying != null) {
        PhoneMiniBar(player, if (cover != null) coverFile else null, heightDp, onCommand, modifier)
        return
    }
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

/**
 * The narrow window's bar while a song plays: the phone's own mini player
 * (`ui/components/MiniPlayer.kt`, shared), its glass slab with play and next
 * punched through it, the cover lensed in it, a swipe for the next and the
 * last song. With nothing playing the phone shows no bar at all; this window
 * keeps its own, switched off, so the frame does not jump.
 */
@Composable
private fun PhoneMiniBar(
    player: PlayerController,
    coverFile: File?,
    heightDp: Int,
    onCommand: (Command) -> Unit,
    modifier: Modifier,
) {
    val song = player.nowPlaying ?: return
    val track = remember(song, coverFile) { song.asTrack(coverFile) }
    Box(modifier.testTag("player-bar").fillMaxWidth().height(heightDp.dp), contentAlignment = Alignment.BottomCenter) {
        MiniPlayer(
            track = track,
            isPlaying = player.playing,
            progressProvider = {
                if (song.durationMillis > 0) player.positionMillis.toFloat() / song.durationMillis else 0f
            },
            onPlayPauseClick = { onCommand(Command.PlayPause) },
            onSkipNextClick = { onCommand(Command.Next) },
            onSkipPreviousClick = { onCommand(Command.Previous) },
            onClick = { onCommand(Command.NowPlaying) },
            hazeState = LocalAppHaze.current,
            // Outside any album colours, as the phone takes it: the tab bar's glass exactly.
            glassTintColor = glassTint(LocalPlayerGlass.current.tintColor),
            glassGround = MaterialTheme.colorScheme.background,
            playModifier = Modifier.focusRing(CircleShape).testTag("bar-play"),
            nextModifier = Modifier.focusRing(CircleShape).testTag("bar-next"),
        )
    }
}

/**
 * A song as the shared code's [MiniTrack]: its name, its artist, and its
 * cover's address, the music file's ([coverAddress]). The number is only the
 * cover's dissolve key, so the file's (or the title's) hash.
 */
internal fun NowPlaying.asTrack(coverFile: File?): MiniTrack = MiniTrack(
    id = (coverFile?.path ?: title).hashCode().toLong(),
    title = title,
    duration = (durationMillis / 1000).toInt(),
    artist = artist.takeIf { it.isNotBlank() }?.let { Artist(id = 0, name = it) },
    album = coverFile?.let { Album(id = 0, title = "", cover = coverAddress(it)) },
)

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
            // Both times keep the width of the widest time they could show: in a
            // font whose digits differ in width (Orbitron's "1" is narrow) the bar
            // between them would otherwise move under the hand as the time changes.
            val clockWidth = clockWidth(clock(duration))
            Text(
                clock((shown * duration).toLong()),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(clockWidth).testTag("bar-position"),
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
            Text(
                clock(duration),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.width(clockWidth),
            )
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

/**
 * How wide a time shaped like [longest] can be drawn: each of its digits as
 * the font's widest, in the bar's label style.
 */
@Composable
private fun clockWidth(longest: String): Dp {
    val style = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(longest, style, measurer, density) {
        val widest = ('0'..'9').maxBy { measurer.measure(it.toString(), style).size.width }
        val template = longest.map { if (it.isDigit()) widest else it }.joinToString("")
        // A pixel to spare, so rounding never cuts the last digit.
        with(density) { (measurer.measure(template, style, maxLines = 1).size.width + 1).toDp() }
    }
}

/** `3:07`, `1:02:45`. */
internal fun clock(millis: Long): String {
    val total = (millis / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
