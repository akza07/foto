package fool.akza.foto.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fool.akza.foto.R
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.ui.FrostedHeaderScaffold
import fool.akza.foto.ui.SettingsHeader
import fool.akza.foto.ui.TrashScreen
import fool.akza.foto.ui.frostedContentTopPadding
import fool.akza.foto.ui.theme.AmoledBlack

/**
 * Extra top padding for every section header after the first, so groups read
 * as clearly separated units down the list.
 */
internal val SectionSpacing = 18.dp

/**
 * Settings root, grouped by intent:
 *
 * - Display: window/refresh behavior and how the gallery looks.
 * - Behavior: single-purpose viewing/deletion toggles.
 * - Library: which media is shown and where it comes from.
 * - Privacy: what leaves the device and what is recorded on it.
 * - Storage: cache management.
 * - Similar photos: fingerprinting setup and maintenance.
 * - About: version and diagnostics.
 *
 * Each section is a self-contained composable in its own file that owns its
 * state and dialogs; this shell only wires them together and hosts the
 * Folders and Trash sub-screens as overlays.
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
        FrostedHeaderScaffold(
            background = AmoledBlack,
            header = {
                SettingsHeader(title = stringResource(R.string.settings_title), onBack = onBack)
            },
        ) { listModifier ->
            LazyColumn(
                modifier = listModifier.navigationBarsPadding(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = frostedContentTopPadding(20.dp),
                    end = 16.dp,
                    bottom = 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { DisplaySection(settings, onSettingsChanged) }
                item { BehaviorSection(settings) }
                item {
                    LibrarySection(
                        settings = settings,
                        onSettingsChanged = onSettingsChanged,
                        onManageFolders = { showFolders = true },
                    )
                }
                item { PrivacySection(settings) }
                item {
                    StorageSection(
                        trashRefreshKey = trashRefreshKey,
                        onOpenTrash = { showTrash = true },
                        onSettingsChanged = onSettingsChanged,
                    )
                }
                item { SimilaritySection(settings, onSettingsChanged) }
                item { AboutSection() }
            }
        }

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
