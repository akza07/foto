package fool.akza.foto.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import fool.akza.foto.R
import fool.akza.foto.ui.theme.Accent
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.OnAccent
import fool.akza.foto.ui.theme.Well
import fool.akza.foto.ui.theme.WellBorder
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.ControlBorder
import fool.akza.foto.ui.theme.DeleteRed
import fool.akza.foto.ui.theme.EmptySurface
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary
import fool.akza.foto.ui.theme.isMatteAppearance
import fool.akza.foto.ui.theme.neumoOverlay
import fool.akza.foto.ui.theme.neumoRaised
import fool.akza.foto.ui.theme.neumoWell

/**
 * Blur radius of the dialog backdrop, matching the frosted app bar so both read
 * as the same material. In pixels at runtime: the app bar's Haze blur is 18dp.
 */
private val FrostedBlurRadius = 18.dp

/** Scrim tint over the blurred backdrop — the app bar's frost tint. */
private const val BlurredScrimAlpha = 0.35f

/** Fallback tint when the backdrop capture fails: heavier, so the modal still reads as a layer without the smear. */
private const val PlainScrimAlpha = 0.7f

/** The backdrop snapshot is copied at this fraction of the window size — enough resolution for an 18dp smear, half the memory. */
private const val BackdropScale = 0.5f

/** Ceiling for the synchronous copy; on expiry the scrim falls back to the plain tint. */
private const val BackdropCopyTimeoutMs = 250L

/** A disabled [DialogButton] keeps its slot but fades to read as unavailable. */
private const val DisabledActionAlpha = 0.4f

/** Copy thread for [captureBackdrop]'s synchronous PixelCopy: the callback must not land on the main looper, which is blocked waiting for it. */
private val SnapshotThread = HandlerThread("dialog-backdrop").apply { start() }

/**
 * Freezes the activity window into a half-resolution bitmap, so a dialog's
 * scrim can blur it like the app bar frosts scrolling content. The platform's
 * cross-window blur (FLAG_BLUR_BEHIND) would do this live, but GPU support is
 * spotty — on devices without it the request silently does nothing — so the
 * modal carries its own backdrop instead. A snapshot is indistinguishable
 * from a live filter here: a modal blocks interaction, so nothing behind it
 * can change while it is up.
 *
 * Returns null when the copy fails, times out or RenderEffect (API 31, which
 * the blur modifier needs) is unavailable; the caller then falls back to the
 * plain heavy scrim, so every device gets a readable modal either way.
 */
private fun captureBackdrop(view: View): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val window = view.context.findActivity()?.window ?: return null
    val root = view.rootView
    val width = (root.width * BackdropScale).toInt().coerceAtLeast(1)
    val height = (root.height * BackdropScale).toInt().coerceAtLeast(1)
    if (width <= 0 || height <= 0) return null
    return try {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var copyResult = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(
            window,
            bitmap,
            { result ->
                copyResult = result
                done.countDown()
            },
            Handler(SnapshotThread.looper),
        )
        if (done.await(BackdropCopyTimeoutMs, TimeUnit.MILLISECONDS) &&
            copyResult == PixelCopy.SUCCESS
        ) {
            bitmap
        } else {
            bitmap.recycle()
            null
        }
    } catch (t: Throwable) {
        null
    }
}

/** Unwraps the context chain down to the hosting [android.app.Activity]. */
private fun Context.findActivity(): Activity? {
    var context: Context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

/**
 * Shared modal entrance used by every dialog: the dimming scrim fades in while
 * the caller's card blooms in with a small scale+fade, so a modal never pops in
 * a single frame. Tapping the scrim (or anywhere outside the card's own
 * controls) dismisses. The card itself is responsible for its 32dp side margin.
 *
 * Hosted in its own window rather than as an in-composition overlay: the
 * settings sections own their dialogs, and those sections are LazyColumn
 * items, so an in-composition `fillMaxSize` is measured with an unbounded
 * main axis — the scrim collapses to nothing and the card renders in the list
 * flow, stuck below the rows and stacking with every dialog opened. A real
 * window escapes whatever container hosts it and the modal covers the screen
 * from anywhere.
 *
 * The backdrop is the same material as the frosted app bar. The platform's
 * cross-window blur would do it live, but GPU support is spotty and the
 * request silently no-ops on unsupported devices, so the dialog freezes the
 * app window into a snapshot at the moment it opens — a modal blocks
 * interaction, so the background cannot change while it is up — carries that
 * snapshot into the dialog window and blurs it with the same 18dp RenderEffect
 * the app bar's frost uses, tinted 35% black. Every dialog therefore reads as
 * a deeper layer of the app surface on every device. Where the copy fails or
 * RenderEffect is unavailable (pre-12 devices), the scrim falls back to a
 * heavier tint that keeps the same legibility without the smear.
 */
@Composable
internal fun AnimatedDialog(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    // Captured in remember, before the Dialog composes: the copy happens while
    // the app window still shows the pre-modal frame, so the backdrop is
    // exactly what the user was looking at when they opened the dialog.
    // Revision 2 matte dialogs skip the frosted blur snapshot entirely: the
    // scrim is a flat dark veil and the card carries the layer via its shadow.
    val hostView = LocalView.current
    val backdrop: Bitmap? = null
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            // Full-bleed window: the scrim spans edge to edge (status and
            // navigation bars included) and the IME insets reach the content,
            // which the rename dialog's imePadding relies on.
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            // The scrim below covers the whole window, so there is no
            // "outside" for the platform to dismiss on — taps land on the
            // scrim, which dismisses itself.
            dismissOnClickOutside = false,
        ),
    ) {
        // Same scale+fade language as the wheel, so a confirm following a radial
        // action reads as a continuation rather than a pop-up.
        var entered by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { entered = true }
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let { w ->
                // The platform dim would double the custom scrim, and the default
                // window background would clip the card's 32dp side margins. No
                // window animation either — the bloom below is the entrance, so
                // the platform must not fade on top of it.
                w.setDimAmount(0f)
                w.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                w.attributes = w.attributes.also { it.windowAnimations = 0 }
            }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = entered,
                enter = fadeIn(tween(180)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(onClick = onDismiss, indication = null, interactionSource = null)
                        .background(Color(0xFF0B0C0E).copy(alpha = 0.72f)),
                )
            }
            AnimatedVisibility(
                visible = entered,
                modifier = Modifier.align(Alignment.Center),
                enter = scaleIn(
                    initialScale = 0.92f,
                    animationSpec = tween(240, easing = FastOutSlowInEasing),
                ) + fadeIn(tween(180)),
            ) {
                content()
            }
        }
    }
}

