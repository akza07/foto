package fool.akza.foto.data.similarity

import android.content.Context
import android.net.Uri
import fool.akza.foto.AppLog
import fool.akza.foto.data.AppSettings
import fool.akza.foto.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Manual + hook-triggered reconciliation of the file-backed grouping state
 * (`plan/file-backed-similarity-grouping.md` §8).
 *
 * The filesystem is the truth: a directory containing
 * [GroupFileIO.MarkerFileName] is a group, and its members are the media files
 * under it. The database and the snapshot content are derived caches, so this
 * pass never deletes photos and never deletes a marker on its own — it rebuilds
 * rows and files to match the listing and reports what a human might want to
 * act on (empty groups, stale registrations).
 *
 * Every failure degrades to a log line and a report counter: a sync running
 * from Settings must never crash the app, and a skipped directory is repaired
 * by the next pass.
 */
object GroupSync {

    /** What one sync pass did, for the Settings report UI. */
    data class SyncReport(
        val adoptedGroups: Int,
        val reconciledGroups: Int,
        val removedStaleMembers: Int,
        val removedStaleGroups: Int,
        val snapshotsRewritten: Int,
        val emptyMarkerDirs: List<String>,
        val ledgersRewritten: Int,
        val ledgerEntries: Int,
        val markerCacheRefreshed: Int,
        val treesWalked: Int,
        val failures: Int,
    )

    /**
     * Concurrent directory listings per tree.
     *
     * The indexer reads photos at a small fixed width, and the same reasoning
     * applies here: a SAF cursor hop costs milliseconds of provider round trip,
     * so listing serially makes a big tree feel hung, while a wide fan-out
     * drowns the document provider (and external-SD providers are slow enough
     * to notice). Four is the width that keeps a walk responsive without
     * queueing the provider.
     */
    private const val ReaderParallelism = 4

    /**
     * Depth below a granted tree root the walk descends.
     *
     * Photo trees are shallow (Camera/, Pictures/, at most a couple of album
     * levels), so this only ever bites a provider that reports a cyclic or
     * pathological hierarchy — where unbounded recursion would never finish.
     * A group whose subtree was cut off this way is treated as only partly
     * listed: its rows and snapshot are added to, never pruned, so a deep
     * group cannot lose state to the cap.
     */
    private const val MaxWalkDepth = 12

    /**
     * Extensions counted as group members.
     *
     * [GroupFileIO.Child] carries no MIME type — the walk deliberately issues
     * one query per directory instead of one per child — so the name is the
     * only signal available. A missed exotic format only costs that file a
     * membership row (the snapshot is regenerable), while treating every file
     * as a photo would sweep notes and sidecars into the group.
     */
    private val MediaExtensions = setOf(
        "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "avif",
        "dng", "tif", "tiff", "jxl",
        "mp4", "m4v", "mov", "3gp", "mkv", "webm", "avi",
    )

    /** Same ISO-8601-with-offset shape [GroupTimestamps.now] writes. */
    private val IsoTimestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

