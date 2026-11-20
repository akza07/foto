package fool.akza.foto.data.similarity

import android.content.Context
import android.net.Uri
import fool.akza.foto.AppLog
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.MediaRepository
import fool.akza.foto.data.SettingsRepository
import fool.akza.foto.data.canonicalDirPath
import fool.akza.foto.data.canonicalPath
import fool.akza.foto.data.sortTimestampMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The existing members of one similarity group inside a cluster, identified by
 * the group directory itself.
 */
data class GroupedSection(
    /**
     * Registry id of the group directory, or null when the directory is only
     * known through the marker cache (a sync pass has not registered it yet).
     */
    val groupId: Long?,
    /** Canonical directory path of the group folder. */
    val dirPath: String,
    /** Last path component — the display label, e.g. "Group-3". */
    val dirName: String,
    /** Members in cluster rank order, best first. */
    val items: List<MediaItem>,
)

/**
 * One similarity card: photos that look like each other, in rank order with the
 * copy worth keeping first.
 *
 * The card's shape is decided by three rules (plan §3):
 *
 * - [items].size >= 2 and no [groupedSections] → a normal cleanup card. The user
 *   can group, keep the best, or say the photos are not similar.
 * - [items].size >= 1 with [groupedSections] → a merge proposal: the new photos
 *   would join the group(s) below the seam. "Keep best" is deliberately not
 *   offered — trashing curated group members contradicts what the group means.
 * - [items] empty and [groupedSections] present → not a card at all. Grouped
 *   photos are never cleanup candidates, so the snapshot builder drops these
 *   clusters instead of exposing them (rule 2).
 */
