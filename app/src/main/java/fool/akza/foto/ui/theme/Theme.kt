package fool.akza.foto.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Revision 2 — matte neumorphism on a graphite base with a soft sand accent.
// Raised elements share the surface family; recessed wells are a step darker.

/** Screen background (matte graphite). */
val AmoledBlack = Color(0xFF1B1C20)

/** Raised card / sheet / header surface. */
val Surface = Color(0xFF202126)

/** Slightly lifted surface for list rows and raised chips. */
val RaisedSurface = Color(0xFF26272D)

/** Higher surface step (active tabs, raised knobs). */
val EmptySurface = Color(0xFF26272D)

/** Recessed well: tiles, inputs, switches, selected options. */
val Well = Color(0xFF16171B)

/** Subtle matte hairline / edge. */
val Border = Color(0xFF2A2B32)

/** Darker edge drawn around recessed wells. */
val WellBorder = Color(0xFF111216)

/** Outline for interactive controls; kept visible enough for non-text contrast. */
val ControlBorder = Color(0xFF6B6D78)

val TextPrimary = Color(0xFFEDEDF0)
val TextMuted = Color(0xFF9A9CA6)

/** Matte sand accent — primary actions, active states, selection checks. */
val Accent = Color(0xFFD2B38B)
val AccentDeep = Color(0xFFB59671)
val OnAccent = Color(0xFF1E1B17)

/** Tinted wells for selected/active states. */
val AccentWell = Color(0xFF3A3228)
val RedWell = Color(0xFF39282A)

val SurfaceHi = Color(0xFF26272D)

// Shadows for the soft extruded look (no specular highlights, no gloss).
val ShadowDark = Color(0xFF0A0A0C)
val ShadowLight = Color(0xFF2A2C34)

// Destructive actions (delete confirmations, delete icons).
val DeleteRed = Color(0xFFD37770)

private val FotoDarkColorScheme = darkColorScheme(
    primary = Accent,
    onPrimary = OnAccent,
    secondary = Accent,
    onSecondary = OnAccent,
    tertiary = Accent,
    onTertiary = OnAccent,
    background = AmoledBlack,
    onBackground = TextPrimary,
    surface = Surface,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceHi,
    onSurfaceVariant = TextMuted,
    surfaceContainer = Surface,
    surfaceContainerHigh = SurfaceHi,
    surfaceContainerHighest = SurfaceHi,
    surfaceContainerLow = Surface,
    surfaceContainerLowest = Well,
    outline = Border,
    outlineVariant = Border,
    error = DeleteRed,
    onError = Color(0xFF251515),
)

@Composable
fun FotoTheme(content: @Composable () -> Unit) {
    // Matte graphite only; ignore the system light/dark theme.
    MaterialTheme(
        colorScheme = FotoDarkColorScheme,
        content = content,
    )
}
