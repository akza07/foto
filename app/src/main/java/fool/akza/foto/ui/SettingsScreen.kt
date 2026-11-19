package fool.akza.foto.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.CrashLog
import fool.akza.foto.R
import fool.akza.foto.data.AppSettings
import fool.akza.foto.data.GalleryEvents
import fool.akza.foto.data.GridSize
import fool.akza.foto.data.MediaSort
import fool.akza.foto.data.MetadataIndexer
import fool.akza.foto.data.MetadataStore
import fool.akza.foto.data.SelectionActionPlacement
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.data.attention.AttentionRepository
import fool.akza.foto.data.similarity.SimilarityAlgorithm
import fool.akza.foto.data.similarity.SimilarityIndexer
import fool.akza.foto.data.similarity.SimilaritySensitivity
import fool.akza.foto.data.similarity.DuplicateNaming
import fool.akza.foto.ui.theme.DeleteRed
import fool.akza.foto.data.similarity.SimilarityStore
import fool.akza.foto.data.TrashRepository
import fool.akza.foto.data.thumbnails.ThumbCache
import fool.akza.foto.data.thumbnails.VideoFrameCache
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings, grouped by intent:
 *
 * - Display: window/refresh behavior.
 * - Playback: how videos play.
 * - Library: which media is shown and where it comes from. Changes here affect
 *   the media list, so they call [onSettingsChanged] to reload the gallery.
 * - Storage: cache management.
 *
 * The folder list lives in a nested [FoldersScreen] so this root stays short.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onSettingsChanged: () -> Unit) {
    val settings by SettingsRepository.settings.collectAsState()
    var showFolders by remember { mutableStateOf(false) }
    var showTrash by remember { mutableStateOf(false) }
    var trashRefreshKey by remember { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack),
    ) {
        SettingsRoot(
            settings = settings,
            onBack = onBack,
            onSettingsChanged = onSettingsChanged,
            onManageFolders = { showFolders = true },
            onOpenTrash = { showTrash = true },
            trashRefreshKey = trashRefreshKey,
        )

        AnimatedVisibility(
            visible = showFolders,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
        ) {
            FoldersScreen(
                settings = settings,
                onBack = { showFolders = false },
                onSettingsChanged = onSettingsChanged,
            )
        }

        AnimatedVisibility(
            visible = showTrash,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
        ) {
            TrashScreen(
                onBack = {
                    showTrash = false
                    trashRefreshKey += 1
                },
                onChanged = {
                    onSettingsChanged()
                    trashRefreshKey += 1
                },
            )
        }
    }
}

