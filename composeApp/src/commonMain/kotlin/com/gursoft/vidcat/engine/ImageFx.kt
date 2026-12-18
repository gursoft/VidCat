package com.gursoft.vidcat.engine

import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import com.gursoft.vidcat.model.ChromaKey
import com.gursoft.vidcat.model.ColorAdjust
import com.gursoft.vidcat.model.FilterPreset
import com.gursoft.vidcat.platform.Platform
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Green / blue screen keying on the CPU, done once per decoded frame and cached with it. */
object Chroma {
    fun apply(platform: Platform, src: ImageBitmap, key: ChromaKey): ImageBitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.readPixels(px, 0, 0, w, h)
        val kr = ((key.color shr 16) and 0xFF).toInt()
        val kg = ((key.color shr 8) and 0xFF).toInt()
        val kb = (key.color and 0xFF).toInt()
        val kCb = cb(kr, kg, kb)
        val kCr = cr(kr, kg, kb)
        val lo = key.similarity * 0.5f
        val hi = lo + max(0.001f, key.smoothness * 0.5f)
        val greenKey = kg >= kr && kg >= kb
        val blueKey = !greenKey && kb >= kr
        for (i in px.indices) {
            val c = px[i]
            var r = (c shr 16) and 0xFF
            var g = (c shr 8) and 0xFF
            var b = c and 0xFF
            val dCb = cb(r, g, b) - kCb
            val dCr = cr(r, g, b) - kCr
            val d = sqrt(dCb * dCb + dCr * dCr)
            val a = when {
                d <= lo -> 0f
                d >= hi -> 1f
                else -> (d - lo) / (hi - lo)
            }
            if (a <= 0f) {
                px[i] = 0
                continue
            }
            // Spill suppression: pull the key channel down toward the other two.
            if (key.spill > 0f) {
                if (greenKey) {
                    val limit = max(r, b)
                    if (g > limit) g = (g - (g - limit) * key.spill).toInt()
                } else if (blueKey) {
                    val limit = max(r, g)
                    if (b > limit) b = (b - (b - limit) * key.spill).toInt()
                } else {
                    val limit = max(g, b)
                    if (r > limit) r = (r - (r - limit) * key.spill).toInt()
                }
            }
            val alpha = (((c ushr 24) and 0xFF) * a).toInt()
            px[i] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }
        return platform.pixelsToImage(px, w, h)
    }

    private fun cb(r: Int, g: Int, b: Int) = (-0.168736f * r - 0.331264f * g + 0.5f * b) / 255f
    private fun cr(r: Int, g: Int, b: Int) = (0.5f * r - 0.418688f * g - 0.081312f * b) / 255f

    /** Color of a pixel at fractional position, used by the eyedropper. */
    fun sample(bmp: ImageBitmap, fx: Float, fy: Float): Long {
        val x = (fx * bmp.width).toInt().coerceIn(0, bmp.width - 1)
        val y = (fy * bmp.height).toInt().coerceIn(0, bmp.height - 1)
        val px = IntArray(1)
        bmp.readPixels(px, x, y, 1, 1)
        return (px[0].toLong() and 0xFFFFFF) or 0xFF000000
    }
}

/** Filters and manual adjustments as one color matrix. */
object Looks {
    private data class Base(val b: Float = 0f, val c: Float = 0f, val s: Float = 0f, val w: Float = 0f, val tint: Float = 0f)

    private fun base(p: FilterPreset) = when (p) {
        FilterPreset.None -> Base()
        FilterPreset.Vivid -> Base(c = 0.12f, s = 0.4f)
        FilterPreset.Cinematic -> Base(b = -0.03f, c = 0.18f, s = -0.15f, w = 0.08f, tint = -0.05f)
        FilterPreset.Warm -> Base(w = 0.35f, s = 0.08f)
        FilterPreset.Cool -> Base(w = -0.35f)
        FilterPreset.Vintage -> Base(b = 0.04f, c = -0.12f, s = -0.35f, w = 0.3f)
        FilterPreset.Fade -> Base(b = 0.08f, c = -0.28f, s = -0.2f)
        FilterPreset.Mono -> Base(s = -1f)
        FilterPreset.Noir -> Base(c = 0.4f, s = -1f, b = -0.04f)
        FilterPreset.Golden -> Base(b = 0.03f, s = 0.2f, w = 0.5f)
        FilterPreset.TealOrange -> Base(c = 0.15f, s = 0.12f, w = 0.18f, tint = -0.1f)
        FilterPreset.Pastel -> Base(b = 0.08f, c = -0.2f, s = -0.15f, tint = 0.04f)
        FilterPreset.Drama -> Base(b = -0.05f, c = 0.45f, s = 0.1f)
        FilterPreset.Sepia -> Base(b = 0.02f, s = -0.8f, w = 0.45f)
        FilterPreset.Bright -> Base(b = 0.1f, c = 0.05f, s = 0.1f)
        FilterPreset.Moody -> Base(b = -0.08f, c = 0.1f, s = -0.35f, w = -0.1f)
        FilterPreset.Night -> Base(b = -0.1f, s = -0.2f, w = -0.5f)
    }

    fun colorFilter(a: ColorAdjust): ColorFilter? {
        if (a.isIdentity) return null
        val p = base(a.filter)
        val brightness = p.b + a.brightness * 0.5f
        val contrast = 1f + (p.c + a.contrast * 0.6f).coerceIn(-0.9f, 2f)
        val saturation = (1f + p.s + a.saturation).coerceIn(0f, 3f)
        val warmth = p.w + a.warmth * 0.5f

        val sat = ColorMatrix().apply { setToSaturation(saturation) }
        val off = 255f * brightness + 128f * (1f - contrast)
        val con = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, off + warmth * 40f,
                0f, contrast, 0f, 0f, off + p.tint * 30f,
                0f, 0f, contrast, 0f, off - warmth * 40f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        sat.timesAssign(con)
        return ColorFilter.colorMatrix(sat)
    }
}

internal fun minOf3(a: Float, b: Float, c: Float) = min(a, min(b, c))
