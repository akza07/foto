package fool.akza.foto.data.similarity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for duplicate grouping.
 *
 * The interesting property is not "identical hashes group" — that is trivial —
 * but that chunked candidate generation never *misses* a pair that is within the
 * threshold. A naive LSH band split silently drops real duplicates, which shows
 * up as a group that "sometimes" never appears.
 */
class SimilarityGroupingTest {

    private fun candidate(
        uri: String,
        hash: Long,
        width: Int = 4000,
        height: Int = 3000,
        bytes: Long = 4_000_000,
        sharpness: Double = 500.0,
        sortMillis: Long = 0L,
    ) = SimilarityCandidate(
        uri = uri,
        hash = hash,
        width = width,
        height = height,
        bytes = bytes,
        sharpness = sharpness,
        sortMillis = sortMillis,
    )

    @Test
    fun `identical hashes form one group`() {
        val result = SimilarityGrouping.group(
            listOf(candidate("a", 0x1234L), candidate("b", 0x1234L)),
            maxDistance = 10,
        )
        assertEquals(1, result.groups.size)
        assertEquals(listOf("a", "b"), result.groups.single().members.map { it.uri })
    }

    @Test
    fun `a pair beyond the threshold is not grouped`() {
        val result = SimilarityGrouping.group(
            listOf(candidate("a", 0L), candidate("b", -1L)),
            maxDistance = 10,
        )
        assertTrue(result.groups.isEmpty())
    }

    @Test
    fun `grouping is transitive`() {
        // a~b and b~c has to produce one group of three, not two pairs: a burst
        // of near-identical shots is exactly this shape.
        val result = SimilarityGrouping.group(
            listOf(
                candidate("a", 0b0000L),
                candidate("b", 0b0011L),
                candidate("c", 0b1111L),
            ),
            maxDistance = 2,
        )
        assertEquals(1, result.groups.size)
        assertEquals(3, result.groups.single().members.size)
    }

    @Test
    fun `a match spread across every naive band is still found`() {
        // Ten bits set, arranged so that each 16-bit band of the hash contains at
        // least one: a candidate generator that compared only photos sharing a
        // whole 16-bit band would miss this pair even though its distance (10) is
        // within the threshold. The chunk count is derived from the threshold
        // precisely so this cannot happen.
        val spread = bitsSetAt(3, 7, 11, 15, 19, 27, 35, 43, 51, 59)
        assertEquals(10, java.lang.Long.bitCount(spread))

        val result = SimilarityGrouping.group(
            listOf(candidate("a", 0L), candidate("b", spread)),
            maxDistance = 10,
        )
        assertEquals(1, result.groups.size)
    }

    @Test
    fun `a pair one bit beyond the threshold is not grouped`() {
        // 11 differing bits against a threshold of 10: the chunking is exact at
        // d + 1 chunks, so this pair must be rejected rather than swept in by a
        // bucket that happens to collide.
        val spread = bitsSetAt(3, 7, 11, 15, 19, 27, 35, 43, 51, 59, 61)
        assertEquals(11, java.lang.Long.bitCount(spread))

        val result = SimilarityGrouping.group(
            listOf(candidate("a", 0L), candidate("b", spread)),
            maxDistance = 10,
        )
        assertTrue(result.groups.isEmpty())
    }

    @Test
    fun `a larger threshold joins what a stricter one rejects`() {
        val spread = bitsSetAt(3, 7, 11, 15, 19)
        val candidates = listOf(candidate("a", 0L), candidate("b", spread))

        assertTrue(
            SimilarityGrouping.group(candidates, maxDistance = 4).groups.isEmpty(),
        )
        assertEquals(
            1,
            SimilarityGrouping.group(candidates, maxDistance = 6).groups.size,
        )
    }

    @Test
    fun `members are ranked best first`() {
        val result = SimilarityGrouping.group(
            listOf(
                // Same hash, so the ranking has to come from quality alone.
                candidate("small", 0x40L, width = 640, height = 480, bytes = 80_000),
                candidate("big", 0x40L, width = 6000, height = 4000, bytes = 9_000_000),
                candidate("medium", 0x40L, width = 2000, height = 1500, bytes = 900_000),
            ),
            maxDistance = 4,
        )
        assertEquals(
            listOf("big", "medium", "small"),
            result.groups.single().members.map { it.uri },
        )
        assertEquals("big", result.groups.single().best.uri)
    }

    @Test
    fun `equally good copies are ordered by uri so results are stable`() {
        // Two identical files: without a total order the "best" copy would
        // change between runs and the keep-best action would be nondeterministic.
        val result = SimilarityGrouping.group(
            listOf(candidate("z", 0x10L), candidate("a", 0x10L)),
            maxDistance = 4,
        )
        assertEquals(listOf("a", "z"), result.groups.single().members.map { it.uri })
    }

