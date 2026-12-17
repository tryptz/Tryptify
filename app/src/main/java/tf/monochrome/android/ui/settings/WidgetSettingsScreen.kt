package tf.monochrome.android.ui.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import tf.monochrome.android.ui.components.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tf.monochrome.android.R
import tf.monochrome.android.ui.navigation.LocalBottomChromeInset
import tf.monochrome.android.ui.navigation.popBackStackSafe
import tf.monochrome.android.widget.GROUND
import tf.monochrome.android.widget.NowPlayingSnapshot
import tf.monochrome.android.widget.NowPlayingSnapshotStore
import tf.monochrome.android.widget.NowPlayingWidget
import tf.monochrome.android.widget.averageColor
import tf.monochrome.android.widget.loadArtwork
import tf.monochrome.android.widget.WidgetLook
import tf.monochrome.android.widget.WidgetStyle
import tf.monochrome.android.widget.WidgetStyleStore
import tf.monochrome.android.widget.resolveWidgetLook
import tf.monochrome.android.widget.wallpaperColors

/**
 * Settings › Appearance › Home screen widget: the widget's look, with a
 * preview of the song the widget is showing, drawn from the same
 * [resolveWidgetLook] the widget uses, so what is shown here is what lands
 * on the home screen. Every change is saved and
 * pushed to the placed widgets at once; the slider saves when it is let go.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetSettingsScreen(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved by WidgetStyleStore.flow(context).collectAsStateWithLifecycle(initialValue = null)
    var dragOpacity by remember { mutableStateOf<Int?>(null) }
    // The song the widget is showing, so the preview shows it too and the
    // Album glass takes the real cover's colour.
    val nowPlaying by produceState<PreviewSong?>(initialValue = null) {
        val snapshot = NowPlayingSnapshotStore.read(context)
        val art = snapshot.artworkUri?.let { loadArtwork(context, it) }
        value = PreviewSong(snapshot, art)
    }
    // The wallpaper's colours, so the preview stands on what the widget does.
    // A binder call to the wallpaper service, so read off the main thread
    // rather than in composition.
    val wallpaper by produceState<WallpaperRead?>(initialValue = null) {
        value = WallpaperRead(withContext(Dispatchers.IO) { wallpaperColors(context) })
    }

    fun save(style: WidgetStyle) {
        scope.launch {
            WidgetStyleStore.write(context, style)
            NowPlayingWidget().updateAll(context)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.settings_widget)) },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStackSafe() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        )
        // Nothing until the saved style and the wallpaper's colours are read,
        // so neither the defaults nor the stand-in colours flash.
        val style = saved ?: return@Column
        val wallpaperRead = wallpaper ?: return@Column
        val shown = style.copy(opacity = dragOpacity ?: style.opacity)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = LocalBottomChromeInset.current)
                .padding(horizontal = 20.dp),
        ) {
            SettingsGroupHeader(stringResource(R.string.widget_style_preview))
            WidgetPreview(shown, nowPlaying, wallpaperRead.colors)
            Spacer(Modifier.height(20.dp))

            SettingsGroupHeader(stringResource(R.string.widget_style_glass))
            Choice(
                options = WidgetStyle.Glass.entries,
                selected = style.glass,
                label = {
                    when (it) {
                        WidgetStyle.Glass.Light -> stringResource(R.string.widget_style_light)
                        WidgetStyle.Glass.Dark -> stringResource(R.string.widget_style_dark)
                        WidgetStyle.Glass.Album -> stringResource(R.string.widget_style_album)
                    }
                },
                onSelect = { save(style.copy(glass = it)) },
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.widget_style_opacity_value, shown.opacity),
                style = MaterialTheme.typography.bodyLarge,
            )
            Slider(
                value = shown.opacity.toFloat(),
                onValueChange = { dragOpacity = it.toInt() },
                onValueChangeFinished = {
                    dragOpacity?.let { save(style.copy(opacity = it)) }
                    dragOpacity = null
                },
                valueRange = WidgetStyle.MIN_OPACITY.toFloat()..WidgetStyle.MAX_OPACITY.toFloat(),
            )
            SettingSwitchItem(
                title = stringResource(R.string.widget_style_edge),
                subtitle = stringResource(R.string.widget_style_edge_summary),
                checked = style.edge,
                onCheckedChange = { save(style.copy(edge = it)) },
            )
            SettingSwitchItem(
                title = stringResource(R.string.widget_style_cover),
                subtitle = stringResource(R.string.widget_style_cover_summary),
                checked = style.showCover,
                onCheckedChange = { save(style.copy(showCover = it)) },
            )
            SettingSwitchItem(
                title = stringResource(R.string.widget_style_progress),
                subtitle = stringResource(R.string.widget_style_progress_summary),
                checked = style.showProgress,
                onCheckedChange = { save(style.copy(showProgress = it)) },
            )
            Spacer(Modifier.height(12.dp))

            SettingsGroupHeader(stringResource(R.string.widget_style_text))
            Choice(
                options = WidgetStyle.Text.entries,
                selected = style.text,
                label = {
                    when (it) {
                        WidgetStyle.Text.Auto -> stringResource(R.string.widget_style_text_auto)
                        WidgetStyle.Text.White -> stringResource(R.string.widget_style_text_white)
                        WidgetStyle.Text.Dark -> stringResource(R.string.widget_style_text_dark)
                    }
                },
                onSelect = { save(style.copy(text = it)) },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.widget_style_text_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))

            SettingsGroupHeader(stringResource(R.string.widget_style_play))
            Choice(
                options = WidgetStyle.PlayButton.entries,
                selected = style.play,
                label = {
                    when (it) {
                        WidgetStyle.PlayButton.Solid -> stringResource(R.string.widget_style_play_solid)
                        WidgetStyle.PlayButton.Glass -> stringResource(R.string.widget_style_play_glass)
                    }
                },
                onSelect = { save(style.copy(play = it)) },
            )
            Spacer(Modifier.height(20.dp))

            Text(
                text = stringResource(R.string.widget_style_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (style != WidgetStyle.DEFAULT) {
                TextButton(onClick = { save(WidgetStyle.DEFAULT) }) {
                    Text(stringResource(R.string.settings_reset_to_default))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label(option), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** The preview's stand-in cover when nothing has played yet, and so its album colour. */
