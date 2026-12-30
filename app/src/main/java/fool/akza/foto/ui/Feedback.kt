package fool.akza.foto.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.Surface as SurfaceColor
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.Accent
import fool.akza.foto.ui.theme.SurfaceHi
import fool.akza.foto.ui.theme.TextPrimary
import fool.akza.foto.ui.theme.Well
import fool.akza.foto.ui.theme.isMatteAppearance
import fool.akza.foto.ui.theme.neumoOverlay
import fool.akza.foto.ui.theme.neumoWell
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/** Shadcn-style toast: a small rounded pill at the bottom center that auto-dismisses. */
@Composable
internal fun Toast(message: String, key: Int, onDismiss: () -> Unit) {
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(key) {
        visible = true
        delay(2000)
        onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = 96.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
        ) {
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .then(
                        if (isMatteAppearance) {
                            Modifier.neumoOverlay(RoundedCornerShape(50), SurfaceHi)
                        } else Modifier,
                    )
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(bottom = 8.dp),
                shape = RoundedCornerShape(50),
                color = SurfaceHi,
                border = if (isMatteAppearance) null else BorderStroke(1.dp, Border),
                shadowElevation = if (isMatteAppearance) 0.dp else 10.dp,
            ) {
                Text(
                    text = message,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/**
 * Undo bar shown after items are moved to the system trash. Sits where the toast
 * would and offers a single "Undo" action (restore) before auto-dismissing.
 */
@Composable
internal fun UndoBar(key: Int, onUndo: () -> Unit, onDismiss: () -> Unit) {
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(key) {
        visible = true
        delay(6000)
        onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = 96.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
        ) {
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .then(
                        if (isMatteAppearance) {
                            Modifier.neumoOverlay(RoundedCornerShape(50), SurfaceHi)
                        } else Modifier,
                    )
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(bottom = 8.dp),
                shape = RoundedCornerShape(50),
                color = SurfaceHi,
                border = if (isMatteAppearance) null else BorderStroke(1.dp, Border),
                shadowElevation = if (isMatteAppearance) 0.dp else 10.dp,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.undo_moved_to_trash),
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 20.dp),
                    )
                    Text(
                        text = stringResource(R.string.action_undo),
                        color = Accent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(role = Role.Button, onClick = onUndo)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
    }
}

/** Time constant (seconds) of the bar chasing the real count while it runs. */
private const val ProgressChaseTau = 0.11f
/** Faster catch-up once every item is done, so the bar lands before the card exits. */
private const val ProgressFinishTau = 0.05f
/** Gap small enough to land exactly on the target instead of easing forever. */
internal const val ProgressSnapEpsilon = 0.002f

/**
 * A backwards step at least this large means a new run started rather than the
 * same one correcting itself, so the bar snaps back instead of sweeping down.
 */
private const val ProgressRestartGap = 0.15f

/**
 * One frame of the delete bar's chase toward [target].
 *
 * Always moves toward the target without overshooting, easing exponentially
 * with a fixed time constant so a burst of per-file updates keeps one
 * continuous velocity (a fixed-duration tween per update restarts its easing
 * curve on every file, which is what made the bar look steppy). Snaps once it
 * is within [ProgressSnapEpsilon] so the bar lands exactly on 100%.
 *
 * [chaseTau]/[finishTau] let a caller slow the ease without changing the
 * delete bar: they default to the delete constants.
 */
internal fun chaseProgress(
    current: Float,
    target: Float,
    dtSeconds: Float,
    chaseTau: Float = ProgressChaseTau,
    finishTau: Float = ProgressFinishTau,
): Float {
    if (dtSeconds <= 0f) return current
    val gap = target - current
    if (abs(gap) <= ProgressSnapEpsilon) return target
    val tau = if (target >= 1f) finishTau else chaseTau
    return current + gap * (1f - exp(-dtSeconds / tau))
}

/**
 * One frame of a bar's motion toward [target], including the restart rule: a
 * backwards step large enough to be a new run snaps instead of sweeping down,
 * while small corrections still ease.
 */
internal fun chaseFrame(
    current: Float,
    target: Float,
    dtSeconds: Float,
    chaseTau: Float = ProgressChaseTau,
    finishTau: Float = ProgressFinishTau,
): Float =
    if (target < current - ProgressRestartGap) {
        target.coerceIn(0f, 1f)
    } else {
        chaseProgress(current, target, dtSeconds, chaseTau, finishTau)
    }

/**
 * A frame-driven fraction that chases [target] instead of snapping to it.
 *
 * Every caller feeds the value from a count that updates in bursts (a file
 * lands, then another), so a plain fraction moves the bar in steps. Chasing it
 * keeps one continuous velocity across those bursts.
 *
 * Everything is keyed on [key], so a new run starts from [initialFraction]
 * rather than animating backwards from the previous run's fraction. While
 * [running] is false the loop stops and the value freezes, which is what lets a
 * card animate out still showing its final state.
 */
@Composable
internal fun rememberChasedFraction(
    key: Any?,
    target: Float,
    running: Boolean = true,
    initialFraction: Float = target.coerceIn(0f, 1f),
    chaseTau: Float = ProgressChaseTau,
    finishTau: Float = ProgressFinishTau,
): Float {
    var shown by remember(key) { mutableFloatStateOf(initialFraction.coerceIn(0f, 1f)) }
    val liveTarget by rememberUpdatedState(target.coerceIn(0f, 1f))
    LaunchedEffect(key, running) {
        if (!running) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastNanos != 0L) {
                    val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    shown = chaseFrame(shown, liveTarget, dt, chaseTau, finishTau)
                }
                lastNanos = now
            }
        }
    }
    return shown
}