    @Test
    fun `undated groups fall back to largest first`() {
        // Photos with no capture date (or the JVM tests) still need a
        // deterministic order, so size is the fallback anchor.
        val three = listOf(
            candidate("a1", 0L), candidate("a2", 0L), candidate("a3", 0L),
        )
        val two = listOf(candidate("b1", -1L), candidate("b2", -1L))

        val result = SimilarityGrouping.group(three + two, maxDistance = 4)
        assertEquals(2, result.groups.size)
        assertEquals(3, result.groups[0].members.size)
        assertEquals(2, result.groups[1].members.size)
    }

    @Test
    fun `cards are ordered newest capture first, not by size`() {
        // A small recent cluster outranks a large old one: capture time is the
        // ordering anchor precisely because it does not change as the user
        // cleans up, unlike cluster size.
        val oldBig = listOf(
            candidate("old1", 0L, sortMillis = 1_000L),
            candidate("old2", 1L, sortMillis = 1_100L),
            candidate("old3", 2L, sortMillis = 1_200L),
        )
        val newSmall = listOf(
            candidate("new1", -1L, sortMillis = 9_000L),
            candidate("new2", -2L, sortMillis = 9_100L),
        )
        val result = SimilarityGrouping.group(oldBig + newSmall, maxDistance = 4)
        assertEquals(listOf("new1", "old1"), result.groups.map { it.best.uri })
    }

    @Test
    fun `acting on one card does not reorder the others`() {
        // The bug this anchors: the similarity list used to sort by cluster
        // size, so trashing a duplicate in one card moved that card across the
        // size tiers and shifted every card below it — the list "reshuffled"
        // mid-cleanup. Three disjoint clusters, size-descending on capture date
        // so the sizes are the opposite of the desired order.
        fun library() = listOf(
            candidate("a1", 0L, sortMillis = 3_000L), candidate("a2", 1L, sortMillis = 3_100L),
            candidate("a3", 2L, sortMillis = 3_200L), candidate("a4", 3L, sortMillis = 3_300L),
            candidate("a5", 4L, sortMillis = 3_400L),
            candidate("b1", 0xFFL shl 48, sortMillis = 2_000L),
            candidate("b2", (0xFFL shl 48) + 1L, sortMillis = 2_100L),
            candidate("c1", 0xFFL shl 40, sortMillis = 1_000L),
            candidate("c2", (0xFFL shl 40) + 1L, sortMillis = 1_100L),
        )

        val before = SimilarityGrouping.group(library(), maxDistance = 2)
        assertEquals(listOf("a1", "b1", "c1"), before.groups.map { it.best.uri })

        // "A" shrinks from five members to two: the card itself may move, but
        // the two cards the user did not touch must keep their positions.
        val after = SimilarityGrouping.group(
            library().filterNot { it.uri in setOf("a3", "a4", "a5") },
            maxDistance = 2,
        )
        assertEquals(listOf("a1", "b1", "c1"), after.groups.map { it.best.uri })
    }

    @Test
    fun `editing a photo does not move its card`() {
        // Quality is a function of bytes/size/sharpness, so an edit re-ranks the
        // card's best copy. Ordering must survive that: only the capture date is
        // an anchor.
        val photos = listOf(
            candidate("a1", 0L, sortMillis = 5_000L),
            candidate("a2", 1L, sortMillis = 5_100L),
            candidate("b1", 0xFFL shl 48, sortMillis = 4_000L),
            candidate("b2", (0xFFL shl 48) + 1L, sortMillis = 4_100L),
        )
        val before = SimilarityGrouping.group(photos, maxDistance = 2)
        val edited = photos.map {
            if (it.uri == "b1") it.copy(width = 12_000, height = 9_000, bytes = 30_000_000) else it
        }
        val after = SimilarityGrouping.group(edited, maxDistance = 2)
        assertEquals(before.groups.map { it.best.uri }, after.groups.map { it.best.uri })
    }

    @Test
    fun `a lone photo forms no group`() {
        val result = SimilarityGrouping.group(listOf(candidate("a", 0L)), maxDistance = 10)
        assertTrue(result.groups.isEmpty())
        assertFalse(result.truncated)
    }

    @Test
    fun `an empty library is handled`() {
        val result = SimilarityGrouping.group(emptyList(), maxDistance = 10)
        assertTrue(result.groups.isEmpty())
    }

    @Test
    fun `match percent reports how close the runner-up is`() {
        // Distance 8 out of 64 bits is 87.5%, rounded to 88.
        val result = SimilarityGrouping.group(
            listOf(candidate("a", 0L), candidate("b", bitsSetAt(0, 1, 2, 3, 4, 5, 6, 7))),
            maxDistance = 10,
        )
        assertEquals(88, result.groups.single().matchPercent)
    }

