package fool.akza.foto.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.data.MetadataIndexer
import fool.akza.foto.data.similarity.SimilarityIndexer
import fool.akza.foto.data.thumbnails.ThumbCache
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary
import kotlinx.coroutines.delay

private val LineShape = RoundedCornerShape(50)

/** Height of the thin progress line under each loader row. */
private val ProgressLineHeight = 3.dp

/** Vertical breathing room inside a loader row. */
private val RowVerticalPadding = 7.dp

/** Horizontal inset, matching the app bar's own content inset. */
private val RowHorizontalPadding = 20.dp

/** Gap between two passes reported at the same time. */
private val StackGap = 4.dp

/** Duration of the slide/fade in when a pass starts. */
private const val AppearDurationMs = 260

/** Duration of the fade out when the row leaves. */
private const val DisappearDurationMs = 140

/** How long a finished pass stays up as a check before it fades away. */
private const val CompletedHoldMs = 1_600L

/** Grace before "finished" is shown, so a hand-off between passes is not one. */
private const val CompletedGraceMs = 300L

/**
 * Background work, reported from inside the app bar: one slim loader row per
 * pass — preview caching, metadata indexing (which feeds search) and similarity
 * fingerprinting.
 *
 * The passes can run for a while. Floating pills over the grid turned into noise
 * and blocked the content, so the report lives in the bar now: each running pass
 * adds a slim row beneath the bar's main line — glyph, label, live count and a
 * thin progress line — inside the bar's frosted backdrop, so the grid keeps
 * scrolling underneath instead of being covered.
 *
 * Each row owns its own lifecycle: it appears when its pass starts, holds a
 * check briefly when the pass finishes (so "done" and "gave up halfway" never
 * look the same) and leaves on its own timer, so the strip shrinks pass by pass
 * rather than everything rearranging at once.
 *
 * The order follows the work: previews gate what the grid can draw, indexing
 * joins underneath them, and fingerprinting — which reads pixels rather than
 * headers, so it is the heaviest — runs last.
 */
@Composable
fun BackgroundWorkIndicator(modifier: Modifier = Modifier) {
    val thumbs by ThumbCache.progress.collectAsState()
    val metadata by MetadataIndexer.progress.collectAsState()
    val similarity by SimilarityIndexer.progress.collectAsState()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(StackGap),
    ) {
        PassRow(
            label = R.string.caching_previews,
            done = thumbs.done,
            total = thumbs.total,
            active = thumbs.isIndexing,
        )
        PassRow(
            label = R.string.indexing_metadata,
            done = metadata.done,
            total = metadata.total,
            active = metadata.isIndexing,
        )
        PassRow(
            label = R.string.fingerprinting_photos,
            done = similarity.done,
            total = similarity.total,
            active = similarity.isIndexing,
        )
    }
}

/**
 * One pass: a label row with a live count and a thin progress line, which
 * appears when the pass starts, holds a check when the pass finishes, and takes
 * itself out of the strip after that.
 */
@Composable
private fun PassRow(
    label: Int,
    done: Int,
    total: Int,
    active: Boolean,
) {
    // A pass that ends gets a short check instead of vanishing: "done" and
    // "gave up halfway" must not look the same.
    var finished by remember { mutableStateOf(false) }
    var everRan by remember { mutableStateOf(false) }

    LaunchedEffect(active) {
        if (active) {
            everRan = true
            finished = false
        } else if (everRan) {
            // Starting a pass cancels this, so the grace period only elapses when
            // nothing took over.
            delay(CompletedGraceMs)
            finished = true
            delay(CompletedHoldMs)
            finished = false
        }
    }

    val visible = active || finished
    val labelRes = stringResource(label)
    // One announcement per row: the label, the count and (while running) the
    // implicit progress merge into a single readout instead of three.
    val description = if (finished) {
        stringResource(R.string.work_pass_complete, labelRes)
    } else {
        stringResource(R.string.work_pass_description, labelRes, done, total)
    }

    // The strip owns the vertical space: a row that is not running shrinks to
    // nothing, so the rows below it move up instead of leaving a hole.
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(AppearDurationMs)) +
            expandVertically(tween(AppearDurationMs), expandFrom = Alignment.Top),
        exit = fadeOut(tween(DisappearDurationMs)) +
            shrinkVertically(tween(DisappearDurationMs), shrinkTowards = Alignment.Top),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics { contentDescription = description },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RowHorizontalPadding, vertical = RowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    finished -> CheckGlyph()
                    done < total -> ProgressGlyph()
                    // Still running with nothing left to count: wrapping up.
                    else -> SyncGlyph()
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = labelRes,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.caching_progress_count, done, total),
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            if (total > 0) {
                ProgressLine(fraction = done.toFloat() / total)
            }
        }
    }
}

/**
 * The thin determinate line under a row. A hand-rolled bar rather than the
 * Material indicator: the stock one draws its own stop dot and gap, which does
 * not fit a 3dp line, and the passes here are always countable.
 */
@Composable
private fun ProgressLine(fraction: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = RowHorizontalPadding)
            .height(ProgressLineHeight)
            .clip(LineShape)
            .background(Border),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(ProgressLineHeight)
                .clip(LineShape)
                .background(TextMuted),
        )
    }
}

@Composable
private fun CheckGlyph() {
    Icon(
        imageVector = Icons.Rounded.Check,
        contentDescription = null,
        tint = TextPrimary,
        modifier = Modifier.size(15.dp),
    )
}

@Composable
private fun ProgressGlyph() {
    CircularProgressIndicator(
        modifier = Modifier.size(15.dp),
        strokeWidth = 2.dp,
        strokeCap = StrokeCap.Round,
        color = TextPrimary,
        trackColor = Border,
    )
}

@Composable
private fun SyncGlyph() {
    Icon(
        imageVector = Icons.Outlined.Sync,
        contentDescription = null,
        tint = TextPrimary,
        modifier = Modifier.size(15.dp),
    )
}
