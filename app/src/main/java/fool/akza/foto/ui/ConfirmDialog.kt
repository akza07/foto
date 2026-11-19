package fool.akza.foto.ui

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import fool.akza.foto.R
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.ControlBorder
import fool.akza.foto.ui.theme.DeleteRed
import fool.akza.foto.ui.theme.EmptySurface
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary

/**
 * Blur radius of the dialog backdrop, matching the frosted app bar so both read
 * as the same material. In pixels at runtime: the app bar's Haze blur is 18dp.
 */
private val FrostedBlurRadius = 18.dp

/** Scrim tint over the blurred backdrop — the app bar's frost tint. */
private const val BlurredScrimAlpha = 0.35f

/** Fallback tint when cross-window blur is unavailable: heavier, so the modal still reads as a layer without the smear. */
private const val PlainScrimAlpha = 0.7f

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
 * The backdrop is the same material as the frosted app bar: the platform's
 * cross-window blur (Android 12+) blurs everything behind the dialog while the
 * scrim tints it — one recipe, 18dp blur + 35% black, so a modal reads as a
 * deeper layer of the same surface rather than a flat black sheet. Where blur
 * is unavailable (pre-12 devices, battery saver) the scrim falls back to a
 * heavier tint that keeps the same legibility without the smear.
 */
@Composable
internal fun AnimatedDialog(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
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
        // Decided once at composition, before the first frame: the scrim's
        // tint depends on it, so a mid-entrance switch would flicker.
        val blurred = remember {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { window?.windowManager?.isCrossWindowBlurEnabled }.getOrNull() == true
        }
        val blurRadiusPx = with(LocalDensity.current) { FrostedBlurRadius.toPx() }.toInt()
        SideEffect {
            window?.let { w ->
                // The platform dim would double the custom scrim, and the default
                // window background would clip the card's 32dp side margins. No
                // window animation either — the bloom below is the entrance, so
                // the platform must not fade on top of it.
                w.setDimAmount(0f)
                w.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                w.attributes = w.attributes.also { attrs ->
                    attrs.windowAnimations = 0
                    if (blurred) {
                        attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                        attrs.blurBehindRadius = blurRadiusPx
                    }
                }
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
                        .background(
                            AmoledBlack.copy(
                                alpha = if (blurred) BlurredScrimAlpha else PlainScrimAlpha,
                            ),
                        )
                        .clickable(onClick = onDismiss, indication = null, interactionSource = null),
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
) {
    val symbol = icon ?: if (destructive) Icons.Outlined.DeleteOutline else Icons.Outlined.Info
    val symbolTint = if (destructive) DeleteRed else TextPrimary

    AnimatedDialog(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            shape = RoundedCornerShape(16.dp),
            color = ThemeSurface,
            border = BorderStroke(1.dp, ControlBorder),
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(EmptySurface)
                            .border(1.dp, ControlBorder, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = symbol,
                            contentDescription = null,
                            tint = symbolTint,
                            modifier = Modifier.size(22.dp),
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
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = EmptySurface,
                        border = BorderStroke(1.dp, Border),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (badgeIcon != null) {
                                Icon(
                                    imageVector = badgeIcon,
                                    contentDescription = null,
                                    tint = if (destructive) DeleteRed else TextMuted,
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
                        label = stringResource(R.string.action_cancel),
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

/** 48dp dialog action with the default ripple and a visible boundary. */
@Composable
private fun DialogButton(
    label: String,
    onClick: () -> Unit,
    filled: Boolean,
    destructive: Boolean,
    modifier: Modifier = Modifier,
) {
    val background = when {
        filled && destructive -> DeleteRed
        filled -> TextPrimary
        else -> Color.Transparent
    }
    val foreground = when {
        filled && destructive -> Color.White
        filled -> AmoledBlack
        else -> TextPrimary
    }
    val outline = if (filled) null else ControlBorder

    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = background,
        border = outline?.let { BorderStroke(1.dp, it) },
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
            )
        }
    }
}
