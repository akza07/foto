package fool.akza.foto.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fool.akza.foto.R
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.attention.AttentionEntry
import fool.akza.foto.data.attention.AttentionLens
import fool.akza.foto.data.attention.AttentionPeriod
import fool.akza.foto.data.attention.AttentionRepository
import fool.akza.foto.data.attention.AttentionTile
import fool.akza.foto.data.attention.rankAttention
import fool.akza.foto.ui.theme.Accent
import fool.akza.foto.ui.theme.AccentDeep
import fool.akza.foto.ui.theme.OnAccent
import fool.akza.foto.ui.theme.AmoledBlack
import fool.akza.foto.ui.theme.NeumoIconWell
import fool.akza.foto.ui.theme.Well
import fool.akza.foto.ui.theme.neumoRaised
import fool.akza.foto.ui.theme.neumoWell
import fool.akza.foto.ui.theme.Border
import fool.akza.foto.ui.theme.Surface as ThemeSurface
import fool.akza.foto.ui.theme.isMatteAppearance
import fool.akza.foto.ui.theme.TextMuted
import fool.akza.foto.ui.theme.TextPrimary

private val CardShape = RoundedCornerShape(20.dp)
private val TileShape = RoundedCornerShape(16.dp)

/** Upper bound on composed leaderboard rows; the summary counts all of them. */
private const val MaxRenderedRows = 60

/**
 * Ranked viewing time ("Insights"): the photos and videos the viewer spent the
 * most time with. Opened from the smart tile on the Albums grid; tapping a row
 * opens the viewer on that ranked list so the user can keep swiping through the
 * "most watched" items.
 */
@Composable
internal fun InsightsScreen(
    onBack: () -> Unit,
    onOpen: (List<MediaItem>, Int) -> Unit,
) {
    val context = LocalContext.current
    val version by AttentionRepository.version.collectAsState()
    var period by remember { mutableStateOf(AttentionPeriod.WEEK) }
    var lens by remember { mutableStateOf(AttentionLens.MOST_WATCHED) }
    var entries by remember { mutableStateOf<List<AttentionEntry>?>(null) }

    LaunchedEffect(period, version) {
        entries = AttentionRepository.entries(context, period)
    }

    BackHandler { onBack() }

    val ranked = remember(entries, lens) { entries?.let { rankAttention(it, lens) } }
    // Render a bounded leaderboard; the summary still counts every item.
    val visible = remember(ranked) { ranked?.take(MaxRenderedRows) }
    val maxTotal = remember(visible) {
        visible?.maxOfOrNull { it.totalMs }?.coerceAtLeast(1L) ?: 1L
    }

    FrostedHeaderScaffold(
        background = AmoledBlack,
        header = { SettingsHeader(title = stringResource(R.string.insights_title), onBack = onBack) },
    ) { listModifier ->
        LazyColumn(
            modifier = listModifier.navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = frostedContentTopPadding(20.dp),
                end = 16.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SummaryCard(entries) }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AttentionPeriod.entries.forEach { option ->
                        ChoiceChip(
                            text = periodLabel(option),
                            selected = option == period,
                            onClick = { period = option },
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AttentionLens.entries.forEach { option ->
                        ChoiceChip(
                            text = lensLabel(option),
                            selected = option == lens,
                            onClick = { lens = option },
                        )
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.insights_legend),
                    color = TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp),
                )
            }

            when {
                visible == null -> item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = TextPrimary,
                            trackColor = Border,
                        )
                    }
                }
                visible.isEmpty() -> item { EmptyInsights() }
                else -> item {
                    SettingsGroup {
                        visible.forEachIndexed { index, entry ->
                            if (index > 0) SettingsDivider()
                            InsightRow(
                                rank = index + 1,
                                entry = entry,
                                maxTotalMs = maxTotal,
                                onClick = { onOpen(visible.map { it.item }, index) },
                            )
                        }
                    }
                }
            }

            item { PrivacyNote() }
        }
    }
}

/**
 * Square smart tile shown as the first item of the Albums grid. Uses the
 * most-watched item as a dimmed backdrop with a chart glyph, and names the tile
 * "Insights"; the caption counts the items with recorded viewing time.
 */
