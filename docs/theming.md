# Foto theming and UI architecture

Foto separates **core media/data logic** (`fool.akza.foto.data.*`, `MainActivity`
wiring) from **presentation** (`fool.akza.foto.ui.*`). Core classes never import
Compose UI; the UI observes repositories/state and calls repository actions. New
screens or visual styles can therefore be added without touching scanning,
storage, similarity, trash or metadata logic.

## Appearance selector

- `data/Appearance.kt` defines the user-facing options: `MATTE` (default) and
  `AMOLED`. The choice is persisted by `SettingsRepository` under `appearance`
  and exposed in `AppSettings.appearance`; a fresh install without a stored
  preference resolves to `MATTE`.
- `MainActivity` collects settings and passes `settings.appearance` to
  `FotoTheme(appearance = …)`, so switching in **Settings → Display → Appearance**
  takes effect live without restarting or reloading media.
- `MainActivity.syncLauncherIcon` also switches the enabled `.IconAmoled` /
  `.IconMatte` `<activity-alias>` via `setComponentEnabledSetting(..., DONT_KILL_APP)`,
  so the launcher icon matches the selected appearance: the flat AMOLED print
  or the sculpted Matte print, sharing one gallery motif (see DESIGN.md §3.5).
- Features and screen behavior are identical in both appearances.

## Theme layer (`ui/theme/`)

- **`Theme.kt`** — one `FotoColors` palette per appearance
  (`AmoledColors`, `MatteColors`), `LocalFotoColors`/`LocalFotoAppearance`,
  Material color scheme mapping, and semantic token accessors
  (`AmoledBlack`, `Surface`, `Well`, `Accent`, `TextPrimary`, …). Screens import
  these tokens instead of raw `Color(...)` constants, so adding a token or a new
  palette updates the whole app.
- **`Neumo.kt`** — appearance-aware surface primitives:
  `Modifier.neumoRaised`, `Modifier.neumoOverlay`, `Modifier.neumoWell`,
  `NeumoIconButton`, `NeumoIconWell`, `NeumoToggle`. In `MATTE` they draw the
  revision-2 treatment with dual soft shadows (dark down-right plus light
  up-left) for raised controls and cards, larger 18/36 + −8/20 shadows for
  overlays, and dual inner shadows for recessed wells and tiles. In `AMOLED`
  they render flat pure-black/zinc surfaces with the classic white/black
  controls. Screens call the same primitives in both appearances.
- **`FrostedAppBar.kt`** — matches the appearance too: frosted blur + gradient
  scrim for AMOLED, opaque raised slab with rounded bottom corners for Matte.

## Adding a new appearance

1. Add an enum entry to `Appearance` with a stable persisted key.
2. Add a `FotoColors` palette in `Theme.kt` and map it in `FotoTheme`.
3. Add a launcher `<activity-alias>` with its icon set and extend
   `MainActivity.syncLauncherIcon` so the home-screen icon follows the appearance.
4. Any component that needs a different *shape* or surface treatment branches
   inside `ui/theme/` primitives (not inside feature screens).

## Adding or changing a screen

- Use semantic color tokens from `ui/theme/Theme.kt`, the shared components in
  `ui/` (`SettingsComponents.kt`, `SelectionUi.kt`, dialogs), and appearance
  primitives from `Neumo.kt`; avoid hard-coded palette colors.
- Keep state and side effects in the screen/composable, but put persistence,
  file/media operations, matching and indexing in `data/` so visual changes
  cannot break functionality.
