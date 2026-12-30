package fool.akza.foto.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CallToAction
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.ui.res.stringResource
import fool.akza.foto.R
import fool.akza.foto.data.Appearance
import fool.akza.foto.data.AppSettings
import fool.akza.foto.data.GridSize
import fool.akza.foto.data.MediaSort
import fool.akza.foto.data.SelectionActionPlacement
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.ui.SettingsActionRow
import fool.akza.foto.ui.SettingsDivider
import fool.akza.foto.ui.SettingsGroup
import fool.akza.foto.ui.SettingsSectionHeader
import fool.akza.foto.ui.SettingsToggleRow

/**
 * Display section: how the gallery looks and is ordered. Sort order changes the
 * media list, so it reports through [onSettingsChanged]; the rest are local.
 */
@Composable
internal fun DisplaySection(
    settings: AppSettings,
    onSettingsChanged: () -> Unit,
) {
    var showSortDialog by remember { mutableStateOf(false) }
    var showGridDialog by remember { mutableStateOf(false) }
    var showSelectionPlacementDialog by remember { mutableStateOf(false) }
    var showAppearanceDialog by remember { mutableStateOf(false) }

    SettingsSectionHeader(title = stringResource(R.string.section_display))
    SettingsGroup {
        SettingsActionRow(
            title = stringResource(R.string.display_appearance_title),
            subtitle = stringResource(
                if (settings.appearance == Appearance.AMOLED) {
                    R.string.display_appearance_amoled_summary
                } else {
                    R.string.display_appearance_matte_summary
                },
            ),
            onClick = { showAppearanceDialog = true },
            icon = Icons.Outlined.Palette,
        )
        SettingsDivider()
        SettingsToggleRow(
            title = stringResource(R.string.display_refresh_title),
            subtitle = stringResource(R.string.display_refresh_subtitle),
            checked = settings.preferHighRefreshRate,
            onCheckedChange = { SettingsRepository.setPreferHighRefreshRate(it) },
            icon = Icons.Outlined.Bolt,
        )
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.display_sort_title),
            // Current value leads the subtitle so the title never competes
            // with a cramped trailing value and wraps into slivers.
            subtitle = stringResource(
                R.string.settings_value_summary,
                stringResource(settings.sortOrder.labelRes),
                stringResource(R.string.display_sort_subtitle),
            ),
            onClick = { showSortDialog = true },
            icon = Icons.AutoMirrored.Outlined.Sort,
        )
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.display_grid_title),
            subtitle = stringResource(
                R.string.settings_value_summary,
                stringResource(settings.gridSize.labelRes),
                stringResource(R.string.display_grid_subtitle),
            ),
            onClick = { showGridDialog = true },
            icon = Icons.Outlined.GridView,
        )
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.display_selection_actions_title),
            subtitle = stringResource(
                R.string.settings_value_summary,
                stringResource(settings.selectionActionPlacement.labelRes),
                stringResource(R.string.display_selection_actions_subtitle),
            ),
            onClick = { showSelectionPlacementDialog = true },
            icon = Icons.Outlined.CallToAction,
        )
    }

    if (showAppearanceDialog) {
        OptionPickerDialog(
            title = stringResource(R.string.display_appearance_title),
            options = Appearance.entries,
            current = settings.appearance,
            labelRes = { appearance ->
                when (appearance) {
                    Appearance.AMOLED -> R.string.appearance_amoled
                    Appearance.MATTE -> R.string.appearance_matte
                }
            },
            subtitleRes = { appearance ->
                when (appearance) {
                    Appearance.AMOLED -> R.string.appearance_amoled_detail
                    Appearance.MATTE -> R.string.appearance_matte_detail
                }
            },
            onSelect = { appearance ->
                showAppearanceDialog = false
                SettingsRepository.setAppearance(appearance)
                onSettingsChanged()
            },
            onDismiss = { showAppearanceDialog = false },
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
}
