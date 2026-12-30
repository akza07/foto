package fool.akza.foto.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import fool.akza.foto.R
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.canonicalDirPath
import fool.akza.foto.data.similarity.SimilarityGroup
import fool.akza.foto.data.similarity.SimilarityIndex
import fool.akza.foto.data.similarity.SimilarityIndexer
import fool.akza.foto.data.similarity.SimilaritySnapshot
import fool.akza.foto.data.similarity.SimilarityStore
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.ui.theme.Accent
import fool.akza.foto.ui.theme.AccentDeep
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.NeumoIconButton
import fool.akza.foto.ui.theme.NeumoIconWell
import fool.akza.foto.ui.theme.OnAccent
import fool.akza.foto.ui.theme.Well
import fool.akza.foto.ui.theme.WellBorder
import fool.akza.foto.ui.theme.neumoRaised
import fool.akza.foto.ui.theme.neumoWell
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.ControlBorder
import fool.akza.foto.ui.theme.DeleteRed
import fool.akza.foto.ui.theme.EmptySurface
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.isMatteAppearance
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary

private val SimilarityCardShape = RoundedCornerShape(20.dp)
private val SimilarityTileShape = RoundedCornerShape(16.dp)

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
 * Near-duplicate photos, grouped, with the two cleanup actions the index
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
    onNotSimilar: (SimilarityGroup) -> Unit,
    onDeleteItems: (List<MediaItem>) -> Unit = {},
    onShareItems: (List<MediaItem>) -> Unit = {},
    onOpenSettings: () -> Unit,
    onThumbPositioned: (Uri, Rect) -> Unit,
    onThumbDisposed: (Uri) -> Unit,
    /**
     * Photos whose card was just acted on (move, add, verdict): the card is
     * hidden instantly while the IO lands — the index needs a beat to catch up
     * and a confirmed action must not linger as if nothing happened.
     */
    hiddenUris: Set<Uri> = emptySet(),
) {
    val context = LocalContext.current
    val settings by SettingsRepository.settings.collectAsState()
    // Store version and index generation are observed inside the snapshot
    // effect instead of being collected at screen scope: they used to
    // recompose the whole list on every indexer invalidation. Progress is read
    // lazily inside the leaf composables below (summary card / empty state).

    var snapshot by remember { mutableStateOf<SimilaritySnapshot?>(null) }
    var keepTarget by remember { mutableStateOf<SimilarityGroup?>(null) }

    // ── Selection mode ────────────────────────────────────────────────────
    // Long-press a thumbnail (or use the header's select action) to pick
    // individual photos across groups; taps then toggle, and the floating bar
    // can delete or share the chosen set.
    var selectionActive by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var pendingSelectionDelete by remember { mutableStateOf<List<MediaItem>?>(null) }
    val haptics = LocalHapticFeedback.current
    fun clearSelection() {
        selectionActive = false
        selectedUris = emptySet()
    }
    fun enterSelection(item: MediaItem) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        selectionActive = true
        selectedUris = setOf(item.uri)
    }
    fun toggleSelection(item: MediaItem) {
        selectedUris = if (item.uri in selectedUris) {
            selectedUris - item.uri
        } else {
            selectedUris + item.uri
        }
    }

    val algorithm = settings.similarityAlgorithm
    val sensitivity = settings.similaritySensitivity
    val indexingEnabled = settings.similarityIndexing

    LaunchedEffect(
        algorithm,
        sensitivity,
        items,
        indexingEnabled,
    ) {
        if (!indexingEnabled) {
            snapshot = SimilaritySnapshot(emptyList(), 0)
            return@LaunchedEffect
        }
        // A grouping pass walks the whole library, so it must not pile onto a
        // pass that is already hashing every photo, nor restart per store
        // version bump: wait for the indexer to go quiet, then debounce so a
        // flurry of store writes coalesces into one rebuild.
        combine(SimilarityStore.version, SimilarityIndexer.generation) { _, _ -> Unit }
            .collectLatest {
                do {
                    SimilarityIndexer.awaitQuiet()
                    delay(250)
                } while (SimilarityIndexer.progress.value.isIndexing)
                snapshot = SimilarityIndex.snapshot(context, items, algorithm, sensitivity)
            }
    }

    BackHandler {
        if (selectionActive) {
            clearSelection()
        } else {
            onBack()
        }
    }

    val loaded = snapshot
    val visibleGroups = loaded?.groups?.filterNot { it.touches(hiddenUris) }.orEmpty()
    val allSimilarPhotos = visibleGroups.flatMap { it.items }
    val selectedPhotos = allSimilarPhotos.filter { it.uri in selectedUris }
    val allSelected = allSimilarPhotos.isNotEmpty() &&
        allSimilarPhotos.all { it.uri in selectedUris }

    Box(modifier = Modifier.fillMaxSize()) {
    FrostedHeaderScaffold(
        background = AmoledBlack,
        header = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectionActive) {
                    NeumoIconButton(
                        icon = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.selection_exit),
                        onClick = { clearSelection() },
                        size = 38.dp,
                        iconSize = 19.dp,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = pluralStringResource(
                            R.plurals.selection_count,
                            selectedPhotos.size,
                            selectedPhotos.size,
                        ),
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    NeumoIconButton(
                        icon = Icons.Outlined.SelectAll,
                        contentDescription = stringResource(R.string.select_all),
                        onClick = {
                            selectedUris = if (allSelected) {
                                emptySet()
                            } else {
                                allSimilarPhotos.map { it.uri }.toSet()
                            }
                        },
                        size = 38.dp,
                        iconSize = 19.dp,
                    )
                } else {
                    NeumoIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        onClick = onBack,
                        size = 38.dp,
                        iconSize = 19.dp,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.similarity_title),
                        color = TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (indexingEnabled && allSimilarPhotos.isNotEmpty()) {
                        NeumoIconButton(
                            icon = Icons.Outlined.SelectAll,
                            contentDescription = stringResource(R.string.similarity_select_photos),
                            onClick = { selectionActive = true },
                            size = 38.dp,
                            iconSize = 19.dp,
                        )
                    }
                }
            }
        },
    ) { listModifier ->
        LazyColumn(
            modifier = listModifier.navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = frostedContentTopPadding(20.dp),
                end = 16.dp,
                bottom = if (selectionActive) 84.dp else 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SimilaritySummaryCard(snapshot = loaded, isIndexing = { SimilarityIndexer.progress.value.isIndexing }) }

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
                        body = { stringResource(R.string.similarity_empty_disabled_body) },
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
                        body = {
                            if (SimilarityIndexer.progress.value.isIndexing) {
                                stringResource(R.string.similarity_empty_indexing)
                            } else {
                                stringResource(R.string.similarity_empty_body)
                            }
                        },
                    )
                }

                else -> itemsIndexed(
                    // Cards with a confirmed action hide instantly: the IO and
                    // the index catch-up behind it still take a beat, and the
                    // user should never watch a card they just dealt with.
                    items = visibleGroups,
                    key = { _, group -> group.stableKey },
                ) { index, group ->
                    SimilarityGroupCard(
                        group = group,
                        groupIndex = index + 1,
                        onOpen = onOpen,
                        onKeepBest = { keepTarget = group },
                        onNotSimilar = { onNotSimilar(group) },
                        selectionActive = selectionActive,
                        selectedUris = selectedUris,
                        onToggleSelect = { item -> toggleSelection(item) },
                        onEnterSelection = { item -> enterSelection(item) },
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

        // Floating bottom action bar while photos are selected.
        AnimatedVisibility(
            visible = selectionActive && selectedPhotos.isNotEmpty(),
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(160)) { it / 2 } + fadeOut(tween(120)),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                color = ThemeSurface,
                shadowElevation = 12.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SelectionAction(
                        icon = Icons.Outlined.Delete,
                        label = stringResource(R.string.action_delete),
                        onClick = { pendingSelectionDelete = selectedPhotos },
                    )
                    if (settings.allowSharing) {
                        SelectionAction(
                            icon = Icons.Outlined.Share,
                            label = stringResource(R.string.action_share),
                            onClick = {
                                val items = selectedPhotos
                                clearSelection()
                                onShareItems(items)
                            },
                        )
                    }
                }
            }
        }
    }

    // Batch delete for a similarity selection: same confirm contract as
    // selecting tiles in the gallery — always ask, show whether it is recoverable.
    pendingSelectionDelete?.let { batch ->
        if (batch.isNotEmpty()) {
            val canUndoDelete = batch.all { item ->
                item.safTreeUri != null ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                        !android.provider.DocumentsContract.isDocumentUri(context, item.uri))
            }
            ConfirmDialog(
                title = pluralStringResource(
                    R.plurals.delete_confirm_count,
                    batch.size,
                    batch.size,
                ),
                message = stringResource(
                    if (canUndoDelete) R.string.delete_confirm_message_trash
                    else R.string.delete_confirm_message_undoable,
                ),
                confirmLabel = stringResource(R.string.action_delete),
                destructive = true,
                badge = stringResource(
                    if (canUndoDelete) R.string.confirm_badge_trash
                    else R.string.confirm_badge_permanent,
                ),
                badgeIcon = if (canUndoDelete) Icons.AutoMirrored.Outlined.Undo else Icons.Outlined.WarningAmber,
                onConfirm = {
                    pendingSelectionDelete = null
                    clearSelection()
                    onDeleteItems(batch)
                },
                onDismiss = { pendingSelectionDelete = null },
            )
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
            badgeIcon = Icons.AutoMirrored.Outlined.Undo,
            onConfirm = {
                keepTarget = null
                onKeepBest(group)
            },
            onDismiss = { keepTarget = null },
        )
    }


}