@Composable
private fun SettingsRoot(
    settings: AppSettings,
    onBack: () -> Unit,
    onSettingsChanged: () -> Unit,
    onManageFolders: () -> Unit,
    onOpenTrash: () -> Unit,
    trashRefreshKey: Int,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appVersion = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.0"
    }
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    // Search index summary; null while loading.
    var indexFiles by remember { mutableStateOf<Int?>(null) }
    var indexBytes by remember { mutableStateOf(0L) }
    var clearingIndex by remember { mutableStateOf(false) }
    var showClearIndexConfirm by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    // Recorded visits, shown as the clear-history summary; null while loading.
    var historySessions by remember { mutableStateOf<Int?>(null) }
    val attentionVersion by AttentionRepository.version.collectAsState()
    // Live work: the storage rows double as the place to see that a pass is
    // running, since this is where its cost is reported.
    val previews by ThumbCache.progress.collectAsState()
    val indexing by MetadataIndexer.progress.collectAsState()
    var showSortDialog by remember { mutableStateOf(false) }
    var showGridDialog by remember { mutableStateOf(false) }
    var showSelectionPlacementDialog by remember { mutableStateOf(false) }
    var showSimilarityAlgorithmDialog by remember { mutableStateOf(false) }
    var showSimilaritySensitivityDialog by remember { mutableStateOf(false) }
    var showSimilarityNameFormatDialog by remember { mutableStateOf(false) }
    var showRebuildSimilarityConfirm by remember { mutableStateOf(false) }
    var showResetExclusionsConfirm by remember { mutableStateOf(false) }
    // Similarity index summary; null while loading.
    var similarityPhotos by remember { mutableStateOf<Int?>(null) }
    var similarityExcluded by remember { mutableStateOf(0) }
    val similarityIndexing by SimilarityIndexer.progress.collectAsState()
    val similarityVersion by SimilarityStore.version.collectAsState()
    // App-private trash summary; null while loading.
    var trashCount by remember { mutableStateOf<Int?>(null) }
    var trashBytes by remember { mutableStateOf(0L) }
    // Last captured crash, if the process died since it was written.
    var crashLog by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        crashLog = withContext(Dispatchers.IO) { CrashLog.read(context) }
    }

    suspend fun refreshTrash() {
        // Android's system trash is a single MediaStore query, so this stays
        // cheap even when the user has trashed hundreds of files.
        val summary = withContext(Dispatchers.IO) {
            val entries = TrashRepository.list(context)
            entries.size to entries.sumOf { it.sizeBytes }
        }
        trashCount = summary.first
        trashBytes = summary.second
    }

    LaunchedEffect(trashRefreshKey) {
        if (cacheBytes == null) {
            cacheBytes = with(Dispatchers.IO) { ThumbCache.totalCacheBytes() }
        }
        if (indexFiles == null) {
            indexFiles = with(Dispatchers.IO) {
                indexBytes = MetadataStore.diskBytes(context)
                MetadataStore.count(context)
            }
        }
        refreshTrash()
    }

    // The numbers above are costs, so they should follow the passes: each row
    // re-reads its own figure the moment *its* pass ends, even while the other one
    // is still running, instead of keeping what was true when Settings opened.
    LaunchedEffect(previews.isIndexing) {
        if (!previews.isIndexing) {
            cacheBytes = with(Dispatchers.IO) { ThumbCache.totalCacheBytes() }
        }
    }

    LaunchedEffect(indexing.isIndexing) {
        if (!indexing.isIndexing) {
            indexFiles = with(Dispatchers.IO) {
                indexBytes = MetadataStore.diskBytes(context)
                MetadataStore.count(context)
            }
        }
    }

    LaunchedEffect(attentionVersion) {
        historySessions = AttentionRepository.summary(context).sessions
    }

    // The similarity rows report two counts that change on every index pass, so
    // they are re-read whenever the store changes rather than only on open.
    LaunchedEffect(similarityVersion, similarityIndexing.isIndexing) {
        if (!similarityIndexing.isIndexing) {
            similarityPhotos = withContext(Dispatchers.IO) { SimilarityStore.count(context) }
            similarityExcluded = withContext(Dispatchers.IO) {
                SimilarityStore.excludedCount(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        GalleryEvents.reload.collect { refreshTrash() }
    }

    FrostedHeaderScaffold(
        background = AmoledBlack,
        header = {
            SettingsHeader(title = stringResource(R.string.settings_title), onBack = onBack)
        },
    ) { listModifier ->
        LazyColumn(
            modifier = listModifier.navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 20.dp,
                top = frostedContentTopPadding(20.dp),
                end = 20.dp,
                bottom = 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ── Display ──────────────────────────────────────────────
            item { SettingsSectionHeader(title = stringResource(R.string.section_display)) }
            item {
                SettingsGroup {
                    SettingsToggleRow(
                        title = stringResource(R.string.display_refresh_title),
                        subtitle = stringResource(R.string.display_refresh_subtitle),
                        checked = settings.preferHighRefreshRate,
                        onCheckedChange = { SettingsRepository.setPreferHighRefreshRate(it) },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.display_sort_title),
                        subtitle = stringResource(R.string.display_sort_subtitle),
                        trailingText = stringResource(settings.sortOrder.labelRes),
                        onClick = { showSortDialog = true },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.display_grid_title),
                        subtitle = stringResource(R.string.display_grid_subtitle),
                        trailingText = stringResource(settings.gridSize.labelRes),
                        onClick = { showGridDialog = true },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.display_selection_actions_title),
                        subtitle = stringResource(R.string.display_selection_actions_subtitle),
                        trailingText = stringResource(settings.selectionActionPlacement.labelRes),
                        onClick = { showSelectionPlacementDialog = true },
                    )
                }
            }

            // ── Playback ─────────────────────────────────────────────
            item { SettingsSectionHeader(title = stringResource(R.string.section_playback), topPadding = 16.dp) }
            item {
                SettingsGroup {
                    SettingsToggleRow(
                        title = stringResource(R.string.playback_loop_title),
                        subtitle = stringResource(R.string.playback_loop_subtitle),
                        checked = settings.loopVideos,
                        onCheckedChange = { SettingsRepository.setLoopVideos(it) },
                    )
                }
            }

            // ── Behavior ─────────────────────────────────────────────
            item { SettingsSectionHeader(title = stringResource(R.string.section_behavior), topPadding = 16.dp) }
            item {
                SettingsGroup {
                    SettingsToggleRow(
                        title = stringResource(R.string.behavior_confirm_delete_title),
                        subtitle = stringResource(R.string.behavior_confirm_delete_subtitle),
                        checked = settings.confirmBeforeDelete,
                        onCheckedChange = { SettingsRepository.setConfirmBeforeDelete(it) },
                    )
                }
            }

            // ── Library ──────────────────────────────────────────────
            item { SettingsSectionHeader(title = stringResource(R.string.section_library), topPadding = 16.dp) }
            item {
                SettingsGroup {
                    SettingsToggleRow(
                        title = stringResource(R.string.library_nomedia_title),
                        subtitle = stringResource(R.string.library_nomedia_subtitle),
                        checked = settings.respectNoMedia,
                        onCheckedChange = {
                            SettingsRepository.setRespectNoMedia(it)
                            onSettingsChanged()
                        },
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        title = stringResource(R.string.library_require_explicit_title),
                        subtitle = if (settings.requireExplicit) {
                            stringResource(R.string.library_require_explicit_on)
                        } else {
                            stringResource(R.string.library_require_explicit_off)
                        },
                        checked = settings.requireExplicit,
                        onCheckedChange = {
                            SettingsRepository.setRequireExplicit(it)
                            onSettingsChanged()
                        },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.library_manage_folders),
                        trailingText = folderCountLabel(settings.selectedTreeUris.size),
                        onClick = onManageFolders,
                    )
                }
            }

            // ── Privacy ──────────────────────────────────────────────
            item { SettingsSectionHeader(title = stringResource(R.string.section_privacy), topPadding = 16.dp) }
            item {
                SettingsGroup {
                    SettingsToggleRow(
                        title = stringResource(R.string.privacy_allow_sharing_title),
                        subtitle = stringResource(R.string.privacy_allow_sharing_subtitle),
                        checked = settings.allowSharing,
                        onCheckedChange = { SettingsRepository.setAllowSharing(it) },
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        title = stringResource(R.string.privacy_share_metadata_title),
                        subtitle = stringResource(R.string.privacy_share_metadata_subtitle),
                        checked = settings.stripShareMetadata,
                        onCheckedChange = { SettingsRepository.setStripShareMetadata(it) },
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        title = stringResource(R.string.privacy_attention_title),
                        subtitle = stringResource(R.string.privacy_attention_subtitle),
                        checked = settings.attentionTracking,
                        onCheckedChange = { SettingsRepository.setAttentionTracking(it) },
                    )
                    SettingsDivider()
                    val sessions = historySessions
                    SettingsActionRow(
                        title = stringResource(R.string.privacy_clear_history_title),
                        subtitle = if (sessions == 0) {
                            stringResource(R.string.privacy_history_empty)
                        } else {
                            stringResource(R.string.privacy_clear_history_subtitle)
                        },
                        trailingText = sessions
                            ?.takeIf { it > 0 }
                            ?.let { pluralStringResource(R.plurals.item_count, it, it) },
                        enabled = (sessions ?: 0) > 0,
                        onClick = { showClearHistoryConfirm = true },
                    )
                }
            }

            // ── Storage ──────────────────────────────────────────────
            item { SettingsSectionHeader(title = stringResource(R.string.section_storage), topPadding = 16.dp) }
            item {
                SettingsGroup {
                    SettingsActionRow(
                        title = stringResource(R.string.storage_clear_cache_title),
                        subtitle = when {
                            clearing -> stringResource(R.string.storage_clearing)
                            previews.isIndexing -> stringResource(
                                R.string.work_progress_summary,
                                stringResource(R.string.caching_previews),
                                previews.done,
                                previews.total,
                            )
                            cacheBytes == null -> stringResource(R.string.storage_calculating)
                            cacheBytes == 0L -> stringResource(R.string.storage_nothing_cached)
                            else -> formatCacheSize(cacheBytes!!)
                        },
                        enabled = !clearing && (cacheBytes ?: 0L) > 0L,
                        showChevron = !clearing,
                        loading = clearing || previews.isIndexing,
                        onClick = { showClearConfirm = true },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.storage_clear_index_title),
                        subtitle = when {
                            clearingIndex -> stringResource(R.string.storage_clearing)
                            indexing.isIndexing -> stringResource(
                                R.string.work_progress_summary,
                                stringResource(R.string.indexing_metadata),
                                indexing.done,
                                indexing.total,
                            )
                            indexFiles == null -> stringResource(R.string.storage_calculating)
                            indexFiles == 0 -> stringResource(R.string.storage_index_empty)
                            else -> stringResource(
                                R.string.storage_index_summary,
                                indexFiles!!,
                                formatCacheSize(indexBytes),
                            )
                        },
                        enabled = !clearingIndex && (indexFiles ?: 0) > 0,
                        showChevron = !clearingIndex,
                        loading = clearingIndex || indexing.isIndexing,
                        onClick = { showClearIndexConfirm = true },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.storage_trash_title),
                        subtitle = when {
                            trashCount == null -> stringResource(R.string.storage_checking_trash)
                            trashCount == 0 -> stringResource(R.string.storage_trash_empty)
                            else -> {
                                val n = trashCount!!
                                "${pluralStringResource(R.plurals.item_count, n, n)} · " +
                                    formatCacheSize(trashBytes)
                            }
                        },
                        onClick = onOpenTrash,
                    )
                }
            }
            // ── Similar photos ─────────────────────────────────────
            item { SettingsSectionHeader(title = stringResource(R.string.section_similarity), topPadding = 16.dp) }
            item {
                SettingsGroup {
                    SettingsToggleRow(
                        title = stringResource(R.string.similarity_indexing_title),
                        subtitle = stringResource(R.string.similarity_indexing_subtitle),
                        checked = settings.similarityIndexing,
                        onCheckedChange = {
                            SettingsRepository.setSimilarityIndexing(it)
                            onSettingsChanged()
                        },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.similarity_algorithm_title),
                        subtitle = stringResource(R.string.similarity_algorithm_subtitle),
                        trailingText = stringResource(settings.similarityAlgorithm.labelRes),
                        // Changing the algorithm re-groups the whole index, so the
                        // row reports progress while that happens instead of
                        // appearing to do nothing.
                        showChevron = !similarityIndexing.isIndexing,
                        loading = similarityIndexing.isIndexing,
                        enabled = settings.similarityIndexing,
                        onClick = { showSimilarityAlgorithmDialog = true },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.similarity_sensitivity_title),
                        subtitle = stringResource(settings.similaritySensitivity.descriptionRes),
                        trailingText = stringResource(settings.similaritySensitivity.labelRes),
                        enabled = settings.similarityIndexing,
                        onClick = { showSimilaritySensitivityDialog = true },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.similarity_name_format_title),
                        subtitle = stringResource(R.string.similarity_name_format_subtitle),
                        trailingText = settings.similarityNameFormat,
                        onClick = { showSimilarityNameFormatDialog = true },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.similarity_rebuild_title),
                        subtitle = when {
                            similarityIndexing.isIndexing -> stringResource(
                                R.string.work_progress_summary,
                                stringResource(R.string.fingerprinting_photos),
                                similarityIndexing.done,
                                similarityIndexing.total,
                            )
                            similarityPhotos == null ->
                                stringResource(R.string.storage_calculating)
                            similarityPhotos == 0 ->
                                stringResource(R.string.similarity_rebuild_subtitle_zero)
                            else -> {
                                val n = similarityPhotos!!
                                pluralStringResource(R.plurals.similarity_indexed_photos, n, n)
                            }
                        },
                        enabled = settings.similarityIndexing && !similarityIndexing.isIndexing,
                        showChevron = !similarityIndexing.isIndexing,
                        loading = similarityIndexing.isIndexing,
                        onClick = { showRebuildSimilarityConfirm = true },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.similarity_excluded_title),
                        subtitle = if (similarityExcluded == 0) {
                            stringResource(R.string.similarity_excluded_none)
                        } else {
                            pluralStringResource(
                                R.plurals.similarity_excluded_count,
                                similarityExcluded,
                                similarityExcluded,
                            )
                        },
                        enabled = similarityExcluded > 0,
                        onClick = { showResetExclusionsConfirm = true },
                    )
                }
            }
            // ── About ────────────────────────────────────────────────
            item { SettingsSectionHeader(title = stringResource(R.string.section_about), topPadding = 16.dp) }
            item {
                SettingsGroup {
                    SettingsActionRow(
                        title = stringResource(R.string.about_app_name),
                        subtitle = stringResource(R.string.about_version, appVersion),
                        showChevron = false,
                        onClick = {},
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.settings_replay_tutorial),
                        subtitle = stringResource(R.string.settings_replay_tutorial_subtitle),
                        showChevron = false,
                        onClick = { SettingsRepository.setTutorialSeen(false) },
                    )
                    val log = crashLog
                    if (log != null) {
                        SettingsDivider()
                        SettingsActionRow(
                            title = stringResource(R.string.settings_crash_log_title),
                            subtitle = stringResource(R.string.settings_crash_log_subtitle),
                            showChevron = false,
                            onClick = {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "Foto crash log")
                                    putExtra(Intent.EXTRA_TEXT, log)
                                }
                                runCatching {
                                    context.startActivity(
                                        Intent.createChooser(send, null)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                                CrashLog.clear(context)
                                crashLog = null
                            },
                        )
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.clear_cache_confirm_title),
            message = stringResource(R.string.clear_cache_confirm_message),
            confirmLabel = stringResource(R.string.action_clear),
            destructive = false,
            onConfirm = {
                showClearConfirm = false
                clearing = true
                scope.launch {
                    ThumbCache.clear()
                    VideoFrameCache.clear(context)
                    clearing = false
                    cacheBytes = 0L
                    // Ask gallery to reload so progress bar reappears and tiles re-decode.
                    GalleryEvents.requestReload()
                    onSettingsChanged()
                }
            },
            onDismiss = { showClearConfirm = false },
        )
    }

    if (showClearIndexConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.clear_index_confirm_title),
            message = stringResource(R.string.clear_index_confirm_message),
            confirmLabel = stringResource(R.string.action_clear),
            destructive = false,
            onConfirm = {
                showClearIndexConfirm = false
                clearingIndex = true
                scope.launch {
                    MetadataStore.clear(context)
                    indexFiles = 0
                    indexBytes = 0L
                    clearingIndex = false
                }
            },
            onDismiss = { showClearIndexConfirm = false },
        )
    }

    if (showClearHistoryConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.clear_history_confirm_title),
            message = stringResource(R.string.clear_history_confirm_message),
            confirmLabel = stringResource(R.string.action_clear),
            destructive = true,
            onConfirm = {
                showClearHistoryConfirm = false
                scope.launch {
                    AttentionRepository.clear(context)
                    historySessions = 0
                }
            },
            onDismiss = { showClearHistoryConfirm = false },
        )
    }

    if (showSortDialog) {
        OptionPickerDialog(
            title = stringResource(R.string.display_sort_title),
            options = MediaSort.entries,
            current = settings.sortOrder,
            labelRes = { it.labelRes },
            onSelect = { order ->
                showSortDialog = false
                SettingsRepository.setSortOrder(order)
                onSettingsChanged()
            },
            onDismiss = { showSortDialog = false },
        )
    }

    if (showSelectionPlacementDialog) {
        OptionPickerDialog(
            title = stringResource(R.string.display_selection_actions_title),
            options = SelectionActionPlacement.entries,
            current = settings.selectionActionPlacement,
            labelRes = { it.labelRes },
            onSelect = { placement ->
                showSelectionPlacementDialog = false
                SettingsRepository.setSelectionActionPlacement(placement)
            },
            onDismiss = { showSelectionPlacementDialog = false },
        )
    }

    if (showGridDialog) {
        OptionPickerDialog(
            title = stringResource(R.string.display_grid_title),
            options = GridSize.entries,
            current = settings.gridSize,
            labelRes = { it.labelRes },
            onSelect = { size ->
                showGridDialog = false
                SettingsRepository.setGridSize(size)
            },
            onDismiss = { showGridDialog = false },
        )
    }

    if (showSimilarityAlgorithmDialog) {
        OptionPickerDialog(
            title = stringResource(R.string.similarity_algorithm_title),
            options = SimilarityAlgorithm.entries,
            current = settings.similarityAlgorithm,
            labelRes = { it.labelRes },
            subtitleRes = { it.descriptionRes },
            onSelect = { algorithm ->
                showSimilarityAlgorithmDialog = false
                // Re-groups the whole index against the newly chosen hash. The
                // hashes themselves are already stored, so this is a re-read and
                // a re-compare, not a re-scan of every photo.
                SettingsRepository.setSimilarityAlgorithm(algorithm)
                SimilarityIndexer.regroup()
                onSettingsChanged()
            },
            onDismiss = { showSimilarityAlgorithmDialog = false },
        )
    }

    if (showSimilaritySensitivityDialog) {
        OptionPickerDialog(
            title = stringResource(R.string.similarity_sensitivity_title),
            options = SimilaritySensitivity.entries,
            current = settings.similaritySensitivity,
            labelRes = { it.labelRes },
            subtitleRes = { it.descriptionRes },
            onSelect = { sensitivity ->
                showSimilaritySensitivityDialog = false
                SettingsRepository.setSimilaritySensitivity(sensitivity)
                SimilarityIndexer.regroup()
                onSettingsChanged()
            },
            onDismiss = { showSimilaritySensitivityDialog = false },
        )
    }

    if (showSimilarityNameFormatDialog) {
        SimilarityNameFormatDialog(
            current = settings.similarityNameFormat,
            onDismiss = { showSimilarityNameFormatDialog = false },
            onSave = { format ->
                showSimilarityNameFormatDialog = false
                SettingsRepository.setSimilarityNameFormat(format)
                onSettingsChanged()
            },
        )
    }

    if (showRebuildSimilarityConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.similarity_rebuild_confirm_title),
            message = stringResource(R.string.similarity_rebuild_confirm_message),
            confirmLabel = stringResource(R.string.similarity_rebuild_title),
            destructive = false,
            onConfirm = {
                showRebuildSimilarityConfirm = false
                similarityPhotos = 0
                similarityExcluded = 0
                SimilarityStore.invalidate(context)
                SimilarityIndexer.regroup()
                // The next pass is driven by the gallery's reload effect, which
                // owns the item list.
                GalleryEvents.requestReload()
                onSettingsChanged()
            },
            onDismiss = { showRebuildSimilarityConfirm = false },
        )
    }

    if (showResetExclusionsConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.similarity_excluded_confirm_title),
            message = stringResource(R.string.similarity_excluded_confirm_message),
            confirmLabel = stringResource(R.string.action_clear),
            destructive = false,
            onConfirm = {
                showResetExclusionsConfirm = false
                similarityExcluded = 0
                scope.launch {
                    SimilarityStore.clearExclusions(context)
                    onSettingsChanged()
                }
            },
            onDismiss = { showResetExclusionsConfirm = false },
        )
    }
}

