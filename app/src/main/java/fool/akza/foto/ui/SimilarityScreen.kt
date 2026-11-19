package fool.akza.foto.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.similarity.DuplicateNaming
import fool.akza.foto.data.similarity.SimilarityGroup
import fool.akza.foto.data.similarity.SimilarityIndex
import fool.akza.foto.data.similarity.SimilarityIndexer
import fool.akza.foto.data.similarity.SimilaritySnapshot
import fool.akza.foto.data.similarity.SimilarityStore
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.ControlBorder
import fool.akza.foto.ui.theme.DeleteRed
import fool.akza.foto.ui.theme.EmptySurface
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary

private val SimilarityCardShape = RoundedCornerShape(16.dp)
private val SimilarityTileShape = RoundedCornerShape(12.dp)

/**
 * What the Albums smart tile needs to know. `groupCount == null` means the index
 * has not answered yet; `0` is a real, empty answer — the tile stays visible and
 * says so, so the feature is discoverable before the first duplicate turns up.
 */
internal data class SimilarityTileState(
    val groupCount: Int? = null,
    val preview: MediaItem? = null,
    /** Set when the user turned scanning off: nothing will ever appear. */
    val disabled: Boolean = false,
)

/**
 * Side of the thumbnails inside a group card. Two per row at phone widths,
 * which is enough to recognise the copies without turning the card into a
 * second gallery.
 */
private val GroupThumbSize = 84.dp

/**
 * Near-duplicate photos, grouped, with the three cleanup actions the index
 * exists to make possible. Opened from the smart tile on the Albums grid,
 * next to Insights.
 *
 * Everything here is derived from [SimilarityStore]: the screen re-reads the
 * snapshot whenever the index changes, the algorithm or sensitivity changes, or
 * the library reloads. Its own state is only what the user is looking at.
 */
