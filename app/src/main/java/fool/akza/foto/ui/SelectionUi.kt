package fool.akza.foto.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.data.MediaFolder
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.GalleryDirectory
import fool.akza.foto.data.SelectionActionPlacement
import fool.akza.foto.ui.theme.Accent
import fool.akza.foto.ui.theme.DeleteRed
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.OnAccent
import fool.akza.foto.ui.theme.SurfaceHi
import fool.akza.foto.ui.theme.neumoRaised
import fool.akza.foto.ui.theme.neumoWell
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.Surface as SurfaceColor
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary
import fool.akza.foto.ui.theme.isMatteAppearance
import fool.akza.foto.ui.theme.neumoOverlay

/** Holds the gallery's selection-mode state and the set of selected items/folders. */
data class SelectionState(
    val active: Boolean = false,
    val selected: List<MediaItem> = emptyList(),
    val selectedFolders: List<MediaFolder> = emptyList(),
    val selectedDirectories: List<GalleryDirectory> = emptyList(),
)

/** Number of selection units (folders count as 1 each, loose items as 1 each). */
val SelectionState.size: Int get() = selected.size + selectedFolders.size + selectedDirectories.size

/**
 * Number of media items the selection resolves to: a picked album or parent
 * directory contributes everything it contains, so the count in the app bar
 * matches what a delete/copy/share will actually act on.
 */
val SelectionState.itemCount: Int
    get() = selected.size +
        selectedFolders.sumOf { it.count } +
        selectedDirectories.sumOf { it.folder.count }

/**
 * Height of the full-width bottom bar; grids reserve this plus a gap so the
 * last row can scroll clear of it.
 */
internal val SelectionBottomBarHeight = 68.dp

/**
 * Height of the side rail (four stacked actions + padding). Generous on purpose:
 * the label line box grows with the font scale, and the grids reserve this much
 * at the end of the list so the last row always scrolls clear of the rail.
 */
internal val SelectionRailHeight = 288.dp

/** Width of the side rail. Kept narrow so it covers as little grid as possible. */
internal val SelectionRailWidth = 76.dp

/**
 * Minimum window height for the side rail. On a landscape phone a ~288dp rail
 * would fill the screen and its reserved end space would leave almost no grid,
 * so short windows keep the original bottom bar.
 */
internal val SelectionRailMinWindowHeight = 600.dp

/** Where the selection bar is anchored for a given placement. */
internal fun SelectionActionPlacement.anchor(): Alignment = when (this) {
    SelectionActionPlacement.BOTTOM -> Alignment.BottomCenter
    // Absolute (not Start/End) so the rail stays on the physical side the user
    // picked, and slides in from that side, even under an RTL layout.
    SelectionActionPlacement.LEFT -> AbsoluteAlignment.BottomLeft
    SelectionActionPlacement.RIGHT -> AbsoluteAlignment.BottomRight
}

/**
 * Vertical room a grid must reserve at the end of its list while selecting: the
 * bottom bar's height, or the side rail's height so the last row can scroll
 * above the rail instead of hiding behind it.
 */
internal fun SelectionActionPlacement.reservedEndSpace(): Dp = when (this) {
    SelectionActionPlacement.BOTTOM -> SelectionBottomBarHeight
    SelectionActionPlacement.LEFT, SelectionActionPlacement.RIGHT -> SelectionRailHeight
}

/**
 * Floating multi-select action bar. [SelectionActionPlacement.BOTTOM] keeps the
 * original full-width bar; [SelectionActionPlacement.LEFT] / [RIGHT] render a
 * compact vertical rail hugging that edge so the actions stay inside the reach
 * of a thumb in one-handed use.
 */
@Composable
internal fun SelectionActionBar(
    placement: SelectionActionPlacement,
    onDelete: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onShare: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (placement == SelectionActionPlacement.BOTTOM) {
        SelectionBottomBar(onDelete, onCopy, onMove, onShare, modifier)
    } else {
        SelectionSideRail(onDelete, onCopy, onMove, onShare, modifier)
    }
}

/** Full-width bar stacked along the bottom edge (the original layout). */
@Composable
private fun SelectionBottomBar(
    onDelete: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onShare: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        color = SurfaceColor,
        shadowElevation = 12.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelectionAction(Icons.Outlined.Delete, stringResource(R.string.action_delete), onDelete)
            SelectionAction(Icons.Outlined.ContentCopy, stringResource(R.string.action_copy), onCopy)
            SelectionAction(Icons.AutoMirrored.Outlined.DriveFileMove, stringResource(R.string.action_move), onMove)
            if (onShare != null) {
                SelectionAction(Icons.Outlined.Share, stringResource(R.string.action_share), onShare)
            }
        }
    }
}

/**
 * Compact vertical rail that hugs the left or right edge, sitting just above
 * the navigation bar so every action lands under the thumb.
 */
@Composable
private fun SelectionSideRail(
    onDelete: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onShare: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val railShape = RoundedCornerShape(26.dp)
    Surface(
        modifier = modifier
            .navigationBarsPadding()
            .padding(12.dp)
            .width(SelectionRailWidth)
            .then(
                if (isMatteAppearance) {
                    Modifier.neumoOverlay(railShape, SurfaceColor)
                } else Modifier,
            ),
        shape = railShape,
        color = if (isMatteAppearance) Color.Transparent else SurfaceColor,
        border = if (isMatteAppearance) null else BorderStroke(1.dp, Border),
        shadowElevation = if (isMatteAppearance) 0.dp else 8.dp,
    ) {
        Box {
            // The rail overlaps the grid, so swallow taps that land between the
            // actions: without this they would toggle a tile hidden behind it.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) { detectTapGestures { } },
            )
            Column(
                modifier = Modifier.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SelectionRailAction(Icons.Outlined.Delete, stringResource(R.string.action_delete), onDelete)
                SelectionRailAction(Icons.Outlined.ContentCopy, stringResource(R.string.action_copy), onCopy)
                SelectionRailAction(
                    Icons.AutoMirrored.Outlined.DriveFileMove,
                    stringResource(R.string.action_move),
                    onMove,
                )
                if (onShare != null) {
                    SelectionRailAction(Icons.Outlined.Share, stringResource(R.string.action_share), onShare)
                }
            }
        }
    }
}

@Composable
internal fun SelectionAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .neumoRaised(CircleShape, elevation = 2.dp, color = SurfaceHi)
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (icon == Icons.Outlined.Delete) DeleteRed else TextPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** One action in the vertical rail: icon over label, sized to the rail width. */
@Composable
private fun SelectionRailAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .neumoRaised(CircleShape, elevation = 2.dp, color = SurfaceHi)
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (icon == Icons.Outlined.Delete) DeleteRed else TextPrimary,
                modifier = Modifier.size(17.dp),
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** Circular selection indicator shown in the top-left of a tile in selection mode. */
@Composable
internal fun SelectionBadge(selected: Boolean, modifier: Modifier = Modifier) {
    val badgeShape = CircleShape
    Box(
        modifier = modifier
            .size(24.dp)
            .then(
                if (selected) Modifier.neumoRaised(badgeShape, elevation = 2.dp, color = Accent)
                else Modifier.neumoWell(badgeShape),
            )
            .clip(badgeShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = stringResource(R.string.selection_selected),
                tint = OnAccent,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
