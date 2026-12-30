package fool.akza.foto.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.data.MetadataIndexer
import fool.akza.foto.data.similarity.SimilarityIndexer
import fool.akza.foto.data.thumbnails.ThumbCache
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.Accent
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.Well
import fool.akza.foto.ui.theme.isMatteAppearance
import kotlinx.coroutines.delay

private val LineShape = RoundedCornerShape(50)

/** Height of the thin progress line under the status row. */
private val ProgressLineHeight = 2.dp

/** Vertical breathing room inside the status row. */
private val RowVerticalPadding = 4.dp

/** Horizontal inset, matching the app bar's own content inset. */
private val RowHorizontalPadding = 20.dp

/** Duration of the fade in when work starts. */
private const val AppearDurationMs = 260

/**
 * Duration of the fade out when the line leaves. Deliberately eased and a
 * touch slower than a plain flick: the grids' top padding tracks the strip
 * frame by frame, so this is also how long the content takes to settle back.
 */
private const val DisappearDurationMs = 220

/** How long the finished check stays up before the line fades away. */
private const val CompletedHoldMs = 1_400L

/** Grace before "finished" is shown, so a hand-off between passes is not one. */
private const val CompletedGraceMs = 300L

/** One background pass as the status line reports it. */
private data class WorkPass(
    val label: Int,
    val done: Int,
    val total: Int,
    val active: Boolean,
)

/**
 * Background work, reported as a single slim status line inside the app bar:
 * preview caching, metadata indexing (which feeds search) and similarity
 * fingerprinting, multiplexed.
 *
 * The passes can run for a while, and the bar's job is to say "the library is
 * still filling in" without getting in the way. So instead of one row per pass
 * — which grew the bar by three rows and buried the top of the grid — the line
 * shows the pass that is currently doing the gating work (previews first, then
 * indexing, fingerprinting last) with its live count, marks any further running
 * passes with a muted "+N more", and carries a 2dp progress line at its bottom
 * edge. When everything goes quiet it holds a brief check, so "done" and "gave
 * up halfway" never look alike, then fades. All text and glyphs sit in the
 * muted colour: present, legible, but quieter than anything the bar itself
 * shows.
 *
 * The line never covers content: [onHeightChanged] reports the strip's live
 * height — including every frame of its own expand/collapse — so the host can
 * shift the grid's top padding down in lockstep and the content moves aside
 * instead of being overlapped.
 */
@Composable
fun BackgroundWorkIndicator(
    modifier: Modifier = Modifier,
    onHeightChanged: (Dp) -> Unit = {},
) {
    val thumbs by ThumbCache.progress.collectAsState()
    val metadata by MetadataIndexer.progress.collectAsState()
    val similarity by SimilarityIndexer.progress.collectAsState()

    val passes = listOf(
        WorkPass(R.string.caching_previews, thumbs.done, thumbs.total, thumbs.isIndexing),
        WorkPass(R.string.indexing_metadata, metadata.done, metadata.total, metadata.isIndexing),
        WorkPass(R.string.fingerprinting_photos, similarity.done, similarity.total, similarity.isIndexing),
    )
    val primary = passes.firstOrNull { it.active }
    val extra = passes.count { it.active } - 1

    // The pass the line should keep reporting once everything goes quiet, so
    // the finishing check names what finished rather than appearing in a void.
    // Keyed on the stable pass label, never on its done/total counts: keying on
    // the whole pass restarted this effect on every progress tick and cancelled
    // the completion grace/hold timers repeatedly.
    var lastPrimary by remember { mutableStateOf<WorkPass?>(null) }
    var finished by remember { mutableStateOf(false) }
    val primaryLabel = primary?.label
    LaunchedEffect(primaryLabel) {
        if (primaryLabel != null) {
            lastPrimary = primary
            finished = false
        } else if (lastPrimary != null) {
            // A pass starting cancels this, so the grace only elapses when no
            // new pass takes over the line.
            delay(CompletedGraceMs)
            finished = true
            delay(CompletedHoldMs)
            finished = false
            lastPrimary = null
        }
    }
    val shown = primary ?: lastPrimary

    // Reports the strip's live, animating height: the expand/collapse runs
    // through this every frame, so a host that maps the value onto content
    // padding moves its grid in lockstep with the strip instead of a step.
    val density = LocalDensity.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                onHeightChanged(with(density) { size.height.toDp() })
            },
    ) {
        AnimatedVisibility(
            visible = shown != null,
            enter = fadeIn(tween(AppearDurationMs)) +
                expandVertically(tween(AppearDurationMs), expandFrom = Alignment.Top),
            exit = fadeOut(tween(DisappearDurationMs, easing = FastOutSlowInEasing)) +
                shrinkVertically(
                    tween(DisappearDurationMs, easing = FastOutSlowInEasing),
                    shrinkTowards = Alignment.Top,
                ),
        ) {
            if (shown != null) {
                StatusLine(
                    pass = shown,
                    extra = if (shown.active) extra else 0,
                    finished = finished,
                )
            }
        }
    }
}

