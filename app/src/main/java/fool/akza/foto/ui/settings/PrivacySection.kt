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
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import fool.akza.foto.R
import fool.akza.foto.data.AppSettings
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.data.attention.AttentionRepository
import fool.akza.foto.ui.ConfirmDialog
import fool.akza.foto.ui.SettingsActionRow
import fool.akza.foto.ui.SettingsDivider
import fool.akza.foto.ui.SettingsGroup
import fool.akza.foto.ui.SettingsSectionHeader
import fool.akza.foto.ui.SettingsToggleRow

/**
 * Privacy section: what leaves the device and what is recorded on it. Owns the
 * viewing-history summary and its clear-history confirmation.
 */
@Composable
internal fun PrivacySection(settings: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Recorded visits, shown as the clear-history summary; null while loading.
    var historySessions by remember { mutableStateOf<Int?>(null) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    val attentionVersion by AttentionRepository.version.collectAsState()

    LaunchedEffect(attentionVersion) {
        historySessions = AttentionRepository.summary(context).sessions
    }

    SettingsSectionHeader(
        title = stringResource(R.string.section_privacy),
        topPadding = SectionSpacing,
    )
    SettingsGroup {
        SettingsToggleRow(
            title = stringResource(R.string.privacy_allow_sharing_title),
            subtitle = stringResource(R.string.privacy_allow_sharing_subtitle),
            checked = settings.allowSharing,
            onCheckedChange = { SettingsRepository.setAllowSharing(it) },
            icon = Icons.Outlined.Share,
        )
        SettingsDivider()
        SettingsToggleRow(
            title = stringResource(R.string.privacy_share_metadata_title),
            subtitle = stringResource(R.string.privacy_share_metadata_subtitle),
            checked = settings.stripShareMetadata,
            onCheckedChange = { SettingsRepository.setStripShareMetadata(it) },
            icon = Icons.Outlined.LocationOff,
        )
        SettingsDivider()
        SettingsToggleRow(
            title = stringResource(R.string.privacy_attention_title),
            subtitle = stringResource(R.string.privacy_attention_subtitle),
            checked = settings.attentionTracking,
            onCheckedChange = { SettingsRepository.setAttentionTracking(it) },
            icon = Icons.Outlined.Visibility,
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
            icon = Icons.Outlined.History,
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
}
