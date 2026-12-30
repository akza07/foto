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
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fool.akza.foto.data.Appearance

/**
 * Appearance-aware surface primitives.
 *
 * In [Appearance.MATTE] these draw the revision-2 neumorphic treatment: raised
 * surfaces carry two soft drop shadows (dark down-right, light up-left), and
 * recessed wells carry two soft inner shadows, exactly as the OpenPencil
 * design system specifies. In [Appearance.AMOLED] the same call sites render
 * flat pure-black/zinc surfaces with a hairline, so screens do not branch on
 * appearance themselves. Callers only choose semantic roles and elevation.
 */

// Rev 2 shadow tokens, straight from the design system board.
private val MatteDarkTiny = Color(0xFF0C0C0E)
private val MatteLightTiny = Color(0xFF282A32)
private val MatteDarkSmall = Color(0xFF0B0B0D)
private val MatteLightSmall = Color(0xFF292B33)
private val MatteDarkLarge = Color(0xFF08080A)
private val MatteLightLarge = Color(0xFF2B2D36)
private val MatteInsetDark = Color(0xFF0C0C0E)
private val MatteInsetLight = Color(0xFF272930)

/** Raised extruded surface — dual soft shadows in Matte, flat bordered in AMOLED. */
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
    if (!isMatteAppearance) {
        return this
            .background(bg, shape)
            .border(1.dp, edge, shape)
    }
    // Design system: small controls/tiles use 5/12 + -4/10; badges and tiny
    // chips use 2/5 + -2/4. Larger overlay cards use [neumoOverlay].
    val tiny = elevation <= 2.dp
    val dark = if (tiny) MatteDarkTiny else MatteDarkSmall
    val light = if (tiny) MatteLightTiny else MatteLightSmall
    val darkOffset = if (tiny) 2.dp else 5.dp
    val lightOffset = if (tiny) 2.dp else 4.dp
    val darkRadius = if (tiny) 5.dp else 12.dp
    val lightRadius = if (tiny) 4.dp else 10.dp
    return this
        .dropShadow(shape) {
            radius = darkRadius.toPx()
            offset = Offset(darkOffset.toPx(), darkOffset.toPx())
            this.color = dark
        }
        .dropShadow(shape) {
            radius = lightRadius.toPx()
            offset = Offset(-lightOffset.toPx(), -lightOffset.toPx())
            this.color = light
        }
        .background(bg, shape)
}

/**
 * Large overlay surface (dialogs, popovers, sheets, toasts, the radial wheel):
 * 18/36 dark + -8/20 light dual shadows on the matte surface. In AMOLED this
 * is a no-op so callers keep their flat border/elevation treatment.
 */
@Composable
fun Modifier.neumoOverlay(
    shape: Shape,
    color: Color? = null,
): Modifier {
    if (!isMatteAppearance) return this
    val palette = LocalFotoColors.current
    val bg = color ?: palette.surface
    return this
        .dropShadow(shape) {
            radius = 36.dp.toPx()
            offset = Offset(18.dp.toPx(), 18.dp.toPx())
            this.color = MatteDarkLarge
        }
        .dropShadow(shape) {
            radius = 20.dp.toPx()
            offset = Offset(-8.dp.toPx(), -8.dp.toPx())
            this.color = MatteLightLarge
        }
        .background(bg, shape)
}

/** Recessed surface — dual inner shadows in Matte, flat zinc well in AMOLED. */
@Composable
fun Modifier.neumoWell(shape: Shape, color: Color? = null): Modifier {
    val palette = LocalFotoColors.current
    if (!isMatteAppearance) {
        return this
            .background(color ?: palette.well, shape)
            .border(1.dp, palette.wellBorder, shape)
    }
    return this
        .innerShadow(shape) {
            radius = 7.dp.toPx()
            offset = Offset(3.dp.toPx(), 3.dp.toPx())
            this.color = MatteInsetDark
        }
        .innerShadow(shape) {
            radius = 6.dp.toPx()
            offset = Offset(-2.dp.toPx(), -2.dp.toPx())
            this.color = MatteInsetLight
        }
        .background(color ?: palette.well, shape)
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
    val sized = modifier.size(size)
    val shaped = if (matte) {
        if (inset) {
            sized.neumoWell(CircleShape)
        } else {
            sized.neumoRaised(CircleShape, 3.dp, background ?: palette.surface)
        }
    } else {
        sized
    }
    val styled = shaped
        .clip(CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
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
        val sized = modifier.size(size)
        val styled = if (bg == palette.well) {
            sized.neumoWell(CircleShape)
        } else {
            sized
                .background(bg, CircleShape)
                .border(1.dp, palette.wellBorder, CircleShape)
        }.clip(CircleShape)
        Box(modifier = styled, contentAlignment = Alignment.Center) {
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

/** Appearance-aware switch: white/black flat switch for AMOLED, inset sand switch for Matte. */
@Composable
fun NeumoToggle(checked: Boolean, modifier: Modifier = Modifier) {
    val palette = LocalFotoColors.current
    val matte = isMatteAppearance
    val trackShape = RoundedCornerShape(13.dp)
    if (matte) {
        // Rev 2: both track states are recessed wells; ON paints the well sand.
        val trackColor = if (checked) palette.accent else palette.well
        val knobColor = if (checked) Color(0xFF2A241D) else Color(0xFF34363F)
        val track = modifier
            .size(46.dp, 26.dp)
            .neumoWell(trackShape, trackColor)
            .clip(trackShape)
            .padding(3.dp)
        Box(
            modifier = track,
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            val knob = Modifier
                .size(20.dp)
                .then(
                    if (checked) {
                        Modifier.background(knobColor, CircleShape)
                    } else {
                        Modifier
                            .neumoRaised(CircleShape, elevation = 2.dp, color = knobColor)
                            .clip(CircleShape)
                    },
                )
            Box(modifier = knob)
        }
        return
    }
    val trackColor = if (checked) palette.textPrimary else palette.border
    val knobColor = if (checked) palette.background else palette.textMuted
    val track = modifier
        .size(46.dp, 26.dp)
        .clip(trackShape)
        .background(trackColor, trackShape)
        .border(1.dp, palette.border, trackShape)
        .padding(3.dp)
    Box(modifier = track, contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(knobColor, CircleShape),
        )
    }
}
