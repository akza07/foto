package fool.akza.foto.data.thumbnails

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * BlurHash codec (encode + decode) over raw ARGB pixels, no Android types.
 *
 * A blurhash is a ~28 character string that describes a 4×3 cosine transform of
 * a photo: it is the color/light structure of the image compressed into a
 * handful of numbers. Rendering one costs a few thousand multiplies, so a tile
 * can paint the *shape and color* of a photo on its first frame and swap in the
 * real thumbnail a moment later — that is what replaces the black tile a cold
 * grid shows while its thumbnails decode.
 *
 * Kept free of `android.graphics` so the codec is unit-testable on the JVM; the
 * Bitmap glue lives in [BlurHashBitmaps].
 *
 * Reference: https://github.com/woltapp/blurhash — this is a direct port of the
 * reference encoder/decoder (linear-light sRGB, base83 packing, 1..9 components
 * per axis).
 */
object BlurHash {

    /**
     * 4×3 components: enough to keep the color layout and a soft gradient, few
     * enough that the string stays short and the decode stays trivial. A tile
     * is a blur anyway, more components would only add bits.
     */
    const val DEFAULT_COMPONENTS_X = 4
    const val DEFAULT_COMPONENTS_Y = 3

    private const val MIN_COMPONENTS = 1
    private const val MAX_COMPONENTS = 9

    /**
     * Header (2 chars) + DC (4) + 2 chars per AC coefficient. Used to validate a
     * decoded string without parsing further.
     */
    private const val MIN_LENGTH = 6

    private const val BASE83_CHARS =
        "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~"

    /** Char code → base83 digit, -1 for anything outside the alphabet. */
    private val base83Digits = IntArray(128) { -1 }.also { table ->
        BASE83_CHARS.forEachIndexed { index, c -> table[c.code] = index }
    }

    /**
     * Encodes [pixels] (ARGB, row-major, `width * height` long) as a blurhash.
     *
     * The caller is expected to hand over a *small* image (32×32 is plenty, see
     * [BlurHashBitmaps.encode]); the transform is O(pixels × components).
     */
    fun encode(
        pixels: IntArray,
        width: Int,
        height: Int,
        componentsX: Int = DEFAULT_COMPONENTS_X,
        componentsY: Int = DEFAULT_COMPONENTS_Y,
    ): String {
        require(width > 0 && height > 0) { "empty image" }
        require(pixels.size >= width * height) { "pixel buffer too small" }
        require(componentsX in MIN_COMPONENTS..MAX_COMPONENTS) { "componentsX=$componentsX" }
        require(componentsY in MIN_COMPONENTS..MAX_COMPONENTS) { "componentsY=$componentsY" }

        val factors = ArrayList<FloatArray>(componentsX * componentsY)
        for (y in 0 until componentsY) {
            for (x in 0 until componentsX) {
                factors += basisFactor(pixels, width, height, x, y)
            }
        }

        // The DC term is the average color; everything after it is an AC
        // coefficient scaled by the largest one so 18 base83 digits per value
        // covers the dynamic range.
        val dc = factors[0]
        var maxAc = 0f
        for (index in 1 until factors.size) {
            val f = factors[index]
            maxAc = maxOf(maxAc, abs(f[0]), abs(f[1]), abs(f[2]))
        }
        val quantisedMaxAc = floor(maxAc * 166f - 0.5f).toInt().coerceIn(0, 82)
        val maximumValue = (quantisedMaxAc + 1) / 166f

        val out = StringBuilder(MIN_LENGTH + 2 * (componentsX * componentsY - 1))
        out.append(char83((componentsX - 1) + (componentsY - 1) * 9))
        out.append(char83(quantisedMaxAc))
        append83(out, encodeDc(dc), 4)
        for (index in 1 until factors.size) {
            append83(out, encodeAc(factors[index], maximumValue), 2)
        }
        return out.toString()
    }

