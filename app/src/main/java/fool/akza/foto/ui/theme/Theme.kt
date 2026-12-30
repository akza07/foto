package fool.akza.foto.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import fool.akza.foto.data.Appearance

/**
 * Theming layer for Foto.
 *
 * Every screen reads semantic color tokens (and the neumo primitives in
 * Neumo.kt) instead of hard-coded values. Selecting [Appearance.AMOLED] or
 * [Appearance.MATTE] swaps the palette and surface treatment in one place;
 * screens, media logic and data layers stay untouched.
 */
@Immutable
data class FotoColors(
    val background: Color,
    val surface: Color,
    val raisedSurface: Color,
    val emptySurface: Color,
    val border: Color,
    val wellBorder: Color,
    val well: Color,
    val surfaceHi: Color,
    val controlBorder: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentDeep: Color,
    val onAccent: Color,
    val accentWell: Color,
    val redWell: Color,
    val deleteRed: Color,
    val shadowDark: Color,
    val shadowLight: Color,
)

/** Classic pure-black zinc palette (revision 1). */
val AmoledColors = FotoColors(
    background = Color(0xFF000000),
    surface = Color(0xFF09090B),
    raisedSurface = Color(0xFF111113),
    emptySurface = Color(0xFF18181B),
    border = Color(0xFF27272A),
    wellBorder = Color(0xFF27272A),
    well = Color(0xFF09090B),
    surfaceHi = Color(0xFF18181B),
    controlBorder = Color(0xFF6B6B73),
    textPrimary = Color(0xFFFAFAFA),
    textMuted = Color(0xFFA1A1AA),
    accent = Color(0xFFFAFAFA),
    accentDeep = Color(0xFF27272A),
    onAccent = Color(0xFF09090B),
    accentWell = Color(0xFF18181B),
    redWell = Color(0xFF2A1414),
    deleteRed = Color(0xFFEF4444),
    shadowDark = Color.Black,
    shadowLight = Color.Transparent,
)

/** Revision 2 matte neumorphic palette on a graphite base. */
val MatteColors = FotoColors(
    background = Color(0xFF1B1C20),
    surface = Color(0xFF202126),
    raisedSurface = Color(0xFF26272D),
    emptySurface = Color(0xFF26272D),
    border = Color(0xFF2A2B32),
    wellBorder = Color(0xFF111216),
    well = Color(0xFF16171B),
    surfaceHi = Color(0xFF26272D),
    controlBorder = Color(0xFF6B6D78),
    textPrimary = Color(0xFFEDEDF0),
    textMuted = Color(0xFF9A9CA6),
    accent = Color(0xFFD2B38B),
    accentDeep = Color(0xFFB59671),
    onAccent = Color(0xFF1E1B17),
    accentWell = Color(0xFF3A3228),
    redWell = Color(0xFF39282A),
    deleteRed = Color(0xFFD37770),
    shadowDark = Color(0xFF0A0A0C),
    shadowLight = Color(0xFF2A2C34),
)

val LocalFotoColors = staticCompositionLocalOf { AmoledColors }
val LocalFotoAppearance = staticCompositionLocalOf { Appearance.AMOLED }

/** True when the matte neumorphic treatment is active. */
val isMatteAppearance: Boolean
    @Composable @ReadOnlyComposable get() = LocalFotoAppearance.current == Appearance.MATTE

// ── Semantic color tokens (stable names imported by every screen) ──────────

val AmoledBlack: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.background
val Surface: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.surface
val RaisedSurface: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.raisedSurface
val EmptySurface: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.emptySurface
val Well: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.well
val WellBorder: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.wellBorder
val SurfaceHi: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.surfaceHi
val Border: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.border
val ControlBorder: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.controlBorder
val TextPrimary: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.textPrimary
val TextMuted: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.textMuted
val Accent: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.accent
val AccentDeep: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.accentDeep
val OnAccent: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.onAccent
val AccentWell: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.accentWell
val RedWell: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.redWell
val DeleteRed: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.deleteRed
val ShadowDark: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.shadowDark
val ShadowLight: Color
    @Composable @ReadOnlyComposable get() = LocalFotoColors.current.shadowLight

@Composable
fun FotoTheme(
    appearance: Appearance = Appearance.AMOLED,
    content: @Composable () -> Unit,
) {
    val colors = if (appearance == Appearance.MATTE) MatteColors else AmoledColors
    val scheme = darkColorScheme(
        primary = colors.accent,
        onPrimary = colors.onAccent,
        secondary = colors.accent,
        onSecondary = colors.onAccent,
        tertiary = colors.accent,
        onTertiary = colors.onAccent,
        background = colors.background,
        onBackground = colors.textPrimary,
        surface = colors.surface,
        onSurface = colors.textPrimary,
        surfaceVariant = colors.surfaceHi,
        onSurfaceVariant = colors.textMuted,
        surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.surfaceHi,
        surfaceContainerHighest = colors.surfaceHi,
        surfaceContainerLow = colors.surface,
        surfaceContainerLowest = colors.well,
        outline = colors.border,
        outlineVariant = colors.border,
        error = colors.deleteRed,
        onError = Color(0xFF251515),
    )
    CompositionLocalProvider(
        LocalFotoColors provides colors,
        LocalFotoAppearance provides appearance,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
