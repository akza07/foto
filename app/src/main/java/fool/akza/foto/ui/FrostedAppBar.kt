package fool.akza.foto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.ShadowDark
import fool.akza.foto.ui.theme.Surface

/** Height of every app bar, excluding the status-bar inset. */
val AppBarHeight = 56.dp

/**
 * Revision 2 matte header slab: an opaque raised surface whose bottom corners
 * are rounded, with a soft dark shadow falling onto the scrolling content.
 * The old frosted blur/gradient is intentionally gone.
 */
private val HeaderSlabShape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)

/**
 * Top content padding a screen's scroll list needs so its first item clears
 * the status bar and the app bar, plus [extra] for the list's own spacing.
 */
@Composable
fun frostedContentTopPadding(extra: Dp = 0.dp): Dp =
    WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + AppBarHeight + extra

/**
 * App-bar scaffold: [header] sits on a raised matte slab above [content].
 *
 * [enabled] is kept for callers that gate expensive effects during transitions;
 * the matte slab itself has no blur cost so it is always fully drawn.
 *
 * [background] paints the whole screen behind both the content and the header.
 */
@Composable
fun FrostedHeaderScaffold(
    enabled: Boolean = true,
    background: Color? = null,
    header: @Composable () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (background != null) Modifier.background(background) else Modifier),
    ) {
        content(Modifier.fillMaxSize())
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .shadow(
                    elevation = 10.dp,
                    shape = HeaderSlabShape,
                    clip = false,
                    ambientColor = ShadowDark,
                    spotColor = ShadowDark,
                )
                .background(Surface, HeaderSlabShape)
                .border(1.dp, Border.copy(alpha = 0.55f), HeaderSlabShape),
        ) {
            header()
        }
    }
}
