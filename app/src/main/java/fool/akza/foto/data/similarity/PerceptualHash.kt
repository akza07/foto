package fool.akza.foto.data.similarity

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln

/**
 * Perceptual hashing over a small grayscale grid.
 *
 * Deliberately framework-free: it takes an `IntArray` of luma samples, never a
 * `Bitmap`, so the algorithms can be unit tested on the JVM. This project ships
 * no Robolectric, so anything touching `android.graphics` is untestable — the
 * decode lives in the indexer and everything that decides "are these the same
 * photo?" lives here.
 *
 * A hash is 64 bits whatever the algorithm, which keeps one storage column,
 * one Hamming distance and one threshold for all of them.
 */
internal object PerceptualHash {

    /** Side of the square grayscale grid every entry point expects. */
    const val GRID = 32

    /** Bits produced by every algorithm. */
    const val BITS = 64

    /**
     * Cosine table for the DCT-II, computed once. Row `k` holds the weights for
     * frequency `k` across the 32 input positions.
     */
    private val DctCosines: Array<DoubleArray> =
        Array(8) { k -> DoubleArray(GRID) { n -> cos(PI * (2.0 * n + 1.0) * k / (2.0 * GRID)) } }

    /** Dispatches to the algorithm's bit derivation. */
    fun hash(algorithm: SimilarityAlgorithm, gray: IntArray): Long = when (algorithm) {
        SimilarityAlgorithm.PHASH -> pHash(gray)
        SimilarityAlgorithm.DHASH -> dHash(gray)
        SimilarityAlgorithm.AHASH -> aHash(gray)
        SimilarityAlgorithm.WHASH -> wHash(gray)
    }

    /**
     * Average hash: downscale to 8×8, threshold each cell against the mean.
     * The coarse grid is what makes it the most forgiving of small crops.
     */
    fun aHash(gray: IntArray): Long {
        val cells = downscale(gray, GRID, 8, 8)
        val mean = cells.sum().toDouble() / cells.size
        var hash = 0L
        for (i in cells.indices) {
            if (cells[i] > mean) hash = hash or (1L shl i)
        }
        return hash
    }

    /**
     * Difference hash: compare each cell with the one to its right on a 9×8
     * grid. Encodes brightness *gradients*, so a shift in exposure or colour
     * leaves the bits alone.
     */
    fun dHash(gray: IntArray): Long {
        val cells = downscale(gray, GRID, 9, 8)
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                if (cells[y * 9 + x] > cells[y * 9 + x + 1]) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }

    /**
     * Perceptual hash: the lowest 8×8 block of the 2D DCT-II, thresholded
     * against its own median. The transform is separable, so only the 8
     * frequencies each pass needs are computed (about 10k multiplies instead of
     * the naive 1M) — which matters when a pass runs over thousands of files.
     *
     * The DC term is forced to 0 before the median: it is the average
     * brightness, and left in it would dominate the threshold and turn the hash
     * into "brighter than average", i.e. an expensive aHash.
     *
     * The comparison carries a tiny epsilon scaled by the DC magnitude. Without
     * it, a *flat* frame is numerically unstable: its AC coefficients are all
     * mathematically zero, so what is left is floating-point dust whose sign
     * pattern scales with brightness — the same blank wall would hash
     * differently at two exposures. Scaling the epsilon by DC puts the cut far
     * below any real signal (which is a percent or more of DC) yet far above the
     * noise floor (about 1e-16 of DC), so near-flat regions collapse to a
     * uniform hash instead of random bits.
     */
    fun pHash(gray: IntArray): Long {
        // Rows: 32 rows × 8 frequencies out of 32 samples, flat so a pass over
        // thousands of photos doesn't allocate 32 small arrays per photo.
        val rows = DoubleArray(GRID * 8)
        for (y in 0 until GRID) {
            val rowOffset = y * GRID
            val outOffset = y * 8
            for (k in 0 until 8) {
                val weights = DctCosines[k]
                var sum = 0.0
                for (x in 0 until GRID) sum += gray[rowOffset + x] * weights[x]
                rows[outOffset + k] = sum
            }
        }

        // Columns: 8 kept columns × 8 frequencies out of 32 rows.
        val coefficients = DoubleArray(BITS)
        for (k in 0 until 8) {
            for (v in 0 until 8) {
                val weights = DctCosines[v]
                var sum = 0.0
                for (y in 0 until GRID) sum += rows[y * 8 + k] * weights[y]
                coefficients[v * 8 + k] = sum
            }
        }

        val dcMagnitude = kotlin.math.abs(coefficients[0])
        coefficients[0] = 0.0
        val threshold = median(coefficients) + dcMagnitude * 1e-9
        var hash = 0L
        for (i in coefficients.indices) {
            if (coefficients[i] > threshold) hash = hash or (1L shl i)
        }
        return hash
    }

