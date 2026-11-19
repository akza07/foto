package fool.akza.foto.data.thumbnails

import android.graphics.Bitmap
import android.util.LruCache

/**
 * `android.graphics` glue for [BlurHash]: derive a hash from a decoded bitmap and
 * decode a hash back into a bitmap a tile can draw.
 *
 * Both directions are cheap by construction — the encoder averages the image
 * down to 32×32 first (a full-size photo is never walked), and a decode is a
 * 4×3 cosine transform over a small raster — but tiles decode on the
 * composition thread, so the results are cached. The cache is keyed by the hash
 * string itself, which makes it shared safely across tiles showing the same
 * photo (folder cover + grid tile) and self-invalidating when a file changes
 * (the key changes with the thumbnail key).
 */
object BlurHashBitmaps {

    /** Longest edge fed to the encoder. Colors survive 32px; detail does not. */
    private const val ENCODE_SIZE = 32

    /**
     * Longest edge of a decoded placeholder. A blurred gradient is smooth, so a
     * 48px raster stretched over a 160dp tile stays gradient-looking (bilinear
     * upscale) while costing ~9 KB per cached bitmap.
     */
    private const val DECODE_SIZE = 48

    /**
     * Decoded placeholders retained. A screenful is ~30 tiles; this holds a few
     * screens so scrolling back up does not re-run the transform, while the
     * bitmap budget stays around 1.2 MB.
     */
    private const val MAX_CACHED = 128

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHED) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    /**
     * Encodes [bitmap] as a blurhash, or null when it can't be read (recycled,
     * zero-sized, or an encoder failure). Safe to call with the bitmap a
     * thumbnail was just written from — it is downscaled first and never
     * recycled here, the caller owns it.
     */
    fun encode(bitmap: Bitmap): String? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        var scaled: Bitmap? = null
        return try {
            // A hardware bitmap cannot be read with getPixels(); scaling reads it
            // back through a Canvas and yields a software bitmap, so anything but
            // an already-32px software source goes through the scaler. (Coil hands
            // out hardware bitmaps by default on recent Android.)
            val readableAsIs = bitmap.width == ENCODE_SIZE &&
                bitmap.height == ENCODE_SIZE &&
                bitmap.config != Bitmap.Config.HARDWARE
            scaled = if (readableAsIs) {
                null
            } else {
                // Square drop-in: the hash is aspect-agnostic (tiles crop).
                Bitmap.createScaledBitmap(bitmap, ENCODE_SIZE, ENCODE_SIZE, true)
            }
            val source = scaled ?: bitmap
            val pixels = IntArray(ENCODE_SIZE * ENCODE_SIZE)
            source.getPixels(pixels, 0, ENCODE_SIZE, 0, 0, ENCODE_SIZE, ENCODE_SIZE)
            BlurHash.encode(pixels, ENCODE_SIZE, ENCODE_SIZE)
        } catch (_: Exception) {
            null
        } finally {
            if (scaled != null && scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    /**
     * Decodes [hash] to a small square bitmap (cached), or null when the string
     * is not a valid blurhash. Cheap enough for the composition thread: a miss
     * is a 48×48 × 12-component transform, a hit is a map lookup.
     */
    fun decode(hash: String): Bitmap? {
        if (hash.isEmpty()) return null
        cache.get(hash)?.let { if (!it.isRecycled) return it }
        val pixels = try {
            BlurHash.decode(hash, DECODE_SIZE, DECODE_SIZE)
        } catch (_: Exception) {
            null
        } ?: return null
        return try {
            val bitmap = Bitmap.createBitmap(pixels, DECODE_SIZE, DECODE_SIZE, Bitmap.Config.ARGB_8888)
            cache.put(hash, bitmap)
            bitmap
        } catch (_: Exception) {
            null
        }
    }

    /** Drops every decoded placeholder (cache clear / generation bump). */
    fun clear() {
        cache.evictAll()
    }
}