/** Modal progress card used while a bulk delete copies/trashes items. */
@Composable
internal fun DeleteProgressOverlay(
    visible: Boolean,
    runId: Int,
    done: Int,
    total: Int,
) {
    // Everything is keyed on [runId], so a new delete starts from zero instead of
    // animating backwards from whatever fraction the previous run ended on. The
    // live values keep updating while the run is active and freeze once it ends,
    // so the card's exit still shows the completed count.
    var targetDone by remember(runId) { mutableIntStateOf(done) }
    var targetTotal by remember(runId) { mutableIntStateOf(total) }
    LaunchedEffect(runId, done, total) {
        if (total > 0) {
            targetDone = done
            targetTotal = total
        }
    }
    val target = if (targetTotal <= 0) 0f else {
        (targetDone.toFloat() / targetTotal).coerceIn(0f, 1f)
    }

    // Frame-driven chase instead of a per-item tween, so the bar reads as one
    // continuous sweep no matter how fast or uneven the individual files are.
    val shown = rememberChasedFraction(
        key = runId,
        target = target,
        running = visible,
        initialFraction = 0f,
    )
    val animatedDone = (shown * targetTotal).roundToInt().coerceIn(0, targetTotal)
    val interaction = remember { MutableInteractionSource() }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(140)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B0C0E).copy(alpha = 0.72f))
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = {},
                ),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = scaleIn(
                    initialScale = 0.94f,
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                ) + fadeIn(tween(180)),
                exit = scaleOut(
                    targetScale = 0.96f,
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                ) + fadeOut(tween(140)),
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp)
                        .then(
                            if (isMatteAppearance) {
                                Modifier.neumoOverlay(RoundedCornerShape(24.dp), SurfaceColor)
                            } else Modifier,
                        ),
                    shape = RoundedCornerShape(24.dp),
                    color = SurfaceColor,
                    border = if (isMatteAppearance) null else BorderStroke(1.dp, Border),
                    shadowElevation = if (isMatteAppearance) 0.dp else 12.dp,
                ) {
                    Column(modifier = Modifier.padding(24.dp)) {
                        Text(
                            text = stringResource(R.string.deleting_items),
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(14.dp))
                        ProgressLine(fraction = shown)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(
                                R.string.delete_progress_count,
                                animatedDone,
                                targetTotal,
                            ),
                            color = TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}

/** Height of the progress line inside the modal cards. */
private val CardLineHeight = 4.dp

/**
 * The modal cards' progress line: a rounded track with [fraction] filled in.
 *
 * Hand-rolled so the delete card and the busy card share one 4dp line. The
 * stock Material indicator draws its own stop dot and gap, which reads as a
 * detached blob at this weight.
 */
@Composable
private fun ProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(CardLineHeight)
            .then(
                if (isMatteAppearance) {
                    Modifier.neumoWell(shape)
                } else {
                    Modifier.clip(shape).background(Well)
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(CardLineHeight)
                .clip(shape)
                .background(Accent),
        )
    }
}