@Composable
internal fun SimilarityScreen(
    items: List<MediaItem>,
    onBack: () -> Unit,
    onOpen: (List<MediaItem>, Int) -> Unit,
    onKeepBest: (SimilarityGroup) -> Unit,
    onRenameGroup: (SimilarityGroup, List<String>) -> Unit,
    onNotSimilar: (SimilarityGroup) -> Unit,
    onOpenSettings: () -> Unit,
    onThumbPositioned: (Uri, Rect) -> Unit,
    onThumbDisposed: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val settings by SettingsRepository.settings.collectAsState()
    val storeVersion by SimilarityStore.version.collectAsState()
    val indexGeneration by SimilarityIndexer.generation.collectAsState()
    val progress by SimilarityIndexer.progress.collectAsState()

    var snapshot by remember { mutableStateOf<SimilaritySnapshot?>(null) }
    // The group *and* its 1-based position in the list: the position is part of
    // the predefined name, so it has to be captured where the row is drawn.
    var keepTarget by remember { mutableStateOf<SimilarityGroup?>(null) }
    var renameTarget by remember { mutableStateOf<Pair<Int, SimilarityGroup>?>(null) }

    val algorithm = settings.similarityAlgorithm
    val sensitivity = settings.similaritySensitivity
    val indexingEnabled = settings.similarityIndexing

    LaunchedEffect(storeVersion, indexGeneration, algorithm, sensitivity, items, indexingEnabled) {
        snapshot = if (!indexingEnabled) {
            SimilaritySnapshot(emptyList(), 0)
        } else {
            SimilarityIndex.snapshot(context, items, algorithm, sensitivity)
        }
    }

    BackHandler { onBack() }

    val loaded = snapshot

    FrostedHeaderScaffold(
        background = AmoledBlack,
        header = { SettingsHeader(title = stringResource(R.string.similarity_title), onBack = onBack) },
    ) { listModifier ->
        LazyColumn(
            modifier = listModifier.navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 20.dp,
                top = frostedContentTopPadding(20.dp),
                end = 20.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SimilaritySummaryCard(snapshot = loaded, isIndexing = progress.isIndexing) }

            item {
                Text(
                    text = stringResource(algorithm.descriptionRes),
                    color = TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp),
                )
            }

            when {
                !indexingEnabled -> item {
                    EmptySimilarity(
                        title = stringResource(R.string.similarity_empty_disabled_title),
                        body = stringResource(R.string.similarity_empty_disabled_body),
                        actionLabel = stringResource(R.string.similarity_empty_settings_action),
                        onAction = onOpenSettings,
                    )
                }

                loaded == null -> item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = TextPrimary,
                            trackColor = Border,
                        )
                    }
                }

                loaded.isEmpty -> item {
                    // "If there's nothing to show, it shows as empty" — an empty
                    // library, a fresh index and a fully cleaned-up library all
                    // land here rather than on a blank screen.
                    EmptySimilarity(
                        title = stringResource(R.string.similarity_empty_title),
                        body = if (progress.isIndexing) {
                            stringResource(R.string.similarity_empty_indexing)
                        } else {
                            stringResource(R.string.similarity_empty_body)
                        },
                    )
                }

                else -> itemsIndexed(loaded.groups) { index, group ->
                    SimilarityGroupCard(
                        group = group,
                        groupIndex = index + 1,
                        onOpen = onOpen,
                        onKeepBest = { keepTarget = group },
                        onRename = { renameTarget = (index + 1) to group },
                        onNotSimilar = { onNotSimilar(group) },
                        onThumbPositioned = onThumbPositioned,
                        onThumbDisposed = onThumbDisposed,
                    )
                }
            }

            if (loaded?.truncated == true) {
                item {
                    Text(
                        text = stringResource(R.string.similarity_truncated),
                        color = TextMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            item { SimilarityPrivacyNote() }
        }
    }

    // Keep-best: destructive, and the only action here that removes files, so it
    // always confirms — the same rule bulk deletes follow.
    keepTarget?.let { group ->
        val duplicates = group.duplicates
        ConfirmDialog(
            title = stringResource(R.string.similarity_keep_best_confirm_title),
            message = stringResource(
                R.string.similarity_keep_best_confirm_message,
                stringResource(R.string.similarity_keep_best_keep_one),
                pluralStringResource(
                    R.plurals.similarity_photo_count,
                    duplicates.size,
                    duplicates.size,
                ),
            ),
            confirmLabel = stringResource(R.string.similarity_action_keep_best),
            destructive = true,
            badge = stringResource(R.string.confirm_badge_trash),
            badgeIcon = Icons.Outlined.Undo,
            onConfirm = {
                keepTarget = null
                onKeepBest(group)
            },
            onDismiss = { keepTarget = null },
        )
    }

    renameTarget?.let { (groupIndex, group) ->
        val names = remember(groupIndex, group, settings.similarityNameFormat) {
            val dateMillis = group.best.dateTaken.takeIf { it > 0L } ?: group.best.dateAdded
            group.items.mapIndexed { memberIndex, item ->
                DuplicateNaming.groupName(
                    format = settings.similarityNameFormat,
                    dateMillis = dateMillis,
                    groupIndex = groupIndex,
                    memberIndex = memberIndex + 1,
                    extension = DuplicateNaming.extensionOf(item.displayName),
                )
            }
        }
        SimilarityRenameDialog(
            format = settings.similarityNameFormat,
            group = group,
            groupIndex = groupIndex,
            onDismiss = { renameTarget = null },
            onConfirm = {
                renameTarget = null
                onRenameGroup(group, names)
            },
        )
    }
}

/**
 * Headline card: how many groups, how many photos, how much of the library is
 * in the index, and which algorithm produced it.
 */
