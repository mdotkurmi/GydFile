package com.gydlab.gydfile.core.image

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Picture adjustments, as the photo editor's sliders set them. Every value is 0 when untouched;
 * most run from -1 to 1, and vignette, sharpen, grain and fade from 0 to 1.
 */
@kotlinx.serialization.Serializable
data class Adjust(
    val exposure: Float = 0f, val brightness: Float = 0f, val contrast: Float = 0f,
    val highlights: Float = 0f, val shadows: Float = 0f,
    val saturation: Float = 0f, val vibrance: Float = 0f, val warmth: Float = 0f, val tint: Float = 0f,
    val fade: Float = 0f, val vignette: Float = 0f, val sharpen: Float = 0f, val grain: Float = 0f,
    /** 0 = colour, 1 = black and white. */
    val mono: Float = 0f,
    /** 0 = none, 1 = full brown old-photo tone. */
    val sepia: Float = 0f,
) {
    val isNeutral get() = this == Adjust()
    fun scaled(k: Float) = Adjust(exposure * k, brightness * k, contrast * k, highlights * k, shadows * k, saturation * k, vibrance * k,
        warmth * k, tint * k, fade * k, vignette * k, sharpen * k, grain * k, mono * k, sepia * k)
    operator fun plus(o: Adjust) = Adjust(exposure + o.exposure, brightness + o.brightness, contrast + o.contrast, highlights + o.highlights,
        shadows + o.shadows, saturation + o.saturation, vibrance + o.vibrance, warmth + o.warmth, tint + o.tint, fade + o.fade,
        vignette + o.vignette, sharpen + o.sharpen, grain + o.grain, min(1f, mono + o.mono), min(1f, sepia + o.sepia))
}

/** Ready-made looks, like the filters in photo apps. */
enum class Look(val label: String, val adjust: Adjust) {
    ORIGINAL("Original", Adjust()),
    AUTO("Vivid", Adjust(contrast = 0.15f, saturation = 0.25f, vibrance = 0.3f, shadows = 0.1f)),
    WARM("Warm", Adjust(warmth = 0.45f, saturation = 0.08f)),
    COOL("Cool", Adjust(warmth = -0.45f, tint = -0.05f)),
    POP("Pop", Adjust(contrast = 0.3f, saturation = 0.4f, sharpen = 0.3f)),
    MONO("Mono", Adjust(mono = 1f, contrast = 0.1f)),
    NOIR("Noir", Adjust(mono = 1f, contrast = 0.5f, vignette = 0.5f, shadows = -0.2f)),
    SEPIA("Sepia", Adjust(sepia = 1f, contrast = 0.05f)),
    FADE("Fade", Adjust(fade = 0.6f, saturation = -0.2f, contrast = -0.1f)),
    VINTAGE("Vintage", Adjust(sepia = 0.35f, fade = 0.4f, vignette = 0.4f, grain = 0.25f, warmth = 0.2f)),
    DRAMA("Drama", Adjust(contrast = 0.45f, highlights = -0.35f, shadows = 0.25f, saturation = -0.1f, vignette = 0.35f, sharpen = 0.3f)),
    FILM("Film", Adjust(fade = 0.3f, grain = 0.35f, warmth = 0.12f, tint = 0.05f, contrast = 0.1f)),
    SUNSET("Golden", Adjust(warmth = 0.6f, tint = 0.12f, saturation = 0.15f, highlights = -0.15f)),
    MATTE("Matte", Adjust(fade = 0.45f, contrast = -0.2f, saturation = -0.1f)),
    BRIGHT("Bright", Adjust(exposure = 0.25f, shadows = 0.3f, vibrance = 0.2f)),
}

/** Pixel work on ARGB pixels (one Int each, as Android's Bitmap.getPixels gives them). */
object PixelOps {
    private fun clamp(v: Float) = if (v < 0f) 0f else if (v > 1f) 1f else v