data class SimilarityGroup(
    /** New photos only — the members in directories with no marked ancestor. */
    val items: List<MediaItem>,
    /** Share of matching hash bits between the best copy and its closest twin. */
    val matchPercent: Int,
    /** Existing groups this cluster's members belong to; empty for cleanup cards. */
    val groupedSections: List<GroupedSection> = emptyList(),
) {
    val best: MediaItem get() = items.first()
    val duplicates: List<MediaItem> get() = items.drop(1)

    /** New photos in the card — the existing group's members are in the sections. */
    val size: Int get() = items.size

    /**
     * Identity of this card in the list, stable for as long as the card's
     * contents are.
     *
     * A merge proposal is the folder it would grow, which outlives every photo
     * in it. A cleanup card has no such folder, so it is keyed by its
     * lowest-sorting member URI — deliberately *not* by [best]: the best copy is
     * chosen by quality score, which is a function of bytes and sharpness, so
     * editing any member can re-rank it and hand the card a new identity. The
     * list would then treat an unchanged card as a brand-new one and animate it
     * in as if it had just appeared.
     *
     * O(n) over one card's members, which is a handful of photos.
     */
    val stableKey: String
        get() = groupedSections.firstOrNull()?.dirPath
            ?: items.minOfOrNull { it.uri.toString() }
            ?: ""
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

    /**
     * Total new photos that appear in some card.
     *
     * Counts [SimilarityGroup.items] only: a merge proposal's existing members
     * are already filed in their group and are not part of the cleanup total, so
     * the summary keeps reporting what the user can still act on.
     */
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

    /** Trees whose ledgers were replayed, or null before the first attempt. */
    @Volatile private var restoredTrees: Set<String>? = null
    private val restoreMutex = Mutex()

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
     * Photos the user has excluded — renamed groups, cleaned-up bursts, kept
     * copies — are dropped before grouping, which is what keeps them from ever
     * resurfacing as candidates. Photos under a marked group directory are *not*
     * dropped: they stay in the index and in the pass, and are then split into
     * per-group sections so a new copy can be offered as a merge (rule 3).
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
    ): SimilaritySnapshot = withContext(Dispatchers.IO) {
        try {
            // Before anything is presented: a reinstall must not resurrect
            // clusters the user already rejected. Cheap after the first call per
            // process and per grant set.
            restoreRejections(context, items)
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
        // Both are cache reads. The candidate hot path must never stat a SAF
        // directory; the indexer and the sync pass are what refresh these rows.
        val markedDirs = SimilarityStore.markedDirs(context)
        val groupIds = SimilarityStore.groups(context).associate { it.dirPath to it.groupId }

        // Nearest-ancestor resolution is per directory, not per file, and a
        // library has orders of magnitude fewer directories than photos.
        val ownerByDir = HashMap<String, String?>(64)
        fun ownerOf(dirPath: String): String? {
            if (ownerByDir.containsKey(dirPath)) return ownerByDir[dirPath]
            // Directory semantics: the item's own directory is the first
            // candidate, so a member of a marked dir resolves to that dir —
            // a file-path resolver here would skip the last component and
            // miss the item's own folder entirely.
            val owner = MarkerResolver.nearestMarkedDirOf(dirPath, markedDirs)
            ownerByDir[dirPath] = owner
            return owner
        }

        val byUri = HashMap<String, MediaItem>(items.size)
        val ownerByUri = HashMap<String, String?>(items.size)
        val candidates = ArrayList<SimilarityCandidate>(signatures.size)
        for (item in items) {
            if (item.isVideo) continue
            val key = item.uri.toString()
            val signature = signatures[key] ?: continue
            val dirPath = item.canonicalDirPath()
            val owner = if (dirPath.isNullOrBlank()) null else ownerOf(dirPath)
            // A member of a marked group is displayed as part of that group,
            // never as a cleanup candidate, so a verdict row from before it was
            // grouped must not hide it — the marker is the newer truth. Ungrouped
            // photos still honour every verdict, which is what keeps a cleaned-up
            // burst from resurfacing.
            if (owner == null && exclusions.contains(key, item.canonicalPath())) continue
            byUri[key] = item
            ownerByUri[key] = owner
            candidates += SimilarityCandidate(
                uri = key,
                hash = signature.hashFor(algorithm),
                width = signature.width,
                height = signature.height,
                bytes = signature.bytes,
                sharpness = signature.sharpness,
                // The card list's ordering anchor: capture time, exactly as the
                // gallery sorts it, so cards are ordered by something that never
                // changes while the user works through them. See
                // [SimilarityCandidate.sortMillis] for why size and quality were
                // the wrong anchors.
                sortMillis = item.sortTimestampMs(),
            )
        }

        // The pure-CPU grouping pass, and the cluster-splitting/mapping loop
        // that turns its components into cards, run on Dispatchers.Default — not
        // the IO pool the grid's thumbnail decoder shares. The store reads above
        // already hopped onto IO inside the store itself; this withContext only
        // brackets the CPU work. The progress hook turns the otherwise
        // uncancellable bucket loop into a cooperative one, so a LaunchedEffect
        // restart can abandon a stale pass within ~50 ms.
        val (grouped, groups) = withContext(Dispatchers.Default) {
            // Capture the (Default-dispatched) context here in suspend scope; the
            // hook below is a plain lambda, so it can only call the non-suspend
            // [ensureActive] on a context captured up front.
            val checkContext = currentCoroutineContext()
            val result = SimilarityGrouping.group(candidates, sensitivity.maxDistance) {
                checkContext.ensureActive()
            }
            val mapped = ArrayList<SimilarityGroup>(result.groups.size)
            for (cluster in result.groups) {
                val split = SimilarityGrouping.splitCluster(cluster.members) { ownerByUri[it.uri] }
                val newItems = split.newMembers.mapNotNull { byUri[it.uri] }
                val sections = split.sections.mapNotNull { section ->
                    val sectionItems = section.members.mapNotNull { byUri[it.uri] }
                    if (sectionItems.isEmpty()) {
                        null
                    } else {
                        GroupedSection(
                            groupId = groupIds[section.dirPath],
                            dirPath = section.dirPath,
                            dirName = section.dirPath.substringAfterLast('/'),
                            items = sectionItems,
                        )
                    }
                }
                // A signature can outlive its MediaItem by one reload; a cluster
                // that lost members to that race is still valid while two remain.
                if (newItems.size + sections.sumOf { it.items.size } < 2) continue
                // Rule 2: a cluster with no new photos is entirely existing group
                // members — not a cleanup candidate, so it is not a card at all.
                if (newItems.isEmpty()) continue
                mapped += SimilarityGroup(
                    items = newItems,
                    matchPercent = cluster.matchPercent,
                    groupedSections = sections,
                )
            }
            result to mapped
        }

        // Cluster order is already deterministic (largest first, then best-copy
        // quality), and dropping a cluster never reorders the rest.
        return SimilaritySnapshot(
            groups = groups,
            indexedPhotos = candidates.size,
            truncated = grouped.truncated,
        )
    }

    // -----------------------------------------------------------------------
    // Rejection restore

    /**
     * Replays the verdict ledgers of every granted tree into the exclusion cache.
     *
     * The one mandatory read path for `.foto_rejections.jsonc` (plan §4.2): the
     * database dies with app data, the ledger travels with the photos, so the
     * first similarity pass after a reinstall — and the first one after a new
     * tree grant — must seed the cache before the snapshot is shown. Runs once
     * per process and per grant set; an in-memory guard is enough because the
     * ledger only changes when a verdict is written, and those writes also write
     * the database row.
     */
    private suspend fun restoreRejections(context: Context, items: List<MediaItem>) {
        if (items.isEmpty()) return
        val trees = runCatching {
            SettingsRepository.init(context)
            (SettingsRepository.groupTreeUris() + SettingsRepository.settings.value.selectedTreeUris)
                .filter { it.isNotBlank() }
                .toSet()
        }.onFailure { AppLog.w("similarity: reading granted trees failed", it) }
            .getOrDefault(emptySet())
        if (trees.isEmpty() || trees == restoredTrees) return

        restoreMutex.withLock {
            // Another caller may have finished the replay while this one waited.
            if (trees == restoredTrees) return@withLock
            runCatching { replayLedgers(context, items, trees) }
                .onFailure { AppLog.w("similarity: restoring rejections failed", it) }
            // Marked as attempted even on failure: a broken provider must not
            // turn every snapshot build into another slow SAF walk.
            restoredTrees = trees
        }
    }

    /**
     * Matches every ledger entry to a current library item and records the
     * verdict as an exclusion row.
     *
     * Path is the primary identity — entries are relative to the tree root, so
     * the tree's own prefix is stripped from the item's canonical path before
     * comparing. The (phash, bytes) pair is the fallback for a moved or renamed
     * file. Entries that match nothing are skipped silently: they cost nothing
     * and start matching after the next full library scan.
     */
    private suspend fun replayLedgers(
        context: Context,
        items: List<MediaItem>,
        trees: Set<String>,
    ) {
        val signatures = SimilarityStore.signatures(context)
        val identityCache = HashMap<String, SimilarityStore.StableIdentity>()
        fun identityOf(item: MediaItem): SimilarityStore.StableIdentity =
            identityCache.getOrPut(item.uri.toString()) {
                val signature = signatures[item.uri.toString()]
                SimilarityStore.StableIdentity(
                    phash = signature?.let { SimilarityStore.phashHex(it.hashPhash) },
                    bytes = item.sizeBytes.takeIf { it > 0 } ?: signature?.bytes,
                )
            }

        // Deterministic processing order: the same ledgers must produce the same
        // rows on every process start.
        val matched = LinkedHashMap<SimilarityStore.ExclusionReason, MutableList<MediaItem>>()
        val seen = HashSet<String>()

        for (treeUri in trees.sorted()) {
            val tree = runCatching { Uri.parse(treeUri) }.getOrNull() ?: continue
            val rootDocId = GroupFileIO.treeRootDocId(tree) ?: continue
            val ledgerDocId = GroupFileIO.childDocId(
                context, tree, rootDocId, GroupFileIO.LedgerFileName,
            ) ?: continue
            val text = GroupFileIO.readText(context, tree, ledgerDocId) ?: continue
            val ledger = GroupJsonc.parseRejectionLedger(text) ?: continue
            if (ledger.rejections.isEmpty()) continue

            // The ledger is relative to the tree root; canonical paths are
            // relative to the volume root and lowercased, so the same prefix is
            // lowercased and stripped from both sides.
            val prefix = MediaRepository.treeUriToRelativePath(context, treeUri)
                ?.lowercase()
                .orEmpty()
            val byPath = HashMap<String, MediaItem>()
            val byIdentity = HashMap<Pair<String, Long>, MediaItem>()
            for (item in items) {
                if (item.isVideo) continue
                val path = item.canonicalPath() ?: continue
                if (!path.startsWith(prefix)) continue
                byPath.putIfAbsent(path.removePrefix(prefix), item)
                val identity = identityOf(item)
                val phash = identity.phash ?: continue
                val bytes = identity.bytes ?: continue
                byIdentity.putIfAbsent(phash to bytes, item)
            }

            for (entry in ledger.rejections) {
                val reason = when (entry.reason.trim().lowercase()) {
                    "not_similar" -> SimilarityStore.ExclusionReason.NOT_SIMILAR
                    "kept" -> SimilarityStore.ExclusionReason.KEPT
                    else -> continue
                }
                val item = byPath[entry.path.trim().trim('/').lowercase()]
                    ?: entry.phash?.let { phash ->
                        entry.bytes?.let { bytes ->
                            byIdentity[phash.trim().lowercase() to bytes]
                        }
                    }
                    ?: continue
                val uri = item.uri.toString()
                if (!seen.add(uri)) continue
                val identity = identityOf(item)
                val alreadyKnown = SimilarityStore.exclusionMatches(
                    context = context,
                    path = item.canonicalPath(),
                    phash = identity.phash,
                    bytes = identity.bytes,
                )
                if (alreadyKnown) continue
                matched.getOrPut(reason) { ArrayList() } += item
            }
        }

        // One write per reason batch instead of one per entry.
        for ((reason, batch) in matched) {
            SimilarityStore.exclude(context, batch, reason)
        }
    }
}
