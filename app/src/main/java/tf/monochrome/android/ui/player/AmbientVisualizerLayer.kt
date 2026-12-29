package tf.monochrome.android.ui.player

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import tf.monochrome.android.visualizer.AmbientVisualizerSettings
import tf.monochrome.android.visualizer.ProjectMEngineRepository
import tf.monochrome.android.visualizer.ProjectMOverlayView

/**
 * The player's background, when ambient mode is on: the blurred cover, its
 * scrim, and MilkDrop composited over both.
 *
 * This *replaces* [PlayerBlurredArtBackground] rather than sitting over it.
 * The blend has to happen in the fragment shader — HWUI composites a
 * TextureView with plain source-over, and `glBlendFunc` only reaches inside
 * our own surface, so a Screen blend against the artwork is only possible if
 * the shader has the artwork. Which means this layer draws the backdrop
 * itself, opaquely, and there is no seam between the two to line up.
 *
 * The scrim tone is [backdropScrimTone] — the same darkened dominant the
 * glass shader uses for its mid-screen band — so the background under ambient
 * mode is the one the rest of the player was tuned against.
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
    val scrim = backdropScrimTone(dominant)
    val resolution by repository.resolution.collectAsStateWithLifecycle()
    // Its render thread draws every frame while this says playing, and a
    // TextureView keeps its surface through the app going to the background.
    // So it is told the music is paused whenever nobody can see it: the app
    // in the background, the phone off, another screen in front.
    val shown = isPlaying && tf.monochrome.android.ui.components.rememberOnScreen()
    // Music links on the opacity and the black point: handed to the render
    // thread as they change, which reads them as it draws each frame.
    val links = LocalVisualLinks.current
    var view by remember { mutableStateOf<ProjectMOverlayView?>(null) }
    LaunchedEffect(view, links, settings) {
        val target = view ?: return@LaunchedEffect
        snapshotFlow {
            val live = links.ambient(settings)
            if (live === settings) null else live.opacity to live.blackPoint
        }.collect { live ->
            if (live == null) target.updateLive(Float.NaN, Float.NaN) else target.updateLive(live.first, live.second)
        }
    }
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            ProjectMOverlayView(context, repository).apply {
                view = this
                updateResolution(resolution)
                updateSettings(settings)
                updateAlbum(cover)
                updateScrimTone(scrim.red, scrim.green, scrim.blue)
                updatePlayback(shown)
            }
        },
        update = { view ->
            view.updateResolution(resolution)
            view.updateSettings(settings)
            view.updateAlbum(cover)
            view.updateScrimTone(scrim.red, scrim.green, scrim.blue)
            view.updatePlayback(shown)
        },
    )
}