    /**
     * Decodes [hash] into an ARGB pixel buffer of [width] × [height], or null
     * when the string is not a valid blurhash. [punch] scales the AC terms
     * (1 = faithful, >1 = more contrast); the tiles use the default.
     */
    fun decode(hash: String, width: Int, height: Int, punch: Float = 1f): IntArray? {
        if (!isValid(hash)) return null
        require(width > 0 && height > 0)

        var pointer = 0
        val sizeFlag = decode83(hash, 0, 1)
        val componentsY = sizeFlag / 9 + 1
        val componentsX = sizeFlag % 9 + 1
        val quantisedMaxAc = decode83(hash, 1, 2)
        val maximumValue = (quantisedMaxAc + 1) / 166f * punch

        val colors = FloatArray(componentsX * componentsY * 3)
        val dc = decode83(hash, 2, 6)
        colors[0] = srgbToLinear((dc shr 16) and 0xff)
        colors[1] = srgbToLinear((dc shr 8) and 0xff)
        colors[2] = srgbToLinear(dc and 0xff)

        pointer = MIN_LENGTH
        for (index in 1 until componentsX * componentsY) {
            val value = decode83(hash, pointer, pointer + 2)
            pointer += 2
            // Each channel is a signed value in -9..9 that the encoder scaled
            // by 9 (see [quantiseAc]); take it back to -1..1 before squaring.
            val r = (value / (19 * 19) - 9) / 9f
            val g = (value / 19 % 19 - 9) / 9f
            val b = (value % 19 - 9) / 9f
            colors[index * 3] = signPow(r, 2f) * maximumValue
            colors[index * 3 + 1] = signPow(g, 2f) * maximumValue
            colors[index * 3 + 2] = signPow(b, 2f) * maximumValue
        }

        // Basis is separable, so the cosine tables come out once per axis
        // instead of once per (pixel, component) pair.
        val cosX = Array(componentsX) { i -> FloatArray(width) { x -> cos(PI * i * x / width).toFloat() } }
        val cosY = Array(componentsY) { j -> FloatArray(height) { y -> cos(PI * j * y / height).toFloat() } }

        val pixels = IntArray(width * height)
        var p = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                var r = 0f
                var g = 0f
                var b = 0f
                var index = 0
                for (j in 0 until componentsY) {
                    val by = cosY[j][y]
                    for (i in 0 until componentsX) {
                        val basis = cosX[i][x] * by
                        r += colors[index] * basis
                        g += colors[index + 1] * basis
                        b += colors[index + 2] * basis
                        index += 3
                    }
                }
                pixels[p++] = (0xff shl 24) or
                    (linearToSrgb(r) shl 16) or
                    (linearToSrgb(g) shl 8) or
                    linearToSrgb(b)
            }
        }
        return pixels
    }

    /**
     * True when [hash] is a well-formed blurhash: valid base83 characters and a
     * length that matches the component flags in its header. Guards the decode
     * against corrupt sidecar files, which are user-storage data and can be
     * truncated or hand-edited.
     */
    fun isValid(hash: String): Boolean {
        if (hash.length < MIN_LENGTH) return false
        for (c in hash) {
            if (c.code >= 128 || base83Digits[c.code] < 0) return false
        }
        val sizeFlag = decode83(hash, 0, 1)
        val componentsX = sizeFlag % 9 + 1
        val componentsY = sizeFlag / 9 + 1
        return hash.length == MIN_LENGTH + 2 * (componentsX * componentsY - 1)
    }

    // ---- transform -----------------------------------------------------------

    /**
     * One coefficient: the average of `basis * linear color` over the image,
     * times 2 for every term but DC (the reference encoder's normalisation, so
     * that decode can use the plain basis functions).
     */
    private fun basisFactor(
        pixels: IntArray,
        width: Int,
        height: Int,
        componentX: Int,
        componentY: Int,
    ): FloatArray {
        var r = 0.0
        var g = 0.0
        var b = 0.0
        val stepX = PI * componentX / width
        val stepY = PI * componentY / height
        for (y in 0 until height) {
            val cosY = cos(stepY * y)
            val row = y * width
            for (x in 0 until width) {
                val basis = cos(stepX * x) * cosY
                val color = pixels[row + x]
                r += basis * srgbToLinear((color shr 16) and 0xff)
                g += basis * srgbToLinear((color shr 8) and 0xff)
                b += basis * srgbToLinear(color and 0xff)
            }
        }
        val normalisation = if (componentX == 0 && componentY == 0) 1.0 else 2.0
        val count = (width * height).toDouble()
        return floatArrayOf(
            (normalisation * r / count).toFloat(),
            (normalisation * g / count).toFloat(),
            (normalisation * b / count).toFloat(),
        )
    }

    private fun encodeDc(color: FloatArray): Int =
        (linearToSrgb(color[0]) shl 16) or
            (linearToSrgb(color[1]) shl 8) or
            linearToSrgb(color[2])

    private fun encodeAc(color: FloatArray, maximumValue: Float): Int {
        if (maximumValue <= 0f) return 0
        val r = quantiseAc(color[0] / maximumValue)
        val g = quantiseAc(color[1] / maximumValue)
        val b = quantiseAc(color[2] / maximumValue)
        return r * 19 * 19 + g * 19 + b
    }

    private fun quantiseAc(value: Float): Int =
        floor(signPow(value, 0.5f) * 9f + 9.5f).toInt().coerceIn(0, 18)

    private fun signPow(value: Float, exponent: Float): Float =
        sign(value) * abs(value).pow(exponent)

    // ---- transfer function ---------------------------------------------------

    /** sRGB (0..255) → linear light (0..1). */
    private fun srgbToLinear(value: Int): Float {
        val v = value / 255f
        return if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

    /** Linear light (0..1) → sRGB (0..255). */
    private fun linearToSrgb(value: Float): Int {
        val v = value.coerceIn(0f, 1f)
        val s = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
        return (s * 255f).roundToInt().coerceIn(0, 255)
    }

    // ---- base83 --------------------------------------------------------------

    private fun char83(digit: Int): Char = BASE83_CHARS[digit.coerceIn(0, 82)]

    private fun append83(out: StringBuilder, value: Int, length: Int) {
        var v = value
        val chars = CharArray(length)
        for (i in length - 1 downTo 0) {
            chars[i] = BASE83_CHARS[v % 83]
            v /= 83
        }
        out.append(chars)
    }

    /** Digits `[from, to)` of [hash] as an int; -1 when the range is invalid. */
    private fun decode83(hash: String, from: Int, to: Int): Int {
        var value = 0
        for (index in from until to) {
            if (index < 0 || index >= hash.length) return -1
            val digit = base83Digits[hash[index].code]
            if (digit < 0) return -1
            value = value * 83 + digit
        }
        return value
    }
}
