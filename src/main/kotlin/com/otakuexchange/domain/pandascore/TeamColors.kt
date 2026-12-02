package com.otakuexchange.domain.pandascore

import kotlin.math.max
import kotlin.math.min

/**
 * Picks a team color from its logo's pixels, falling back to a stable palette
 * color for black-and-white logos. Pure logic (no I/O) so it's easy to test;
 * loading the image lives in the infra layer.
 */
object TeamColors {

    /**
     * Distinct, dark-theme-friendly colors for teams whose logo has no usable
     * color. Picked by PandaScore id, so a team always gets the same one.
     */
    val FALLBACK_PALETTE = listOf(
        "#4C8DF6", "#9B6BF2", "#2EC4B6", "#F28C38", "#E05A9A",
        "#4CAF50", "#00A8E8", "#C9A227", "#7E57C2", "#26A69A"
    )

    /** Darkest a color may be before it's lightened to stay visible on the dark site background. */
    private const val MIN_LIGHTNESS = 0.40

    fun fallbackFor(pandaScoreId: Long): String =
        FALLBACK_PALETTE[Math.floorMod(pandaScoreId, FALLBACK_PALETTE.size.toLong()).toInt()]

    /**
     * Dominant brand color of a logo, or null if it is black/white/grey only.
     *
     * [argbPixels] are sampled pixels as 0xAARRGGBB. Transparent, near-black,
     * near-white and grey pixels are ignored (backgrounds, outlines, edges).
     * The rest are grouped into coarse buckets (8 levels per channel); each
     * bucket's score is its pixel count weighted by saturation, so a vivid
     * accent can beat a dull large area, and neighbouring buckets are added in
     * so gradients aren't split. The winner's average color is returned.
     */
    fun dominantColor(argbPixels: IntArray): String? {
        data class Bucket(var count: Int = 0, var weight: Double = 0.0, var r: Long = 0, var g: Long = 0, var b: Long = 0)
        val buckets = HashMap<Int, Bucket>()

        for (p in argbPixels) {
            val a = p ushr 24
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (a < 128) continue
            val hi = max(r, max(g, b))
            val lo = min(r, min(g, b))
            if (hi < 40 || lo > 215 || hi - lo < 40) continue
            val saturation = (hi - lo) / hi.toDouble()
            val key = ((r shr 5) shl 6) or ((g shr 5) shl 3) or (b shr 5)
            val bucket = buckets.getOrPut(key) { Bucket() }
            bucket.count++
            bucket.weight += 0.5 + saturation
            bucket.r += r; bucket.g += g; bucket.b += b
        }
        if (buckets.isEmpty()) return null

        fun neighbours(key: Int): List<Int> {
            val r = key shr 6; val g = (key shr 3) and 7; val b = key and 7
            val out = mutableListOf<Int>()
            for (dr in -1..1) for (dg in -1..1) for (db in -1..1) {
                val nr = r + dr; val ng = g + dg; val nb = b + db
                if (nr in 0..7 && ng in 0..7 && nb in 0..7) out += (nr shl 6) or (ng shl 3) or nb
            }
            return out
        }

        val winnerKey = buckets.keys.maxBy { key -> neighbours(key).sumOf { buckets[it]?.weight ?: 0.0 } }
        val w = buckets.getValue(winnerKey)
        return ensureVisible((w.r / w.count).toInt(), (w.g / w.count).toInt(), (w.b / w.count).toInt())
    }

    /** Lighten colors too dark to read on the site's near-black background. */
    internal fun ensureVisible(r: Int, g: Int, b: Int): String {
        val (h, s, l) = rgbToHsl(r, g, b)
        val (nr, ng, nb) = if (l < MIN_LIGHTNESS) hslToRgb(h, s, MIN_LIGHTNESS) else Triple(r, g, b)
        return "#%02X%02X%02X".format(nr, ng, nb)
    }

    private fun rgbToHsl(r: Int, g: Int, b: Int): Triple<Double, Double, Double> {
        val rf = r / 255.0; val gf = g / 255.0; val bf = b / 255.0
        val hi = max(rf, max(gf, bf)); val lo = min(rf, min(gf, bf))
        val l = (hi + lo) / 2
        if (hi == lo) return Triple(0.0, 0.0, l)
        val d = hi - lo
        val s = if (l > 0.5) d / (2 - hi - lo) else d / (hi + lo)
        val h = when (hi) {
            rf -> ((gf - bf) / d + (if (gf < bf) 6 else 0))
            gf -> (bf - rf) / d + 2
            else -> (rf - gf) / d + 4
        } / 6
        return Triple(h, s, l)
    }

    private fun hslToRgb(h: Double, s: Double, l: Double): Triple<Int, Int, Int> {
        if (s == 0.0) { val v = (l * 255).toInt(); return Triple(v, v, v) }
        val q = if (l < 0.5) l * (1 + s) else l + s - l * s
        val p = 2 * l - q
        fun hue(tIn: Double): Double {
            var t = tIn
            if (t < 0) t += 1.0
            if (t > 1) t -= 1.0
            return when {
                t < 1.0 / 6 -> p + (q - p) * 6 * t
                t < 1.0 / 2 -> q
                t < 2.0 / 3 -> p + (q - p) * (2.0 / 3 - t) * 6
                else -> p
            }
        }
        fun ch(v: Double) = (v * 255).toInt().coerceIn(0, 255)
        return Triple(ch(hue(h + 1.0 / 3)), ch(hue(h)), ch(hue(h - 1.0 / 3)))
    }
}