    /**
     * Walks every granted tree and reconciles the group registry against the
     * filesystem. Never throws.
     */
    suspend fun sync(
        context: Context,
        onProgress: (doneDirs: Int) -> Unit = {},
    ): SyncReport = withContext(Dispatchers.IO) {
        val acc = Acc()
        try {
            reconcile(context, acc, onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("groupsync: pass failed", e)
            acc.failures.incrementAndGet()
        }
        acc.report()
    }

    private suspend fun reconcile(
        context: Context,
        acc: Acc,
        onProgress: (doneDirs: Int) -> Unit,
    ) {
        val trees = grantedTrees()
        if (trees.isEmpty()) return

        // Read once: this is the set of directories that must be re-checked for
        // a marker that has since disappeared. Never-cached directories are
        // not inserted with has_marker = 0, so the cache stays proportional to
        // the groups that exist, not the whole tree.
        val cachedMarked = SimilarityStore.markedDirs(context)

        val done = AtomicInteger(0)
        // The Settings row stores each value in Compose snapshot state, and a
        // SAF directory listing can finish in well under a frame, so an
        // emission per directory would recompose the row per directory. Emit on
        // a steady cadence instead; the final value always passes through so
        // the row never stalls below the true total.
        val throttle = ProgressThrottle { onProgress(it) }
        val walks = ArrayList<TreeWalk>(trees.size)
        for (tree in trees) {
            val walk = walkTree(context, tree, acc) {
                throttle.report(done.incrementAndGet(), isFinal = false)
            }
            if (walk != null) walks += walk
        }
        throttle.report(done.get(), isFinal = true)
        acc.treesWalked = walks.size
        if (walks.isEmpty()) return

        val settings = SettingsRepository.settings.value
        val now = System.currentTimeMillis()
        val nowText = GroupTimestamps.now()

        // Logically one group per directory even when grants overlap, so an
        // overlapping grant cannot reconcile (and rewrite) the same snapshot
        // twice in a pass.
        val markers = walks.flatMap { walk ->
            walk.nodes.values
                .filter { it.markerDocId != null }
                .map { walk to it }
        }.distinctBy { it.second.dirPath }

        // Hashes are read once for the whole pass; a group is a handful of
        // photos and this table is the price of scoring members that arrived
        // outside the app.
        val signatures = if (markers.isEmpty()) {
            emptyMap()
        } else {
            SimilarityStore.signatures(context)
        }

        for ((walk, marker) in markers) {
            reconcileGroup(context, walk, marker, settings, signatures, now, nowText, acc)
        }

        removeStaleGroups(context, walks, acc)
        for (walk in walks) {
            reconcileLedger(context, walk, acc)
        }
        refreshMarkerCache(context, walks, cachedMarked, acc)
    }

    // -----------------------------------------------------------------------
    // Walk

    /** One listed directory: its children, and its marker child when it has one. */
    private class DirNode(
        val docId: String,
        /** Canonical, volume-relative form — the registry's `dir_path`. */
        val dirPath: String,
        val files: List<GroupFileIO.Child>,
        val dirs: List<GroupFileIO.Child>,
        val markerDocId: String?,
    )

    private class TreeWalk(
        val tree: Uri,
        val rootDocId: String,
        val rootDirPath: String,
        val nodes: Map<String, DirNode>,
    )

    /**
     * Lists [tree] recursively, bounded by [ReaderParallelism].
     *
     * One coroutine per directory, each holding a semaphore permit only while
     * its cursor is being read: the parent waits for its subdirectories, so the
     * shape stays a tree and cancellation propagates the normal way. The
     * coroutines are cheap (a suspended job per pending listing), which is the
     * same trade the indexer's channel workers make in the other direction.
     */
    private suspend fun walkTree(
        context: Context,
        tree: Uri,
        acc: Acc,
        onDirListed: () -> Unit,
    ): TreeWalk? {
        val rootDocId = GroupFileIO.treeRootDocId(tree)
        if (rootDocId == null) {
            AppLog.w("groupsync: skipping malformed tree grant $tree")
            acc.failures.incrementAndGet()
            return null
        }
        val nodes = ConcurrentHashMap<String, DirNode>()
        val semaphore = Semaphore(ReaderParallelism)

        suspend fun walk(docId: String, depth: Int) {
            val children = semaphore.withPermit { GroupFileIO.children(context, tree, docId) }
            if (children == null) {
                acc.failures.incrementAndGet()
                return
            }
            val files = children.filterNot { it.isDirectory }
            val dirs = children.filter { it.isDirectory }
            nodes[docId] = DirNode(
                docId = docId,
                dirPath = GroupFileIO.relativeDirPath(docId),
                files = files,
                dirs = dirs,
                markerDocId = files.firstOrNull { it.name == GroupFileIO.MarkerFileName }?.docId,
            )
            onDirListed()

            if (depth >= MaxWalkDepth) return
            coroutineScope {
                dirs.map { child -> async { walk(child.docId, depth + 1) } }.awaitAll()
            }
        }

        walk(rootDocId, 0)
        return TreeWalk(
            tree = tree,
            rootDocId = rootDocId,
            rootDirPath = GroupFileIO.relativeDirPath(rootDocId),
            nodes = nodes,
        )
    }

    // -----------------------------------------------------------------------
    // One group

    /** One enumerated member file, identified by its document id inside a tree. */
    private class MemberFile(val docId: String, val relPath: String) {
        fun uri(tree: Uri): String = GroupFileIO.documentUri(tree, docId).toString()

        fun path(dirPath: String): String = if (dirPath.isEmpty()) relPath else "$dirPath/$relPath"
    }

    /**
     * Member files under [marker], recursively, stopping at a nested marker:
     * the nearest marker owns its own subtree, so the outer group must not
     * claim (or score) those files.
     */
    private fun memberFiles(nodes: Map<String, DirNode>, marker: DirNode): List<MemberFile> {
        val result = ArrayList<MemberFile>()
        val stack = ArrayDeque<DirNode>()
        stack.addLast(marker)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            val relativeDir = if (node === marker) {
                ""
            } else {
                MarkerResolver.relativeTo(node.dirPath, marker.dirPath) ?: continue
            }
            for (file in node.files) {
                if (!isMemberFileName(file.name)) continue
                val relPath = if (relativeDir.isEmpty()) file.name else "$relativeDir/${file.name}"
                result += MemberFile(file.docId, relPath)
            }
            for (child in node.dirs) {
                val listed = nodes[child.docId] ?: continue
                if (listed.markerDocId != null) continue
                stack.addLast(listed)
            }
        }
        return result
    }