@Composable
private fun SimilaritySummaryCard(snapshot: SimilaritySnapshot?, isIndexing: Boolean) {
    val groups = snapshot?.groups?.size ?: 0
    val duplicates = snapshot?.duplicatePhotos ?: 0
    val indexed = snapshot?.indexedPhotos ?: 0

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SimilarityCardShape,
        color = ThemeSurface,
        border = BorderStroke(1.dp, ControlBorder),
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // An icon well gives the headline something to anchor to. A bare
            // large number on a dark card reads as an unlabelled stat.
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(EmptySurface)
                    .border(1.dp, ControlBorder, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    tint = TextPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = pluralStringResource(
                        R.plurals.similarity_group_count,
                        groups,
                        groups,
                    ),
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(
                        R.string.similarity_summary,
                        pluralStringResource(
                            R.plurals.similarity_photo_count,
                            duplicates,
                            duplicates,
                        ),
                        pluralStringResource(R.plurals.similarity_group_count, groups, groups),
                    ),
                    color = TextMuted,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
                if (isIndexing) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = TextPrimary,
                            trackColor = Border,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.similarity_tile_scanning),
                            color = TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    Text(
                        text = pluralStringResource(
                            R.plurals.similarity_indexed_photos,
                            indexed,
                            indexed,
                        ),
                        color = TextMuted,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SimilarityGroupCard(
    group: SimilarityGroup,
    groupIndex: Int,
    onOpen: (List<MediaItem>, Int) -> Unit,
    onKeepBest: () -> Unit,
    onRename: () -> Unit,
    onNotSimilar: () -> Unit,
    onThumbPositioned: (Uri, Rect) -> Unit,
    onThumbDisposed: (Uri) -> Unit,
) {
    val count = group.size
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SimilarityCardShape,
        color = ThemeSurface,
        border = BorderStroke(1.dp, ControlBorder),
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(vertical = 16.dp)) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.similarity_group_label, groupIndex),
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                // Filled chip, not just muted text: the closest match is the
                // reason this group exists and should read at a glance.
                val matchDescription = stringResource(
                    R.string.similarity_match_description,
                    group.matchPercent,
                )
                Surface(
                    shape = CircleShape,
                    color = EmptySurface,
                    border = BorderStroke(1.dp, ControlBorder),
                    modifier = Modifier.semantics {
                        contentDescription = matchDescription
                    },
                ) {
                    Text(
                        text = stringResource(R.string.similarity_match_chip, group.matchPercent),
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(
                    R.string.similarity_group_hint,
                    pluralStringResource(R.plurals.similarity_photo_count, count, count),
                ),
                color = TextMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            Spacer(Modifier.height(12.dp))

            FlowRow(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                group.items.forEachIndexed { index, item ->
                    GroupThumb(
                        item = item,
                        isBest = index == 0,
                        position = index + 1,
                        total = count,
                        onClick = { onOpen(group.items, index) },
                        onThumbPositioned = onThumbPositioned,
                        onThumbDisposed = onThumbDisposed,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = Border)
            Spacer(Modifier.height(12.dp))

            // FlowRow rather than a horizontal scroller: an off-screen action is
            // an action most people never discover. All three wrap into view.
            FlowRow(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GroupAction(
                    text = stringResource(R.string.similarity_action_keep_best),
                    icon = Icons.Outlined.DeleteOutline,
                    style = GroupActionStyle.DESTRUCTIVE,
                    description = stringResource(
                        R.string.similarity_keep_best_description,
                        count - 1,
                    ),
                    onClick = onKeepBest,
                )
                GroupAction(
                    text = stringResource(R.string.similarity_action_rename_group),
                    icon = Icons.Outlined.DriveFileRenameOutline,
                    style = GroupActionStyle.PRIMARY,
                    description = stringResource(R.string.similarity_rename_description),
                    onClick = onRename,
                )
                GroupAction(
                    text = stringResource(R.string.similarity_action_not_similar),
                    icon = Icons.Outlined.VisibilityOff,
                    style = GroupActionStyle.NEUTRAL,
                    description = stringResource(R.string.similarity_not_similar_description),
                    onClick = onNotSimilar,
                )
            }
        }
    }
}

private enum class GroupActionStyle { DESTRUCTIVE, PRIMARY, NEUTRAL }

@Composable
private fun GroupThumb(
    item: MediaItem,
    isBest: Boolean,
    position: Int,
    total: Int,
    onClick: () -> Unit,
    onThumbPositioned: (Uri, Rect) -> Unit,
    onThumbDisposed: (Uri) -> Unit,
) {
    // Bounds are kept out of state: a scroll frame must not recompose every
    // thumb just to update a rect the viewer reads once on open.
    DisposableEffect(item.uri) {
        onDispose { onThumbDisposed(item.uri) }
    }
    val name = item.displayName ?: stringResource(R.string.similarity_unnamed_photo)
    val description = stringResource(
        if (isBest) R.string.similarity_best_thumb_description
        else R.string.similarity_thumb_description,
        position,
        total,
        name,
    )
    Column(
        modifier = Modifier.width(GroupThumbSize),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(GroupThumbSize)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, ControlBorder, RoundedCornerShape(10.dp))
                .background(AmoledBlack)
                // Default indication: a visible press state, which the previous
                // `indication = null` suppressed entirely.
                .clickable(role = Role.Button, onClick = onClick)
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) onThumbPositioned(item.uri, coords.boundsInWindow())
                }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Thumb(item = item, modifier = Modifier.fillMaxSize())
            if (isBest) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(TextPrimary)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = AmoledBlack,
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = stringResource(R.string.similarity_best_badge),
                        color = AmoledBlack,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = name,
            color = TextPrimary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = formatBytes(item.sizeBytes),
            color = TextMuted,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

/**
 * Action pill. Each style carries a distinct fill, icon and label colour, so
 * the destructive action never looks interchangeable with the safe ones —
 * colour is reinforced by both an icon and the wording, never used alone.
 */
@Composable
private fun GroupAction(
    text: String,
    icon: ImageVector,
    style: GroupActionStyle,
    description: String,
    onClick: () -> Unit,
) {
    val foreground = when (style) {
        GroupActionStyle.DESTRUCTIVE -> DeleteRed
        GroupActionStyle.PRIMARY -> AmoledBlack
        GroupActionStyle.NEUTRAL -> TextPrimary
    }
    val background = when (style) {
        GroupActionStyle.PRIMARY -> TextPrimary
        else -> Color.Transparent
    }
    val outline = when (style) {
        GroupActionStyle.DESTRUCTIVE -> DeleteRed
        GroupActionStyle.NEUTRAL -> ControlBorder
        GroupActionStyle.PRIMARY -> null
    }

    Surface(
        shape = CircleShape,
        color = background,
        border = outline?.let { BorderStroke(1.dp, it) },
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                color = foreground,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000L -> String.format("%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format("%.0f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

/**
 * Rename preview. The pattern itself is not editable here — it lives in
 * Settings — so the user only has to recognise that the group will share a name
 * and stay together, and can follow the link to change it.
 */
@Composable
private fun SimilarityRenameDialog(
    format: String,
    group: SimilarityGroup,
    groupIndex: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val dateMillis = group.best.dateTaken.takeIf { it > 0L } ?: group.best.dateAdded
    val preview = DuplicateNaming.preview(
        format = format,
        dateMillis = dateMillis,
        groupIndex = groupIndex,
        memberCount = group.size,
        extensions = group.items.map { DuplicateNaming.extensionOf(it.displayName) },
    )

    AnimatedDialog(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            shape = SimilarityCardShape,
            color = ThemeSurface,
            border = BorderStroke(1.dp, Border),
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(
                    text = stringResource(R.string.similarity_rename_dialog_title),
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.similarity_rename_dialog_message),
                    color = TextMuted,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(16.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = AmoledBlack,
                    border = BorderStroke(1.dp, Border),
                ) {
                    Text(
                        text = preview,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }

                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DialogAction(
                        label = stringResource(R.string.action_cancel),
                        primary = false,
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    DialogAction(
                        label = stringResource(R.string.similarity_rename_confirm),
                        primary = true,
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** Dialog button, matching the shape and weights used by the other modals. */
@Composable
private fun DialogAction(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(10.dp),
        color = if (primary) TextPrimary else Color.Transparent,
        border = if (primary) null else BorderStroke(1.dp, Border),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = if (primary) AmoledBlack else TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun EmptySimilarity(
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(EmptySurface)
                .border(1.dp, ControlBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                // Two overlapping copies, not a filter glyph: the empty state
                // has to say what the feature is about without reading the copy.
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = null,
                tint = TextPrimary,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            color = TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = body,
            color = TextMuted,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            Surface(
                shape = CircleShape,
                color = TextPrimary,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onAction),
            ) {
                Text(
                    text = actionLabel,
                    color = AmoledBlack,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 24.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun SimilarityPrivacyNote() {
    Text(
        text = stringResource(R.string.similarity_privacy_note),
        color = TextMuted,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 8.dp, end = 12.dp),
    )
}

/**
 * Square smart tile on the Albums grid, paired with the Insights tile.
 *
 * Shows the largest group's best copy blurred as a backdrop, deliberately
 * unreadable for the same reason the Insights tile is: it is a hint that
 * duplicates exist, not a preview of them. The caption counts groups, and says
 * so plainly when there are none — the entry stays visible either way so the
 * feature is discoverable before the first duplicate is found.
 */
@Composable
internal fun SimilarityTile(
    state: SimilarityTileState,
    isIndexing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.similarity_tile_label)
    val groupCount = state.groupCount
    val caption = when {
        state.disabled -> stringResource(R.string.similarity_empty_disabled_title)
        groupCount == null -> stringResource(R.string.similarity_tile_scanning)
        groupCount == 0 && isIndexing -> stringResource(R.string.similarity_tile_scanning)
        groupCount == 0 -> stringResource(R.string.similarity_tile_none)
        else -> pluralStringResource(R.plurals.similarity_group_count, groupCount, groupCount)
    }
    val preview = state.preview

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "$label, $caption" }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(SimilarityTileShape)
                .background(ThemeSurface),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Thumb(
                    item = preview,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(radius = 28.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                        .graphicsLayer {
                            scaleX = 1.2f
                            scaleY = 1.2f
                        },
                )
            }
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(AmoledBlack.copy(alpha = 0.38f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    tint = TextPrimary,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = caption,
            color = TextMuted,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