/**
 * The same line for work with no count to report: one soft highlight travels
 * across the track. It enters from off the left edge and leaves past the right
 * one, so the loop restart never shows up as a jump.
 */
@Composable
private fun IndeterminateLine(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    val transition = rememberInfiniteTransition(label = "busy-sweep")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_500, easing = LinearEasing)),
        label = "busy-sweep-phase",
    )
    val sweepColor = Accent
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(CardLineHeight)
            .clip(shape)
            .background(Well),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val segment = size.width * 0.42f
            val start = (size.width + segment) * phase - segment
            drawRect(
                color = sweepColor,
                topLeft = Offset(start, 0f),
                size = Size(segment, size.height),
            )
        }
    }
}

/**
 * The busy bar's chase is slower than the delete bar's on purpose. Busy runs
 * are fast file batches (group moves, copies): the real count jumps every few
 * dozen milliseconds, and a short time constant just tracks each discrete jump
 * — the bar visibly "steps". A longer one blends the burst into one continuous
 * sweep that still lands: [BusyFinishTau] settles ~98% of the gap inside the
 * busy window's 320ms settle + fade, and the snap epsilon covers the rest.
 */
private const val BusyChaseTau = 0.45f
private const val BusyFinishTau = 0.12f

/**
 * Centered card shown while a long operation runs.
 *
 * The card itself is the loader: a title over one progress line. When the
 * operation knows how many items it is working through ([total] > 0 — copy,
 * move, group move) the line is determinate and animated by a live "N of M"
 * row, so the wait has a shape and an end. Open-ended work (preparing a share,
 * saving a crop) keeps the same line as a travelling highlight rather than
 * parking a spinner ring in the middle of the card.
 *
 * [runId] only has to change when a new operation starts, so the line begins at
 * the bottom instead of easing back from the previous run's fraction.
 */
@Composable
internal fun BusyOverlay(
    visible: Boolean,
    message: String,
    runId: Int = 0,
    done: () -> Int = { 0 },
    total: Int = 0,
) {
    val interaction = remember { MutableInteractionSource() }
    val determinate = total > 0
    // [done] is a lambda so its caller can hand over a snapshot state read
    // without subscribing the whole screen to a per-file progress stream: the
    // read lands here, in the overlay's own recomposition scope.
    val target = if (determinate) (done().toFloat() / total).coerceIn(0f, 1f) else 0f
    val shown = rememberChasedFraction(
        key = runId,
        target = target,
        running = visible && determinate,
        initialFraction = 0f,
        chaseTau = BusyChaseTau,
        finishTau = BusyFinishTau,
    )
    val shownDone = (shown * total).roundToInt().coerceIn(0, total)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(140)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B0C0E).copy(alpha = 0.65f))
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = {},
                ),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = scaleIn(
                    initialScale = 0.94f,
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                ) + fadeIn(tween(180)),
                exit = scaleOut(
                    targetScale = 0.96f,
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                ) + fadeOut(tween(140)),
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp)
                        .then(
                            if (isMatteAppearance) {
                                Modifier.neumoOverlay(RoundedCornerShape(24.dp), SurfaceColor)
                            } else Modifier,
                        ),
                    shape = RoundedCornerShape(24.dp),
                    color = SurfaceColor,
                    border = if (isMatteAppearance) null else BorderStroke(1.dp, Border),
                    shadowElevation = if (isMatteAppearance) 0.dp else 12.dp,
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = message,
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(14.dp))
                        if (determinate) ProgressLine(fraction = shown) else IndeterminateLine()
                        if (determinate) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(
                                    R.string.delete_progress_count,
                                    shownDone,
                                    total,
                                ),
                                color = TextMuted,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}
