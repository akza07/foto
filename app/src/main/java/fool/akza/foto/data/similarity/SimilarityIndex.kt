package fool.akza.foto.data.similarity

import android.content.Context
import fool.akza.foto.AppLog
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.canonicalPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One duplicate group as the UI needs it: real [MediaItem]s in rank order, with
 * the copy worth keeping first.
 */
data class SimilarityGroup(
    val items: List<MediaItem>,
    /** Share of matching hash bits between the best copy and its closest twin. */
    val matchPercent: Int,
) {
    val best: MediaItem get() = items.first()
    val duplicates: List<MediaItem> get() = items.drop(1)

    val size: Int get() = items.size
}

/** Everything the similarity screen renders in one immutable value. */
data class SimilaritySnapshot(
    /** Groups of 2+ near-identical photos, largest first. */
    val groups: List<SimilarityGroup>,
    /** Photos with a stored signature; the denominator the UI reports. */
    val indexedPhotos: Int,
    /**
     * Set when the grouping pass hit its comparison budget. The UI says so
     * instead of implying the list is complete.
     */
    val truncated: Boolean = false,
) {
    val isEmpty: Boolean get() = groups.isEmpty()

    /** Total photos that appear in some group. */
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
     * Builds the current snapshot for [items] using the configured [algorithm]
     * and [sensitivity].
     *
     * Photos the user has excluded — renamed groups and cleaned-up bursts — are
     * dropped before grouping, which is what keeps them from ever resurfacing as
     * candidates. Excluding a whole group therefore removes it from this list on
     * the next load, without touching the stored hashes.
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
    ): SimilaritySnapshot = withContext(Dispatchers.IO) {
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
            )
        }

        val grouped = SimilarityGrouping.group(candidates, sensitivity.maxDistance)
        val groups = grouped.groups.mapNotNull { group ->
            val resolved = group.members.mapNotNull { byUri[it.uri] }
            // A signature can outlive its MediaItem by one reload; a group that
            // lost a member to that race is still valid, one that lost both is
            // not.
            if (resolved.size < 2) null
            else SimilarityGroup(items = resolved, matchPercent = group.matchPercent)
        }

        return SimilaritySnapshot(
            groups = groups,
            indexedPhotos = candidates.size,
            truncated = grouped.truncated,
        )
    }
}
