package fool.akza.foto.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Revision 2 matte neumorphic primitives.
 *
 * Raised surfaces use a single soft dark shadow (ambient + spot) plus a subtle
 * matte hairline; recessed wells are the darker graphite step with a darker
 * inner edge. No gradients or highlights are used anywhere on UI chrome.
 */

/** Raised extruded surface: soft dark shadow + matte fill + hairline. */
fun Modifier.neumoRaised(
    shape: Shape,
    elevation: Dp = 4.dp,
    color: Color = Surface,
    borderColor: Color = Border,
): Modifier = this
    .shadow(elevation, shape, clip = false, ambientColor = ShadowDark, spotColor = ShadowDark)
    .background(color, shape)
    .border(1.dp, borderColor, shape)

/** Recessed matte well: darker fill with a darker inset-looking edge. */
fun Modifier.neumoWell(shape: Shape): Modifier = this
    .background(Well, shape)
    .border(1.dp, WellBorder, shape)

/** Round raised (or inset) icon button used in headers and action bars. */
@Composable
fun NeumoIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 21.dp,
    tint: Color = TextPrimary,
    background: Color = Surface,
    inset: Boolean = false,
    enabled: Boolean = true,
) {
    val styled = modifier
        .size(size)
        .clip(CircleShape)
        .then(if (inset) Modifier.neumoWell(CircleShape) else Modifier.neumoRaised(CircleShape, 3.dp, background))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    Box(modifier = styled, contentAlignment = Alignment.Center) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else TextMuted,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Small round recessed well hosting a decorative icon (settings rows, cards). */
@Composable
fun NeumoIconWell(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    tint: Color = Accent,
    background: Color = Well,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(
                if (background == Well) Modifier.neumoWell(CircleShape)
                else Modifier.background(background, CircleShape).border(1.dp, WellBorder, CircleShape),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Matte neumorphic switch track + knob. The row owns the toggle semantics, so
 * this visual is non-interactive (matches the old non-clickable Material Switch).
 */
@Composable
fun NeumoToggle(checked: Boolean, modifier: Modifier = Modifier) {
    val trackShape = RoundedCornerShape(13.dp)
    val track = modifier
        .size(46.dp, 26.dp)
        .clip(trackShape)
        .then(
            if (checked) Modifier
                .background(Accent, trackShape)
                .border(1.dp, AccentDeep, trackShape)
            else Modifier.neumoWell(trackShape),
        )
        .padding(3.dp)
    Box(modifier = track, contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .then(
                    if (checked) Modifier.background(OnAccent, CircleShape)
                    else Modifier
                        .shadow(1.5.dp, CircleShape, clip = false, ambientColor = ShadowDark, spotColor = ShadowDark)
                        .background(Color(0xFF34363F), CircleShape)
                        .border(1.dp, Border, CircleShape),
                ),
        )
    }
}