/**
 * Simple single-choice dialog reused by the sort/grid/selection-placement and
 * similarity rows. [subtitleRes] is optional: the algorithm picker uses it to
 * explain what each choice does, the others have nothing to add.
 */
@Composable
private fun <T> OptionPickerDialog(
    title: String,
    options: List<T>,
    current: T,
    labelRes: (T) -> Int,
    subtitleRes: ((T) -> Int)? = null,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AnimatedDialog(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            shape = RoundedCornerShape(16.dp),
            color = ThemeSurface,
            border = BorderStroke(1.dp, Border),
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                options.forEach { option ->
                    // One block per option, so the explanatory subtitle with the
                    // algorithm picker is part of the touch target instead of a
                    // dead strip under it.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(option) }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(labelRes(option)),
                                color = if (option == current) TextPrimary else TextMuted,
                                fontSize = 15.sp,
                                fontWeight = if (option == current) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                                modifier = Modifier.weight(1f),
                            )
                            if (option == current) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = stringResource(
                                        R.string.selection_selected,
                                    ),
                                    tint = TextPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        if (subtitleRes != null) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = stringResource(subtitleRes(option)),
                                color = TextMuted,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FoldersScreen(
    settings: AppSettings,
    onBack: () -> Unit,
    onSettingsChanged: () -> Unit,
) {
    val context = LocalContext.current

    val treePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (_: Exception) {
            }
            SettingsRepository.addTreeUri(uri.toString())
            onSettingsChanged()
        }
    }

    // System back returns to the settings root; GalleryScreen's BackHandler is
    // composed earlier, so this one wins while the sub-screen is open.
    BackHandler { onBack() }

    FrostedHeaderScaffold(
        background = AmoledBlack,
        header = {
            SettingsHeader(title = stringResource(R.string.folders_title), onBack = onBack)
        },
    ) { listModifier ->
        LazyColumn(
            modifier = listModifier.navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 20.dp,
                top = frostedContentTopPadding(20.dp),
                end = 20.dp,
                bottom = 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = if (settings.requireExplicit) {
                        stringResource(R.string.folders_allow_hint)
                    } else {
                        stringResource(R.string.folders_deny_hint)
                    },
                    color = TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }

            if (settings.selectedTreeUris.isEmpty()) {
                item {
                    SettingsGroup {
                        Text(
                            text = stringResource(R.string.folders_empty),
                            color = TextMuted,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                item {
                    SettingsGroup {
                        settings.selectedTreeUris.forEachIndexed { index, uri ->
                            if (index > 0) SettingsDivider()
                            DirectoryRow(
                                treeUri = uri,
                                onRemove = {
                                    SettingsRepository.removeTreeUri(uri)
                                    onSettingsChanged()
                                },
                            )
                        }
                    }
                }
            }

            item {
                SettingsGroup {
                    SettingsActionRow(
                        title = stringResource(R.string.folders_add_directory),
                        showChevron = false,
                        trailingIcon = Icons.Outlined.Add,
                        onClick = { treePicker.launch(null) },
                    )
                }
            }
        }
    }
}

@Composable
private fun folderCountLabel(count: Int): String =
    pluralStringResource(R.plurals.folder_count, count, count)

private fun formatCacheSize(bytes: Long): String {
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1 -> String.format("%.1f MB", mb)
        kb >= 1 -> String.format("%.0f KB", kb)
        else -> "$bytes B"
    }
}

@Composable
private fun DirectoryRow(treeUri: String, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = directoryName(treeUri) ?: stringResource(R.string.folder_name_fallback),
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Text(
                text = treeUri,
                color = TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.action_remove),
                tint = TextMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun directoryName(treeUri: String): String? {
    return try {
        val docId = Uri.parse(treeUri).lastPathSegment?.substringAfter(":")
        val raw = docId?.substringAfterLast("/", "")?.replace("_", " ")
        raw?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }
}

/**
 * Editor for the "Rename & Group" name pattern.
 *
 * A text field rather than a fixed list because the pattern is the user's, and
 * three presets as starting points. The live preview is the point of the dialog:
 * a template with two counters is hard to read as a string but obvious as a
 * pair of resulting file names.
 */
@Composable
private fun SimilarityNameFormatDialog(
    current: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var value by remember { mutableStateOf(current) }
    var error by remember { mutableStateOf<DuplicateNaming.FormatError?>(null) }
    // One timestamp for the whole dialog, so the preview does not change under
    // the user's cursor while they type.
    val sampleDate = remember { System.currentTimeMillis() }

    val preview = remember(value) {
        DuplicateNaming.preview(
            format = value,
            dateMillis = sampleDate,
            groupIndex = 1,
            memberCount = 3,
            extensions = listOf(".jpg", ".jpg", ".jpg"),
        )
    }

    val submit = {
        val trimmed = value.trim()
        val reason = DuplicateNaming.validate(trimmed)
        error = reason
        if (reason == null) onSave(trimmed)
    }

    AnimatedDialog(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            shape = RoundedCornerShape(16.dp),
            color = ThemeSurface,
            border = BorderStroke(1.dp, Border),
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = stringResource(R.string.similarity_name_format_dialog_title),
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.similarity_name_format_dialog_message),
                    color = TextMuted,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(16.dp))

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
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = TextPrimary, fontSize = 16.sp),
                        cursorBrush = SolidColor(TextPrimary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.weight(1f),
                    )
                }

                val currentError = error
                if (currentError != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = when (currentError) {
                            DuplicateNaming.FormatError.Empty ->
                                stringResource(R.string.similarity_name_format_error_empty)
                            DuplicateNaming.FormatError.TooLong -> stringResource(
                                R.string.similarity_name_format_error_long,
                                DuplicateNaming.MaxFormatLength,
                            )
                            DuplicateNaming.FormatError.MissingMember ->
                                stringResource(R.string.similarity_name_format_error_member)
                            DuplicateNaming.FormatError.UnknownToken ->
                                stringResource(R.string.similarity_name_format_error_token)
                            DuplicateNaming.FormatError.InvalidCharacters ->
                                stringResource(R.string.similarity_name_format_error_chars)
                        },
                        color = DeleteRed,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.similarity_name_format_preview),
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                )
                Spacer(Modifier.height(4.dp))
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

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DuplicateNaming.Presets.forEach { preset ->
                        FormatChip(
                            text = preset,
                            selected = preset == value.trim(),
                            onClick = {
                                value = preset
                                error = null
                            },
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FormatDialogAction(
                        label = stringResource(R.string.similarity_name_format_reset),
                        onClick = {
                            value = DuplicateNaming.DefaultFormat
                            error = null
                        },
                        modifier = Modifier.weight(1f),
                    )
                    FormatDialogAction(
                        label = stringResource(R.string.similarity_name_format_save),
                        onClick = { submit() },
                        modifier = Modifier.weight(1f),
                        primary = true,
                    )
                }
            }
        }
    }
}

/** Preset pill inside [SimilarityNameFormatDialog]. */
@Composable
private fun FormatChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = if (selected) TextPrimary else ThemeSurface,
        border = if (selected) null else BorderStroke(1.dp, Border),
        modifier = Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClick = onClick,
        ),
    ) {
        Text(
            text = text,
            color = if (selected) AmoledBlack else TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun FormatDialogAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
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