    /**
     * Wavelet hash: two levels of Haar low-pass reduce the grid to 8×8
     * approximation coefficients, thresholded against their median. Unlike
     * [aHash] the Haar averages discard the smooth gradient across a frame and
     * keep the high-frequency structure, so a slightly reframed copy still
     * lands on the same bits.
     */
    fun wHash(gray: IntArray): Long {
        var current = downscale(gray, GRID, 16, 16)
        var size = 16
        while (size > 8) {
            val next = size / 2
            val reduced = IntArray(next * next)
            for (y in 0 until next) {
                for (x in 0 until next) {
                    val a = current[(y * 2) * size + x * 2]
                    val b = current[(y * 2) * size + x * 2 + 1]
                    val c = current[(y * 2 + 1) * size + x * 2]
                    val d = current[(y * 2 + 1) * size + x * 2 + 1]
                    reduced[y * next + x] = (a + b + c + d) / 4
                }
            }
            current = reduced
            size = next
        }

        val values = DoubleArray(BITS) { current[it].toDouble() }
        values[0] = 0.0
        val threshold = median(values)
        var hash = 0L
        for (i in values.indices) {
            if (values[i] > threshold) hash = hash or (1L shl i)
        }
        return hash
    }

    /**
     * Focus measure: variance of the Laplacian over the grid. A sharp photo has
     * strong second derivatives at edges; a blurry one is flat, so this is the
     * tie-breaker when two duplicates have the same resolution.
     */
    fun sharpness(gray: IntArray): Double {
        val edge = GRID - 1
        var sum = 0.0
        var sumSquares = 0.0
        var count = 0
        for (y in 1 until edge) {
            for (x in 1 until edge) {
                val i = y * GRID + x
                val laplacian = (4 * gray[i] - gray[i - 1] - gray[i + 1] -
                    gray[i - GRID] - gray[i + GRID]).toDouble()
                sum += laplacian
                sumSquares += laplacian * laplacian
                count++
            }
        }
        if (count == 0) return 0.0
        val mean = sum / count
        return (sumSquares / count) - (mean * mean)
    }

    /** Number of differing bits between two hashes (0 = identical, 64 = opposite). */
    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** Share of matching bits, as a 0–100 percentage for display. */
    fun similarityPercent(a: Long, b: Long): Int {
        val matching = BITS - hamming(a, b)
        return (matching * 100 + BITS / 2) / BITS
    }

    /** Lower median of [values]; mutates nothing the caller keeps. */
    private fun median(values: DoubleArray): Double {
        val sorted = values.copyOf()
        sorted.sort()
        return sorted[sorted.size / 2]
    }

    /**
     * Box-filter downscale to an arbitrary target size. Box averaging (rather
     * than point sampling) is what makes the hash stable: dropping pixels would
     * make the bits depend on which samples happened to land on edges.
     */
    private fun downscale(gray: IntArray, from: Int, toWidth: Int, toHeight: Int): IntArray {
        // Horizontal pass: from×from -> toWidth×from.
        val horizontal = IntArray(toWidth * from)
        for (y in 0 until from) {
            val rowOffset = y * from
            for (x in 0 until toWidth) {
                val start = x * from / toWidth
                val end = ((x + 1) * from / toWidth).coerceAtLeast(start + 1)
                var sum = 0
                for (sx in start until end) sum += gray[rowOffset + sx]
                horizontal[y * toWidth + x] = sum / (end - start)
            }
        }

        if (toHeight == from) return horizontal

        // Vertical pass: toWidth×from -> toWidth×toHeight.
        val out = IntArray(toWidth * toHeight)
        for (y in 0 until toHeight) {
            val start = y * from / toHeight
            val end = ((y + 1) * from / toHeight).coerceAtLeast(start + 1)
            for (x in 0 until toWidth) {
                var sum = 0
                for (sy in start until end) sum += horizontal[sy * toWidth + x]
                out[y * toWidth + x] = sum / (end - start)
            }
        }
        return out
    }

    /**
     * Rec. 601 luma of packed ARGB pixels, in place. Integer math keeps a full
     * library pass off the floating-point unit.
     */
    fun grayFromArgb(argb: IntArray): IntArray {
        val gray = IntArray(argb.size)
        for (i in argb.indices) {
            val color = argb[i]
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF
            gray[i] = (red * 299 + green * 587 + blue * 114) / 1000
        }
        return gray
    }

    /**
     * Quality score used to pick which member of a duplicate group to keep.
     *
     * Resolution dominates by design: given a full-size original and a
     * messenger-compressed copy, the user means the original even if the copy
     * looks slightly crisper on a thumbnail. Sharpness breaks ties between
     * same-size copies, and bytes-per-pixel catches a heavier re-encode of the
     * same dimensions.
     */
    fun qualityScore(width: Int, height: Int, bytes: Long, sharpness: Double): Double {
        val pixels = width.toLong() * height.toLong()
        val resolution = if (pixels <= 0L) 0.0 else ln(1.0 + pixels / 10_000.0)
        val detail = ln(1.0 + sharpness.coerceAtLeast(0.0))
        val weight = ln(1.0 + bytes.coerceAtLeast(0L) / 50_000.0)
        return resolution * 3.0 + detail * 0.5 + weight * 0.2
    }
}
