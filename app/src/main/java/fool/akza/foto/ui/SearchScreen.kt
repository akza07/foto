package fool.akza.foto.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.data.IdentityWeight
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.MetadataIndexer
import fool.akza.foto.data.MetadataStore
import fool.akza.foto.data.SelectionActionPlacement
import fool.akza.foto.data.searchWords
import fool.akza.foto.data.tagScore
import fool.akza.foto.data.tokenizeForSearch
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.NeumoIconButton
import fool.akza.foto.ui.theme.Surface
import fool.akza.foto.ui.theme.Well
import fool.akza.foto.ui.theme.neumoRaised
import fool.akza.foto.ui.theme.neumoWell
import fool.akza.foto.ui.theme.isMatteAppearance
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary

private val SearchGridSpacing = 11.dp

/** Quiet period before a metadata query runs, so per-keystroke scans can't queue. */
private const val SearchDebounceMs = 150L

/** Quiet progress line: search results improve while the background pass runs. */
@Composable
private fun IndexingNotice(remaining: Int, total: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(12.dp),
            strokeWidth = 1.5.dp,
            color = TextMuted,
            trackColor = Border,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.search_indexing_notice, remaining, total),
            color = TextMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}

/** One search result tile; metadata-only hits are marked so the match is clear. */
@Composable
private fun SearchHit(
    item: MediaItem,
    metadataOnly: Boolean,
    resultIndex: Int,
    modifier: Modifier = Modifier,
    results: List<MediaItem>,
    keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?,
    selection: SelectionState,
    onItemClick: (List<MediaItem>, Int, Rect) -> Unit,
    onToggleSelect: (MediaItem) -> Unit,
    onEnterSelection: (MediaItem) -> Unit,
    onTilePositioned: (Uri, Rect) -> Unit,
    onTileDisposed: (Uri) -> Unit,
) {
    // The animation modifier has to sit on the lazy item's root, otherwise
    // LazyGrid has no parent data to animate and filtering snaps.
    Box(modifier = modifier) {
        ImageTile(
            item = item,
            selection = selection,
            onToggleSelect = onToggleSelect,
            onLongClick = {
                keyboard?.hide()
                onEnterSelection(item)
            },
            onTilePositioned = onTilePositioned,
            onTileDisposed = onTileDisposed,
            onClick = { rect ->
                keyboard?.hide()
                onItemClick(results, resultIndex, rect)
            },
        )
        if (metadataOnly) {
            // A quiet marker instead of a second row of text: the tile keeps its
            // 12dp corner language and nothing covers the photo. While selecting,
            // it moves to the top-right so it never sits under the selection badge.
            Box(
                modifier = Modifier
                    .align(if (selection.active) Alignment.TopEnd else Alignment.TopStart)
                    .padding(10.dp)
                    .neumoRaised(RoundedCornerShape(11.dp), elevation = 2.dp, color = Surface)
                    .clip(RoundedCornerShape(11.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = stringResource(R.string.search_metadata_badge),
                    color = TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/** One ranked result: the file, its tag score, and whether only metadata matched. */
private data class SearchResult(
    val item: MediaItem,
    val score: Int,
    val metadataOnly: Boolean,
)

/**
 * Ranks the whole library for [queryTokens]. Runs on a background dispatcher so
 * a large library never blocks typing or scrolling on the main thread; yields
 * cooperatively between slices so an outdated query is cancelled promptly.
 */
private suspend fun computeSearchResults(
    items: List<MediaItem>,
    queryTokens: List<String>,
    metadataScores: Map<String, Int>,
): List<SearchResult> {
    if (queryTokens.isEmpty()) return emptyList()
    val hits = ArrayList<SearchResult>()
    var checked = 0
    for (item in items) {
        if ((++checked and 127) == 0) currentCoroutineContext().ensureActive()
        val nameScore = tagScore(
            queryTokens,
            searchWords(item.displayName.orEmpty(), IdentityWeight),
        )
        val metadataScore = metadataScores[item.uri.toString()]
        val score = maxOf(nameScore ?: 0, metadataScore ?: 0)
        if (score != 0) {
            hits += SearchResult(item, score, metadataOnly = nameScore == null)
        }
    }
    hits.sortWith(
        compareByDescending<SearchResult> { it.score }
            .thenByDescending { it.item.dateAdded },
    )
    return hits
}

/**
 * The grid caption plus, while a metadata pass is running, its quiet progress
 * line. Collecting progress here keeps per-tick updates scoped to this leaf
 * instead of invalidating the search screen and text field.
 */
@Composable
private fun SearchScopeHeader() {
    val progress by MetadataIndexer.progress.collectAsState()
    Column {
        Text(
            text = stringResource(R.string.search_scope),
            color = TextMuted,
            fontSize = 13.sp,
            modifier = Modifier.padding(start = if (isMatteAppearance) 0.dp else 4.dp, top = 4.dp),
        )
        if (progress.isIndexing) {
            IndexingNotice(progress.remaining, progress.total)
        }
    }
}

/** Empty-result copy that follows the metadata pass without recomposing the screen. */
@Composable
private fun SearchEmptyMessage() {
    val progress by MetadataIndexer.progress.collectAsState()
    Text(
        text = if (progress.isIndexing) {
            stringResource(R.string.search_no_results_indexing, progress.remaining)
        } else {
            stringResource(R.string.search_no_results)
        },
        color = TextMuted,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
    )
}

/**
 * Ranked search results. [items] is the full set of loaded media
 * (MediaStore + SAF-browsed), so results include content inside `.nomedia`
 * folders that MediaStore alone would miss.
 *
 * Search is tag based: every query word is a tag, every tag is a filter, so the
 * more words the query has the deeper it narrows. What survives is ranked by how
 * strongly each tag matched — the file's name and album count for more than a
 * metadata value, which counts for more than the field label every photo shares
 * — and tiles matched only through metadata carry a badge so the reason is
 * visible. The background index (see `MetadataIndexer`) stores each file's
 * EXIF/PNG text, so queries like a camera model, a lens, "ISO 400", a place or a
 * PNG keyword find photos whose names say nothing.
 */
@Composable
fun SearchScreen(
    items: List<MediaItem>,
    onBack: () -> Unit,
    onItemClick: (List<MediaItem>, Int, Rect) -> Unit,
    minTileSize: Dp = 112.dp,
    onTilePositioned: (Uri, Rect) -> Unit = { _, _ -> },
    onTileDisposed: (Uri) -> Unit = {},
    selectionPlacement: SelectionActionPlacement = SelectionActionPlacement.BOTTOM,
    allowSharing: Boolean = true,
    onDeleteItems: (List<MediaItem>) -> Unit = {},
    onCopyItems: (List<MediaItem>) -> Unit = {},
    onMoveItems: (List<MediaItem>) -> Unit = {},
    onShareItems: (List<MediaItem>) -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    var selection by remember { mutableStateOf(SelectionState()) }
    var pendingSelectionDelete by remember { mutableStateOf<List<MediaItem>?>(null) }

    val clearSelection = { selection = SelectionState() }
    val enterSelection = { item: MediaItem ->
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        keyboard?.hide()
        selection = SelectionState(active = true, selected = listOf(item))
    }
    val toggleSelection = { item: MediaItem ->
        selection = if (selection.active) {
            selection.copy(
                selected = if (item in selection.selected) {
                    selection.selected - item
                } else {
                    selection.selected + item
                },
            )
        } else {
            SelectionState(active = true, selected = listOf(item))
        }
    }

    BackHandler {
        if (selection.active) clearSelection() else onBack()
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    val context = LocalContext.current
    var metadataScores by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }

    // Indexing is background work; surface it and let results fill in as files
    // are read rather than making the user retype the query later. Generation
    // changes are observed inside this effect, never collected at screen scope:
    // collecting it in composition would invalidate the text field and grid.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) {
            metadataScores = emptyMap()
            return@LaunchedEffect
        }
        MetadataIndexer.generation.collect {
            // Typing (or a batch of newly indexed files) can outpace a lookup; a
            // short pause keeps one query in flight instead of a queue of them.
            delay(SearchDebounceMs)
            metadataScores = MetadataStore.search(context, q).associate { it.uri to it.score }
        }
    }

    val trimmedQuery = query.trim()
    val queryTokens = remember(trimmedQuery) { tokenizeForSearch(trimmedQuery).distinct() }
    val queryKey = remember(queryTokens) { queryTokens.joinToString(" ") }
    var results by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var resultsForQuery by remember { mutableStateOf<String?>(null) }
    // One ranked list: the file name is just the strongest tag a file carries,
    // and it is scored the same way the index scores it, so a file matched by
    // name before indexing reaches it still sorts next to its metadata match.
    // Ranking runs off the main thread; the previous results stay visible until
    // the new ranking lands.
    LaunchedEffect(items, queryTokens, metadataScores) {
        if (queryTokens.isEmpty()) {
            results = emptyList()
            resultsForQuery = queryKey
            return@LaunchedEffect
        }
        results = withContext(Dispatchers.Default) {
            computeSearchResults(items, queryTokens, metadataScores)
        }
        resultsForQuery = queryKey
    }
    val resultItems = remember(results) { results.map { it.item } }
    val resultSet = remember(resultItems) { resultItems.toSet() }
    val selectedItems = selection.selected.filter { it in resultSet }
    val visibleSelection = if (selection.active) {
        SelectionState(active = true, selected = selectedItems)
    } else {
        SelectionState()
    }
    val allSelected = resultItems.isNotEmpty() && selectedItems.size == resultItems.size
    val shareSelection: (() -> Unit)? = if (allowSharing) {
        {
            val items = selectedItems
            if (items.isNotEmpty()) {
                clearSelection()
                onShareItems(items)
            }
        }
    } else {
        null
    }

    Box(modifier = Modifier.fillMaxSize()) {
    FrostedHeaderScaffold(
        background = AmoledBlack,
        header = {
            // Revision 2 header: raised round back button + recessed search well;
            // while selecting, the well swaps for the count + select-all header.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(AppBarHeight)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (selection.active) 4.dp else 10.dp),
            ) {
                if (selection.active) {
                    NeumoIconButton(
                        icon = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.selection_exit),
                        onClick = clearSelection,
                        size = 38.dp,
                        iconSize = 19.dp,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = pluralStringResource(
                            R.plurals.selection_count,
                            selectedItems.size,
                            selectedItems.size,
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
                            selection = SelectionState(
                                active = true,
                                selected = if (allSelected) emptyList() else resultItems,
                            )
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
                    val wellShape = RoundedCornerShape(16.dp)
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .neumoWell(wellShape)
                            .clip(wellShape)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            // The placeholder fades out as the first character lands instead
                            // of vanishing in one frame.
                            val placeholderAlpha by animateFloatAsState(
                                targetValue = if (query.isEmpty()) 1f else 0f,
                                animationSpec = tween(120),
                                label = "search-placeholder",
                            )
                            Text(
                                text = stringResource(R.string.search_placeholder),
                                color = TextMuted,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.alpha(placeholderAlpha),
                            )
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                cursorBrush = SolidColor(TextPrimary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester),
                            )
                        }
                        AnimatedVisibility(
                            visible = query.isNotEmpty(),
                            enter = fadeIn(tween(120)),
                            exit = fadeOut(tween(120)),
                        ) {
                            val clearShape = RoundedCornerShape(13.dp)
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .neumoRaised(clearShape, elevation = 2.dp, color = Surface)
                                    .clip(clearShape)
                                    .clickable(onClick = { query = "" }),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.search_clear),
                                    tint = TextMuted,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                    if (resultItems.isNotEmpty()) {
                        NeumoIconButton(
                            icon = Icons.Outlined.SelectAll,
                            contentDescription = stringResource(R.string.select_all),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                keyboard?.hide()
                                selection = SelectionState(active = true, selected = resultItems)
                            },
                            size = 38.dp,
                            iconSize = 19.dp,
                        )
                    }
                }
            }
        },
    ) { contentModifier ->
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val state = when {
            query.isBlank() -> SearchState.Hint
            // Keep the grid chrome up while the first ranking for this query is
            // still computing instead of flashing "no matches" for one frame.
            results.isEmpty() && resultsForQuery != queryKey -> SearchState.Results
            results.isEmpty() -> SearchState.Empty
            else -> SearchState.Results
        }
        // Typing swaps three different layouts (hint, empty state, results).
        // A short crossfade keeps that from reading as a hard cut; the grid
        // itself animates its own items, so a query that stays in Results does
        // not crossfade.
        AnimatedContent(
            targetState = state,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "search-state",
        ) { state ->
        when (state) {
            SearchState.Hint -> {
                Box(modifier = contentModifier, contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.search_hint),
                        color = TextMuted,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                    )
                }
            }
            SearchState.Empty -> {
                Box(modifier = contentModifier, contentAlignment = Alignment.Center) {
                    SearchEmptyMessage()
                }
            }
            SearchState.Results -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = minTileSize),
                    modifier = contentModifier.navigationBarsPadding(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        top = frostedContentTopPadding(12.dp),
                        end = 16.dp,
                        bottom = if (selection.active) {
                            selectionPlacement.reservedEndSpace() + 16.dp + bottomInset
                        } else {
                            16.dp + bottomInset
                        },
                    ),
                    horizontalArrangement = Arrangement.spacedBy(SearchGridSpacing),
                    verticalArrangement = Arrangement.spacedBy(SearchGridSpacing),
                ) {
                    item(
                        key = "search-scope",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "caption",
                    ) {
                        SearchScopeHeader()
                    }
                    // Ranked tags, best match first; ties fall back to recency.
                    itemsIndexed(results, key = { _, result -> "search:${result.item.uri}" }) { index, result ->
                        SearchHit(
                            item = result.item,
                            metadataOnly = result.metadataOnly,
                            resultIndex = index,
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(180),
                                fadeOutSpec = tween(140),
                                placementSpec = spring(
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                            ),
                            results = resultItems,
                            keyboard = keyboard,
                            selection = visibleSelection,
                            onItemClick = onItemClick,
                            onToggleSelect = toggleSelection,
                            onEnterSelection = enterSelection,
                            onTilePositioned = onTilePositioned,
                            onTileDisposed = onTileDisposed,
                        )
                    }
                }
            }
        }
        }
    }

        // Multi-select action bar, sharing the gallery's placement preference.
        AnimatedVisibility(
            visible = selection.active && selectedItems.isNotEmpty(),
            modifier = Modifier.align(selectionPlacement.anchor()),
            enter = when (selectionPlacement) {
                SelectionActionPlacement.BOTTOM ->
                    slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(160))
                SelectionActionPlacement.LEFT ->
                    slideInHorizontally(tween(220)) { -it } + fadeIn(tween(160))
                SelectionActionPlacement.RIGHT ->
                    slideInHorizontally(tween(220)) { it } + fadeIn(tween(160))
            },
            exit = when (selectionPlacement) {
                SelectionActionPlacement.BOTTOM ->
                    slideOutVertically(tween(160)) { it / 2 } + fadeOut(tween(120))
                SelectionActionPlacement.LEFT ->
                    slideOutHorizontally(tween(160)) { -it } + fadeOut(tween(120))
                SelectionActionPlacement.RIGHT ->
                    slideOutHorizontally(tween(160)) { it } + fadeOut(tween(120))
            },
        ) {
            SelectionActionBar(
                placement = selectionPlacement,
                onDelete = {
                    if (selectedItems.isNotEmpty()) pendingSelectionDelete = selectedItems
                },
                onCopy = {
                    val items = selectedItems
                    if (items.isNotEmpty()) {
                        clearSelection()
                        onCopyItems(items)
                    }
                },
                onMove = {
                    val items = selectedItems
                    if (items.isNotEmpty()) {
                        clearSelection()
                        onMoveItems(items)
                    }
                },
                onShare = shareSelection,
            )
        }
    }

    // Batch delete for a search selection: same confirm contract as selecting
    // tiles in the gallery — always ask and show whether it is recoverable.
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
}

/** What the search body is showing; drives the crossfade between layouts. */
private enum class SearchState { Hint, Empty, Results }
