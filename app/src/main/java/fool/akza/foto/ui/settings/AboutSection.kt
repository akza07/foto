package fool.akza.foto.ui.settings

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.School
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import fool.akza.foto.CrashLog
import fool.akza.foto.R
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.ui.SettingsActionRow
import fool.akza.foto.ui.SettingsDivider
import fool.akza.foto.ui.SettingsGroup
import fool.akza.foto.ui.SettingsSectionHeader

/**
 * About section: version info, tutorial replay and the last crash log, if the
 * process died since it was written.
 */
@Composable
internal fun AboutSection() {
    val context = LocalContext.current
    val appVersion = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.0"
    }
    var crashLog by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        crashLog = withContext(Dispatchers.IO) { CrashLog.read(context) }
    }

    SettingsSectionHeader(
        title = stringResource(R.string.section_about),
        topPadding = SectionSpacing,
    )
    SettingsGroup {
        SettingsActionRow(
            title = stringResource(R.string.about_app_name),
            subtitle = stringResource(R.string.about_version, appVersion),
            showChevron = false,
            onClick = {},
            icon = Icons.Outlined.Info,
        )
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.settings_replay_tutorial),
            subtitle = stringResource(R.string.settings_replay_tutorial_subtitle),
            showChevron = false,
            onClick = { SettingsRepository.setTutorialSeen(false) },
            icon = Icons.Outlined.School,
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
                icon = Icons.Outlined.BugReport,
            )
        }
    }
}
