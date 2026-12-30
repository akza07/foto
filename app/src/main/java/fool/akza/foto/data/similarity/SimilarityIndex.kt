package fool.akza.foto.data.similarity

import android.content.Context
import android.net.Uri
import fool.akza.foto.AppLog
import fool.akza.foto.data.BackgroundWork
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.MediaRepository
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.data.canonicalDirPath
import fool.akza.foto.data.canonicalPath
import fool.akza.foto.data.sortTimestampMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One similarity card: photos that look like each other, in rank order with the
 * copy worth keeping first.
 */
data class SimilarityGroup(
    /** Members of the cluster, best copy first. */
    val items: List<MediaItem>,
    /** Share of matching hash bits between the best copy and its closest twin. */
    val matchPercent: Int,
) {
    val best: MediaItem get() = items.first()
    val duplicates: List<MediaItem> get() = items.drop(1)

    val size: Int get() = items.size

    /**
     * Identity of this card in the list, stable for as long as its members are.
     * Keyed by the lowest-sorting member URI — deliberately *not* by [best]: the
     * best copy is chosen by quality score (bytes and sharpness), so editing a
     * member can re-rank it and hand an unchanged card a new identity.
     * O(n) over one card's members, which is a handful of photos.
     */
    val stableKey: String
        get() = items.minOfOrNull { it.uri.toString() } ?: ""
}

/** Everything the similarity screen renders in one immutable value. */
data class SimilaritySnapshot(
    /** Cards, largest cluster first. */
    val groups: List<SimilarityGroup>,
    /**
     * Photos with a stored signature that entered the grouping pass. Grouped
     * photos are indexed too (that is what lets new copies match them), so this
     * is the denominator of the whole library, not just the candidates.
     */
    val indexedPhotos: Int,
    /**
     * Set when the grouping pass hit its comparison budget. The UI says so
     * instead of implying the list is complete.
     */
    val truncated: Boolean = false,
) {
    val isEmpty: Boolean get() = groups.isEmpty()

    /** Total duplicate photos that appear in some card. */
    val duplicatePhotos: Int get() = groups.sumOf { it.size }
}

/**
 * Turns the stored signatures into the groups the similarity screen shows.
 *
 * The only Android-facing part of the pipeline: it reads the store, filters out
 * what the user has already dealt with, and maps hashes back to real
 * [MediaItem]s so the UI can draw thumbnails and act on files. Everything that
 * decides *whether two photos match* is in [SimilarityGrouping], which is why
 * that is the part with unit tests.
 */
object SimilarityIndex {

    /**
     * Cache key for a snapshot build. The items list is compared by identity
     * (`===`) plus size: the app has exactly one library list instance, so a
     * different instance (a reload, a filtered list) is a different library and
     * simply evicts the single cache slot. Algorithm, sensitivity, the store
     * version and the indexer generation cover everything else the build reads.
     */
    private class SnapshotKey(
        val items: List<MediaItem>,
        val algorithm: SimilarityAlgorithm,
        val sensitivity: SimilaritySensitivity,
        val storeVersion: Int,
        val generation: Int,
    ) {
        override fun equals(other: Any?): Boolean =
            other is SnapshotKey &&
                other.items === items &&
                other.items.size == items.size &&
                other.algorithm == algorithm &&
                other.sensitivity == sensitivity &&
                other.storeVersion == storeVersion &&
                other.generation == generation

        override fun hashCode(): Int {
            var result = System.identityHashCode(items)
            result = 31 * result + items.size
            result = 31 * result + algorithm.hashCode()
            result = 31 * result + sensitivity.hashCode()
            result = 31 * result + storeVersion
            result = 31 * result + generation
            return result
        }
    }

    /** One cache slot: a completed snapshot, or a build still running. */
    private sealed interface SnapshotCacheEntry {
        data class Done(val snapshot: SimilaritySnapshot) : SnapshotCacheEntry
        data class InFlight(val deferred: Deferred<SimilaritySnapshot>) : SnapshotCacheEntry
    }

    /** Single-slot, single-flight snapshot cache, guarded by [snapshotCacheMutex]. */
    private val snapshotCacheMutex = Mutex()
    private var snapshotCacheKey: SnapshotKey? = null
    private var snapshotCacheEntry: SnapshotCacheEntry? = null

