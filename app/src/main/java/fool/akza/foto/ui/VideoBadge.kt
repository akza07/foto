package fool.akza.foto.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fool.akza.foto.R
import fool.akza.foto.ui.theme.Surface
import fool.akza.foto.ui.theme.TextPrimary
import fool.akza.foto.ui.theme.neumoRaised

/**
 * Prominent circular play badge for video tiles — revision 2 replaces the
 * translucent black overlay with a matte raised well that matches the tile
 * chrome. Always drawn last so it's on top.
 */
@Composable
fun VideoBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(26.dp)
            .neumoRaised(CircleShape, elevation = 2.dp, color = Surface)
            .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = stringResource(R.string.video_badge),
            tint = TextPrimary,
            modifier = Modifier.size(14.dp),
        )
    }
}