/**
 * Headline card: how many groups, how many photos, how much of the library is
 * in the index, and which algorithm produced it.
 */
@Composable
private fun SimilaritySummaryCard(snapshot: SimilaritySnapshot?, isIndexing: () -> Boolean) {
    val groups = snapshot?.groups?.size ?: 0
    val duplicates = snapshot?.duplicatePhotos ?: 0
    val indexed = snapshot?.indexedPhotos ?: 0

    val matte = isMatteAppearance
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (matte) Modifier.neumoRaised(SimilarityCardShape, elevation = 4.dp, color = ThemeSurface)
                else Modifier,
            ),
        shape = SimilarityCardShape,
        color = ThemeSurface,
        border = if (matte) null else BorderStroke(1.dp, Border),
        shadowElevation = if (matte) 0.dp else 4.dp,
    ) {
        Row(
            modifier = Modifier.padding(if (matte) 18.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // An icon well gives the headline something to anchor to. A bare
            // large number on a dark card reads as an unlabelled stat.
            val wellSize = if (matte) 54.dp else 48.dp
            Box(
                modifier = Modifier
                    .size(wellSize)
                    .then(
                        if (matte) {
                            Modifier.neumoWell(CircleShape).clip(CircleShape)
                        } else {
                            Modifier
                                .clip(CircleShape)
                                .background(Well)
                                .border(1.dp, WellBorder, CircleShape)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    // Groups of similar photos, not copies.
                    imageVector = Icons.Outlined.Workspaces,
                    contentDescription = null,
                    tint = Accent,
                    modifier = Modifier.size(if (matte) 24.dp else 24.dp),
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
                if (isIndexing()) {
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

/** True when any of the card's photos was acted on — the card is hidden. */
private fun SimilarityGroup.touches(hidden: Set<Uri>): Boolean =
    hidden.isNotEmpty() && items.any { it.uri in hidden }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SimilarityGroupCard(
    group: SimilarityGroup,
    groupIndex: Int,
    onOpen: (List<MediaItem>, Int) -> Unit,
    onKeepBest: () -> Unit,
    onNotSimilar: () -> Unit,
    selectionActive: Boolean = false,
    selectedUris: Set<Uri> = emptySet(),
    onToggleSelect: (MediaItem) -> Unit = {},
    onEnterSelection: (MediaItem) -> Unit = {},
    onThumbPositioned: (Uri, Rect) -> Unit,
    onThumbDisposed: (Uri) -> Unit,
) {
    val matte = isMatteAppearance
    val count = group.size
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (matte) Modifier.neumoRaised(SimilarityCardShape, elevation = 4.dp, color = ThemeSurface)
                else Modifier,
            ),
        shape = SimilarityCardShape,
        color = ThemeSurface,
        border = if (matte) null else BorderStroke(1.dp, Border),
        shadowElevation = if (matte) 0.dp else 4.dp,
    ) {
        Column(modifier = Modifier.padding(vertical = 16.dp)) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (matte) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .neumoWell(CircleShape)
                            .clip(CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            tint = Accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    Icon(
                        // Copies of the same shot: "Group N" labels the cluster.
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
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
                MatchChip(group.matchPercent)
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
                        onClick = {
                            if (selectionActive) onToggleSelect(item) else onOpen(group.items, index)
                        },
                        onLongClick = {
                            if (selectionActive) onToggleSelect(item) else onEnterSelection(item)
                        },
                        selectionMode = selectionActive,
                        selected = item.uri in selectedUris,
                        onThumbPositioned = onThumbPositioned,
                        onThumbDisposed = onThumbDisposed,
                    )
                }
            }

            if (!selectionActive) {
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = Border)
                Spacer(Modifier.height(12.dp))

                // One row, two equal shares: Keep best and Not similar.
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(
                        8.dp,
                        if (matte) Alignment.CenterHorizontally else Alignment.Start,
                    ),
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
                        modifier = if (matte) Modifier else Modifier.weight(1f),
                    )
                    GroupAction(
                        text = stringResource(R.string.similarity_action_not_similar),
                        icon = Icons.Outlined.VisibilityOff,
                        style = GroupActionStyle.NEUTRAL,
                        description = stringResource(R.string.similarity_not_similar_description),
                        onClick = onNotSimilar,
                        modifier = if (matte) Modifier else Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private enum class GroupActionStyle { DESTRUCTIVE, PRIMARY, NEUTRAL }

/** The match chip both card kinds share: one filled read of the closest pair. */
@Composable
private fun MatchChip(matchPercent: Int) {
    val matchDescription = stringResource(R.string.similarity_match_description, matchPercent)
    val matte = isMatteAppearance
    val chipShape = if (matte) RoundedCornerShape(14.dp) else CircleShape
    Surface(
        shape = chipShape,
        color = if (matte) Color.Transparent else Well,
        border = if (matte) null else BorderStroke(1.dp, WellBorder),
        modifier = Modifier
            .then(if (matte) Modifier.neumoWell(chipShape) else Modifier)
            .semantics {
                contentDescription = matchDescription
            },
    ) {
        Text(
            text = stringResource(R.string.similarity_match_chip, matchPercent),
            color = if (matte) TextMuted else TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = if (matte) 6.dp else 5.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupThumb(
    item: MediaItem,
    isBest: Boolean,
    position: Int,
    total: Int,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onThumbPositioned: (Uri, Rect) -> Unit,
    onThumbDisposed: (Uri) -> Unit,
    /** Drawn on the raised surface instead of the card: existing group members. */
    surface: Boolean = false,
    /** Overrides the pure-candidate spoken description; null keeps that recipe. */
    description: String? = null,
) {
    // Bounds are kept out of state: a scroll frame must not recompose every
    // thumb just to update a rect the viewer reads once on open.
    DisposableEffect(item.uri) {
        onDispose { onThumbDisposed(item.uri) }
    }
    val name = item.displayName ?: stringResource(R.string.similarity_unnamed_photo)
    val baseSpoken = description ?: stringResource(
        if (isBest) R.string.similarity_best_thumb_description
        else R.string.similarity_thumb_description,
        position,
        total,
        name,
    )
    val spoken = if (selectionMode) {
        baseSpoken + " " + stringResource(
            if (selected) R.string.a11y_selected else R.string.a11y_not_selected,
        )
    } else {
        baseSpoken
    }
    Column(
        modifier = Modifier.width(GroupThumbSize),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val matte = isMatteAppearance
        val thumbShape = RoundedCornerShape(16.dp)
        Box(
            modifier = Modifier
                .size(GroupThumbSize)
                .then(
                    if (matte) {
                        Modifier.neumoWell(thumbShape).clip(thumbShape)
                    } else {
                        Modifier
                            .clip(thumbShape)
                            .background(Well)
                            .border(1.dp, WellBorder, thumbShape)
                    },
                )
                // Default indication: a visible press state, which the previous
                // `indication = null` suppressed entirely.
                .combinedClickable(
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) onThumbPositioned(item.uri, coords.boundsInWindow())
                }
                .semantics { contentDescription = spoken },
            contentAlignment = Alignment.Center,
        ) {
            Thumb(
                item = item,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            if (selectionMode) {
                if (!selected) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(AmoledBlack.copy(alpha = 0.45f)),
                    )
                }
                SelectionBadge(
                    selected = selected,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .zIndex(2f),
                )
            }
            if (isBest) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .then(
                            if (matte) {
                                Modifier.neumoRaised(CircleShape, elevation = 2.dp, color = Accent)
                                    .clip(CircleShape)
                            } else {
                                Modifier.clip(CircleShape).background(Accent)
                            },
                        )
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = OnAccent,
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = stringResource(R.string.similarity_best_badge),
                        color = OnAccent,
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
    modifier: Modifier = Modifier,
    /** False lets the pill wrap at its own width inside a `FlowRow`. */
    expand: Boolean = true,
) {
    val foreground = when (style) {
        GroupActionStyle.DESTRUCTIVE -> DeleteRed
        GroupActionStyle.PRIMARY -> OnAccent
        GroupActionStyle.NEUTRAL -> TextPrimary
    }
    val matte = isMatteAppearance
    val background = when (style) {
        GroupActionStyle.PRIMARY -> Accent
        else -> ThemeSurface
    }
    val outline = when (style) {
        GroupActionStyle.PRIMARY -> AccentDeep
        else -> Border
    }

    Surface(
        shape = CircleShape,
        color = if (matte) Color.Transparent else background,
        border = if (matte) null else BorderStroke(1.dp, outline),
        shadowElevation = if (matte) 0.dp else 3.dp,
        modifier = modifier
            .then(
                if (matte) {
                    Modifier
                        .height(44.dp)
                        .neumoRaised(CircleShape, elevation = 4.dp, color = background)
                } else {
                    Modifier.heightIn(min = 48.dp)
                },
            )
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        // Centred content: in a row the actions share equal widths, so the icon
        // + label sit in the middle of each share; when wrapping they keep a
        // symmetric inset instead, the way a standalone pill reads.
        Box(
            modifier = when {
                matte -> Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 8.dp)
                expand -> Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                else -> Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = foreground,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = text,
                    color = foreground,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000L -> String.format("%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format("%.0f KB", bytes / 1_000.0)
    else -> "$bytes B"
}


@Composable
private fun EmptySimilarity(
    title: String,
    body: @Composable () -> String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val matte = isMatteAppearance
        Box(
            modifier = Modifier
                .size(64.dp)
                .then(
                    if (matte) {
                        Modifier.neumoWell(CircleShape).clip(CircleShape)
                    } else {
                        Modifier
                            .clip(CircleShape)
                            .background(Well)
                            .border(1.dp, WellBorder, CircleShape)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                // Two overlapping copies, not a filter glyph: the empty state
                // has to say what the feature is about without reading the copy.
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = null,
                tint = Accent,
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
            text = body(),
            color = TextMuted,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            Surface(
                shape = CircleShape,
                color = if (isMatteAppearance) Color.Transparent else Accent,
                shadowElevation = if (isMatteAppearance) 0.dp else 3.dp,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .then(
                        if (isMatteAppearance) {
                            Modifier.neumoRaised(CircleShape, elevation = 4.dp, color = Accent)
                        } else Modifier,
                    )
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onAction),
            ) {
                Text(
                    text = actionLabel,
                    color = OnAccent,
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

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .neumoRaised(SimilarityTileShape, elevation = 4.dp)
            .clip(SimilarityTileShape)
            .semantics { contentDescription = "$label, $caption" }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
    ) {
        if (!isMatteAppearance && preview != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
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
            Box(modifier = Modifier.matchParentSize().background(AmoledBlack.copy(alpha = 0.35f)))
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            NeumoIconWell(
                icon = Icons.Outlined.ContentCopy,
                size = 46.dp,
                iconSize = 21.dp,
                tint = Accent,
            )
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
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
    }
}
