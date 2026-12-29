package fool.akza.foto.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import fool.akza.foto.R
import fool.akza.foto.data.AppSettings
import fool.akza.foto.data.GalleryEvents
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.data.similarity.SimilarityAlgorithm
import fool.akza.foto.data.similarity.SimilarityIndexer
import fool.akza.foto.data.similarity.SimilaritySensitivity
import fool.akza.foto.data.similarity.SimilarityStore
import fool.akza.foto.ui.AnimatedDialog
import fool.akza.foto.ui.ConfirmDialog
import fool.akza.foto.ui.SettingsActionRow
import fool.akza.foto.ui.SettingsDivider
import fool.akza.foto.ui.SettingsGroup
import fool.akza.foto.ui.SettingsSectionHeader
import fool.akza.foto.ui.SettingsToggleRow
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary

/**
 * Similar photos section: fingerprinting setup plus its maintenance actions
 * (rebuild, excluded photos). Owns the similarity index summary and every
 * picker dialog the rows open.
 */
@Composable
internal fun SimilaritySection(
    settings: AppSettings,
    onSettingsChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showSimilarityAlgorithmDialog by remember { mutableStateOf(false) }
    var showSimilaritySensitivityDialog by remember { mutableStateOf(false) }
    var showRebuildSimilarityConfirm by remember { mutableStateOf(false) }
    var showResetExclusionsConfirm by remember { mutableStateOf(false) }
    // Similarity index summary; null while loading.
    var similarityPhotos by remember { mutableStateOf<Int?>(null) }
    var similarityExcluded by remember { mutableIntStateOf(0) }
    val similarityIndexing by SimilarityIndexer.progress.collectAsState()
    val similarityVersion by SimilarityStore.version.collectAsState()

    // The rows report two counts that change on every index pass, so they are
    // re-read whenever the store changes rather than only on open.
    LaunchedEffect(similarityVersion, similarityIndexing.isIndexing) {
        if (!similarityIndexing.isIndexing) {
            similarityPhotos = withContext(Dispatchers.IO) { SimilarityStore.count(context) }
            similarityExcluded = withContext(Dispatchers.IO) {
                SimilarityStore.excludedCount(context)
            }
        }
    }

    SettingsSectionHeader(
        title = stringResource(R.string.section_similarity),
        topPadding = SectionSpacing,
    )
    SettingsGroup {
        SettingsToggleRow(
            title = stringResource(R.string.similarity_indexing_title),
            subtitle = stringResource(R.string.similarity_indexing_subtitle),
            checked = settings.similarityIndexing,
            onCheckedChange = {
                SettingsRepository.setSimilarityIndexing(it)
                onSettingsChanged()
            },
            icon = Icons.Outlined.Compare,
        )
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.similarity_algorithm_title),
            // Current value leads the subtitle so the title never wraps into
            // slivers next to a long trailing value.
            subtitle = stringResource(
                R.string.settings_value_summary,
                stringResource(settings.similarityAlgorithm.labelRes),
                stringResource(R.string.similarity_algorithm_subtitle),
            ),
            // Changing the algorithm re-groups the whole index, so the row
            // reports progress while that happens instead of appearing to do
            // nothing.
            showChevron = !similarityIndexing.isIndexing,
            loading = similarityIndexing.isIndexing,
            enabled = settings.similarityIndexing,
            onClick = { showSimilarityAlgorithmDialog = true },
            icon = Icons.Outlined.Memory,
        )
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.similarity_sensitivity_title),
            subtitle = stringResource(
                R.string.settings_value_summary,
                stringResource(settings.similaritySensitivity.labelRes),
                stringResource(settings.similaritySensitivity.descriptionRes),
            ),
            enabled = settings.similarityIndexing,
            onClick = { showSimilaritySensitivityDialog = true },
            icon = Icons.Outlined.Tune,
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
            icon = Icons.Outlined.Refresh,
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
            icon = Icons.Outlined.Block,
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
