package fool.akza.foto.data.similarity

import androidx.annotation.StringRes
import fool.akza.foto.R

/**
 * Which perceptual-hash family the similarity index compares photos with.
 *
 * Every algorithm boils an image down to 64 bits, so storage, indexing and
 * grouping are shared and only the bit derivation differs. The right choice is
 * a matter of which edits the user cares about: [PHASH] survives re-encoding and
 * resizing best, [DHASH] tolerates exposure and colour shifts, [AHASH] is the
 * cheapest and most forgiving of small crops, and [WHASH] ignores smooth
 * gradients while keeping edges.
 *
 * All four hashes for a photo are computed from a single decode and stored
 * together, so switching the algorithm re-groups the library immediately
 * instead of re-reading every file.
 */
enum class SimilarityAlgorithm(
    @param:StringRes val labelRes: Int,
    @param:StringRes val descriptionRes: Int,
) {
    /** 2D DCT, keeping the lowest 8×8 frequencies. The default. */
    PHASH(
        R.string.similarity_algorithm_phash,
        R.string.similarity_algorithm_phash_detail,
    ),

    /** Difference of neighbouring pixels: captures structure, not brightness. */
    DHASH(
        R.string.similarity_algorithm_dhash,
        R.string.similarity_algorithm_dhash_detail,
    ),

    /** Thresholded pixel average. Fastest, and the most forgiving of crops. */
    AHASH(
        R.string.similarity_algorithm_ahash,
        R.string.similarity_algorithm_ahash_detail,
    ),

    /** Haar wavelet low-pass: edges without the smooth-gradient noise. */
    WHASH(
        R.string.similarity_algorithm_whash,
        R.string.similarity_algorithm_whash_detail,
    ),
}

/**
 * How far apart two hashes may be and still count as the same photo, expressed
 * as a Hamming distance in bits out of 64.
 *
 * Exposed as three presets rather than a free slider: the usable range is
 * narrow (below ~4 bits unrelated photos start colliding, above ~18 nothing
 * matches), and the rest of the app has no numeric-input control to match.
 */
enum class SimilaritySensitivity(
    @param:StringRes val labelRes: Int,
    @param:StringRes val descriptionRes: Int,
    val maxDistance: Int,
) {
    STRICT(
        R.string.similarity_sensitivity_strict,
        R.string.similarity_sensitivity_strict_detail,
        6,
    ),
    BALANCED(
        R.string.similarity_sensitivity_balanced,
        R.string.similarity_sensitivity_balanced_detail,
        10,
    ),
    LOOSE(
        R.string.similarity_sensitivity_loose,
        R.string.similarity_sensitivity_loose_detail,
        14,
    ),
}
