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
import fool.akza.foto.data.Appearance

/**
 * Appearance-aware surface primitives.
 *
 * In [Appearance.MATTE] these draw the revision-2 neumorphic treatment (soft
 * dark shadow, matte fill, hairline edge for raised layers; darker recessed
 * well for inset layers). In [Appearance.AMOLED] the same call sites render
 * flat pure-black/zinc surfaces with a hairline, so screens do not branch on
 * appearance themselves. Callers only choose semantic roles and elevation.
 */

/** Raised extruded surface — shadowed in Matte, flat bordered in AMOLED. */
@Composable
fun Modifier.neumoRaised(
    shape: Shape,
    elevation: Dp = 4.dp,
    color: Color? = null,
    borderColor: Color? = null,
): Modifier {
    val palette = LocalFotoColors.current
    val bg = color ?: palette.surface
    val edge = borderColor ?: palette.border
    return if (isMatteAppearance) {
        this
            .shadow(elevation, shape, clip = false, ambientColor = palette.shadowDark, spotColor = palette.shadowDark)
            .background(bg, shape)
            .border(1.dp, edge, shape)
    } else {
        this
            .background(bg, shape)
            .border(1.dp, edge, shape)
    }
}

/** Recessed surface — darker matte well in Matte, flat zinc well in AMOLED. */
@Composable
fun Modifier.neumoWell(shape: Shape): Modifier {
    val palette = LocalFotoColors.current
    return this
        .background(palette.well, shape)
        .border(1.dp, palette.wellBorder, shape)
}

/** Round header/action icon button: raised circle in Matte, plain icon in AMOLED. */
@Composable
fun NeumoIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 21.dp,
    tint: Color? = null,
    background: Color? = null,
    inset: Boolean = false,
    enabled: Boolean = true,
) {
    val palette = LocalFotoColors.current
    val matte = isMatteAppearance
    val glyphTint = tint ?: palette.textPrimary
    val base = modifier
        .size(size)
        .clip(CircleShape)
    val styled = if (matte) {
        base.then(
            if (inset) Modifier.neumoWell(CircleShape)
            else Modifier.neumoRaised(CircleShape, 3.dp, background ?: palette.surface),
        )
    } else {
        base
    }.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    Box(modifier = styled, contentAlignment = Alignment.Center) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) glyphTint else palette.textMuted,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Small leading icon slot: recessed accent well in Matte, plain muted icon in AMOLED. */
@Composable
fun NeumoIconWell(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    tint: Color? = null,
    background: Color? = null,
) {
    val palette = LocalFotoColors.current
    if (isMatteAppearance) {
        val bg = background ?: palette.well
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .then(
                    if (bg == palette.well) Modifier.neumoWell(CircleShape)
                    else Modifier.background(bg, CircleShape).border(1.dp, palette.wellBorder, CircleShape),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint ?: palette.accent,
                modifier = Modifier.size(iconSize),
            )
        }
    } else {
        Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(iconSize.coerceAtLeast(20.dp)),
            )
        }
    }
}

/** Appearance-aware switch: white/black flat switch for AMOLED, accented inset switch for Matte. */
@Composable
fun NeumoToggle(checked: Boolean, modifier: Modifier = Modifier) {
    val palette = LocalFotoColors.current
    val matte = isMatteAppearance
    val trackShape = RoundedCornerShape(13.dp)
    val trackColor = when {
        matte && checked -> palette.accent
        matte -> palette.well
        checked -> palette.textPrimary
        else -> palette.border
    }
    val trackBorder = when {
        matte && checked -> palette.accentDeep
        matte -> palette.wellBorder
        else -> palette.border
    }
    val knobColor = when {
        matte && checked -> palette.onAccent
        matte -> Color(0xFF34363F)
        checked -> palette.background
        else -> palette.textMuted
    }
    val track = modifier
        .size(46.dp, 26.dp)
        .clip(trackShape)
        .background(trackColor, trackShape)
        .border(1.dp, trackBorder, trackShape)
        .padding(3.dp)
    Box(modifier = track, contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .then(
                    if (matte && !checked) {
                        Modifier
                            .shadow(1.5.dp, CircleShape, clip = false, ambientColor = palette.shadowDark, spotColor = palette.shadowDark)
                            .background(knobColor, CircleShape)
                            .border(1.dp, palette.border, CircleShape)
                    } else if (matte) {
                        Modifier.background(knobColor, CircleShape)
                    } else {
                        Modifier.background(knobColor, CircleShape)
                    },
                ),
        )
    }
}
