package fool.akza.foto.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import fool.akza.foto.R
import fool.akza.foto.data.GalleryEvents
import fool.akza.foto.data.MetadataIndexer
import fool.akza.foto.data.MetadataStore
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.data.TrashRepository
import fool.akza.foto.data.thumbnails.ThumbCache
import fool.akza.foto.data.thumbnails.VideoFrameCache
import fool.akza.foto.ui.ConfirmDialog
import fool.akza.foto.ui.SettingsActionRow
import fool.akza.foto.ui.SettingsDivider
import fool.akza.foto.ui.SettingsGroup
import fool.akza.foto.ui.SettingsSectionHeader

/**
 * Storage section: cache management. The rows double as the place to see that
 * a background pass is running, since this is where its cost is reported, so
 * each row re-reads its own figure the moment *its* pass ends.
 *
 * [trashRefreshKey] increments whenever the trash sub-screen changes something,
 * so the trash summary here stays fresh without re-querying on every frame.
 */
@Composable
internal fun StorageSection(
    trashRefreshKey: Int,
    onOpenTrash: () -> Unit,
    onSettingsChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    // Search index summary; null while loading.
    var indexFiles by remember { mutableStateOf<Int?>(null) }
    var indexBytes by remember { mutableStateOf(0L) }
    var clearingIndex by remember { mutableStateOf(false) }
    var showClearIndexConfirm by remember { mutableStateOf(false) }
    // App-private trash summary; null while loading.
    var trashCount by remember { mutableStateOf<Int?>(null) }
    var trashBytes by remember { mutableStateOf(0L) }
    val previews by ThumbCache.progress.collectAsState()
    val indexing by MetadataIndexer.progress.collectAsState()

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
            cacheBytes = withContext(Dispatchers.IO) { ThumbCache.totalCacheBytes() }
        }
        if (indexFiles == null) {
            indexFiles = withContext(Dispatchers.IO) {
                indexBytes = MetadataStore.diskBytes(context)
                MetadataStore.count(context)
            }
        }
        refreshTrash()
    }

    // The numbers above are costs, so they should follow the passes: each row
    // re-reads its own figure the moment *its* pass ends, even while the other
    // one is still running, instead of keeping what was true when Settings opened.
    LaunchedEffect(previews.isIndexing) {
        if (!previews.isIndexing) {
            cacheBytes = withContext(Dispatchers.IO) { ThumbCache.totalCacheBytes() }
        }
    }

    LaunchedEffect(indexing.isIndexing) {
        if (!indexing.isIndexing) {
            indexFiles = withContext(Dispatchers.IO) {
                indexBytes = MetadataStore.diskBytes(context)
                MetadataStore.count(context)
            }
        }
    }

    // Restoring or emptying trash from the viewer bumps the global reload, so
    // the summary here follows it rather than only this screen's own refreshes.
    LaunchedEffect(Unit) {
        GalleryEvents.reload.collect { refreshTrash() }
    }

    SettingsSectionHeader(
        title = stringResource(R.string.section_storage),
        topPadding = SectionSpacing,
    )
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
            icon = Icons.Outlined.CleaningServices,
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
            icon = Icons.AutoMirrored.Outlined.ManageSearch,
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
            icon = Icons.Outlined.Delete,
        )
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
}

private fun formatCacheSize(bytes: Long): String {
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1 -> String.format("%.1f MB", mb)
        kb >= 1 -> String.format("%.0f KB", kb)
        else -> "$bytes B"
    }
}
