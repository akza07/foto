package fool.akza.foto.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Workspaces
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import fool.akza.foto.R
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.canonicalDirPath
import fool.akza.foto.data.similarity.GroupFolders
import fool.akza.foto.data.similarity.GroupedSection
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

/** A pending "Add to group" tap: the card, and the folder it would join. */
private data class PendingSimilarityAdd(
    val group: SimilarityGroup,
    val section: GroupedSection,
)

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
    /**
     * Moves the group into a new folder the user named in the dialog, inside
     * the destination the user picked ("" = beside the group's best photo).
     * Both are the user's choices, never defaulted here.
     */
    onGroupFolder: (SimilarityGroup, String, String) -> Unit,
    /**
     * The default "<prefix>-N" name for the move dialog at a given
     * destination, computed off-screen from the providers' own listings, so
     * the pre-filled number is the next free one where the folder will
     * actually go.
     */
    onRequestGroupFolderName: suspend (SimilarityGroup, String) -> String,
    /** The remembered destination directory ("" = beside the best photo). */
    destinationDirPath: String = "",
    onAddToGroup: (SimilarityGroup, GroupedSection) -> Unit,
    onNotSimilar: (SimilarityGroup) -> Unit,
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
    val storeVersion by SimilarityStore.version.collectAsState()
    val indexGeneration by SimilarityIndexer.generation.collectAsState()
    // Indexing progress is read lazily inside the leaf composables below (the
    // summary card and the empty-state body), never collected at this screen
    // scope: a StateFlow collected here would recompose the whole list ~10x/
    // second while a background index pass runs.

    var snapshot by remember { mutableStateOf<SimilaritySnapshot?>(null) }
    // The group *and* its 1-based position in the list: the position is part of
    // the predefined name, so it has to be captured where the row is drawn.
    var keepTarget by remember { mutableStateOf<SimilarityGroup?>(null) }
    // Grouping is not destructive, but it does move files: the gate is the
    // app's own name dialog — prefilled default, one line, consequence badge —
    // and nothing else stands between the confirm and the move (a granted
    // folder needs no system prompt).
    var groupTarget by remember { mutableStateOf<SimilarityGroup?>(null) }
    // The destination chosen in the browser, which is always the first step of
    // grouping — null while [groupTarget] is still waiting for that choice.
    // Keeping it explicit is what stops a group from landing in the last
    // remembered folder because the destination row was never opened.
    var groupDestination by remember { mutableStateOf<String?>(null) }
    // The prefilled "<prefix>-N" default for [groupTarget]'s dialog; null while
    // the off-screen numbering scan runs, and the dialog waits for it rather
    // than flashing an empty field.
    var groupFolderName by remember { mutableStateOf<String?>(null) }
    // Growing an existing group: the card can target more than one folder, so
    // the pending request carries the section that was tapped.
    var addTarget by remember { mutableStateOf<PendingSimilarityAdd?>(null) }

    val algorithm = settings.similarityAlgorithm
    val sensitivity = settings.similaritySensitivity
    val indexingEnabled = settings.similarityIndexing

    // The destination browser's tree: every directory the loaded library
    // actually uses and how many photos it directly holds, derived from the
    // same items the Albums view groups — an in-app browser, not a system
    // picker, so it opens instantly and styles like the rest of the app.
    // Counted so a folder of 2 vacation photos is not mistaken for the camera
    // roll, and folded into a tree by the picker so a parent like "DCIM" is
    // reachable even when every photo lives one level below it. Derived on the
    // default dispatcher, keeping the previous map until the new one lands
    // (one-frame-stale is fine).
    var folderPhotoCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    LaunchedEffect(items) {
        folderPhotoCounts = withContext(Dispatchers.Default) {
            items.asSequence()
                .mapNotNull { it.canonicalDirPath()?.trim('/') }
                .filter { it.isNotBlank() }
                .groupingBy { it }
                .eachCount()
        }
    }

    // The default name needs a folder scan (highest existing N at the chosen
    // destination), so it is requested off-screen while the destination browser
    // is up. A failed scan falls back to "<prefix>-1" — naming, not truth, is
    // what it provides.
    LaunchedEffect(groupTarget, groupDestination) {
        val target = groupTarget ?: run {
            groupFolderName = null
            return@LaunchedEffect
        }
        groupFolderName = null
        val destination = groupDestination ?: destinationDirPath
        groupFolderName = runCatching {
            onRequestGroupFolderName(target, destination)
        }.getOrNull()
            ?: GroupFolders.folderName(settings.similarityGroupFolderPrefix, 1)
    }

    LaunchedEffect(
        storeVersion,
        indexGeneration,
        algorithm,
        sensitivity,
        items,
        indexingEnabled,
    ) {
        // A grouping pass walks the whole library, so it must not pile onto a
        // pass that is already hashing every photo, nor restart per store
        // version bump: wait for the indexer to go quiet, then debounce so a
        // flurry of store writes coalesces into one rebuild. The completed pass
        // bumps [SimilarityIndexer.generation], which re-runs this effect
        // anyway.
        if (SimilarityIndexer.progress.value.isIndexing) return@LaunchedEffect
        delay(250)
        snapshot = if (!indexingEnabled) {
            SimilaritySnapshot(emptyList(), 0)
        } else {
            // Every indexed photo goes in, grouped ones included: a marked
            // group's hashes are what lets a new copy of the same shot be
            // matched to it and offered as a merge. The snapshot itself drops
            // the groups' members from the cleanup cards (and sections them
            // under the merge proposal) using the marker cache, so this screen
            // never stats a folder. Prefix-named folders from before markers
            // existed have no cache entry and resurface once — the accepted
            // no-migration noise.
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
                    items = loaded.groups.filterNot { it.touches(hiddenUris) },
                    // Stable identity: the card's target folders outlive the new
                    // photos (an add rewrites the list), and for a card without
                    // folders the lowest-sorting member URI keeps the identity
                    // through a quality re-rank of the best copy — see
                    // [SimilarityGroup.stableKey].
                    key = { _, group -> group.stableKey },
                ) { index, group ->
                    if (group.groupedSections.isEmpty()) {
                        SimilarityGroupCard(
                            group = group,
                            groupIndex = index + 1,
                            onOpen = onOpen,
                            onKeepBest = { keepTarget = group },
                            onGroupFolder = {
                                groupTarget = group
                                groupDestination = null
                            },
                            onNotSimilar = { onNotSimilar(group) },
                            onThumbPositioned = onThumbPositioned,
                            onThumbDisposed = onThumbDisposed,
                        )
                    } else {
                        MergedGroupCard(
                            group = group,
                            onOpen = onOpen,
                            onAddToGroup = { section -> addTarget = PendingSimilarityAdd(group, section) },
                            onNotSimilar = { onNotSimilar(group) },
                            onThumbPositioned = onThumbPositioned,
                            onThumbDisposed = onThumbDisposed,
                        )
                    }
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

    // The app's own gates: the destination browser comes first, so filing a
    // group is never an implicit "wherever it went last time"; then a name
    // dialog prefilled with the default "<prefix>-N", one line, consequence
    // badge — the system consent only ever appears when the folder has no
    // access grant, and the offer to grant it lives one screen up.
    groupTarget?.let { group ->
        val destination = groupDestination
        if (destination == null) {
            GroupDestinationDialog(
                count = group.size,
                photoCounts = folderPhotoCounts,
                initialDestination = destinationDirPath,
                onConfirm = { groupDestination = it },
                onDismiss = { groupTarget = null },
            )
        } else {
            val defaultName = groupFolderName ?: return@let
            GroupFolderNameDialog(
                count = group.size,
                defaultName = defaultName,
                initialDestination = destination,
                photoCounts = folderPhotoCounts,
                requestFolderName = { target -> onRequestGroupFolderName(group, target) },
                badge = stringResource(R.string.similarity_group_confirm_badge),
                onConfirm = { name, target ->
                    groupTarget = null
                    groupDestination = null
                    onGroupFolder(group, name, target)
                },
                onDismiss = {
                    groupTarget = null
                    groupDestination = null
                },
            )
        }
    }

    // Joining an existing group moves the new photos and rewrites that group's
    // snapshot, so it gets the same one-line gate as creating a folder — but it
    // names the folder that is about to absorb them.
    addTarget?.let { pending ->
        val count = pending.group.size
        ConfirmDialog(
            title = pluralStringResource(
                R.plurals.similarity_add_confirm_title,
                count,
                count,
                pending.section.dirName,
            ),
            message = stringResource(
                R.string.similarity_add_confirm_message,
                pending.section.dirName,
            ),
            badge = stringResource(R.string.similarity_group_confirm_badge),
            confirmLabel = stringResource(
                R.string.similarity_add_confirm_action,
                pending.section.dirName,
            ),
            destructive = false,
            onConfirm = {
                addTarget = null
                onAddToGroup(pending.group, pending.section)
            },
            onDismiss = { addTarget = null },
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
                    // Groups of similar photos, not copies: the headline is
                    // about the groups the scan found, and its main action files
                    // them into folders.
                    imageVector = Icons.Outlined.Workspaces,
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
private fun SimilarityGroup.touches(hidden: Set<Uri>): Boolean {
    if (hidden.isEmpty()) return false
    if (items.any { it.uri in hidden }) return true
    return groupedSections.any { section -> section.items.any { it.uri in hidden } }
}

/**
 * The gate before a folder move. The marker file makes the directory's *name*
 * irrelevant to grouping, so the name and the destination are the two things
 * worth asking for: the name field arrives prefilled with the default
 * "<prefix>-N" (next free number) and fully selected, and the destination row
 * shows the remembered folder (or "beside the group's photos" until one is
 * picked). Refused names are the prefix setting's rules — blank, hidden, or
 * carrying a separator — enforced here rather than at the provider, where the
 * failure mode is a mysteriously renamed folder.
 */
@Composable
private fun GroupFolderNameDialog(
    count: Int,
    defaultName: String,
    initialDestination: String,
    /** Canonical relative folder path to how many photos it directly holds. */
    photoCounts: Map<String, Int>,
    /** The next free "<prefix>-N" at a destination, for pristine re-picks. */
    requestFolderName: suspend (String) -> String,
    badge: String,
    onConfirm: (name: String, destination: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember {
        mutableStateOf(TextFieldValue(defaultName, selection = TextRange(0, defaultName.length)))
    }
    var error by remember { mutableStateOf<GroupFolders.PrefixError?>(null) }
    var destination by remember { mutableStateOf(initialDestination) }
    var showPicker by remember { mutableStateOf(false) }
    // The name is "pristine" until the user types in it. While it is, a
    // destination change re-picks the next free number for that destination;
    // once typed, the name is the user's and a collision at creation time
    // advances the number instead.
    var pristine by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    val pickDescription =
        stringResource(R.string.similarity_group_destination_row_description)
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(destination) {
        if (destination == initialDestination || !pristine) return@LaunchedEffect
        val next = runCatching { requestFolderName(destination) }.getOrNull()
            ?: return@LaunchedEffect
        if (!pristine) return@LaunchedEffect
        value = TextFieldValue(next, selection = TextRange(0, next.length))
    }

    fun submit() {
        val name = value.text.trim()
        val reason = GroupFolders.validate(name)
        error = reason
        if (reason == null) onConfirm(name, destination)
    }

    AnimatedDialog(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            shape = RoundedCornerShape(16.dp),
            color = ThemeSurface,
            border = BorderStroke(1.dp, ControlBorder),
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(EmptySurface)
                            .border(1.dp, ControlBorder, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CreateNewFolder,
                            contentDescription = null,
                            tint = TextPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = stringResource(R.string.similarity_group_confirm_title, count),
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.similarity_group_confirm_message_name),
                    color = TextMuted,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )

                Spacer(Modifier.height(16.dp))
                // Destination: a group can span several source directories, so
                // "beside the best photo" is an unpredictable place. The row
                // shows where the folder will land and opens the in-app picker;
                // the choice is remembered for the next move.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AmoledBlack)
                        .border(1.dp, Border, RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) { showPicker = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .semantics {
                            contentDescription = pickDescription
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.similarity_group_destination_label),
                            color = TextMuted,
                            fontSize = 11.sp,
                        )
                        Text(
                            text = if (destination.isBlank()) {
                                stringResource(R.string.similarity_group_destination_beside)
                            } else {
                                destination
                            },
                            color = TextPrimary,
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = stringResource(R.string.action_change),
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AmoledBlack)
                        .border(1.dp, Border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicTextField(
                        value = value,
                        onValueChange = {
                            value = it
                            error = null
                            // Typing makes the name the user's; destination
                            // changes no longer re-pick the number for it.
                            pristine = false
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = TextPrimary, fontSize = 16.sp),
                        cursorBrush = SolidColor(TextPrimary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focus),
                    )
                }

                val currentError = error
                if (currentError != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = when (currentError) {
                            GroupFolders.PrefixError.TOO_LONG -> stringResource(
                                R.string.similarity_group_prefix_too_long,
                                40,
                            )
                            else -> stringResource(R.string.similarity_group_prefix_error)
                        },
                        color = DeleteRed,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }

                Spacer(Modifier.height(14.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = EmptySurface,
                    border = BorderStroke(1.dp, Border),
                ) {
                    Text(
                        text = badge,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }

                Spacer(Modifier.height(24.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DialogButton(
                        label = stringResource(R.string.action_cancel),
                        onClick = onDismiss,
                        filled = false,
                        destructive = false,
                        modifier = Modifier.weight(1f),
                    )
                    DialogButton(
                        label = stringResource(R.string.similarity_group_confirm_action),
                        onClick = { submit() },
                        filled = true,
                        destructive = false,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (showPicker) {
        DirectoryPickerDialog(
            photoCounts = photoCounts,
            selected = destination,
            onPick = {
                destination = it
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }
}

/**
 * Step one of grouping: where the new folder goes.
 *
 * The destination is a choice, not a default to discover behind a small row
 * inside the name dialog — a user who never opened that row filed groups into
 * whatever folder happened to be remembered. Making the browser its own step
 * means the folder tree is always seen and the destination is always a
 * decision.
 */
@Composable
private fun GroupDestinationDialog(
    count: Int,
    photoCounts: Map<String, Int>,
    initialDestination: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    FolderBrowserDialog(
        title = stringResource(R.string.similarity_group_destination_pick_title),
        body = pluralStringResource(
            R.plurals.similarity_group_destination_step_body,
            count,
            count,
        ),
        confirmLabel = stringResource(R.string.similarity_group_destination_continue),
        photoCounts = photoCounts,
        selected = initialDestination,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** Re-opens the same browser from the name dialog to change the destination. */
@Composable
private fun DirectoryPickerDialog(
    photoCounts: Map<String, Int>,
    selected: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    FolderBrowserDialog(
        title = stringResource(R.string.similarity_group_destination_pick_title),
        body = stringResource(R.string.similarity_group_destination_pick_body),
        confirmLabel = stringResource(R.string.similarity_group_destination_use),
        photoCounts = photoCounts,
        selected = selected,
        onConfirm = onPick,
        onDismiss = onDismiss,
    )
}

/**
 * The in-app folder browser: the library's own folder tree, one level at a
 * time, with breadcrumbs back up to any ancestor.
 *
 * The flat inventory this replaces sorted every directory by full path, so
 * hundreds of rows sat in one list with no notion of a parent — and a folder
 * like "DCIM" could not be chosen even when every photo lived in
 * "DCIM/Camera". The tree navigates like a file browser: rows open folders,
 * the breadcrumb bar steps back up, and the confirm button commits the level
 * the user is looking at. "Beside the group's photos" (the legacy placement)
 * stays one tap away at the top level, so a remembered destination can always
 * be undone. The card uses most of the screen so a browser with many levels
 * is not a five-row peephole.
 */
@Composable
private fun FolderBrowserDialog(
    title: String,
    body: String,
    confirmLabel: String,
    photoCounts: Map<String, Int>,
    selected: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val root = remember(photoCounts) { FolderTree.build(photoCounts) }
    // Opens on the remembered destination so "change it" starts where the last
    // choice landed. A destination that no longer holds photos opens at the top
    // instead of on a level the tree cannot resolve.
    var currentPath by remember(root, selected) {
        mutableStateOf(
            if (selected.isNotBlank() && FolderTree.find(root, selected) != null) selected else "",
        )
    }
    val current = FolderTree.find(root, currentPath) ?: root
    val trail = remember(root, current.path) { FolderTree.trail(root, current.path) }

    AnimatedDialog(onDismiss = onDismiss) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            // Most of the screen, capped so a tall phone does not stretch a
            // two-folder tree into an empty sheet.
            val cardHeight = (maxHeight * 0.9f).coerceAtMost(680.dp)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(cardHeight),
                shape = RoundedCornerShape(16.dp),
                color = ThemeSurface,
                border = BorderStroke(1.dp, ControlBorder),
                shadowElevation = 0.dp,
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = title,
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = body,
                        color = TextMuted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )

                    Spacer(Modifier.height(14.dp))
                    BreadcrumbBar(
                        trail = trail,
                        onOpen = { currentPath = it },
                    )
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider(color = Border)

                    // One animated level at a time: going down pushes the
                    // list left, going back up pushes it right, so the tree has
                    // a spatial direction instead of swapping in place. The
                    // motion matches the app's other screens (a short slide plus
                    // a fade, under 250ms, FastOutSlowIn).
                    AnimatedContent(
                        targetState = current,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        transitionSpec = {
                            val descending = targetState.path.length > initialState.path.length
                            val direction = if (descending) 1 else -1
                            (
                                slideInHorizontally(
                                    animationSpec = tween(240, easing = FastOutSlowInEasing),
                                ) { full -> direction * full / 5 } + fadeIn(tween(160))
                                ).togetherWith(
                                slideOutHorizontally(
                                    animationSpec = tween(240, easing = FastOutSlowInEasing),
                                ) { full -> -direction * full / 5 } + fadeOut(tween(120)),
                            )
                        },
                        label = "folderLevel",
                    ) { level ->
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            if (level.path.isEmpty()) {
                                item(key = "beside") {
                                    DestinationRow(
                                        title = stringResource(R.string.similarity_group_destination_beside),
                                        subtitle = stringResource(R.string.similarity_group_destination_beside_hint),
                                        photoCount = 0,
                                        isSelected = selected.isBlank(),
                                        onClick = { onConfirm("") },
                                    )
                                }
                            }
                            items(
                                items = level.children,
                                key = { it.path.lowercase() },
                            ) { node ->
                                FolderRow(
                                    node = node,
                                    isSelected = node.path.equals(selected, ignoreCase = true),
                                    onOpen = { currentPath = node.path },
                                )
                            }
                            if (root.children.isEmpty()) {
                                item(key = "empty") {
                                    Text(
                                        text = stringResource(R.string.similarity_group_destination_pick_empty),
                                        color = TextMuted,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Border)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.similarity_group_destination_browser_current),
                        color = TextMuted,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    AnimatedContent(
                        targetState = current.path,
                        transitionSpec = {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                        },
                        label = "folderPath",
                    ) { path ->
                        Text(
                            text = if (path.isEmpty()) {
                                stringResource(R.string.similarity_group_destination_browser_root)
                            } else {
                                path
                            },
                            color = TextPrimary,
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (current.path.isEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.similarity_group_destination_pick_open_hint),
                            color = TextMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                    }

                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DialogButton(
                            label = stringResource(R.string.action_cancel),
                            onClick = onDismiss,
                            filled = false,
                            destructive = false,
                            modifier = Modifier.weight(1f),
                        )
                        DialogButton(
                            label = confirmLabel,
                            onClick = { onConfirm(current.path) },
                            filled = true,
                            destructive = false,
                            enabled = current.path.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The path to the current level, root first: an up arrow (one level) plus one
 * tappable crumb per ancestor. The tail is the level on screen, so the row
 * scrolls itself to keep it visible on deep paths.
 */
@Composable
private fun BreadcrumbBar(
    trail: List<FolderNode>,
    onOpen: (String) -> Unit,
) {
    val state = rememberLazyListState()
    val rootLabel = stringResource(R.string.similarity_group_destination_browser_root)
    val upDescription = stringResource(R.string.similarity_group_destination_browser_up)
    LaunchedEffect(trail) {
        if (trail.isNotEmpty()) state.scrollToItem(trail.lastIndex)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (trail.size > 1) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { onOpen(trail[trail.lastIndex - 1].path) }
                    .semantics { contentDescription = upDescription },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        LazyRow(
            modifier = Modifier.weight(1f),
            state = state,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(trail) { index, node ->
                if (index > 0) {
                    Text(
                        text = "/",
                        color = TextMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
                val isCurrent = index == trail.lastIndex
                Box(
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .then(
                            if (isCurrent) Modifier
                            else Modifier.clickable(role = Role.Button) { onOpen(node.path) },
                        )
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = node.name.ifBlank { rootLabel },
                        color = if (isCurrent) TextPrimary else TextMuted,
                        fontSize = 13.sp,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** One folder row in the browser: opens the folder, shows what is inside. */
@Composable
private fun FolderRow(
    node: FolderNode,
    isSelected: Boolean,
    onOpen: () -> Unit,
) {
    val photos = pluralStringResource(
        R.plurals.similarity_photo_count,
        node.totalPhotoCount,
        node.totalPhotoCount,
    )
    val subtitle = if (node.children.isEmpty()) {
        photos
    } else {
        stringResource(
            R.string.similarity_group_destination_row_breakdown,
            photos,
            pluralStringResource(
                R.plurals.similarity_group_destination_subfolder_count,
                node.children.size,
                node.children.size,
            ),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { selected = isSelected }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Folder,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = node.name,
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isSelected) {
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = TextPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** One destination row: folder name, full path, photo count, selected check. */
@Composable
private fun DestinationRow(
    title: String,
    subtitle: String,
    photoCount: Int,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = isSelected }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = subtitle,
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (photoCount > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = " · " + pluralStringResource(
                            R.plurals.similarity_photo_count,
                            photoCount,
                            photoCount,
                        ),
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
        }
        if (isSelected) {
            Spacer(Modifier.width(10.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = TextPrimary,
                modifier = Modifier.size(18.dp),
            )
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
    onGroupFolder: () -> Unit,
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
                    // Copies filed into a folder: "Group N" is the unit the
                    // group-folder action moves as a whole.
                    imageVector = Icons.Outlined.FolderCopy,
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
                        onClick = { onOpen(group.items, index) },
                        onThumbPositioned = onThumbPositioned,
                        onThumbDisposed = onThumbDisposed,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = Border)
            Spacer(Modifier.height(12.dp))

            // One row, three equal shares: the actions line up edge to edge
            // instead of wrapping raggedly, and the labels stay terse — the icon
            // and the accessibility description carry the detail.
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                    modifier = Modifier.weight(1f),
                )
                GroupAction(
                    text = stringResource(R.string.similarity_action_group),
                    icon = Icons.Outlined.CreateNewFolder,
                    style = GroupActionStyle.PRIMARY,
                    description = stringResource(R.string.similarity_group_folder_description),
                    onClick = onGroupFolder,
                    modifier = Modifier.weight(1f),
                )
                GroupAction(
                    text = stringResource(R.string.similarity_action_not_similar),
                    icon = Icons.Outlined.VisibilityOff,
                    style = GroupActionStyle.NEUTRAL,
                    description = stringResource(R.string.similarity_not_similar_description),
                    onClick = onNotSimilar,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private enum class GroupActionStyle { DESTRUCTIVE, PRIMARY, NEUTRAL }

/**
 * A merge proposal (plan §3, rule 3): new photos that look like the members of
 * one or more existing group folders.
 *
 * The card reads top to bottom as the consequence it is offering — the new
 * copies, then a labeled seam per target group, then that group's current
 * members. "Keep best" is deliberately absent: deleting curated members would
 * contradict what the folder means. "Not similar" still applies, and it only
 * writes a verdict for the new photos.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MergedGroupCard(
    group: SimilarityGroup,
    onOpen: (List<MediaItem>, Int) -> Unit,
    onAddToGroup: (GroupedSection) -> Unit,
    onNotSimilar: () -> Unit,
    onThumbPositioned: (Uri, Rect) -> Unit,
    onThumbDisposed: (Uri) -> Unit,
) {
    val newCount = group.size
    val sections = group.groupedSections
    val single = sections.singleOrNull()
    val title = if (single != null) {
        pluralStringResource(
            R.plurals.similarity_merge_title_single,
            newCount,
            newCount,
            single.dirName,
        )
    } else {
        pluralStringResource(
            R.plurals.similarity_merge_title_groups,
            newCount,
            newCount,
            pluralStringResource(R.plurals.similarity_group_count, sections.size, sections.size),
        )
    }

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
                    // Same folder glyph as a cleanup card: this one also ends in
                    // photos being filed together, just into an existing folder.
                    imageVector = Icons.Outlined.FolderCopy,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                MatchChip(group.matchPercent)
            }

            Spacer(Modifier.height(12.dp))

            // The new copies, on the plain card: no Best badge, because the
            // group already has one and this section is the part being offered,
            // not the part being kept.
            FlowRow(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                group.items.forEachIndexed { index, item ->
                    val name = item.displayName ?: stringResource(R.string.similarity_unnamed_photo)
                    GroupThumb(
                        item = item,
                        isBest = false,
                        position = index + 1,
                        total = newCount,
                        onClick = { onOpen(group.items, index) },
                        onThumbPositioned = onThumbPositioned,
                        onThumbDisposed = onThumbDisposed,
                        description = if (single != null) {
                            stringResource(
                                R.string.similarity_new_photo_description,
                                name,
                                group.matchPercent,
                                single.dirName,
                            )
                        } else {
                            stringResource(
                                R.string.similarity_new_photo_groups_description,
                                name,
                                group.matchPercent,
                                pluralStringResource(
                                    R.plurals.similarity_group_count,
                                    sections.size,
                                    sections.size,
                                ),
                            )
                        },
                    )
                }
            }

            // One seam and one existing-member section per target group: the
            // card can stand for more than one folder, and each Add action
            // below belongs to exactly one of them.
            sections.forEach { section ->
                Spacer(Modifier.height(16.dp))
                MergeSeam(section)
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    section.items.forEachIndexed { index, item ->
                        val name = item.displayName
                            ?: stringResource(R.string.similarity_unnamed_photo)
                        GroupThumb(
                            item = item,
                            isBest = index == 0,
                            position = index + 1,
                            total = section.items.size,
                            onClick = { onOpen(section.items, index) },
                            onThumbPositioned = onThumbPositioned,
                            onThumbDisposed = onThumbDisposed,
                            // Surface fill + border + seam: the existing members
                            // read as a group that is already filed, not as more
                            // candidates to sort.
                            surface = true,
                            description = stringResource(
                                if (index == 0) {
                                    R.string.similarity_group_member_best_thumb_description
                                } else {
                                    R.string.similarity_group_member_thumb_description
                                },
                                index + 1,
                                section.items.size,
                                name,
                                section.dirName,
                            ),
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = Border)
            Spacer(Modifier.height(12.dp))

            // Wrapping, not scrolling: the actions grow with the number of
            // target groups instead of hiding behind a horizontal swipe.
            FlowRow(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sections.forEach { section ->
                    GroupAction(
                        text = stringResource(
                            R.string.similarity_action_add_to_group,
                            section.dirName,
                        ),
                        icon = Icons.Outlined.ArrowDownward,
                        style = GroupActionStyle.PRIMARY,
                        description = pluralStringResource(
                            R.plurals.similarity_add_group_description,
                            newCount,
                            newCount,
                            section.dirName,
                        ),
                        onClick = { onAddToGroup(section) },
                        expand = false,
                    )
                }
                GroupAction(
                    text = stringResource(R.string.similarity_action_not_similar),
                    icon = Icons.Outlined.VisibilityOff,
                    style = GroupActionStyle.NEUTRAL,
                    description = stringResource(R.string.similarity_not_similar_new_description),
                    onClick = onNotSimilar,
                    expand = false,
                )
            }
        }
    }
}

/** The match chip both card kinds share: one filled read of the closest pair. */
@Composable
private fun MatchChip(matchPercent: Int) {
    val matchDescription = stringResource(R.string.similarity_match_description, matchPercent)
    Surface(
        shape = CircleShape,
        color = EmptySurface,
        border = BorderStroke(1.dp, ControlBorder),
        modifier = Modifier.semantics {
            contentDescription = matchDescription
        },
    ) {
        Text(
            text = stringResource(R.string.similarity_match_chip, matchPercent),
            color = TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

/**
 * The split between the new photos and one target group, inside the card.
 *
 * A rule either side of an arrow and a sentence: the folder that would absorb
 * the copies is named in words, so the separation never depends on a tint.
 */
@Composable
private fun MergeSeam(section: GroupedSection) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(modifier = Modifier.weight(1f), color = Border)
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Outlined.ArrowDownward,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = pluralStringResource(
                R.plurals.similarity_merge_seam,
                section.items.size,
                section.dirName,
                section.items.size,
            ),
            color = TextMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.width(8.dp))
        HorizontalDivider(modifier = Modifier.weight(1f), color = Border)
    }
}

@Composable
private fun GroupThumb(
    item: MediaItem,
    isBest: Boolean,
    position: Int,
    total: Int,
    onClick: () -> Unit,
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
    val spoken = description ?: stringResource(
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
                .background(if (surface) EmptySurface else AmoledBlack)
                // Default indication: a visible press state, which the previous
                // `indication = null` suppressed entirely.
                .clickable(role = Role.Button, onClick = onClick)
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) onThumbPositioned(item.uri, coords.boundsInWindow())
                }
                .semantics { contentDescription = spoken },
            contentAlignment = Alignment.Center,
        ) {
            Thumb(
                item = item,
                modifier = if (surface) {
                    // A mat of EmptySurface around the photo: the existing
                    // members sit on the raised surface, so the split from the
                    // new copies shows and is not only spoken.
                    Modifier
                        .fillMaxSize()
                        .padding(3.dp)
                        .clip(RoundedCornerShape(7.dp))
                } else {
                    Modifier.fillMaxSize()
                },
            )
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
    modifier: Modifier = Modifier,
    /** False lets the pill wrap at its own width inside a `FlowRow`. */
    expand: Boolean = true,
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
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        // Centred content: in a row the actions share equal widths, so the icon
        // + label sit in the middle of each share; when wrapping they keep a
        // symmetric inset instead, the way a standalone pill reads.
        Box(
            modifier = if (expand) {
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
            } else {
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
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
                    // Matches the summary card's groups glyph: the tile counts
                    // groups, and its blurred backdrop is only a hint that
                    // duplicates exist.
                    imageVector = Icons.Outlined.Workspaces,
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

