package fool.akza.foto.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import fool.akza.foto.data.Appearance
import fool.akza.foto.ui.theme.LocalFotoAppearance
import fool.akza.foto.ui.theme.Surface

/** Height of every app bar, excluding the status-bar inset. */
val AppBarHeight = 56.dp

/** Classic AMOLED appearance: backdrop blur + tint shared by every app bar. */
val FrostedHazeStyle = HazeStyle(
    blurRadius = 18.dp,
    tints = listOf(HazeTint(Color.Black.copy(alpha = 0.35f))),
)

/** Classic AMOLED appearance: translucent gradient scrim under the bars. */
val FrostedBarScrim = Brush.verticalGradient(
    listOf(Color.Black.copy(alpha = 0.6f), Color.Black.copy(alpha = 0.25f)),
)

/** Revision 2 matte header slab shape (rounded bottom corners only). */
private val HeaderSlabShape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)

/**
 * Top content padding a screen's scroll list needs so its first item clears
 * the status bar and the app bar, plus [extra] for the list's own spacing.
 */
@Composable
fun frostedContentTopPadding(extra: Dp = 0.dp): Dp =
    WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + AppBarHeight + extra

/**
 * App-bar scaffold shared by every screen, rendered according to the active
 * [Appearance]:
 * - AMOLED: translucent gradient scrim + 18dp haze blur over scrolling content.
 * - MATTE: opaque raised slab with rounded bottom corners and a soft shadow.
 *
 * Screens only supply the header content; no screen branches on appearance.
 */
@Composable
fun FrostedHeaderScaffold(
    enabled: Boolean = true,
    background: Color? = null,
    header: @Composable () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    if (LocalFotoAppearance.current == Appearance.MATTE) {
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
                    .dropShadow(HeaderSlabShape) {
                        radius = 22.dp.toPx()
                        offset = Offset(0f, 12.dp.toPx())
                        color = Color(0xFF0C0D0F)
                    }
                    .dropShadow(HeaderSlabShape) {
                        radius = 0f
                        offset = Offset(0f, 1.dp.toPx())
                        color = Color(0xFF2A2C33)
                    }
                    .background(Surface, HeaderSlabShape),
            ) {
                header()
            }
        }
    } else {
        val hazeState: HazeState = rememberHazeState()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (background != null) Modifier.background(background) else Modifier),
        ) {
            content(Modifier.fillMaxSize().hazeSource(state = hazeState))
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .background(brush = FrostedBarScrim)
                    .then(
                        if (enabled) {
                            Modifier.hazeEffect(state = hazeState, style = FrostedHazeStyle)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                header()
            }
        }
    }
}
