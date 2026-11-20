package fool.akza.foto.data.similarity

/**
 * One photo's perceptual signature, reduced to what grouping needs. Framework
 * free so grouping can be unit tested on the JVM.
 */
internal data class SimilarityCandidate(
    /** Stable identity of the photo (the MediaItem URI, as a string). */
    val uri: String,
    val hash: Long,
    val width: Int = 0,
    val height: Int = 0,
    val bytes: Long = 0L,
    val sharpness: Double = 0.0,
    /**
     * Capture time in epoch milliseconds (``dateTaken`` with `dateAdded` as the
     * fallback — the same timestamp the gallery sorts by).
     *
     * This is the card list's ordering anchor, and it is here because it is the
     * only *immutable* property a photo has. Size and quality score both change
     * as the user works through the list (a duplicate is trashed, a copy is
     * edited), so ordering by them made every other card jump when one card
     * changed. A photo's capture date does not move, so the list stays put.
     */
    val sortMillis: Long = 0L,
) {
    val qualityScore: Double
        get() = PerceptualHash.qualityScore(width, height, bytes, sharpness)
}

/**
 * A set of photos that look like each other. [members] is sorted best-first, so
 * `members.first()` is the copy worth keeping and the rest are the duplicates.
 */
internal data class CandidateGroup(
    val members: List<SimilarityCandidate>,
    /** Hamming distance from [members]' first entry to its closest neighbour. */
    val matchDistance: Int,
) {
    val best: SimilarityCandidate get() = members.first()

    /** Rounded exactly like [PerceptualHash.similarityPercent], so a row caption
     *  and the summary can never disagree by a point. */
    val matchPercent: Int
        get() {
            val matching = PerceptualHash.BITS - matchDistance
            return (matching * 100 + PerceptualHash.BITS / 2) / PerceptualHash.BITS
        }
}

/** Outcome of a grouping pass. [truncated] means the comparison budget ran out. */
internal data class GroupingResult(
    /** Cards in display order: newest capture first, then larger clusters first. */
    val groups: List<CandidateGroup>,
    val truncated: Boolean = false,
)

/** Members of one cluster that already live under the same marked group dir. */
internal data class ClusterSection(
    /** Canonical directory path of the owning group (its nearest marker). */
    val dirPath: String,
    /** Members in cluster rank order (best first), as handed to the split. */
    val members: List<SimilarityCandidate>,
)

/**
 * One cluster split into photos that are still loose and photos that already
 * belong to a marked group directory.
 *
 * A cluster with sections is a merge proposal: [newMembers] would join those
 * groups. A cluster whose members are all grouped has no new members and is not
 * shown at all — grouped photos are never cleanup candidates.
 */
internal data class ClusterSplit(
    /** Photos in directories with no marked ancestor, in cluster rank order. */
    val newMembers: List<SimilarityCandidate>,
    /** Existing groups the cluster touches, ordered by [ClusterSection.dirPath]. */
    val sections: List<ClusterSection>,
) {
    val totalMembers: Int get() = newMembers.size + sections.sumOf { it.members.size }

    val isEmpty: Boolean get() = newMembers.isEmpty() && sections.isEmpty()
}

/**
 * Turns per-photo hashes into duplicate groups.
 *
 * Comparing every pair is O(n²) — 10k photos is 50M Hamming distances — so the
 * 64-bit hash is split into `maxDistance + 1` chunks and only photos agreeing
 * exactly on one chunk are compared. That is not a heuristic that can miss a
 * match: if two hashes differ in at most `d` bits and the hash is split into
 * `d + 1` chunks, at least one chunk must be identical, because otherwise the
 * `d` differing bits would have to be spread over more than `d` chunks. Recall
 * is therefore exact for the configured threshold, and the buckets stay small.
 *
 * Members within a group are ranked by [PerceptualHash.qualityScore] so the
 * "keep the good one" action never has to re-derive which copy is better.
 */