    /**
     * Whether every directory in [marker]'s subtree (nested markers excluded)
     * was actually listed in this walk.
     *
     * A child directory that appears in a listing but has no node means its own
     * listing failed or the depth cap stopped the walk, so whatever is inside
     * it is unknown — and sync must not treat unknown as empty.
     */
    private fun isFullyListed(nodes: Map<String, DirNode>, marker: DirNode): Boolean {
        val stack = ArrayDeque<DirNode>()
        stack.addLast(marker)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            for (child in node.dirs) {
                val listed = nodes[child.docId] ?: return false
                // A nested marker owns its subtree, so its contents are not
                // this group's concern.
                if (listed.markerDocId != null) continue
                stack.addLast(listed)
            }
        }
        return true
    }

    /**
     * Rebuilds one group from filesystem truth, then re-renders its snapshot.
     *
     * Row rebuild is full: members that no longer exist are dropped, new files
     * are added, and the still-present ones keep the `added_at` they already
     * have (the store's upsert replaces the row, so the value is carried
     * forward here).
     */
    private suspend fun reconcileGroup(
        context: Context,
        walk: TreeWalk,
        marker: DirNode,
        settings: AppSettings,
        signatures: Map<String, SimilarityStore.Signature>,
        now: Long,
        nowText: String,
        acc: Acc,
    ) {
        val markerDocId = marker.markerDocId ?: return
        val tree = walk.tree
        val dirPath = marker.dirPath
        val members = memberFiles(walk.nodes, marker)
        // A subtree that failed to list (or hit the depth cap) is unknown, not
        // empty. Without this flag a transient provider error would delete the
        // member rows and snapshot entries of files that are still there.
        val complete = isFullyListed(walk.nodes, marker)

        // Adoption is by existence: read what is there for fidelity, but a
        // missing or unparseable file still means "this directory is a group".
        val text = GroupFileIO.readText(context, tree, markerDocId)
        val parsed = text?.let { GroupJsonc.parseGroupSnapshot(it) }

        val existing = SimilarityStore.group(context, dirPath)
        val groupId = SimilarityStore.upsertGroup(
            context = context,
            dirPath = dirPath,
            markerWritten = true,
            formatVersion = parsed?.format ?: SimilarityStore.GROUP_FORMAT_VERSION,
        )
        if (groupId == null) {
            acc.failures.incrementAndGet()
            return
        }
        if (existing == null) {
            acc.adoptedGroups.incrementAndGet()
        } else {
            acc.reconciledGroups.incrementAndGet()
        }

        val rows = SimilarityStore.groupMembers(context, groupId)
        val rowsByKey = rows.associateBy { it.uri to it.path }
        val parsedByName = parsed?.files.orEmpty().associateBy { it.name }
        val algorithm = settings.similarityAlgorithm

        // The group's best copy: the name the snapshot claims when that file is
        // still here, else the same quality ranking the pipeline uses
        // (resolution dominates, then sharpness, then bytes).
        val quality = HashMap<String, Double>(members.size)
        for (member in members) {
            val signature = signatures[member.uri(tree)] ?: continue
            quality[member.relPath] = PerceptualHash.qualityScore(
                signature.width,
                signature.height,
                signature.bytes,
                signature.sharpness,
            )
        }
        val best = parsed?.best?.let { name -> members.firstOrNull { it.relPath == name } }
            ?: members
                .filter { it.relPath in quality }
                .sortedWith(
                    compareByDescending<MemberFile> { quality[it.relPath] ?: 0.0 }
                        .thenBy { it.relPath },
                )
                .firstOrNull()
        val bestHash = best?.let { signatures[it.uri(tree)]?.hashFor(algorithm) }

        val live = HashSet<Pair<String, String>>(members.size)
        val entries = ArrayList<SimilarityStore.MemberEntry>(members.size)
        val snapshotFiles = ArrayList<GroupFileEntry>(members.size)
        for (member in members.sortedBy { it.relPath }) {
            val uri = member.uri(tree)
            val path = member.path(dirPath)
            val key = uri to path
            live += key
            val parsedEntry = parsedByName[member.relPath]
            val score = parsedEntry?.score
                ?: scoreAgainst(signatures[uri], bestHash, algorithm)
            val addedAt = parsedEntry?.added?.let { GroupTimestamps.toEpochMillis(it) }
                ?: rowsByKey[key]?.addedAt
                ?: now
            entries += SimilarityStore.MemberEntry(
                uri = uri,
                path = path,
                relPath = member.relPath,
                score = score,
                addedAt = addedAt,
            )
            snapshotFiles += GroupFileEntry(
                name = member.relPath,
                score = score,
                added = isoTimestamp(addedAt),
            )
        }

        SimilarityStore.upsertGroupMembers(context, groupId, entries)
        // Incomplete listing: only add. Removing rows or member entries from an
        // unknown subtree would drop state the walk simply did not see.
        if (!complete) return
        val stale = rows.map { it.uri to it.path }.filterNot { it in live }
        if (stale.isNotEmpty()) {
            SimilarityStore.deleteGroupMembers(context, stale)
            acc.removedStaleMembers.addAndGet(stale.size)
        }
        // Only a complete walk is evidence that a group is really empty: an
        // unlisted subtree would otherwise offer to remove a marker that still
        // owns photos.
        if (members.isEmpty()) acc.emptyMarkerDirs += dirPath

        // A newer format belongs to a companion app: adopt it, but do not
        // rewrite it, because this renderer would drop fields it cannot name.
        if (parsed != null && parsed.format > GroupJsonc.FormatVersion) return

        // Re-render with the last `updated` preserved first: a sync that
        // changes nothing must not touch the file, or every pass would churn
        // every marker (mtime noise for companion apps watching the tree).
        // Only when the content genuinely drifted is the timestamp bumped and
        // the rewrite counted.
        val snapshot = GroupSnapshot(
            format = GroupJsonc.FormatVersion,
            created = parsed?.created?.takeIf { it.isNotBlank() } ?: nowText,
            updated = parsed?.updated?.takeIf { it.isNotBlank() } ?: nowText,
            algorithm = algorithm.name.lowercase(),
            threshold = settings.similaritySensitivity.maxDistance,
            best = best?.relPath,
            files = snapshotFiles,
        )
        if (GroupJsonc.renderGroupSnapshot(snapshot) == text) return

        val rewritten = GroupJsonc.renderGroupSnapshot(snapshot.copy(updated = nowText))
        // Same-second drift: the content changed but the render already
        // carries `now` — byte equality then still means "already current".
        if (rewritten == text) return
        val written = GroupFileIO.writeText(
            context,
            tree,
            marker.docId,
            GroupFileIO.MarkerFileName,
            rewritten,
        )
        if (written) {
            acc.snapshotsRewritten.incrementAndGet()
        } else {
            acc.failures.incrementAndGet()
        }
    }

    /** Share of matching bits against the group's best copy, as the snapshot's 0–100 score. */
    private fun scoreAgainst(
        signature: SimilarityStore.Signature?,
        bestHash: Long?,
        algorithm: SimilarityAlgorithm,
    ): Int? {
        if (signature == null || bestHash == null) return null
        val hamming = PerceptualHash.hamming(signature.hashFor(algorithm), bestHash)
        return (PerceptualHash.BITS - hamming) * 100 / PerceptualHash.BITS
    }

    // -----------------------------------------------------------------------
    // Registry cleanup

    /**
     * Drops registered groups whose marker is gone.
     *
     * Two forms of "gone" count, and both need positive evidence from a walk:
     * the directory was listed this pass and no longer contains the marker, or
     * the directory itself is gone — its parent was listed and does not contain
     * it. An unlisted directory proves nothing (provider error, depth cap), so
     * it is left registered and re-checked next pass. Groups outside every
     * walked tree, and index-only fallback rows, are never touched.
     */
    private suspend fun removeStaleGroups(
        context: Context,
        walks: List<TreeWalk>,
        acc: Acc,
    ) {
        val listed = HashSet<String>()
        val marked = HashSet<String>()
        for (walk in walks) {
            for (node in walk.nodes.values) {
                listed += node.dirPath
                if (node.markerDocId != null) marked += node.dirPath
            }
        }

        for (row in SimilarityStore.groups(context)) {
            if (!row.markerWritten) continue
            if (row.dirPath in marked) continue
            val covering = walks.filter { isUnder(row.dirPath, it.rootDirPath) }
            if (covering.isEmpty()) continue

            val stale = if (row.dirPath in listed) {
                // Listed this pass without a marker child: the marker was
                // deleted (or hidden from the provider). Re-adoption fixes a
                // false positive on the next pass.
                true
            } else {
                val parent = row.dirPath.substringBeforeLast('/', "")
                val name = row.dirPath.substringAfterLast('/')
                covering.any { walk ->
                    walk.nodes.values.any { node ->
                        node.dirPath == parent && node.dirs.none { it.name == name }
                    }
                }
            }
            if (!stale) continue
            SimilarityStore.deleteGroup(context, row.dirPath)
            acc.removedStaleGroups.incrementAndGet()
        }
    }

    /** Whether [dirPath] is [rootPath] itself or lies below it. Empty root = whole volume. */
    private fun isUnder(dirPath: String, rootPath: String): Boolean =
        rootPath.isEmpty() || dirPath == rootPath || dirPath.startsWith("$rootPath/")

    // -----------------------------------------------------------------------
    // Ledgers

    /**
     * Normalizes the tree-root ledger to the canonical render.
     *
     * Entry adoption into the exclusion table and entry removal are other
     * streams' jobs (the pipeline's restore hook and the clear-verdicts
     * action); this pass only makes the file's bytes canonical. An empty
     * ledger carries no state at all, so it is deleted rather than kept as
     * clutter.
     */
    private suspend fun reconcileLedger(context: Context, walk: TreeWalk, acc: Acc) {
        val docId = GroupFileIO.childDocId(
            context,
            walk.tree,
            walk.rootDocId,
            GroupFileIO.LedgerFileName,
        ) ?: return
        val text = GroupFileIO.readText(context, walk.tree, docId) ?: return
        val ledger = GroupJsonc.parseRejectionLedger(text) ?: return
        acc.ledgerEntries.addAndGet(ledger.rejections.size)

        // Same rule as the snapshot: a newer file is adopted, never clobbered.
        if (ledger.format > GroupJsonc.FormatVersion) return

        if (ledger.rejections.isEmpty()) {
            if (GroupFileIO.delete(context, walk.tree, docId)) {
                acc.ledgersRewritten.incrementAndGet()
            } else {
                acc.failures.incrementAndGet()
            }
            return
        }

        val rendered = GroupJsonc.renderRejectionLedger(ledger)
        if (rendered == text) return
        val written = GroupFileIO.writeText(
            context,
            walk.tree,
            walk.rootDocId,
            GroupFileIO.LedgerFileName,
            rendered,
        )
        if (written) {
            acc.ledgersRewritten.incrementAndGet()
        } else {
            acc.failures.incrementAndGet()
        }
    }

    // -----------------------------------------------------------------------
    // Marker cache

    /**
     * Records what the walk saw: `true` for every marker directory, `false`
     * only for directories already cached as marked that no longer have one.
     *
     * Inserting `false` for every unmarked directory would make the cache as
     * big as the tree, and the candidate path only ever asks about directories
     * that already have a row.
     */
    private suspend fun refreshMarkerCache(
        context: Context,
        walks: List<TreeWalk>,
        cachedMarked: Set<String>,
        acc: Acc,
    ) {
        val state = LinkedHashMap<String, Boolean>()
        for (walk in walks) {
            for (node in walk.nodes.values) {
                if (node.dirPath.isEmpty()) continue
                if (node.markerDocId != null) {
                    state[node.dirPath] = true
                } else if (state[node.dirPath] != true && node.dirPath in cachedMarked) {
                    state[node.dirPath] = false
                }
            }
        }
        if (state.isEmpty()) return
        SimilarityStore.upsertMarkerCache(context, state)
        acc.markerCacheRefreshed = state.size
    }

    // -----------------------------------------------------------------------
    // Helpers

    /** Deduped union of the grouping grants and the tree grants the user picked. */
    private fun grantedTrees(): List<Uri> {
        val raws = runCatching {
            SettingsRepository.groupTreeUris() + SettingsRepository.settings.value.selectedTreeUris
        }.onFailure { AppLog.w("groupsync: reading tree grants failed", it) }
            .getOrDefault(emptyList())

        val trees = ArrayList<Uri>(raws.size)
        for (raw in raws) {
            if (raw.isBlank()) continue
            val uri = Uri.parse(raw)
            if (trees.any { it.toString() == uri.toString() }) continue
            trees += uri
        }
        return trees
    }

    /**
     * Whether [name] is a member photo rather than state or clutter.
     *
     * The marker, the ledger, their `.tmp` staging swaps and any other hidden
     * file are dot-prefixed, so one rule excludes them all.
     */
    private fun isMemberFileName(name: String): Boolean {
        if (name.startsWith('.')) return false
        return name.substringAfterLast('.', "").lowercase() in MediaExtensions
    }

    /**
     * Renders epoch millis the way [GroupTimestamps] writes them.
     *
     * That object only exposes "now" and parsing, and the store keeps
     * `added_at` as millis, so the one conversion lives here rather than a
     * second clock format in the snapshot model.
     */
    private fun isoTimestamp(epochMillis: Long): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault())
            .withNano(0)
            .format(IsoTimestamp)

    /**
     * Pass counters.
     *
     * Atomic because directory listings run in parallel; the serial phases
     * (groups, ledgers, cleanup) can use the same fields without ceremony.
     */
    private class Acc {
        val adoptedGroups = AtomicInteger()
        val reconciledGroups = AtomicInteger()
        val removedStaleMembers = AtomicInteger()
        val removedStaleGroups = AtomicInteger()
        val snapshotsRewritten = AtomicInteger()
        val emptyMarkerDirs = ArrayList<String>()
        val ledgersRewritten = AtomicInteger()
        val ledgerEntries = AtomicInteger()
        val failures = AtomicInteger()
        var markerCacheRefreshed = 0
        var treesWalked = 0

        fun report(): SyncReport = SyncReport(
            adoptedGroups = adoptedGroups.get(),
            reconciledGroups = reconciledGroups.get(),
            removedStaleMembers = removedStaleMembers.get(),
            removedStaleGroups = removedStaleGroups.get(),
            snapshotsRewritten = snapshotsRewritten.get(),
            emptyMarkerDirs = emptyMarkerDirs.toList(),
            ledgersRewritten = ledgersRewritten.get(),
            ledgerEntries = ledgerEntries.get(),
            markerCacheRefreshed = markerCacheRefreshed,
            treesWalked = treesWalked,
            failures = failures.get(),
        )
    }
}

/**
 * Throttles the per-directory progress callback of a sync pass.
 *
 * The Settings row stores every value in Compose snapshot state, and a SAF
 * directory listing can finish in well under a frame, so an emission per
 * directory would recompose the row per directory. This gate forwards at most
 * one value per [minIntervalMs] and always forwards the final value, so the
 * row never stalls below the true total.
 *
 * Directory listings run on parallel reader coroutines, so the timestamp is an
 * [AtomicLong] — a plain Long would work in practice, but torn reads on 32-bit
 * devices are not worth saving an atomic op on a path this cold.
 */
private class ProgressThrottle(
    private val minIntervalMs: Long = 80L,
    private val emit: (Int) -> Unit,
) {
    private val lastEmitAt = AtomicLong(0L)

    fun report(value: Int, isFinal: Boolean) {
        val now = System.currentTimeMillis()
        if (isFinal || now - lastEmitAt.get() >= minIntervalMs) {
            lastEmitAt.set(now)
            emit(value)
        }
    }
}
