package fool.akza.foto.data.similarity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the perceptual hashing core.
 *
 * [PerceptualHash] takes a plain luma array rather than a `Bitmap` on purpose:
 * this project ships no Robolectric, so anything that touches `android.graphics`
 * cannot be tested here. Everything that decides whether two photos are the same
 * is pure, and this is where that claim is checked.
 */
class PerceptualHashTest {

    private val side = PerceptualHash.GRID

    /** Flat mid-grey: no structure at all. */
    private fun flat(value: Int = 128) = IntArray(side * side) { value }

    /** Vertical gradient, i.e. the "smooth gradient" case wHash claims to ignore. */
    private fun gradient() = IntArray(side * side) { i -> (i % side) * 255 / (side - 1) }

    /** Left half dark, right half bright. */
    private fun split() = IntArray(side * side) { i -> if ((i % side) < side / 2) 0 else 255 }

    /**
     * A bright band between two dark ones. Needed wherever the test has to work
     * for every algorithm: dHash records the *direction* of a step, so a single
     * dark-to-bright edge is indistinguishable from a flat frame (both give all
     * zeroes). A band gives it edges going both ways.
     */
    private fun bands() = IntArray(side * side) { i ->
        val x = i % side
        when {
            x < side / 3 -> 0
            x < 2 * side / 3 -> 255
            else -> 0
        }
    }

    /** Mid-range gradient: an 8-level offset does not clip at either end. */
    private fun midGradient() = IntArray(side * side) { i ->
        40 + (i % side) * 160 / (side - 1)
    }

    private fun checkerboard() = IntArray(side * side) { i ->
        if (((i / side) + (i % side)) % 2 == 0) 0 else 255
    }

    @Test
    fun `every algorithm is deterministic for the same input`() {
        val gray = split()
        for (algorithm in SimilarityAlgorithm.entries) {
            assertEquals(
                "unstable hash for $algorithm",
                PerceptualHash.hash(algorithm, gray),
                PerceptualHash.hash(algorithm, gray),
            )
        }
    }

    @Test
    fun `every algorithm distinguishes a banded frame from a flat one`() {
        for (algorithm in SimilarityAlgorithm.entries) {
            assertNotEquals(
                "$algorithm collapsed two different images onto one hash",
                PerceptualHash.hash(algorithm, flat()),
                PerceptualHash.hash(algorithm, bands()),
            )
        }
    }

    @Test
    fun `a flat grid hashes identically whatever its brightness`() {
        // No structure means no bits: the hash has to be brightness invariant or
        // a re-encoded copy would drift. pHash gets here through the DC-scaled
        // epsilon; the others are invariant by construction.
        for (algorithm in SimilarityAlgorithm.entries) {
            assertEquals(
                "$algorithm is brightness sensitive",
                PerceptualHash.hash(algorithm, flat(10)),
                PerceptualHash.hash(algorithm, flat(240)),
            )
        }
    }

    @Test
    fun `a uniform brightness offset leaves the hash untouched`() {
        // Adding a constant only moves the DC term, which every algorithm either
        // discards or normalises away. A real exposure shift must not split a
        // duplicate group.
        val original = midGradient()
        val brighter = IntArray(original.size) { original[it] + 8 }
        for (algorithm in SimilarityAlgorithm.entries) {
            assertEquals(
                "$algorithm reacted to a plain brightness offset",
                PerceptualHash.hash(algorithm, original),
                PerceptualHash.hash(algorithm, brighter),
            )
        }
    }

    @Test
    fun `a uniform contrast change leaves the hash untouched`() {
        // Scaling multiplies every coefficient and the threshold together, so the
        // bits are unchanged; this is what makes re-encoded copies match.
        val original = midGradient()
        val softer = IntArray(original.size) { original[it] * 9 / 10 }
        for (algorithm in SimilarityAlgorithm.entries) {
            assertEquals(
                "$algorithm reacted to a plain contrast change",
                PerceptualHash.hash(algorithm, original),
                PerceptualHash.hash(algorithm, softer),
            )
        }
    }

    @Test
    fun `hamming counts differing bits`() {
        assertEquals(0, PerceptualHash.hamming(0L, 0L))
        assertEquals(64, PerceptualHash.hamming(0L, -1L))
        assertEquals(3, PerceptualHash.hamming(0b1011L, 0b0000L))
    }

    @Test
    fun `similarity percent is a rounded share of matching bits`() {
        assertEquals(100, PerceptualHash.similarityPercent(0L, 0L))
        assertEquals(0, PerceptualHash.similarityPercent(0L, -1L))
        // 32 matching bits out of 64.
        assertEquals(50, PerceptualHash.similarityPercent(0L, 0xFFFFFFFFL))
    }

    @Test
    fun `sharpness is low for a flat frame and high for an edge`() {
        assertTrue(PerceptualHash.sharpness(flat()) == 0.0)
        assertTrue(PerceptualHash.sharpness(split()) > 0.0)
        assertTrue(PerceptualHash.sharpness(checkerboard()) > PerceptualHash.sharpness(split()))
    }

    @Test
    fun `gray conversion uses luma weights`() {
        val gray = PerceptualHash.grayFromArgb(
            intArrayOf(
                0xFFFF0000.toInt(), // pure red
                0xFF00FF00.toInt(), // pure green
                0xFF0000FF.toInt(), // pure blue
                0xFFFFFFFF.toInt(), // white
            ),
        )
        // 299 / 587 / 114 per thousand.
        assertEquals(76, gray[0])
        assertEquals(149, gray[1])
        assertEquals(29, gray[2])
        assertEquals(255, gray[3])
    }

    @Test
    fun `quality score prefers a larger copy over a sharper small one`() {
        val original = PerceptualHash.qualityScore(
            width = 4000,
            height = 3000,
            bytes = 4_000_000,
            sharpness = 200.0,
        )
        val thumbnail = PerceptualHash.qualityScore(
            width = 640,
            height = 480,
            bytes = 90_000,
            sharpness = 9_000.0,
        )
        // Intentional: a messenger-sized copy can look crisper at thumbnail
        // scale, and picking it would throw the original away.
        assertTrue("$thumbnail should lose to $original", thumbnail < original)
    }

    @Test
    fun `quality score uses sharpness to break a resolution tie`() {
        val blurry = PerceptualHash.qualityScore(4000, 3000, 4_000_000, sharpness = 50.0)
        val sharp = PerceptualHash.qualityScore(4000, 3000, 4_000_000, sharpness = 5_000.0)
        assertTrue(sharp > blurry)
    }

    @Test
    fun `quality score uses file weight to break a sharpness tie`() {
        val heavy = PerceptualHash.qualityScore(4000, 3000, bytes = 8_000_000, sharpness = 500.0)
        val light = PerceptualHash.qualityScore(4000, 3000, bytes = 200_000, sharpness = 500.0)
        assertTrue(heavy > light)
    }

    @Test
    fun `quality score tolerates unknown dimensions`() {
        // SAF providers can report 0×0 before the file is read; that must rank
        // last rather than throw or win on a NaN.
        val unknown = PerceptualHash.qualityScore(0, 0, bytes = 0, sharpness = 0.0)
        val known = PerceptualHash.qualityScore(100, 100, bytes = 0, sharpness = 0.0)
        assertTrue(unknown < known)
        assertEquals(0.0, unknown, 0.0)
    }
}