    @Test
    fun `unrelated photos never land in a group`() {
        // 200 deterministic, well-spread hashes: nothing here should be within
        // 6 bits of anything else.
        val candidates = (0 until 200).map { index ->
            candidate("photo-$index", spreadHash(index))
        }
        val result = SimilarityGrouping.group(candidates, maxDistance = 6)
        assertTrue(
            "expected no groups, got ${result.groups.size}",
            result.groups.isEmpty(),
        )
    }

    @Test
    fun `a burst of near copies collapses into one group`() {
        val base = spreadHash(7)
        val candidates = (0 until 12).map { index ->
            candidate("shot-$index", base xor bitsSetAt(index % 8))
        }
        val result = SimilarityGrouping.group(candidates, maxDistance = 10)
        assertEquals(1, result.groups.size)
        assertEquals(12, result.groups.single().members.size)
    }

    // -----------------------------------------------------------------------
    // Cluster split (rules 2 and 3)

    @Test
    fun `an ungrouped cluster splits into new members only`() {
        val members = listOf(candidate("a", 0L), candidate("b", 0L))
        val split = split(members, dirs = emptyMap())

        assertEquals(listOf("a", "b"), split.newMembers.map { it.uri })
        assertTrue(split.sections.isEmpty())
    }

    @Test
    fun `a mixed cluster keeps new members and buckets the grouped ones`() {
        val members = listOf(candidate("new", 0L), candidate("old", 0L))
        val split = split(
            members,
            dirs = mapOf("old" to "DCIM/Group-3"),
        )

        assertEquals(listOf("new"), split.newMembers.map { it.uri })
        assertEquals(1, split.sections.size)
        assertEquals("DCIM/Group-3", split.sections.single().dirPath)
        assertEquals(listOf("old"), split.sections.single().members.map { it.uri })
    }

    @Test
    fun `a fully grouped cluster has no new members`() {
        val members = listOf(candidate("a", 0L), candidate("b", 0L))
        val split = split(members, dirs = mapOf("a" to "DCIM/Group-1", "b" to "DCIM/Group-1"))

        // No new photos means nothing to merge and nothing to clean up: the
        // snapshot builder drops such a cluster outright (rule 2).
        assertTrue(split.newMembers.isEmpty())
        assertEquals(1, split.sections.size)
        assertEquals(2, split.sections.single().members.size)
    }

    @Test
    fun `a cluster touching two groups yields one section per group`() {
        val members = listOf(
            candidate("new", 0L),
            candidate("b1", 0L),
            candidate("a1", 0L),
            candidate("a2", 0L),
        )
        val split = split(
            members,
            dirs = mapOf("b1" to "DCIM/Trips", "a1" to "DCIM/Group-1", "a2" to "DCIM/Group-1"),
        )

        assertEquals(listOf("new"), split.newMembers.map { it.uri })
        // Sections are ordered by directory path, never by scan order.
        assertEquals(listOf("DCIM/Group-1", "DCIM/Trips"), split.sections.map { it.dirPath })
        assertEquals(
            listOf("a1", "a2"),
            split.sections.first().members.map { it.uri },
        )
        assertEquals(listOf("b1"), split.sections.last().members.map { it.uri })
        assertEquals(4, split.totalMembers)
    }

    @Test
    fun `the split follows cluster rank order and is deterministic`() {
        // Members arrive best-first; a section must preserve that order rather
        // than re-sorting, and the same input must always split the same way.
        val members = listOf(
            candidate("best", 0L),
            candidate("second", 0L),
            candidate("third", 0L),
        )
        val dirs = mapOf("third" to "DCIM/Zeta", "second" to "DCIM/Alpha")

        val first = split(members, dirs)
        val second = split(members, dirs)

        assertEquals(listOf("best"), first.newMembers.map { it.uri })
        assertEquals(first, second)
        assertEquals(listOf("DCIM/Alpha", "DCIM/Zeta"), first.sections.map { it.dirPath })
        assertEquals(listOf("second"), first.sections.first().members.map { it.uri })
    }

    @Test
    fun `an empty cluster splits into nothing`() {
        val split = split(emptyList(), dirs = emptyMap())

        assertTrue(split.isEmpty)
        assertTrue(split.newMembers.isEmpty())
        assertTrue(split.sections.isEmpty())
        assertEquals(0, split.totalMembers)
    }

    private fun split(
        members: List<SimilarityCandidate>,
        dirs: Map<String, String>,
    ) = SimilarityGrouping.splitCluster(members) { dirs[it.uri] }

    private fun bitsSetAt(vararg positions: Int): Long {
        var value = 0L
        for (position in positions) value = value or (1L shl position)
        return value
    }

    /** Deterministic 64-bit pattern with roughly 32 bits set. */
    private fun spreadHash(seed: Int): Long {
        var value = seed.toLong() * -0x61c8864680b583ebL + 0x9e3779b97f4a7c15uL.toLong()
        value = value xor (value ushr 33)
        value *= -0xae502812aa7333L
        value = value xor (value ushr 29)
        return value
    }
}
