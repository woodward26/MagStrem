package com.magstrem.core.common.artwork

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

enum class Corner { TOP_START, TOP_END, BOTTOM_START, BOTTOM_END }

/** Normalised rectangle (0..1). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

data class PosterLayout(
    /** Where the poster's subject is (the area overlays must avoid). */
    val focal: Box,
    /** Corner for quality badges/rating pills: the one with the least visual detail. */
    val badgeCorner: Corner,
    /** Band (top or bottom) for a studio logo / title: whichever is calmer. */
    val logoAtTop: Boolean,
    /** Black scrim alpha (0..1) needed behind white text at the badge corner to reach WCAG 4.5:1. */
    val badgeScrimAlpha: Float,
    val logoScrimAlpha: Float,
)

/**
 * Subject-aware poster composition, computed from a small downscaled copy of the image (e.g. 54×81):
 *  - saliency per pixel = local luminance contrast (gradient) + colour saturation, with a mild centre prior;
 *  - the focal box is the bounding box of the most salient ~25 % of pixels after a 3×3 blur, so isolated
 *    specks do not stretch it;
 *  - badges go to the corner region with the least saliency; the logo band to the calmer of top/bottom;
 *  - contrast: the scrim is the smallest dark overlay that gives white text a 4.5:1 contrast ratio over the
 *    region's brightest typical pixel (90th percentile luminance).
 * Pure function, no Android types: tested on the JVM.
 */
object PosterAnalyzer {
    fun analyze(argb: IntArray, w: Int, h: Int): PosterLayout {
        require(w >= 8 && h >= 8 && argb.size >= w * h)
        val lum = FloatArray(w * h) { luminance(argb[it]) }
        val sal = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val gx = lum[y * w + min(x + 1, w - 1)] - lum[y * w + max(x - 1, 0)]
            val gy = lum[min(y + 1, h - 1) * w + x] - lum[max(y - 1, 0) * w + x]
            val dx = (x + 0.5f) / w - 0.5f
            val dy = (y + 0.5f) / h - 0.5f
            val centre = 1f - 0.6f * sqrt(dx * dx + dy * dy) // 1 at the centre, ~0.57 in corners
            sal[i] = (sqrt(gx * gx + gy * gy) * 2f + saturation(argb[i]) * 0.5f) * centre
        }
        val blurred = blur(sal, w, h)
        val threshold = blurred.copyOf().also { it.sort() }[(blurred.size * 0.75).toInt()]
        var l = w; var t = h; var r = -1; var b = -1
        for (y in 0 until h) for (x in 0 until w) if (blurred[y * w + x] >= threshold && blurred[y * w + x] > 0f) {
            l = min(l, x); t = min(t, y); r = max(r, x); b = max(b, y)
        }
        val focal = if (r < 0) Box(0.25f, 0.25f, 0.75f, 0.75f) else Box(l.toFloat() / w, t.toFloat() / h, (r + 1f) / w, (b + 1f) / h)

        fun region(c: Corner): Box = when (c) {
            Corner.TOP_START -> Box(0f, 0f, CORNER_W, CORNER_H)
            Corner.TOP_END -> Box(1f - CORNER_W, 0f, 1f, CORNER_H)
            Corner.BOTTOM_START -> Box(0f, 1f - CORNER_H, CORNER_W, 1f)
            Corner.BOTTOM_END -> Box(1f - CORNER_W, 1f - CORNER_H, 1f, 1f)
        }
        // Prefer top-end (convention) when regions are about equally calm.
        val preference = listOf(Corner.TOP_END, Corner.TOP_START, Corner.BOTTOM_END, Corner.BOTTOM_START)
        val scores = preference.associateWith { mean(blurred, w, h, region(it)) }
        val calmest = scores.values.min()
        val badge = preference.first { scores.getValue(it) <= calmest * 1.15f + 1e-6f }
        val top = mean(blurred, w, h, Box(0f, 0f, 1f, BAND_H))
        val bottom = mean(blurred, w, h, Box(0f, 1f - BAND_H, 1f, 1f))
        val logoAtTop = top < bottom
        return PosterLayout(
            focal, badge, logoAtTop,
            scrimFor(lum, w, h, region(badge)),
            scrimFor(lum, w, h, if (logoAtTop) Box(0f, 0f, 1f, BAND_H) else Box(0f, 1f - BAND_H, 1f, 1f)),
        )
    }

    /** WCAG relative luminance of an sRGB colour. */
    fun luminance(argb: Int): Float {
        fun ch(v: Int): Float { val c = v / 255f; return if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat() }
        return 0.2126f * ch(argb shr 16 and 0xFF) + 0.7152f * ch(argb shr 8 and 0xFF) + 0.0722f * ch(argb and 0xFF)
    }

    /** Contrast ratio of white text over a background of luminance [l]. */
    fun contrastWithWhite(l: Float): Float = 1.05f / (l + 0.05f)

    /** Smallest black overlay alpha so white text reaches 4.5:1 over the region's 90th-percentile luminance. */
    fun scrimFor(lum: FloatArray, w: Int, h: Int, box: Box): Float {
        val values = ArrayList<Float>()
        forEach(w, h, box) { i -> values += lum[i] }
        if (values.isEmpty()) return 0f
        values.sort()
        val bright = values[(values.size * 0.9).toInt().coerceAtMost(values.size - 1)]
        if (contrastWithWhite(bright) >= 4.5f) return 0f
        // Darkening by alpha a scales luminance by (1 - a) (black overlay, linear light).
        val target = 1.05f / 4.5f - 0.05f
        return (1f - target / bright).coerceIn(0f, 0.85f)
    }

    private fun saturation(argb: Int): Float {
        val r = (argb shr 16 and 0xFF) / 255f; val g = (argb shr 8 and 0xFF) / 255f; val b = (argb and 0xFF) / 255f
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        return if (mx == 0f) 0f else (mx - mn) / mx
    }

    private fun blur(src: FloatArray, w: Int, h: Int): FloatArray = FloatArray(src.size) { i ->
        val x = i % w; val y = i / w
        var sum = 0f; var n = 0
        for (yy in max(0, y - 1)..min(h - 1, y + 1)) for (xx in max(0, x - 1)..min(w - 1, x + 1)) { sum += src[yy * w + xx]; n++ }
        sum / n
    }

    private inline fun forEach(w: Int, h: Int, box: Box, f: (Int) -> Unit) {
        val x0 = (box.left * w).toInt(); val x1 = (box.right * w).toInt().coerceAtMost(w)
        val y0 = (box.top * h).toInt(); val y1 = (box.bottom * h).toInt().coerceAtMost(h)
        for (y in y0 until y1) for (x in x0 until x1) f(y * w + x)
    }

    private fun mean(v: FloatArray, w: Int, h: Int, box: Box): Float {
        var s = 0f; var n = 0
        forEach(w, h, box) { i -> s += v[i]; n++ }
        return if (n == 0) 0f else s / n
    }


    private const val CORNER_W = 0.38f
    private const val CORNER_H = 0.16f
    private const val BAND_H = 0.2f
}
