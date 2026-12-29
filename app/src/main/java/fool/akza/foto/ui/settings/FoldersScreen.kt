package fool.akza.foto.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.data.AppSettings
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.ui.FrostedHeaderScaffold
import fool.akza.foto.ui.SettingsActionRow
import fool.akza.foto.ui.SettingsDivider
import fool.akza.foto.ui.SettingsGroup
import fool.akza.foto.ui.SettingsHeader
import fool.akza.foto.ui.frostedContentTopPadding
import fool.akza.foto.ui.theme.Accent
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.NeumoIconButton
import fool.akza.foto.ui.theme.NeumoIconWell
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary

/**
 * Folders sub-screen: the list of tree URIs the library draws from. Lives in a
 * sub-screen (not inline rows) so the settings root stays short.
 */
@Composable
internal fun FoldersScreen(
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
                start = 16.dp,
                top = frostedContentTopPadding(20.dp),
                end = 16.dp,
                bottom = 24.dp,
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
                        icon = Icons.Outlined.Add,
                        onClick = { treePicker.launch(null) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DirectoryRow(treeUri: String, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NeumoIconWell(icon = Icons.Outlined.FolderOpen, tint = Accent, size = 34.dp, iconSize = 17.dp)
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
        NeumoIconButton(
            icon = Icons.Outlined.Close,
            contentDescription = stringResource(R.string.action_remove),
            onClick = onRemove,
            size = 30.dp,
            iconSize = 14.dp,
            tint = TextMuted,
        )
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