internal object SimilarityGrouping {

    /**
     * Hard ceiling on Hamming comparisons in one pass. Real libraries need a
     * few thousand; the cap only exists so a pathological bucket (every photo
     * hashing to the same value, e.g. a folder of black frames) cannot hang the
     * UI thread of a pass. Exceeding it is reported, never silent.
     */
    const val MaxComparisons = 4_000_000

    /**
     * Cancellation/progress cadence inside a large bucket: the hook fires once
     * per outer chunk and once every [ProgressCheckEveryComparisons] real
     * comparisons. 64k comparisons is a fraction of a typical bucket pass (and
     * far under the ~50 ms cancellation target), so the check is cheap relative
     * to the inner hamming loop it guards.
     */
    private const val ProgressCheckEveryComparisons = 1 shl 16 // 65536

    /**
     * Groups [candidates] into duplicate sets.
     *
     * [onProgress] is an optional plain-lambda hook, invoked with the current
     * comparison count at chunk boundaries and every
     * [ProgressCheckEveryComparisons] comparisons inside the nested bucket loop,
     * so a caller can cooperate with coroutine cancellation. It is deliberately
     * NOT a suspend function: keeping [group] framework-free lets the unit tests
     * call it from plain JVM functions, and the caller passes whatever check it
     * needs (`{ currentCoroutineContext().ensureActive() }`) at the one call
     * site. Default null keeps existing test call sites untouched.
     */
    fun group(
        candidates: List<SimilarityCandidate>,
        maxDistance: Int,
        onProgress: ((Int) -> Unit)? = null,
    ): GroupingResult {
        if (candidates.size < 2) return GroupingResult(emptyList())
        val threshold = maxDistance.coerceIn(0, PerceptualHash.BITS)

        // Deterministic input order: bucket order must not depend on the
        // library scan order, or the same data would group differently between
        // runs.
        val items = candidates.sortedBy { it.uri }
        val unionFind = UnionFind(items.size)
        val chunkCount = (threshold + 1).coerceIn(1, PerceptualHash.BITS)
        val chunkBits = PerceptualHash.BITS / chunkCount
        val bucketBits = PerceptualHash.BITS - chunkBits * (chunkCount - 1)

        var comparisons = 0
        var truncated = false

        outer@ for (chunk in 0 until chunkCount) {
            onProgress?.invoke(comparisons)
            val bits = if (chunk == chunkCount - 1) bucketBits else chunkBits
            val shift = chunk * chunkBits
            val mask = if (bits >= 64) -1L else (1L shl bits) - 1L
            val buckets = HashMap<Long, MutableList<Int>>()

            for (index in items.indices) {
                val key = (items[index].hash ushr shift) and mask
                buckets.getOrPut(key) { ArrayList(4) }.add(index)
            }

            for (bucket in buckets.values) {
                if (bucket.size < 2) continue
                for (i in 0 until bucket.size - 1) {
                    val left = bucket[i]
                    for (j in i + 1 until bucket.size) {
                        val right = bucket[j]
                        // Already connected: a further comparison cannot change
                        // the groups, and skipping keeps repeated bucket hits
                        // (a pair sharing several chunks) off the counter.
                        if (unionFind.connected(left, right)) continue
                        if (comparisons >= MaxComparisons) {
                            truncated = true
                            break@outer
                        }
                        comparisons++
                        if ((comparisons and (ProgressCheckEveryComparisons - 1)) == 0) {
                            onProgress?.invoke(comparisons)
                        }
                        val distance = PerceptualHash.hamming(
                            items[left].hash,
                            items[right].hash,
                        )
                        if (distance <= threshold) unionFind.union(left, right)
                    }
                }
            }
        }

        // Collect components, keeping only real duplicates (2+ members).
        val membersByRoot = HashMap<Int, MutableList<Int>>()
        for (index in items.indices) {
            membersByRoot.getOrPut(unionFind.find(index)) { ArrayList(2) }.add(index)
        }

        val groups = membersByRoot.values
            .filter { it.size >= 2 }
            .map { indices ->
                val members = indices
                    .map { items[it] }
                    .sortedWith(
                        compareByDescending<SimilarityCandidate> { it.qualityScore }
                            .thenBy { it.uri },
                    )
                val best = members.first()
                val closest = members.drop(1).minOf { PerceptualHash.hamming(best.hash, it.hash) }
                CandidateGroup(members = members, matchDistance = closest)
            }
            // Newest cluster first, anchored on the copy worth keeping — never on
            // the cluster's size or its members' quality.
            //
            // The old order was size-first with the best copy's quality score as
            // the tiebreaker, and it made the whole list reshuffle mid-cleanup:
            // acting on one card changes that card's size (a duplicate leaves, a
            // cluster splits), which moves it across the size tiers and shifts
            // every card below it. Quality is no better — it is a function of
            // bytes and sharpness, so editing one photo re-ranked its card among
            // the (very common) equal-size tiers. Both anchors are mutable user
            // data; a capture date is not.
            //
            // Tiebreaks stay deterministic for the undated case (items with no
            // DATE_TAKEN and no DATE_ADDED, and the JVM tests): larger clusters
            // first, then the best copy's identity. Two cards can never share the
            // same anchor timestamp in practice, because each anchor is a distinct
            // photo, so the mutable tiebreaks effectively never fire.
            .sortedWith(
                compareByDescending<CandidateGroup> { it.best.sortMillis }
                    .thenByDescending { it.members.size }
                    .thenBy { it.best.uri },
            )

        return GroupingResult(groups = groups, truncated = truncated)
    }