/** The single status row: glyph, label, count, "+N more", and the thin progress line. */
@Composable
private fun StatusLine(pass: WorkPass, extra: Int, finished: Boolean) {
    val labelRes = pass.label
    val description = if (finished) {
        stringResource(R.string.work_pass_complete, stringResource(labelRes))
    } else {
        stringResource(R.string.work_pass_description, stringResource(labelRes), pass.done, pass.total)
    }
    val horizontalPadding = if (isMatteAppearance) 16.dp else RowHorizontalPadding
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = description },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding, vertical = RowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Cross-fades only when the reported pass changes; the count is
            // outside so it keeps updating without re-running the transition.
            AnimatedContent(
                targetState = labelRes,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                label = "work-pass-swap",
            ) { label ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (finished) {
                        CheckGlyph()
                    } else if (pass.done < pass.total) {
                        ProgressGlyph()
                    } else {
                        // Still running with nothing left to count: wrapping up.
                        SyncGlyph()
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(label),
                        color = TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            // The finishing hand-off cross-fades — count and "+N more" dissolve
            // while the check takes the count's place — so "done" arrives as a
            // settle rather than a flick. The count sits beside the label (matte
            // revision 2 header spec) rather than at the far edge.
            AnimatedContent(
                targetState = finished,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                label = "work-finished-swap",
            ) { isFinished ->
                if (isFinished) {
                    CheckGlyph()
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.caching_progress_count, pass.done, pass.total),
                            color = TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                        if (extra > 0) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.work_strip_extra, extra),
                                color = TextMuted.copy(alpha = TextMuted.alpha * 0.75f),
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
        }
        AnimatedVisibility(
            visible = !finished && pass.total > 0,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
        ) {
            ProgressLine(fraction = pass.done.toFloat() / pass.total, passLabel = pass.label)
        }
    }
}

/**
 * The thin determinate line under the row. Hand-rolled: the stock Material
 * indicator draws its own stop dot and gap, which does not fit a 2dp line, and
 * the passes here are always countable.
 *
 * The fraction chases the reported count rather than following it directly: the
 * indexers report in bursts (a batch of rows lands, then the next), and a bar
 * that jumps to each report reads as stutter rather than progress. The chase is
 * keyed on the pass, so switching from caching to indexing starts at that
 * pass's own fraction instead of sweeping back from the previous one.
 */
@Composable
private fun ProgressLine(fraction: Float, passLabel: Int) {
    val shown = rememberChasedFraction(key = passLabel, target = fraction)
    val horizontalPadding = if (isMatteAppearance) 16.dp else RowHorizontalPadding
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .height(ProgressLineHeight)
            .clip(LineShape)
            .background(Well),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(shown.coerceIn(0f, 1f))
                .height(ProgressLineHeight)
                .clip(LineShape)
                .background(Accent),
        )
    }
}

@Composable
private fun CheckGlyph() {
    Icon(
        imageVector = Icons.Rounded.Check,
        contentDescription = null,
        tint = TextMuted,
        modifier = Modifier.size(12.dp),
    )
}

@Composable
private fun ProgressGlyph() {
    CircularProgressIndicator(
        modifier = Modifier.size(12.dp),
        strokeWidth = 1.5.dp,
        strokeCap = StrokeCap.Round,
        color = TextMuted,
        trackColor = Border,
    )
}

@Composable
private fun SyncGlyph() {
    Icon(
        imageVector = Icons.Outlined.Sync,
        contentDescription = null,
        tint = TextMuted,
        modifier = Modifier.size(12.dp),
    )
}
