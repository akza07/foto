package fool.akza.foto.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.isAnimatedImage
import fool.akza.foto.data.thumbnails.BlurHashBitmaps
import fool.akza.foto.data.thumbnails.BlurHashStore
import fool.akza.foto.data.thumbnails.ThumbCache
import fool.akza.foto.ui.theme.Surface as SurfaceColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How long a thumbnail takes to cross-fade over its blurhash placeholder. */
private const val ThumbFadeMs = 140

/**
 * Loads a thumbnail via Coil, showing a blurred version of the photo (a
 * [fool.akza.foto.data.thumbnails.BlurHash]) underneath while it loads so tiles
 * are never black gaps.
 *
 * Three layers, cheapest first:
 *  1. The blurhash placeholder — a few hundred bytes of color/layout data that
 *     paints the tile's shape immediately, resolved from memory only.
 *  2. Our persisted thumbnail JPEG ([ThumbCache]), decoded **off the
 *     composition thread**. Decoding it inline used to block the main thread per
 *     tile during a scroll; now the placeholder covers that gap.
 *  3. Coil, for animated images (the persisted JPEG would freeze them) and for
 *     anything not yet persisted.
 *
 * A tile with no placeholder yet (a photo the warm pass hasn't reached) asks
 * [ThumbCache.ensurePlaceholder] for one and shimmers until it lands.
 */
@Composable
internal fun Thumb(
    item: MediaItem,
    modifier: Modifier = Modifier,
) {
    val generation by ThumbCache.generation.collectAsState()
    val placeholderGeneration by BlurHashStore.version.collectAsState()
    val key = remember(item.uri, item.lastModified, item.sizeBytes, item.mimeType) {
        ThumbCache.keyFor(item)
    }
    val animated = item.isAnimatedImage()

    // Memory-only lookup: composition must never touch the placeholder files.
    val placeholder = remember(key, placeholderGeneration, generation) {
        BlurHashStore.get(key)
    }
    LaunchedEffect(key, placeholder) {
        if (placeholder == null) ThumbCache.ensurePlaceholder(item)
    }

    // The persisted JPEG is the real thumbnail for static items. Loading it is
    // I/O plus a decode, so it happens on a background thread; `resolved` tells
    // the composable whether the disk has answered yet (Coil must not start a
    // second decode of the same photo before it has).
    //
    // State is keyed on the item key only, never on `generation`: an eviction
    // elsewhere in the cache must not blank this tile back to its placeholder
    // while the re-read is in flight.
    var saved by remember(key) { mutableStateOf<ImageBitmap?>(null) }
    var resolved by remember(key) { mutableStateOf(animated) }
    // Only the first paint of a tile crossfades. A later re-read (an eviction
    // elsewhere bumps `generation`) replaces the bitmap in place — re-fading then
    // would flash every visible tile on each delete.
    var fadeIn by remember(key) { mutableStateOf(true) }
    LaunchedEffect(key, generation) {
        if (animated) return@LaunchedEffect
        val bitmap = withContext(Dispatchers.IO) { ThumbCache.loadThumb(key) }
        fadeIn = saved == null
        saved = bitmap?.asImageBitmap()
        resolved = true
    }

    // Set once Coil has settled (pixels, or an error that `EmptyPreview` covers),
    // so the placeholder underneath can stop animating.
    var coilReady by remember(key) { mutableStateOf(false) }

    Box(modifier) {
        val persisted = saved
        // The sweep is what reads as "still loading"; once the photo (or Coil's
        // decode) covers the tile, keep only the static blurhash backdrop for the
        // cross-fade. Leaving an infinite animation composed under every loaded
        // tile would keep the whole grid redrawing every frame.
        BlurHashPlaceholder(
            hash = placeholder,
            modifier = Modifier.fillMaxSize(),
            animated = persisted == null && !coilReady,
        )
        when {
            persisted != null -> FadeInThumb(bitmap = persisted, animate = fadeIn)
            resolved -> CoilThumb(
                item = item,
                key = key,
                animated = animated,
                onReady = { coilReady = true },
            )
        }
    }
}

