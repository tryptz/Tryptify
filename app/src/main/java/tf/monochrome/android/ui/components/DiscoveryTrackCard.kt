package tf.monochrome.android.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.ui.theme.MonoDimens

/** Artwork is the touch target. Secondary actions live on long press. */
@Composable
fun DiscoveryTrackCard(
    track: UnifiedTrack,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    // Hold for the full action sheet — queue, playlist, radio from here, go to
    // the artist. Tapping plays, which is the common case; everything else a
    // listener wants to do with a recommendation lives behind the hold.
    onLongClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.width(MonoDimens.coverCard)
            .bounceCombinedClick(onLongClick = onLongClick, onClick = onClick),
    ) {
        CoverImage(
            url = track.artworkUri,
            contentDescription = null,
            size = MonoDimens.coverCard,
            cornerRadius = MonoDimens.radiusSm,
        )
        Spacer(modifier = Modifier.height(MonoDimens.spacingSm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (track.isThxSpatialAudio) {
                ThxBadgePill()
                Spacer(modifier = Modifier.width(MonoDimens.spacingXs))
            }
            if (track.isDolbyAtmos) {
                DolbyAtmosBadgePill()
                Spacer(modifier = Modifier.width(MonoDimens.spacingXs))
            }
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = track.artists.joinToString(", ") { it.name }
                .ifBlank { track.artistName },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
