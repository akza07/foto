package fool.akza.foto.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.ui.theme.Accent
import fool.akza.foto.ui.theme.AccentWell
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.DeleteRed
import fool.akza.foto.ui.theme.OnAccent
import fool.akza.foto.ui.theme.RedWell
import fool.akza.foto.ui.theme.SurfaceHi
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.Well
import fool.akza.foto.ui.theme.WellBorder
import fool.akza.foto.ui.theme.isMatteAppearance
import fool.akza.foto.ui.theme.neumoOverlay
import fool.akza.foto.ui.theme.neumoRaised
import fool.akza.foto.ui.theme.neumoWell
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.TextPrimary
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Actions available from the viewer. The primary wheel keeps the three most
 * used (Delete/Info/Share) plus More; Crop/Rename/Wallpaper live in the More
 * card so the wheel never exceeds four sectors. */
internal enum class ViewerAction { Delete, Info, Share, More, Crop, Rename, Wallpaper }

internal fun ViewerAction.icon(): ImageVector = when (this) {
    ViewerAction.Delete -> Icons.Outlined.Delete
    ViewerAction.Info -> Icons.Outlined.Info
    ViewerAction.Share -> Icons.Outlined.Share
    ViewerAction.More -> Icons.Outlined.MoreHoriz
    ViewerAction.Crop -> Icons.Outlined.Crop
    ViewerAction.Rename -> Icons.Outlined.Edit
    ViewerAction.Wallpaper -> Icons.Outlined.Wallpaper
}

@StringRes
internal fun ViewerAction.labelRes(): Int = when (this) {
    ViewerAction.Delete -> R.string.action_delete
    ViewerAction.Info -> R.string.info_title
    ViewerAction.Share -> R.string.action_share
    ViewerAction.More -> R.string.action_more
    ViewerAction.Crop -> R.string.action_crop
    ViewerAction.Rename -> R.string.action_rename
    ViewerAction.Wallpaper -> R.string.action_wallpaper
}

private val WheelRadius = 132.dp
private val HubRadius = 38.dp
private val IconSize = 26.dp
private val IconRadiusFraction = 0.62f
private val SectorColumnWidth = 78.dp

private val RimColor = Color.White.copy(alpha = 0.32f)
private val RimShadow = Color.Black.copy(alpha = 0.60f)
private val SpokeColor = Color.White.copy(alpha = 0.26f)
private val HoverTint = Color.White.copy(alpha = 0.16f)
private val IconBacking = Color.Black.copy(alpha = 0.42f)
private val LabelShadow = Shadow(color = Color.Black.copy(alpha = 0.95f), blurRadius = 7f)

private fun wheelOuterPx(density: Density): Float = with(density) { WheelRadius.toPx() }

/** Dimming distance for the background image while the wheel is open. */
internal const val RADIAL_BLUR_DP = 16f

/** Clamps a long-press point so the whole wheel stays on-screen. */
internal fun clampRadialCenter(press: Offset, containerSize: IntSize, density: Density): Offset {
    val outer = wheelOuterPx(density)
    val edge = with(density) { 8.dp.toPx() }
    val w = containerSize.width.toFloat()
    val h = containerSize.height.toFloat()
    if (w < outer * 2f + edge * 2f || h < outer * 2f + edge * 2f) {
        return Offset(w / 2f, h / 2f)
    }
    return Offset(
        press.x.coerceIn(outer + edge, w - outer - edge),
        press.y.coerceIn(outer + edge, h - outer - edge),
    )
}

/** The action under [position] for a wheel centred at [center], or null to cancel.
 * [actions] sets the sectors; Delete stays at the top when it leads the list. */
internal fun radialHubRadius(matte: Boolean): Dp = if (matte) 23.dp else HubRadius