private val PreviewCover = Color(0xFFE8875A)

private class PreviewSong(val snapshot: NowPlayingSnapshot, val art: Bitmap?)

/** The wallpaper's colours once read; [colors] is null when Android cannot say. */
private class WallpaperRead(val colors: List<Color>?)

/**
 * The medium widget over the wallpaper's colours (or stand-ins): its main
 * colour as the ground, two flat shapes in the others, so the glass's
 * opacity shows. Drawn in Compose, not Glance, from
 * the same [WidgetLook].
 */
@Composable
private fun WidgetPreview(style: WidgetStyle, song: PreviewSong?, wallpaper: List<Color>?) {
    val art = song?.art
    val coverColor = remember(art) { art?.let { averageColor(it) } ?: PreviewCover.toArgb() }
    val cover = remember(art) { art?.asImageBitmap() }
    val ground = wallpaper?.firstOrNull() ?: GROUND
    val look = resolveWidgetLook(style, coverColor, ground)
    // The wallpaper's second and third colours as two shapes, so the glass's
    // opacity shows; stand-ins when Android does not say.
    val shapeA = if (wallpaper == null) Color(0xFFE5643A) else wallpaper.getOrNull(1)
    val shapeB = if (wallpaper == null) Color(0xFF9C6ADE) else wallpaper.getOrNull(2)
    val title = song?.snapshot?.title?.takeIf { it.isNotBlank() }
    val artist = song?.snapshot?.artist?.takeIf { it.isNotBlank() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(ground),
        contentAlignment = Alignment.Center,
    ) {
        shapeA?.let { Box(Modifier.size(170.dp).offset(x = (-90).dp, y = 40.dp).background(it, CircleShape)) }
        shapeB?.let { Box(Modifier.size(150.dp).offset(x = 100.dp, y = (-40).dp).background(it, CircleShape)) }
        val shape = RoundedCornerShape(24.dp)
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .height(150.dp)
                .clip(shape)
                .background(look.pane)
                .then(look.edge?.let { Modifier.border(1.dp, it, shape) } ?: Modifier)
                .padding(16.dp),
        ) {
            Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                if (style.showCover) {
                    if (cover != null) {
                        Image(
                            bitmap = cover,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(88.dp).clip(RoundedCornerShape(19.dp)),
                        )
                    } else {
                        Box(Modifier.size(88.dp).clip(RoundedCornerShape(19.dp)).background(PreviewCover))
                    }
                    Spacer(Modifier.width(14.dp))
                }
                Column(Modifier.weight(1f).height(88.dp)) {
                    Text(
                        title ?: stringResource(R.string.app_name),
                        color = look.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        artist ?: stringResource(R.string.widget_description),
                        color = look.inkSoft, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.weight(1f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PreviewGlyph(R.drawable.ic_glass_skip_previous, look.ink, 40.dp)
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(44.dp).background(look.disc, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(
                                painterResource(
                                    if (song?.snapshot?.isPlaying == true) R.drawable.ic_glass_pause else R.drawable.ic_glass_play,
                                ),
                                contentDescription = null,
                                tint = look.onDisc,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        PreviewGlyph(R.drawable.ic_glass_skip_next, look.ink, 40.dp)
                    }
                }
            }
            if (style.showProgress) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(look.track)) {
                    Box(Modifier.fillMaxWidth(0.42f).fillMaxHeight().background(look.ink))
                }
            }
        }
    }
}

@Composable
private fun PreviewGlyph(res: Int, tint: Color, size: Dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Icon(painterResource(res), contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.65f))
    }
}