    /**
     * Builds the current snapshot for [items] using the configured [algorithm]
     * and [sensitivity].
     *
     * Photos the user has excluded — not-similar verdicts, cleaned-up bursts,
     * kept copies — are dropped before matching, which is what keeps them from
     * ever resurfacing as candidates.
     *
     * Single-flight and memoized: the Albums smart tile and the similarity
     * screen both call this with the same [items] list after every generation or
     * store-version bump, so a completed result is returned straight from the
     * cache and an in-flight build is awaited rather than restarted. The cache
     * holds one slot keyed by the items identity (plus size), the
     * algorithm/sensitivity and the store version + indexer generation — the
     * version covers signature/exclusion/group/marker writes and the generation
     * covers the indexer's version-less batch upserts, so nothing the build
     * reads can change without evicting the slot.
     *
     * Never throws. It runs inside `LaunchedEffect`s on two screens, where an
     * exception is an app crash rather than a failed request, and everything here
     * is a derived view that can simply be shown empty and re-derived on the next
     * index change.
     */
    suspend fun snapshot(
        context: Context,
        items: List<MediaItem>,
        algorithm: SimilarityAlgorithm,
        sensitivity: SimilaritySensitivity,
    ): SimilaritySnapshot {
        val key = SnapshotKey(
            items = items,
            algorithm = algorithm,
            sensitivity = sensitivity,
            storeVersion = SimilarityStore.version.value,
            generation = SimilarityIndexer.generation.value,
        )
        return coroutineScope {
            // Resolve-or-start under one lock acquisition so two concurrent
            // callers with the same key can never both miss and each start a
            // build: the second finds the first's in-flight deferred.
            val entry = snapshotCacheMutex.withLock {
                val existing = snapshotCacheEntry
                if (snapshotCacheKey == key && existing != null) {
                    existing
                } else {
                    val deferred = async {
                        buildSnapshotSafely(context, items, algorithm, sensitivity)
                    }
                    snapshotCacheKey = key
                    snapshotCacheEntry = SnapshotCacheEntry.InFlight(deferred)
                    SnapshotCacheEntry.InFlight(deferred)
                }
            }
            when (entry) {
                is SnapshotCacheEntry.Done -> entry.snapshot
                is SnapshotCacheEntry.InFlight -> awaitAndCache(key, entry.deferred)
            }
        }
    }

    /**
     * Awaits the shared build and promotes the in-flight slot to a completed
     * one, so the next caller hits the fast path without awaiting anything.
     *
     * Awaits *outside* the cache mutex: holding it for the duration of a build
     * would serialize every caller behind the slowest one.
     */
    private suspend fun awaitAndCache(
        key: SnapshotKey,
        deferred: Deferred<SimilaritySnapshot>,
    ): SimilaritySnapshot {
        val result = try {
            deferred.await()
        } catch (e: CancellationException) {
            // If the shared build itself was cancelled (its owner's effect
            // restarted), drop the dead entry so a later caller rebuilds instead
            // of awaiting a cancelled job. A caller cancelled on its own while
            // the build lives on leaves the entry in place for the owner.
            if (deferred.isCancelled) {
                snapshotCacheMutex.withLock {
                    if (snapshotCacheKey == key) snapshotCacheEntry = null
                }
            }
            throw e
        }
        snapshotCacheMutex.withLock {
            if (snapshotCacheKey == key) {
                snapshotCacheEntry = SnapshotCacheEntry.Done(result)
            }
        }
        return result
    }

    /**
     * The never-throws half of the build: rejection restore and the store reads
     * on Dispatchers.IO, with a CancellationException still surfaced so a
     * `LaunchedEffect` restart can abandon the pass promptly.
     */
    private suspend fun buildSnapshotSafely(
        context: Context,
        items: List<MediaItem>,
        algorithm: SimilarityAlgorithm,
        sensitivity: SimilaritySensitivity,
    ): SimilaritySnapshot = withContext(BackgroundWork.dispatcher) {
        try {
            buildSnapshot(context, items, algorithm, sensitivity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("similarity: building the snapshot failed", e)
            SimilaritySnapshot(emptyList(), 0)
        }
    }

    private suspend fun buildSnapshot(
        context: Context,
        items: List<MediaItem>,
        algorithm: SimilarityAlgorithm,
        sensitivity: SimilaritySensitivity,
    ): SimilaritySnapshot {
        val signatures = SimilarityStore.signatures(context)
        if (signatures.isEmpty()) return SimilaritySnapshot(emptyList(), 0)
        val exclusions = SimilarityStore.exclusions(context)

        val byUri = HashMap<String, MediaItem>(items.size)
        val candidates = ArrayList<SimilarityCandidate>(signatures.size)
        for (item in items) {
            if (item.isVideo) continue
            val key = item.uri.toString()
            val signature = signatures[key] ?: continue
            if (exclusions.contains(key, item.canonicalPath())) continue
            byUri[key] = item
            candidates += SimilarityCandidate(
                uri = key,
                hash = signature.hashFor(algorithm),
                width = signature.width,
                height = signature.height,
                bytes = signature.bytes,
                sharpness = signature.sharpness,
                sortMillis = item.sortTimestampMs(),
            )
        }

        // The pure-CPU grouping pass runs on the shared low-priority pool, not
        // the same-priority core the UI and visible-thumbnail work need. The
        // progress hook turns the otherwise uncancellable bucket loop into a
        // cooperative one, so a LaunchedEffect restart can abandon a stale pass
        // within ~50 ms.
        val (grouped, groups) = withContext(BackgroundWork.dispatcher) {
            val checkContext = currentCoroutineContext()
            val result = SimilarityGrouping.group(candidates, sensitivity.maxDistance) {
                checkContext.ensureActive()
            }
            val mapped = ArrayList<SimilarityGroup>(result.groups.size)
            for (cluster in result.groups) {
                val memberItems = cluster.members.mapNotNull { byUri[it.uri] }
                if (memberItems.size < 2) continue
                mapped += SimilarityGroup(
                    items = memberItems,
                    matchPercent = cluster.matchPercent,
                )
            }
            result to mapped
        }

        return SimilaritySnapshot(
            groups = groups,
            indexedPhotos = candidates.size,
            truncated = grouped.truncated,
        )
    }
}
