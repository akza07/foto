package fool.akza.foto.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.data.similarity.DuplicateNaming
import fool.akza.foto.ui.AnimatedDialog
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.DeleteRed
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary

/**
 * Editor for the "Rename & Group" name pattern.
 *
 * A text field rather than a fixed list because the pattern is the user's, and
 * three presets as starting points. The live preview is the point of the dialog:
 * a template with two counters is hard to read as a string but obvious as a
 * pair of resulting file names.
 */
@Composable
internal fun SimilarityNameFormatDialog(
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
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Text(
            text = text,
            color = if (selected) AmoledBlack else TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp),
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
            .heightIn(min = 48.dp)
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
