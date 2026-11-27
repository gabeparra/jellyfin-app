package dev.gabeparra.shieldfin.ui.components

import android.graphics.Bitmap
import android.util.LruCache
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.withSign

/**
 * Decodes the BlurHash strings Jellyfin sends with every image tag into a tiny
 * bitmap, so a card shows the image's colors the moment it appears instead of a
 * grey box. (Algorithm: https://github.com/woltapp/blurhash)
 */
object BlurHash {
    private const val CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~"
    private val cache = LruCache<String, Bitmap>(256)

    fun bitmap(hash: String, width: Int = 32, height: Int = 32): Bitmap? {
        val key = "$hash/$width/$height"
        cache.get(key)?.let { return it }
        val pixels = decode(hash, width, height) ?: return null
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).also { cache.put(key, it) }
    }

    /** ARGB pixels for [hash] at [width]x[height], or null if the hash is malformed. */
    fun decode(hash: String, width: Int, height: Int, punch: Float = 1f): IntArray? {
        if (hash.length < 6) return null
        val sizeFlag = decode83(hash, 0, 1) ?: return null
        val numY = sizeFlag / 9 + 1
        val numX = sizeFlag % 9 + 1
        if (hash.length != 4 + 2 * numX * numY) return null
        val quantMax = decode83(hash, 1, 2) ?: return null
        val maxValue = (quantMax + 1) / 166f * punch
        val colors = Array(numX * numY) { i ->
            if (i == 0) {
                val v = decode83(hash, 2, 6) ?: return null
                floatArrayOf(srgbToLinear(v shr 16), srgbToLinear((v shr 8) and 255), srgbToLinear(v and 255))
            } else {
                val v = decode83(hash, 4 + i * 2, 6 + i * 2) ?: return null
                floatArrayOf(
                    signedPow2((v / (19 * 19) - 9) / 9f) * maxValue,
                    signedPow2(((v / 19) % 19 - 9) / 9f) * maxValue,
                    signedPow2((v % 19 - 9) / 9f) * maxValue,
                )
            }
        }
        val cosX = Array(width) { x -> FloatArray(numX) { i -> cos(PI * x * i / width).toFloat() } }
        val cosY = Array(height) { y -> FloatArray(numY) { j -> cos(PI * y * j / height).toFloat() } }
        val out = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var r = 0f
                var g = 0f
                var b = 0f
                for (j in 0 until numY) {
                    for (i in 0 until numX) {
                        val basis = cosX[x][i] * cosY[y][j]
                        val c = colors[j * numX + i]
                        r += c[0] * basis
                        g += c[1] * basis
                        b += c[2] * basis
                    }
                }
                out[x + width * y] = (0xFF shl 24) or
                    (linearToSrgb(r) shl 16) or (linearToSrgb(g) shl 8) or linearToSrgb(b)
            }
        }
        return out
    }

    private fun decode83(s: String, from: Int, to: Int): Int? {
        var value = 0
        for (i in from until to) {
            val digit = CHARS.indexOf(s[i])
            if (digit < 0) return null
            value = value * 83 + digit
        }
        return value
    }

    private fun signedPow2(v: Float) = (v * v).withSign(v)

    private fun srgbToLinear(v: Int): Float {
        val x = v / 255f
        return if (x <= 0.04045f) x / 12.92f else ((x + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun linearToSrgb(v: Float): Int {
        val x = v.coerceIn(0f, 1f)
        val s = if (x <= 0.0031308f) x * 12.92f else 1.055f * x.pow(1 / 2.4f) - 0.055f
        return (s * 255 + 0.5f).toInt().coerceIn(0, 255)
    }
}
