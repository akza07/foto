package fool.akza.foto.data.similarity

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import fool.akza.foto.AppLog
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.canonicalDirPath
import fool.akza.foto.data.canonicalPath
import fool.akza.foto.data.previewStamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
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
     * 32×32 DCT, so this tracks roughly half the core count — capped at 4 and
     * never below 2 — and deliberately leaves the other half of the machine to
     * the UI thread and the grid's own thumbnail decoder, which also runs on
     * Dispatchers.IO.
     */
    private val MaxParallelism =
        (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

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
        withContext(Dispatchers.IO) {
            try {
                index(context, items, complete)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A pass is derived, best-effort work. Nothing it does is worth
                // taking the app down for: an unexpected provider error inside a
                // LaunchedEffect would otherwise crash the process on launch.
                AppLog.w("similarity: indexing pass failed", e)
                _progress.value = Progress()
                0
            }
        }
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

        // Workers flush their own batches under a write lock instead of feeding a
        // single writer over a channel. The channel version had a fatal shape: the
        // results channel had to be closed after the readers finished and before
        // the writer was awaited, and closing it in a `finally` while readers were
        // still draining the input queue threw ClosedSendChannelException inside a
        // LaunchedEffect — which crashes the process. There is no channel to close
        // here, so the failure mode cannot exist, and the code is shorter.
        val total = pending.size
        coroutineScope {
            val writeLock = Mutex()
            val queue = Channel<MediaItem>(capacity = parallelism * 2)
            repeat(parallelism) {
                launch(Dispatchers.IO) {
                    val batch = ArrayList<SimilarityStore.Entry>(WriteBatchSize)
                    var lastPublish = 0L
                    for (item in queue) {
                        currentCoroutineContext().ensureActive()
                        val signature = readSignature(context, item)
                        if (signature != null) {
                            batch += SimilarityStore.Entry(item.uri.toString(), signature)
                        }
                        if (batch.size >= WriteBatchSize) {
                            lastPublish = flush(
                                context, batch, writeLock, total, done, lastPublish,
                            )
                        }
                    }
                    flush(context, batch, writeLock, total, done, lastPublish)
                }
            }
            for (item in pending) queue.send(item)
            queue.close()
        }

        if (shouldPrune(complete, images.size)) {
            SimilarityStore.prune(context, images.map { it.uri.toString() })
        }
        // A stamp change is also the signal that a file may have entered or left
        // a group directory, which is the cheap half of the marker-cache refresh
        // (plan §6): re-derive the touched groups' member rows now, leave marker
        // discovery and removals to sync. Only a complete list is filesystem
        // truth — a launch snapshot would make the absent half of the library look
        // like it left its group, and the rows of members it cannot see would be
        // deleted.
        if (complete) {
            try {
                refreshMarkedGroups(context, images, pending)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("similarity: refreshing group members failed", e)
            }
        }
        _progress.value = Progress()
        _generation.value += 1
        return done.get()
    }

    /**
     * One library item bucketed by its owning group directory during a marker
     * refresh, with the member-row fields derived once in the single items pass.
     * [addedAt] is deliberately absent: it still has to be carried over from the
     * existing rows per directory, so it is filled during assembly.
     */
    private data class GroupMemberCandidate(
        /** The item's own canonical directory, for the exact membership predicate. */
        val dir: String,
        val uri: String,
        val path: String,
        val relPath: String,
    )

    /**
     * Re-derives the member rows of every known group directory this pass touched.
     *
     * Conservative by design. Only directories already known to be groups (a
     * marker-cache row with `has_marker = 1`, which is also how a registered
     * group is spelled) are refreshed, and only when a changed file resolves to
     * them — a move always changes the stamp, so a file arriving in a group shows
     * up here without a full walk. The new member list comes from the current
     * library, which is filesystem truth as of this pass, not from SAF.
     *
     * Deliberately not handled here: markers appearing or disappearing, deleted
     * files in untouched groups, and renames out of a group. Those need a
     * directory listing, which is the sync engine's job; guessing from the
     * candidate list would empty a group whose marker simply has not been cached
     * yet.
     */
    private suspend fun refreshMarkedGroups(
        context: Context,
        items: List<MediaItem>,
        changed: List<MediaItem>,
    ) {
        if (changed.isEmpty()) return
        val marked = SimilarityStore.markedDirs(context)
        if (marked.isEmpty()) return
        val registry = SimilarityStore.groups(context).associateBy { it.dirPath }

        // Nearest marker wins, so one changed file can only dirty the directory
        // that owns it — a nested marker's parent is not touched by changes below
        // the child. Memoized per directory: a pass over a whole library repeats
        // the same directory thousands of times.
        val ownerByDir = HashMap<String, String?>(64)
        fun ownerOf(dirPath: String): String? {
            if (ownerByDir.containsKey(dirPath)) return ownerByDir[dirPath]
            // Directory semantics — the changed item's own folder is the first
            // candidate (see MarkerResolver.nearestMarkedDirOf).
            val owner = MarkerResolver.nearestMarkedDirOf(dirPath, marked)
            ownerByDir[dirPath] = owner
            return owner
        }
        val dirty = LinkedHashSet<String>()
        for (item in changed) {
            val dir = item.canonicalDirPath() ?: continue
            ownerOf(dir)?.let(dirty::add)
        }
        if (dirty.isEmpty()) return

        val now = System.currentTimeMillis()
        // Pre-bucket the library once instead of scanning every item for every
        // dirty directory (the old loop was O(dirty × items), which goes
        // quadratic as groups accumulate). Each item's owner is resolved once
        // through the same memoized `ownerOf` as before, and the member-row
        // fields are derived here so the per-directory assembly below only walks
        // that directory's own members. Iterating items once also keeps each
        // bucket in library order, which is the order the old per-item scan
        // appended rows in.
        val byOwner = HashMap<String, MutableList<GroupMemberCandidate>>()
        for (item in items) {
            if (item.isVideo) continue
            val dir = item.canonicalDirPath() ?: continue
            val owner = ownerOf(dir) ?: continue
            val path = item.canonicalPath() ?: continue
            byOwner.getOrPut(owner) { ArrayList() } += GroupMemberCandidate(
                dir = dir,
                uri = item.uri.toString(),
                path = path,
                relPath = item.displayName ?: path.substringAfterLast('/'),
            )
        }

        // Sorted so a pass writes rows in the same order every time.
        for (dirPath in dirty.sorted()) {
            // A marked directory without a registry row (companion app created
            // the marker, sync has not run yet) still gets rows: the marker is the
            // truth, and registering it here is the same adoption sync would do.
            val groupId = registry[dirPath]?.groupId
                ?: SimilarityStore.upsertGroup(context, dirPath, markerWritten = true)
                ?: continue
            // The store's dual-key upsert replaces the whole row, so an existing
            // member's added_at has to be carried over explicitly — otherwise every
            // pass would age the whole group to "just now".
            val existing = SimilarityStore.groupMembers(context, groupId)
            val addedAt = existing.associate { (it.uri to it.path) to it.addedAt }

            val members = ArrayList<SimilarityStore.MemberEntry>()
            val kept = HashSet<Pair<String, String>>()
            for (candidate in byOwner[dirPath].orEmpty()) {
                // Bucketing already guarantees `ownerOf(dir) == dirPath`; the
                // prefix half of the membership predicate is kept verbatim so a
                // weirdly-spelled path is excluded exactly as before.
                if (candidate.dir != dirPath && !candidate.dir.startsWith("$dirPath/")) continue
                val key = candidate.uri to candidate.path
                kept += key
                members += SimilarityStore.MemberEntry(
                    uri = candidate.uri,
                    path = candidate.path,
                    relPath = candidate.relPath,
                    addedAt = addedAt[key] ?: now,
                )
            }
            SimilarityStore.upsertGroupMembers(context, groupId, members)
            // Rows whose (uri, path) is no longer a member are the files that left
            // (moved, renamed, deleted since the last pass).
            val stale = existing.map { it.uri to it.path }.filterNot { it in kept }
            SimilarityStore.deleteGroupMembers(context, stale)
        }
    }

    /**
     * Commits one worker's batch and publishes progress.
     *
     * The write lock is what keeps SQLite work explicit rather than relying on
     * the connection pool to serialise it; it is held for a batch, never for a
     * decode, so the readers keep the CPU.
     */
    private suspend fun flush(
        context: Context,
        batch: MutableList<SimilarityStore.Entry>,
        writeLock: Mutex,
        total: Int,
        done: AtomicInteger,
        lastPublish: Long,
    ): Long {
        if (batch.isEmpty()) return lastPublish
        val entries = ArrayList(batch)
        batch.clear()
        writeLock.withLock { SimilarityStore.upsertAll(context, entries) }
        done.addAndGet(entries.size)
        return publish(total, done.get(), lastPublish)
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
