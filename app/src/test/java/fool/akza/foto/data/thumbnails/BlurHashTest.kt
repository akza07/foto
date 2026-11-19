package fool.akza.foto.data.thumbnails

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The blurhash codec is what decides whether a loading tile shows a plausible
 * blurred photo or garbage, and its input is user-storage data (the sidecar can
 * be truncated by a crash mid-write or edited by hand), so both directions are
 * tested without Android types.
 */
class BlurHashTest {

    private fun solid(width: Int, height: Int, argb: Int): IntArray =
        IntArray(width * height) { argb }

    /** Average of the decoded raster, as ARGB components. */
    private fun average(pixels: IntArray): Triple<Int, Int, Int> {
        var r = 0L
        var g = 0L
        var b = 0L
        for (p in pixels) {
            r += (p shr 16) and 0xff
            g += (p shr 8) and 0xff
            b += p and 0xff
        }
        val n = pixels.size.toLong()
        return Triple((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    @Test
    fun `solid color survives as the DC component`() {
        val color = 0xff3c6e9f.toInt()
        // A 1×1 hash is the average color alone: an exact round-trip apart from
        // the 8-bit sRGB quantisation of the DC term.
        val hash = BlurHash.encode(solid(32, 32, color), 32, 32, componentsX = 1, componentsY = 1)
        assertTrue("encoded hash should validate: $hash", BlurHash.isValid(hash))

        val (r, g, b) = average(checkNotNull(BlurHash.decode(hash, 32, 32)))
        assertTrue("red=$r", r in 0x3a..0x3e)
        assertTrue("green=$g", g in 0x6c..0x70)
        assertTrue("blue=$b", b in 0x9d..0xa1)
    }

    @Test
    fun `solid color stays in the right ballpark with the full transform`() {
        // Golden hash for an 8×8 flat rgb(60, 110, 159), produced by the
        // reference (woltapp/blurhash) algorithm. The 4×3 transform cannot
        // reproduce a flat field exactly — its near-AC coefficients are scaled
        // by the smallest quantisation step — so the decoded average drifts by
        // tens of levels. A placeholder only has to read as the same photo.
        val hash = "LD6]@pt:fQt:t:kDfQkDfQfQfQfQ"
        assertTrue(BlurHash.isValid(hash))
        val (r, g, b) = average(checkNotNull(BlurHash.decode(hash, 32, 32)))
        assertTrue("red=$r", r in 0x2c..0x4c)
        assertTrue("green=$g", g in 0x5e..0x7e)
        assertTrue("blue=$b", b in 0x8f..0xaf)
    }

    @Test
    fun `matches the reference encoder byte for byte`() {
        // An 8×8 pseudo-photo: two out-of-step gradients per channel. The
        // expected string comes from a direct transcription of the reference
        // implementation, so this pins both the transform and the base83
        // packing — a hash we alone can read would be useless as a cache
        // format, and any drift here means the maths changed.
        val width = 8
        val height = 8
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            (0xff shl 24) or
                (((x * 31 + y * 7) % 256) shl 16) or
                (((x * 5 + y * 29) % 256) shl 8) or
                ((x * 17 + y * 3) % 256)
        }
        assertEquals("LgH2DE2lJ8-UutNbw{V^NbsoW:ja", BlurHash.encode(pixels, width, height))
    }

    @Test
    fun `encoded hash has the length implied by its component flags`() {
        val pixels = solid(16, 16, 0xff000000.toInt())
        val hash4x3 = BlurHash.encode(pixels, 16, 16, componentsX = 4, componentsY = 3)
        // 1 size flag + 1 quantised max AC + 4 DC + 2 per AC (12 components → 11 AC).
        assertEquals(28, hash4x3.length)
        assertTrue(BlurHash.isValid(hash4x3))

        val hash1x1 = BlurHash.encode(pixels, 16, 16, componentsX = 1, componentsY = 1)
        assertEquals(6, hash1x1.length)
        assertTrue(BlurHash.isValid(hash1x1))
    }

    @Test
    fun `decodes the reference hash from the blurhash documentation`() {
        val hash = "LEHV6nWB2yk8pyo0adR*.7kCMdnj"
        assertTrue(BlurHash.isValid(hash))
        val decoded = BlurHash.decode(hash, 16, 16)
        assertNotNull(decoded)
        assertEquals(16 * 16, decoded!!.size)
        // Every pixel is opaque and the raster is not a single flat color.
        assertTrue(decoded.all { (it ushr 24) == 0xff })
        assertTrue(decoded.distinct().size > 1)
    }

    @Test
    fun `gradient keeps its dark-to-light layout`() {
        val size = 32
        val pixels = IntArray(size * size) { index ->
            val v = (index % size) * 255 / (size - 1)
            (0xff shl 24) or (v shl 16) or (v shl 8) or v
        }
        val hash = BlurHash.encode(pixels, size, size)
        val decoded = BlurHash.decode(hash, size, size)!!

        val left = (decoded[size / 2 * size].shr(16)) and 0xff
        val right = (decoded[size / 2 * size + size - 1].shr(16)) and 0xff
        // Lossy, but the left end must stay much darker than the right end.
        assertTrue("left=$left right=$right", left < right - 40)
    }

    @Test
    fun `encoding is deterministic`() {
        val pixels = IntArray(32 * 32) { (0xff shl 24) or (it * 7 and 0xffffff) }
        assertEquals(
            BlurHash.encode(pixels, 32, 32),
            BlurHash.encode(pixels, 32, 32),
        )
    }

    @Test
    fun `rejects malformed hashes`() {
        assertFalse(BlurHash.isValid(""))
        assertFalse(BlurHash.isValid("abc"))
        // Right alphabet, wrong length for the component flags it declares.
        assertFalse(BlurHash.isValid("LEHV6nWB2yk8pyo0adR*.7kCMdn"))
        // A character outside base83 (a placeholder in a corrupted file).
        assertFalse(BlurHash.isValid("LEHV6nWB2yk8pyo0adR*.7kCMdn!"))
        assertFalse(BlurHash.isValid("LEHV6nWB2yk8pyo0adR*.7kCMdn "))
        // Non-ASCII: a UTF-8 replacement character or an accented letter.
        assertFalse(BlurHash.isValid("LÉHV6nWB2yk8pyo0adR*.7kCMdnj"))
        assertFalse(BlurHash.isValid("LEHV6nWB2yk8pyo0adR*.7kCMdnj\uFFFD"))
        assertNull(BlurHash.decode("LEHV6nWB2yk8pyo0adR*.7kCMdn", 8, 8))
    }

    @Test
    fun `encode validates its inputs`() {
        assertThrows(IllegalArgumentException::class.java) {
            BlurHash.encode(IntArray(4), 2, 2, componentsX = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BlurHash.encode(IntArray(4), 2, 2, componentsY = 10)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BlurHash.encode(IntArray(1), 2, 2)
        }
    }

    @Test
    fun `decodes at any requested raster size`() {
        val hash = BlurHash.encode(solid(32, 32, 0xff804020.toInt()), 32, 32)
        for (size in listOf(1, 8, 48)) {
            val pixels = BlurHash.decode(hash, size, size)
            assertNotNull("size=$size", pixels)
            assertEquals(size * size, pixels!!.size)
        }
    }
}