@Composable
internal fun InsightsTile(
    tile: AttentionTile,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.insights_title)
    val caption = pluralStringResource(R.plurals.item_count, tile.items, tile.items)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .neumoRaised(TileShape, elevation = 4.dp)
            .clip(TileShape)
            .semantics { contentDescription = "$label, $caption" }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
    ) {
        // Heavily blurred backdrop: a hint of what you watch, never a readable
        // preview. Revision 2's matte tile is a clean raised surface with just
        // the icon well and label (no photo backdrop); AMOLED keeps the hint.
        // RenderEffect blur needs API 31+; older devices keep the plain surface.
        val preview = tile.preview
        if (!isMatteAppearance && preview != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Thumb(
                item = preview,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(radius = 28.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                    .graphicsLayer {
                        scaleX = 1.2f
                        scaleY = 1.2f
                    },
            )
            // Flat matte dim keeps the centered glyph and label readable — no gloss.
            Box(modifier = Modifier.matchParentSize().background(AmoledBlack.copy(alpha = 0.35f)))
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            NeumoIconWell(
                icon = Icons.Outlined.BarChart,
                size = 46.dp,
                iconSize = 21.dp,
                tint = Accent,
            )
            Text(
                text = label,
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = caption,
                color = TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SummaryCard(entries: List<AttentionEntry>?) {
    val totalMs = entries?.sumOf { it.totalMs } ?: 0L
    val watches = entries?.sumOf { it.watches } ?: 0
    val items = entries?.size ?: 0
    val matte = isMatteAppearance
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (matte) Modifier.neumoRaised(CardShape, elevation = 4.dp, color = ThemeSurface)
                else Modifier,
            ),
        shape = CardShape,
        color = ThemeSurface,
        border = if (matte) null else BorderStroke(1.dp, Border),
        shadowElevation = if (matte) 0.dp else 4.dp,
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = stringResource(R.string.insights_summary_label),
                color = TextMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = formatWatchTime(totalMs),
                color = TextPrimary,
                fontSize = 30.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(
                    R.string.insights_summary_meta,
                    pluralStringResource(R.plurals.item_count, items, items),
                    pluralStringResource(R.plurals.insights_watch_count, watches, watches),
                ),
                color = TextMuted,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun InsightRow(
    rank: Int,
    entry: AttentionEntry,
    maxTotalMs: Long,
    onClick: () -> Unit,
) {
    val item = entry.item
    val fraction = (entry.totalMs.toFloat() / maxTotalMs).coerceIn(0.02f, 1f)
    val matte = isMatteAppearance
    val thumbShape = RoundedCornerShape(if (matte) 14.dp else 10.dp)
    val thumbSize = if (matte) 48.dp else 52.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = if (matte) 14.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = rank.toString(),
            color = TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(if (matte) 16.dp else 22.dp),
        )
        if (matte) Spacer(Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .size(thumbSize)
                .then(
                    if (matte) {
                        Modifier.neumoWell(thumbShape).clip(thumbShape)
                    } else {
                        Modifier.clip(thumbShape).background(AmoledBlack)
                    },
                ),
        ) {
            if (matte) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp)
                        .clip(RoundedCornerShape(10.dp)),
                ) {
                    Thumb(item = item, modifier = Modifier.fillMaxSize())
                }
            } else {
                Thumb(item = item, modifier = Modifier.fillMaxSize())
            }
            if (item.isVideo) {
                VideoBadge(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.displayName
                    ?: stringResource(if (item.isVideo) R.string.video_badge else R.string.media_photo),
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(5.dp))
            val barShape = RoundedCornerShape(50)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (matte) 6.dp else 3.dp)
                    .then(
                        if (matte) Modifier.neumoWell(barShape)
                        else Modifier.clip(barShape).background(Border),
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .clip(barShape)
                        .background(if (matte) Accent else TextPrimary.copy(alpha = 0.75f)),
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(
                text = stringResource(
                    R.string.insights_row_meta,
                    formatWatchTime(entry.totalMs),
                    pluralStringResource(
                        R.plurals.insights_watch_count,
                        entry.watches,
                        entry.watches,
                    ),
                ),
                color = TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EmptyInsights() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Outlined.BarChart,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.insights_empty_title),
            color = TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.insights_empty_body),
            color = TextMuted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PrivacyNote() {
    Text(
        text = stringResource(R.string.insights_privacy_note),
        color = TextMuted,
        fontSize = 12.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, start = 8.dp, end = 8.dp),
    )
}

@Composable
private fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val matte = isMatteAppearance
    val bg = if (selected) Accent else ThemeSurface
    Box(
        modifier = Modifier
            .height(34.dp)
            .then(
                if (matte) {
                    Modifier.neumoRaised(CircleShape, elevation = 4.dp, color = bg)
                } else {
                    Modifier
                        .clip(CircleShape)
                        .background(bg)
                        .border(
                            width = 1.dp,
                            color = if (selected) AccentDeep else Border,
                            shape = CircleShape,
                        )
                },
            )
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) OnAccent else TextMuted,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun periodLabel(period: AttentionPeriod): String = stringResource(
    when (period) {
        AttentionPeriod.WEEK -> R.string.insights_period_week
        AttentionPeriod.MONTH -> R.string.insights_period_month
        AttentionPeriod.ALL -> R.string.insights_period_all
    },
)

@Composable
private fun lensLabel(lens: AttentionLens): String = stringResource(
    when (lens) {
        AttentionLens.MOST_WATCHED -> R.string.insights_lens_watched
        AttentionLens.LONGEST_LOOK -> R.string.insights_lens_longest
        AttentionLens.REVISITED -> R.string.insights_lens_revisited
    },
)