    /**
     * Applies [a] in place. A big photo can be done in strips: [top] is the strip's first row in the
     * whole photo and [fullHeight] the photo's height (the vignette needs both). Sharpening is left
     * out when [withSharpen] is false, for strips; run [sharpen] with an overlap row instead.
     */
    fun adjust(px: IntArray, w: Int, h: Int, a: Adjust, seed: Long = 1L, top: Int = 0, fullHeight: Int = h, withSharpen: Boolean = true) {
        if (a.isNeutral) return
        val gain = 2f.pow(a.exposure * 1.5f)
        val contrast = 1f + a.contrast
        val cx = w / 2f; val cy = fullHeight / 2f; val maxD = sqrt(cx * cx + cy * cy).coerceAtLeast(1f)
        var rnd = (seed + top * 31L) xor 0x5DEECE66DL
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val c = px[i]
            val alpha = c ushr 24
            var r = (c shr 16 and 255) / 255f; var g = (c shr 8 and 255) / 255f; var b = (c and 255) / 255f
            r *= gain; g *= gain; b *= gain
            r += a.brightness * 0.4f; g += a.brightness * 0.4f; b += a.brightness * 0.4f
            var l = 0.299f * r + 0.587f * g + 0.114f * b
            if (a.shadows != 0f || a.highlights != 0f) {
                val lc = clamp(l)
                val d = a.shadows * 0.45f * (1 - lc) * (1 - lc) + a.highlights * 0.45f * lc * lc
                r += d; g += d; b += d
            }
            r = (r - 0.5f) * contrast + 0.5f; g = (g - 0.5f) * contrast + 0.5f; b = (b - 0.5f) * contrast + 0.5f
            r += a.warmth * 0.12f; b -= a.warmth * 0.12f
            g -= a.tint * 0.1f; r += a.tint * 0.04f; b += a.tint * 0.04f
            l = 0.299f * r + 0.587f * g + 0.114f * b
            var sat = 1f + a.saturation
            if (a.vibrance != 0f) {
                val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
                val s = if (mx <= 0f) 0f else (mx - mn) / mx
                sat += a.vibrance * (1f - clamp(s))
            }
            sat *= (1f - clamp(a.mono))
            r = l + (r - l) * sat; g = l + (g - l) * sat; b = l + (b - l) * sat
            if (a.sepia > 0f) {
                val k = clamp(a.sepia)
                val sr = 0.393f * r + 0.769f * g + 0.189f * b; val sg = 0.349f * r + 0.686f * g + 0.168f * b; val sb = 0.272f * r + 0.534f * g + 0.131f * b
                r += (sr - r) * k; g += (sg - g) * k; b += (sb - b) * k
            }
            if (a.fade > 0f) { val f = a.fade; r = r * (1 - f * 0.3f) + f * 0.12f; g = g * (1 - f * 0.3f) + f * 0.12f; b = b * (1 - f * 0.3f) + f * 0.12f }
            if (a.vignette > 0f) {
                val dx = x - cx; val dy = y + top - cy
                val d = sqrt(dx * dx + dy * dy) / maxD
                val v = 1f - a.vignette * 0.8f * clamp((d - 0.35f) / 0.65f).let { it * it }
                r *= v; g *= v; b *= v
            }
            if (a.grain > 0f) {
                rnd = (rnd * 0x5DEECE66DL + 0xBL) and ((1L shl 48) - 1)
                val n = (((rnd ushr 17).toInt() and 0xFFFF) / 65535f - 0.5f) * a.grain * 0.18f
                r += n; g += n; b += n
            }
            px[i] = (alpha shl 24) or ((clamp(r) * 255f + 0.5f).toInt() shl 16) or ((clamp(g) * 255f + 0.5f).toInt() shl 8) or (clamp(b) * 255f + 0.5f).toInt()
        }
        if (withSharpen && a.sharpen > 0f) sharpen(px, w, h, a.sharpen)
    }

    /** Unsharp mask with a 3×3 blur. */
    fun sharpen(px: IntArray, w: Int, h: Int, amount: Float) {
        if (amount <= 0f || w < 3 || h < 3) return
        val src = px.copyOf()
        val k = amount * 1.5f
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            var sr = 0; var sg = 0; var sb = 0
            for (dy in -1..1) for (dx in -1..1) { val c = src[(y + dy) * w + x + dx]; sr += c shr 16 and 255; sg += c shr 8 and 255; sb += c and 255 }
            val c = src[y * w + x]
            fun ch(v: Int, avg: Int) = (v + k * (v - avg)).toInt().coerceIn(0, 255)
            px[y * w + x] = (c and -0x1000000) or (ch(c shr 16 and 255, sr / 9) shl 16) or (ch(c shr 8 and 255, sg / 9) shl 8) or ch(c and 255, sb / 9)
        }
    }

    /** A box blur, run three times for a soft, near-Gaussian result. Returns a new array. */
    fun blur(px: IntArray, w: Int, h: Int, radius: Int): IntArray {
        if (radius < 1) return px.copyOf()
        var a = px.copyOf(); var b = IntArray(px.size)
        repeat(3) { boxPass(a, b, w, h, radius, true); boxPass(b, a, w, h, radius, false) }
        return a
    }

    private fun boxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val len = if (horizontal) w else h; val lines = if (horizontal) h else w
        for (line in 0 until lines) {
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            fun at(i: Int): Int { val j = i.coerceIn(0, len - 1); return if (horizontal) src[line * w + j] else src[j * w + line] }
            for (i in -r..r) { val c = at(i); sa += c ushr 24; sr += c shr 16 and 255; sg += c shr 8 and 255; sb += c and 255 }
            val n = 2 * r + 1
            for (i in 0 until len) {
                val o = if (horizontal) line * w + i else i * w + line
                dst[o] = ((sa / n) shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
                val add = at(i + r + 1); val sub = at(i - r)
                sa += (add ushr 24) - (sub ushr 24); sr += (add shr 16 and 255) - (sub shr 16 and 255)
                sg += (add shr 8 and 255) - (sub shr 8 and 255); sb += (add and 255) - (sub and 255)
            }
        }
    }

    /** Big square blocks, for hiding faces, numbers and names. Returns a new array. */
    fun pixelate(px: IntArray, w: Int, h: Int, block: Int): IntArray {
        val out = IntArray(px.size)
        val s = block.coerceAtLeast(2)
        var by = 0
        while (by < h) {
            var bx = 0
            while (bx < w) {
                var sa = 0L; var sr = 0L; var sg = 0L; var sb = 0L; var n = 0
                for (y in by until min(h, by + s)) for (x in bx until min(w, bx + s)) { val c = px[y * w + x]; sa += c ushr 24; sr += c shr 16 and 255; sg += c shr 8 and 255; sb += c and 255; n++ }
                val c = ((sa / n).toInt() shl 24) or ((sr / n).toInt() shl 16) or ((sg / n).toInt() shl 8) or (sb / n).toInt()
                for (y in by until min(h, by + s)) for (x in bx until min(w, bx + s)) out[y * w + x] = c
                bx += s
            }
            by += s
        }
        return out
    }

    /** Mixes [top] over [base] in place, by [mask] (0..1 per pixel). */
    fun blend(base: IntArray, top: IntArray, mask: FloatArray) {
        for (i in base.indices) {
            val m = mask[i]; if (m <= 0f) continue
            if (m >= 1f) { base[i] = top[i]; continue }
            val a = base[i]; val b = top[i]
            fun ch(sh: Int) = (((a shr sh and 255) * (1 - m) + (b shr sh and 255) * m) + 0.5f).toInt()
            base[i] = (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }

    /** One-tap fix: stretches the light range and evens out a colour cast. */
    fun auto(px: IntArray): Adjust {
        if (px.isEmpty()) return Adjust()
        val hist = IntArray(256); var sr = 0L; var sg = 0L; var sb = 0L
        val step = max(1, px.size / 200_000)
        var n = 0
        var i = 0
        while (i < px.size) {
            val c = px[i]; val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
            hist[(r * 299 + g * 587 + b * 114) / 1000]++; sr += r; sg += g; sb += b; n++
            i += step
        }
        fun pct(p: Double): Int { var acc = 0; val target = n * p; for (v in 0..255) { acc += hist[v]; if (acc >= target) return v }; return 255 }
        val lo = pct(0.01) / 255f; val hi = pct(0.99) / 255f; val mid = pct(0.5) / 255f
        val range = (hi - lo).coerceAtLeast(0.2f)
        val contrast = (1f / range - 1f).coerceIn(0f, 0.6f) * 0.6f
        val brightness = ((0.5f - (lo + hi) / 2f) * 0.8f).coerceIn(-0.25f, 0.25f)
        val shadows = if (mid < 0.35f) 0.25f else 0f
        val highlights = if (mid > 0.7f) -0.2f else 0f
        val mr = sr.toFloat() / n; val mb = sb.toFloat() / n
        val warmth = ((mb - mr) / 255f * 1.5f).coerceIn(-0.3f, 0.3f)
        return Adjust(brightness = brightness, contrast = contrast, shadows = shadows, highlights = highlights, warmth = warmth, vibrance = 0.2f)
    }

    /**
     * When a photo is turned by [degrees] to straighten it, the corners show empty space. This
     * is how much to zoom (0..1 of each side) so the turned photo still fills its frame.
     */
    fun straightenScale(w: Int, h: Int, degrees: Float): Float {
        val a = Math.toRadians(abs(degrees).toDouble())
        val c = cos(a).toFloat(); val s = sin(a).toFloat()
        return min(w / (w * c + h * s), h / (w * s + h * c))
    }
}