    /**
     * Splits one cluster's members into new candidates and per-group sections.
     *
     * [dirOf] maps a member to the directory of its owning group (the nearest
     * marked ancestor, resolved by [MarkerResolver]) or null when the member is
     * in an unmarked directory — the caller derives it, which keeps this rule
     * pure and testable without a filesystem or a ContentResolver.
     *
     * Order is part of the contract: [ClusterSplit.newMembers] and every
     * section's members keep the cluster's rank order (best first), and sections
     * are ordered by directory path. A directory scan order can therefore never
     * change what a card shows. Grouping itself ([group]) is untouched — this is
     * a post-pass over its components.
     */
    fun splitCluster(
        members: List<SimilarityCandidate>,
        dirOf: (SimilarityCandidate) -> String?,
    ): ClusterSplit {
        val newMembers = ArrayList<SimilarityCandidate>(members.size)
        val byDir = LinkedHashMap<String, MutableList<SimilarityCandidate>>()
        for (member in members) {
            val dir = dirOf(member)
            if (dir.isNullOrEmpty()) {
                newMembers += member
            } else {
                byDir.getOrPut(dir) { ArrayList(2) } += member
            }
        }
        val sections = byDir.entries
            .sortedBy { it.key }
            .map { (dirPath, sectionMembers) -> ClusterSection(dirPath, sectionMembers.toList()) }
        return ClusterSplit(newMembers = newMembers, sections = sections)
    }

    /** Disjoint-set forest with path halving and union by index order. */
    private class UnionFind(size: Int) {
        private val parent = IntArray(size) { it }

        fun find(node: Int): Int {
            var current = node
            while (parent[current] != current) {
                parent[current] = parent[parent[current]]
                current = parent[current]
            }
            return current
        }

        fun union(a: Int, b: Int) {
            val rootA = find(a)
            val rootB = find(b)
            if (rootA == rootB) return
            // Deterministic: the smaller index wins, so component roots do not
            // depend on which pair happened to be visited first.
            if (rootA < rootB) parent[rootB] = rootA else parent[rootA] = rootB
        }

        fun connected(a: Int, b: Int): Boolean = find(a) == find(b)
    }
}