/**
 * Shared confirmation modal.
 *
 * The old version was a bare title, a paragraph and two flat buttons. It read
 * as a form rather than a decision, and the buttons suppressed the ripple, so
 * there was no press feedback at all. This version gives the decision an icon
 * well and an optional consequence strip, and makes both buttons 48dp with
 * normal state layers.
 *
 * [badge] is for the one thing a destructive confirm must answer besides "are
 * you sure": can I get this back? Callers pass "Moves to Trash · Undo available"
 * or "Permanent · Can't be undone" so the answer sits next to the action.
 */
@Composable
internal fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    destructive: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    icon: ImageVector? = null,
    badge: String? = null,
    badgeIcon: ImageVector? = null,
    /** Negative-action label; null uses the shared "Cancel". */
    cancelLabel: String? = null,
) {
    val symbol = icon ?: if (destructive) Icons.Outlined.DeleteOutline else Icons.Outlined.Info
    val symbolTint = if (destructive) DeleteRed else Accent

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
            Column(modifier = Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .then(
                                if (isMatteAppearance) {
                                    Modifier.neumoWell(CircleShape)
                                } else {
                                    Modifier
                                        .clip(CircleShape)
                                        .background(Well)
                                        .border(1.dp, WellBorder, CircleShape)
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = symbol,
                            contentDescription = null,
                            tint = symbolTint,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = title,
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(16.dp))
                Text(
                    text = message,
                    color = TextMuted,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )

                if (badge != null) {
                    Spacer(Modifier.height(14.dp))
                    val badgeShape = RoundedCornerShape(14.dp)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (isMatteAppearance) Modifier.neumoWell(badgeShape)
                                else Modifier,
                            ),
                        shape = badgeShape,
                        color = if (isMatteAppearance) Color.Transparent else Well,
                        border = if (isMatteAppearance) null else BorderStroke(1.dp, WellBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (badgeIcon != null) {
                                Icon(
                                    imageVector = badgeIcon,
                                    contentDescription = null,
                                    tint = if (destructive) DeleteRed else Accent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                text = badge,
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DialogButton(
                        label = cancelLabel ?: stringResource(R.string.action_cancel),
                        onClick = onDismiss,
                        filled = false,
                        destructive = false,
                        modifier = Modifier.weight(1f),
                    )
                    DialogButton(
                        label = confirmLabel,
                        onClick = onConfirm,
                        filled = true,
                        destructive = destructive,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/**
 * 48dp dialog action with the default ripple and a visible boundary.
 * Internal so the other dialogs in this package (e.g. the similarity
 * folder-name prompt) reuse the exact same action pill instead of a copy.
 */
@Composable
internal fun DialogButton(
    label: String,
    onClick: () -> Unit,
    filled: Boolean,
    destructive: Boolean,
    modifier: Modifier = Modifier,
    /** A disabled action keeps its slot (and its label) but cannot be run. */
    enabled: Boolean = true,
) {
    val background = when {
        filled && destructive -> DeleteRed
        filled -> Accent
        else -> ThemeSurface
    }
    val foreground = when {
        filled && destructive -> Color(0xFF251515)
        filled -> OnAccent
        else -> TextPrimary
    }
    val outline = BorderStroke(1.dp, Border)
    val buttonShape = RoundedCornerShape(16.dp)

    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(
                if (isMatteAppearance) {
                    Modifier.neumoRaised(buttonShape, elevation = 4.dp, color = background)
                } else Modifier,
            )
            .clip(buttonShape)
            .alpha(if (enabled) 1f else DisabledActionAlpha)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = buttonShape,
        color = background,
        border = if (isMatteAppearance) null else outline,
        shadowElevation = if (isMatteAppearance) 0.dp else 3.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = foreground,
                fontSize = 14.sp,
                fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                // The buttons share one row at equal widths; a long label must
                // stay on a single line (the confirm dialogs keep their labels
                // terse) instead of wrapping and pushing the dialog taller.
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