internal fun radialActionAt(
    position: Offset,
    center: Offset,
    density: Density,
    actions: List<ViewerAction> = listOf(
        ViewerAction.Delete,
        ViewerAction.Info,
        ViewerAction.Share,
        ViewerAction.More,
    ),
    hubRadius: Dp = HubRadius,
): ViewerAction? {
    if (actions.isEmpty()) return null
    val d = position - center
    val dist = d.getDistance()
    val outer = wheelOuterPx(density)
    val cancel = with(density) { hubRadius.toPx() }
    if (dist < cancel || dist > outer) return null
    val deg = atan2(d.y.toDouble(), d.x.toDouble()) * 180.0 / Math.PI
    val norm = ((deg.toFloat() + 90f) % 360f + 360f) % 360f
    val sector = 360f / actions.size
    return actions[(norm / sector).roundToInt() % actions.size]
}

/**
 * Glassy radial menu drawn at [center]. [progress] (0..1, spring-driven) scales and
 * fades the whole wheel so it blooms in and out of the press point.
 */
@Composable
internal fun ViewerActionWheel(
    center: Offset,
    hovered: ViewerAction?,
    containerSize: IntSize,
    density: Density,
    progress: Float,
    actions: List<ViewerAction> = listOf(
        ViewerAction.Delete,
        ViewerAction.Info,
        ViewerAction.Share,
        ViewerAction.More,
    ),
    modifier: Modifier = Modifier,
) {
    if (containerSize == IntSize.Zero || actions.isEmpty()) return

    val matte = isMatteAppearance
    val p = progress.coerceIn(0f, 1.2f)
    val hubRadiusDp = radialHubRadius(matte)
    val iconSizeDp = if (matte) 22.dp else IconSize
    val iconBackingDp = if (matte) 42.dp else IconSize + 10.dp
    val iconRadiusFraction = if (matte) 0.7045f else IconRadiusFraction
    val sectorColumnWidth = if (matte) 84.dp else SectorColumnWidth
    val outer = with(density) { (WheelRadius * p).toPx() }
    val hub = with(density) { (hubRadiusDp * p).toPx() }
    val sector = 360f / actions.size
    val iconRadius = outer * iconRadiusFraction
    val iconHalf = with(density) { (iconBackingDp / 2).toPx() }
    val columnHalf = with(density) { sectorColumnWidth.toPx() } / 2f
    val rim = with(density) { 1.dp.toPx() }
    val hoveredIndex = hovered?.let { actions.indexOf(it) } ?: -1
    val discColor = ThemeSurface
    val edgeColor = Border
    val deleteColor = DeleteRed
    val hoverPlateColor = AccentWell
    val hubColor = Well
    val hubEdgeColor = WellBorder
    val deleteHoverColor = if (matte) RedWell else deleteColor.copy(alpha = 0.32f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = progress.coerceIn(0f, 1f) },
    ) {
        if (matte) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = center.x - outer
                        translationY = center.y - outer
                    }
                    .size(WheelRadius * 2 * p)
                    .neumoOverlay(CircleShape, discColor),
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            if (!matte) {
                drawCircle(
                    color = Color(0x66000000),
                    radius = outer + rim * 2f,
                    center = Offset(center.x + rim * 3f, center.y + rim * 6f),
                )
                drawCircle(color = discColor, radius = outer, center = center)
            }
            val ringRadius = if (matte) outer * 0.924f else outer
            drawCircle(color = edgeColor, radius = ringRadius, center = center, style = Stroke(rim * 2f))

            if (hoveredIndex >= 0) {
                val start = -90f - sector / 2f + hoveredIndex * sector
                val wedge = Path().apply {
                    moveTo(center.x, center.y)
                    arcTo(
                        Rect(center.x - outer, center.y - outer, center.x + outer, center.y + outer),
                        start,
                        sector,
                        false,
                    )
                    close()
                }
                drawPath(
                    path = wedge,
                    color = if (hovered == ViewerAction.Delete) deleteHoverColor else hoverPlateColor,
                )
            }

            if (!matte) {
                for (i in actions.indices) {
                    val a = Math.toRadians((-90.0 - sector / 2.0 + i * sector).toDouble())
                    drawLine(
                        color = edgeColor,
                        start = Offset(
                            center.x + (cos(a) * hub).toFloat(),
                            center.y + (sin(a) * hub).toFloat(),
                        ),
                        end = Offset(
                            center.x + (cos(a) * outer).toFloat(),
                            center.y + (sin(a) * outer).toFloat(),
                        ),
                        strokeWidth = rim,
                    )
                }
                drawCircle(color = hubColor, radius = hub, center = center)
                drawCircle(color = Color(0xFF111216), radius = hub, center = center, style = Stroke(rim * 2f))
                drawCircle(color = edgeColor, radius = hub - rim, center = center, style = Stroke(rim))
            } else {
                // Matte wheel: four short ticks around the recessed hub instead
                // of full spokes, as drawn in the revision-2 design.
                val tickInner = hub + 6.dp.toPx() * p
                val tickOuter = hub + 38.dp.toPx() * p
                for (i in actions.indices) {
                    val a = Math.toRadians((-90.0 - sector / 2.0 + i * sector).toDouble())
                    drawLine(
                        color = edgeColor,
                        start = Offset(
                            center.x + (cos(a) * tickInner).toFloat(),
                            center.y + (sin(a) * tickInner).toFloat(),
                        ),
                        end = Offset(
                            center.x + (cos(a) * tickOuter).toFloat(),
                            center.y + (sin(a) * tickOuter).toFloat(),
                        ),
                        strokeWidth = rim,
                    )
                }
            }
        }

        if (matte) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = center.x - hub
                        translationY = center.y - hub
                    }
                    .size(hubRadiusDp * p * 2)
                    .neumoWell(CircleShape)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(20.dp * p),
                )
            }
        }

        // Raised action wells + labels.
        actions.forEachIndexed { index, action ->
            val a = Math.toRadians((-90.0 + index * sector).toDouble())
            val ix = center.x + (cos(a) * iconRadius).toFloat()
            val iy = center.y + (sin(a) * iconRadius).toFloat()
            val selected = hovered == action
            val delete = action == ViewerAction.Delete
            val backingColor = when {
                selected && delete -> DeleteRed
                selected -> AccentWell
                else -> SurfaceHi
            }
            val glyphTint = when {
                selected && delete -> OnAccent
                selected -> TextPrimary
                delete -> DeleteRed
                else -> TextPrimary
            }
            Column(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = ix - columnHalf
                        translationY = iy - iconHalf
                    }
                    .width(sectorColumnWidth),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(iconBackingDp)
                        .then(
                            if (matte) {
                                Modifier
                                    .neumoRaised(CircleShape, elevation = 4.dp, color = backingColor)
                                    .clip(CircleShape)
                            } else if (selected && delete) {
                                Modifier
                                    .clip(CircleShape)
                                    .background(DeleteRed, CircleShape)
                            } else {
                                Modifier
                                    .neumoRaised(CircleShape, elevation = 2.dp, color = backingColor)
                                    .clip(CircleShape)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = action.icon(),
                        contentDescription = null,
                        tint = glyphTint,
                        modifier = Modifier.size(iconSizeDp),
                    )
                }
                Text(
                    text = stringResource(action.labelRes()),
                    color = TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (!matte) {
            // Centre X (cancel) on the recessed hub.
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = null,
                tint = TextMuted,
                modifier = Modifier
                    .graphicsLayer {
                        translationX = center.x - hub * 0.42f
                        translationY = center.y - hub * 0.42f
                    }
                    .size(with(density) { (hub * 0.84f).toDp() }),
            )
        }

        // "Release to …" hint — raised matte pill.
        hovered?.let { action ->
            val label = stringResource(R.string.release_to, stringResource(action.labelRes()))
            val deleting = action == ViewerAction.Delete
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = center.x - 120.dp.toPx()
                        translationY = center.y + outer + 20.dp.toPx()
                    }
                    .width(240.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                if (matte) {
                    val hintShape = RoundedCornerShape(21.dp)
                    Surface(
                        shape = hintShape,
                        color = Color.Transparent,
                        modifier = Modifier.neumoRaised(hintShape, elevation = 4.dp, color = ThemeSurface),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (deleting) DeleteRed else Accent),
                            )
                            Text(
                                text = label,
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (deleting) DeleteRed else ThemeSurface,
                        border = BorderStroke(1.dp, if (deleting) DeleteRed else Border),
                        shadowElevation = 8.dp,
                    ) {
                        Text(
                            text = label,
                            color = if (deleting) OnAccent else TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }
    }
}
