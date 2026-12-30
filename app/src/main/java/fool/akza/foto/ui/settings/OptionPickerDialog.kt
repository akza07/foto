package fool.akza.foto.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.BorderStroke
import fool.akza.foto.R
import fool.akza.foto.ui.AnimatedDialog
import fool.akza.foto.ui.theme.Accent
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.OnAccent
import fool.akza.foto.ui.theme.Well
import fool.akza.foto.ui.theme.WellBorder
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary
import fool.akza.foto.ui.theme.isMatteAppearance
import fool.akza.foto.ui.theme.neumoOverlay
import fool.akza.foto.ui.theme.neumoWell

/**
 * Simple single-choice dialog reused by the sort/grid/selection-placement and
 * similarity rows. [subtitleRes] is optional: the algorithm picker uses it to
 * explain what each choice does, the others have nothing to add.
 */
@Composable
internal fun <T> OptionPickerDialog(
    title: String,
    options: List<T>,
    current: T,
    labelRes: (T) -> Int,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    subtitleRes: ((T) -> Int)? = null,
) {
    AnimatedDialog(onDismiss = onDismiss) {
        val cardShape = RoundedCornerShape(24.dp)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
                .then(
                    if (isMatteAppearance) {
                        Modifier.neumoOverlay(cardShape, ThemeSurface)
                    } else Modifier,
                ),
            shape = cardShape,
            color = ThemeSurface,
            border = if (isMatteAppearance) null else BorderStroke(1.dp, Border),
            shadowElevation = if (isMatteAppearance) 0.dp else 10.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Spacer(Modifier.height(4.dp))
                options.forEach { option ->
                    val selected = option == current
                    val rowShape = RoundedCornerShape(14.dp)
                    // One block per option, so the explanatory subtitle with the
                    // algorithm picker is part of the touch target instead of a
                    // dead strip under it. The chosen option sits in a recessed well.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .then(
                                if (selected) {
                                    if (isMatteAppearance) {
                                        Modifier.neumoWell(rowShape).clip(rowShape)
                                    } else {
                                        Modifier
                                            .clip(rowShape)
                                            .background(Well, rowShape)
                                            .border(1.dp, WellBorder, rowShape)
                                    }
                                } else {
                                    Modifier.clip(rowShape)
                                },
                            )
                            .clickable { onSelect(option) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(labelRes(option)),
                                color = if (option == current) TextPrimary else TextMuted,
                                fontSize = 15.sp,
                                fontWeight = if (option == current) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Accent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = stringResource(
                                            R.string.selection_selected,
                                        ),
                                        tint = OnAccent,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                        if (subtitleRes != null) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = stringResource(subtitleRes(option)),
                                color = TextMuted,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}
