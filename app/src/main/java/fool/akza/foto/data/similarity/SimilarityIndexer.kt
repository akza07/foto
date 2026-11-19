package fool.akza.foto.data.similarity

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import fool.akza.foto.AppLog
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.previewStamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fills [SimilarityStore] with a perceptual signature per photo.
 *
 * Same shape as [fool.akza.foto.data.MetadataIndexer] on purpose: one pass at a
 * time behind a mutex, many reader coroutines feeding a single writer over a
 * channel so a commit never blocks a decode, and progress published on a
 * throttled cadence. Only files whose `lastModified:size` stamp changed are
 * re-read, so a launch after the first one costs a stamp comparison per photo.
 *
 * Each photo is decoded exactly once at thumbnail scale, and that single bitmap
 * yields all four algorithm hashes plus the sharpness figure used to rank a
 * duplicate group. Switching algorithms therefore does not touch the files at
 * all — it only re-groups what is already stored.
 */
object SimilarityIndexer {

    /**
     * Longest edge decoded for hashing. 64px is enough for a 32×32 luma grid
     * after scaling, and small enough that a library pass is dominated by I/O
     * rather than by decoding.
     */
    private const val DecodeLongEdgePx = 64

    /**
     * Photos hashed at once. The work per photo is one sampled decode plus a
     * 32×32 DCT, so this tracks the core count and stops short of starving the
     * grid's own image loader.
     */
    private val MaxParallelism = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)

    private const val WriteBatchSize = 64
    private const val ProgressPublishMs = 100L

    data class Progress(val total: Int = 0, val done: Int = 0) {
        val isIndexing: Boolean get() = total > 0 && done < total
        val remaining: Int get() = (total - done).coerceAtLeast(0)
    }

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    /**
     * Bumped after each committed batch and after a full rebuild, so the
     * similarity screen re-groups without polling.
     */
    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation.asStateFlow()

    private val mutex = Mutex()

    /**
     * Indexes every image in [items] whose signature is missing or stale.
     *
     * Queued rather than dropped when a pass is already running: a second caller
     * during a library reload simply finds nothing pending and returns. Passing
     * `complete = false` (a launch snapshot rather than a full scan) skips the
     * prune, because a partial list would otherwise delete the rest of the index.
     */
    suspend fun sync(
        context: Context,
        items: List<MediaItem>,
        complete: Boolean = true,
    ): Int = mutex.withLock {
        withContext(Dispatchers.IO) { index(context, items, complete) }
    }

    /**
     * Asks every observer to re-compare the stored hashes — what changing the
     * algorithm or the sensitivity needs. The signatures are untouched: a new
     * algorithm is another column of the same rows, so this is a re-read and a
     * re-group, never a re-scan of the library.
     */
    fun regroup() {
        _generation.value += 1
    }

    private suspend fun index(
        context: Context,
        items: List<MediaItem>,
        complete: Boolean,
    ): Int {
        // Videos have no meaningful frame to hash (and picking one would mean a
        // second decoder alongside the poster cache), so they are not candidates.
        val images = items.filterNot { it.isVideo }
        if (images.isEmpty()) {
            _progress.value = Progress()
            return 0
        }

        val known = SimilarityStore.stamps(context)
        val pending = images.filter { known[it.uri.toString()] != it.previewStamp() }

        if (pending.isEmpty()) {
            if (shouldPrune(complete, images.size)) {
                SimilarityStore.prune(context, images.map { it.uri.toString() })
            }
            _progress.value = Progress()
            return 0
        }

        _progress.value = Progress(total = pending.size, done = 0)
        val done = AtomicInteger(0)
        val parallelism = MinParallelism.coerceAtMost(pending.size)

        coroutineScope {
            val results = Channel<SimilarityStore.Entry>(capacity = WriteBatchSize * 2)
            val writer = async(Dispatchers.IO) {
                drain(context, results, pending.size, done)
            }
            try {
                val queue = Channel<MediaItem>(capacity = parallelism * 2)
                repeat(parallelism) {
                    launch(Dispatchers.IO) {
                        for (item in queue) {
                            currentCoroutineContext().ensureActive()
                            val signature = readSignature(context, item)
                            if (signature != null) {
                                results.send(
                                    SimilarityStore.Entry(item.uri.toString(), signature),
                                )
                            }
                        }
                    }
                }
                for (item in pending) queue.send(item)
                queue.close()
            } finally {
                results.close()
            }
            writer.await()
        }

        if (shouldPrune(complete, images.size)) {
            SimilarityStore.prune(context, images.map { it.uri.toString() })
        }
        _progress.value = Progress()
        _generation.value += 1
        return done.get()
    }

    /**
     * Commits finished signatures in batches and publishes progress. One writer
     * keeps SQLite single-writer semantics explicit instead of relying on locks.
     */
    private suspend fun drain(
        context: Context,
        results: ReceiveChannel<SimilarityStore.Entry>,
        total: Int,
        done: AtomicInteger,
    ) {
        val batch = ArrayList<SimilarityStore.Entry>(WriteBatchSize)
        var lastPublish = 0L
        for (entry in results) {
            batch += entry
            if (batch.size >= WriteBatchSize) {
                SimilarityStore.upsertAll(context, batch)
                done.addAndGet(batch.size)
                batch.clear()
                lastPublish = publish(total, done.get(), lastPublish)
            }
        }
        if (batch.isNotEmpty()) {
            SimilarityStore.upsertAll(context, batch)
            done.addAndGet(batch.size)
        }
        publish(total, done.get(), 0L)
    }

    private fun publish(total: Int, done: Int, lastPublish: Long): Long {
        val now = System.currentTimeMillis()
        if (lastPublish != 0L && now - lastPublish < ProgressPublishMs) return lastPublish
        _progress.value = Progress(total = total, done = done)
        return now
    }

    /**
     * Decodes [item] at thumbnail scale and derives every hash plus the
     * sharpness measure from that one bitmap.
     *
     * EXIF orientation is deliberately not applied: it costs a third pass over
     * the file, and copies of the same shot carry the same orientation, so
     * skipping it cannot split a group. A *rotated* copy is a different photo
     * for a perceptual hash either way.
     */
    private fun readSignature(context: Context, item: MediaItem): SimilarityStore.Signature? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(item.uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val width = bounds.outWidth
            val height = bounds.outHeight
            if (width <= 0 || height <= 0) return null

            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(width, height, DecodeLongEdgePx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = context.contentResolver.openInputStream(item.uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            } ?: return null

            val gray = try {
                bitmap.toGrayGrid()
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }

            return SimilarityStore.Signature(
                hashPhash = PerceptualHash.hash(SimilarityAlgorithm.PHASH, gray),
                hashDhash = PerceptualHash.hash(SimilarityAlgorithm.DHASH, gray),
                hashAhash = PerceptualHash.hash(SimilarityAlgorithm.AHASH, gray),
                hashWhash = PerceptualHash.hash(SimilarityAlgorithm.WHASH, gray),
                // The *file's* dimensions, not the sampled decode's: quality
                // ranking compares originals, and a 64px decode would make every
                // photo look identical.
                width = width,
                height = height,
                sharpness = PerceptualHash.sharpness(gray),
                bytes = item.sizeBytes,
                stamp = item.previewStamp(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("similarity: couldn't hash ${item.uri}", e)
            return null
        }
    }

    /** Power of two that keeps the longest edge within [target]. */
    private fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= target) {
            longest /= 2
            sample *= 2
        }
        return sample
    }

    /**
     * Pruning is only safe for a *complete* library list: the launch snapshot
     * carries a fraction of the items, and pruning from it would delete the rest
     * of the index and force a full re-read on every launch. An empty list is
     * never proof of an empty library either (filters, expired grants).
     */
    internal fun shouldPrune(complete: Boolean, itemCount: Int): Boolean =
        complete && itemCount > 0

    private const val MinParallelism = 2
}

/**
 * Scales [this] to [PerceptualHash.GRID]² and converts it to Rec. 601 luma.
 *
 * Box-ish filtering via [Bitmap.createScaledBitmap] happens before the luma
 * pass because averaging 12 megapixels down to 32×32 in `Int` arithmetic would
 * be both slower and no more accurate.
 */
private fun Bitmap.toGrayGrid(): IntArray {
    val size = PerceptualHash.GRID
    val scaled = if (width == size && height == size) {
        this
    } else {
        Bitmap.createScaledBitmap(this, size, size, true)
    }
    val pixels = IntArray(size * size)
    scaled.getPixels(pixels, 0, size, 0, 0, size, size)
    if (scaled !== this && !scaled.isRecycled) scaled.recycle()
    return PerceptualHash.grayFromArgb(pixels)
}
