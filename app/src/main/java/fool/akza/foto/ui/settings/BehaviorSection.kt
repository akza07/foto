package fool.akza.foto.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import fool.akza.foto.R
import fool.akza.foto.data.AppSettings
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.ui.SettingsDivider
import fool.akza.foto.ui.SettingsGroup
import fool.akza.foto.ui.SettingsSectionHeader
import fool.akza.foto.ui.SettingsToggleRow

/**
 * Behavior section: single-purpose toggles that change how the app acts while
 * viewing and deleting. Previously split into one-row "Playback" and "Behavior"
 * sections; merged so every section header anchors a real group.
 */
@Composable
internal fun BehaviorSection(settings: AppSettings) {
    SettingsSectionHeader(
        title = stringResource(R.string.section_behavior),
        topPadding = SectionSpacing,
    )
    SettingsGroup {
        SettingsToggleRow(
            title = stringResource(R.string.playback_loop_title),
            subtitle = stringResource(R.string.playback_loop_subtitle),
            checked = settings.loopVideos,
            onCheckedChange = { SettingsRepository.setLoopVideos(it) },
            icon = Icons.Outlined.Repeat,
        )
        SettingsDivider()
        SettingsToggleRow(
            title = stringResource(R.string.behavior_confirm_delete_title),
            subtitle = stringResource(R.string.behavior_confirm_delete_subtitle),
            checked = settings.confirmBeforeDelete,
            onCheckedChange = { SettingsRepository.setConfirmBeforeDelete(it) },
            icon = Icons.Outlined.TaskAlt,
        )
    }
}
