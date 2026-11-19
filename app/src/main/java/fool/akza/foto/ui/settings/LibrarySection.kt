package fool.akza.foto.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.automirrored.outlined.Rule
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fool.akza.foto.R
import fool.akza.foto.data.AppSettings
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.ui.SettingsActionRow
import fool.akza.foto.ui.SettingsDivider
import fool.akza.foto.ui.SettingsGroup
import fool.akza.foto.ui.SettingsSectionHeader
import fool.akza.foto.ui.SettingsToggleRow

/**
 * Library section: which media is shown and where it comes from. Changes here
 * affect the media list, so they call [onSettingsChanged] to reload the gallery.
 */
@Composable
internal fun LibrarySection(
    settings: AppSettings,
    onSettingsChanged: () -> Unit,
    onManageFolders: () -> Unit,
) {
    SettingsSectionHeader(
        title = stringResource(R.string.section_library),
        topPadding = SectionSpacing,
    )
    SettingsGroup {
        SettingsToggleRow(
            title = stringResource(R.string.library_nomedia_title),
            subtitle = stringResource(R.string.library_nomedia_subtitle),
            checked = settings.respectNoMedia,
            onCheckedChange = {
                SettingsRepository.setRespectNoMedia(it)
                onSettingsChanged()
            },
            icon = Icons.Outlined.VisibilityOff,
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
            icon = Icons.AutoMirrored.Outlined.Rule,
        )
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.library_manage_folders),
            trailingText = folderCountLabel(settings.selectedTreeUris.size),
            onClick = onManageFolders,
            icon = Icons.Outlined.FolderOpen,
        )
    }
}

@Composable
private fun folderCountLabel(count: Int): String =
    pluralStringResource(R.plurals.folder_count, count, count)
