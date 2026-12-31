package tf.monochrome.android.ui.player

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import tf.monochrome.android.visualizer.AmbientVisualizerSettings
import tf.monochrome.android.visualizer.ProjectMEngineRepository
import tf.tryptify.visualizer.AmbientStageCanvas

/**
 * MilkDrop behind the player, over the blurred cover. As the phone's, but
 * drawn by Compose itself ([AmbientStageCanvas]): a music link's opacity and
 * black point are read as each frame is drawn.
 */
@Composable
internal fun AmbientVisualizerLayer(
    repository: ProjectMEngineRepository,
    settings: AmbientVisualizerSettings,
    cover: Bitmap?,
    dominant: Color,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val shown = isPlaying && tf.monochrome.android.ui.components.rememberOnScreen()
    val links = LocalVisualLinks.current
    AmbientStageCanvas(
        repository = repository,
        settings = { links.ambient(settings) },
        cover = cover,
        scrim = backdropScrimTone(dominant),
        isPlaying = shown,
        modifier = modifier.fillMaxSize(),
    )
}