/**
 * The blurred-photo layer. Renders [hash] decoded to a small bitmap stretched
 * over the tile, with a slow low-alpha sweep on top while [animated] so it still
 * reads as "loading" rather than as the photo itself. Falls back to the shimmer
 * when no placeholder is available, so a tile always paints *something*.
 */
@Composable
internal fun BlurHashPlaceholder(
    hash: String?,
    modifier: Modifier = Modifier,
    base: Color = SurfaceColor,
    animated: Boolean = true,
) {
    val bitmap = remember(hash) { hash?.let { BlurHashBitmaps.decode(it)?.asImageBitmap() } }
    if (hash == null || bitmap == null) {
        if (animated) {
            SkeletonShimmer(modifier = modifier, base = base)
        } else {
            Box(modifier = modifier.background(base))
        }
        return
    }
    Box(modifier) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (animated) LoadingSweep(modifier = Modifier.fillMaxSize(), base = base)
    }
}

/** Cross-fades a decoded thumbnail in over the placeholder underneath. */
@Composable
private fun FadeInThumb(bitmap: ImageBitmap, animate: Boolean) {
    val alpha = remember(bitmap, animate) { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(bitmap, animate) {
        if (animate) alpha.animateTo(1f, tween(ThumbFadeMs))
    }
    Image(
        bitmap = bitmap,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha.value },
    )
}

/** The Coil path: animated tiles, and tiles whose thumbnail isn't persisted. */
@Composable
private fun CoilThumb(
    item: MediaItem,
    key: String,
    animated: Boolean,
    onReady: () -> Unit,
) {
    val context = LocalContext.current
    val model = remember(item.uri, key, animated) {
        ThumbCache.buildRequest(
            ctx = context,
            item = item,
            key = key,
            animated = animated,
        )
    }
    val painter = rememberAsyncImagePainter(model = model)
    val state by painter.state.collectAsState()
    // Both outcomes cover the tile, so the placeholder sweep can stop — for the
    // error case `EmptyPreview` is what paints.
    val settled = state is AsyncImagePainter.State.Success ||
        state is AsyncImagePainter.State.Error
    LaunchedEffect(settled, painter) { if (settled) onReady() }
    when (state) {
        is AsyncImagePainter.State.Error -> EmptyPreview(modifier = Modifier.fillMaxSize())
        is AsyncImagePainter.State.Success -> {
            val alpha = remember(painter) { Animatable(0f) }
            LaunchedEffect(painter) { alpha.animateTo(1f, tween(ThumbFadeMs)) }
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { this.alpha = alpha.value },
            )
        }
        // Still loading: the blurhash / shimmer underneath is the placeholder.
        else -> Unit
    }
}

/**
 * A slow highlight sweep drawn over a placeholder. Kept very low alpha: on top
 * of real photo colors it should read as "in flight", not as a white haze.
 */
@Composable
private fun LoadingSweep(modifier: Modifier = Modifier, base: Color = SurfaceColor) {
    val transition = rememberInfiniteTransition(label = "sweep")
    val x by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
        ),
        label = "sweepX",
    )
    val brush = Brush.linearGradient(
        colors = listOf(
            base.copy(alpha = 0f),
            base.copy(alpha = 0.18f),
            base.copy(alpha = 0f),
        ),
        start = Offset(x * 1200f - 300f, 0f),
        end = Offset(x * 1200f, 0f),
    )
    Box(modifier = modifier.background(brush))
}

/**
 * An animated shimmer block used as a loading placeholder. [base] sets the
 * surface it sweeps over, so image tiles ([SurfaceColor]) and empty video
 * posters ([EmptySurface]) share one implementation.
 */
@Composable
internal fun SkeletonShimmer(modifier: Modifier = Modifier, base: Color = SurfaceColor) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
        ),
        label = "shimmerX",
    )

    val shimmerBrush = Brush.linearGradient(
        colors = listOf(
            base.copy(alpha = 0.6f),
            base,
            base.copy(alpha = 0.6f),
        ),
        start = Offset(x * 1000f, 0f),
        end = Offset(x * 1000f + 400f, 0f),
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(shimmerBrush),
    )
}
