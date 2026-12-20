package com.gydlab.gydfile.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.gydlab.gydfile.core.image.Adjust
import com.gydlab.gydfile.core.image.PixelOps
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One applied change in the photo editor. Places and sizes are fractions of the picture, so the same step works on the small preview and the full photo. */
sealed interface PhotoStep

/** Turn, mirror, straighten and crop. [crop] is left, top, right, bottom as fractions. */
data class Geo(val turns: Int = 0, val flipH: Boolean = false, val flipV: Boolean = false, val angle: Float = 0f,
               val crop: List<Float> = listOf(0f, 0f, 1f, 1f)) : PhotoStep {
    val isNeutral get() = turns % 4 == 0 && !flipH && !flipV && angle == 0f && crop == listOf(0f, 0f, 1f, 1f)
}

data class Tone(val a: Adjust) : PhotoStep

enum class Brush(val label: String) { PEN("Pen"), MARKER("Marker"), BLUR("Blur"), PIXELATE("Pixelate") }
data class Line(val brush: Brush, val color: Int, val width: Float, val points: List<Pair<Float, Float>>)
data class Strokes(val lines: List<Line>) : PhotoStep

data class Words(val items: List<Item>) : PhotoStep {
    data class Item(val text: String, val x: Float, val y: Float, val size: Float, val color: Int, val box: Boolean, val bold: Boolean)
}

enum class CutMode(val label: String) { CLEAR("See-through"), WHITE("White"), COLOR("Colour"), BLUR("Blur behind"), MONO("Colour pop") }
/** The subject cut from its background. [mask] is the subject's outline, white where the subject is. */
data class Cut(val mode: CutMode, val color: Int, val mask: Bitmap) : PhotoStep

enum class FrameKind(val label: String) { BORDER("Border"), SQUARE_BLUR("Square, blurred"), SQUARE_PLAIN("Square, plain") }
data class Frame(val kind: FrameKind, val width: Float, val color: Int) : PhotoStep

/** Another photo (or the subject cut from it) placed on this one. [x], [y] are its centre and [w] its width, as fractions. */
data class Layer(val pic: Bitmap, val x: Float, val y: Float, val w: Float, val angle: Float, val opacity: Float = 1f) : PhotoStep

/** Colour averages and spread of a photo, per red, green and blue, for matching another photo's colours to it. */
data class ColorStats(val mean: FloatArray, val std: FloatArray) {
    companion object {
        fun of(b: Bitmap): ColorStats {
            val k = 200f / max(b.width, b.height)
            val s = if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true) else b
            val px = IntArray(s.width * s.height).also { s.getPixels(it, 0, s.width, 0, 0, s.width, s.height) }
            if (s !== b) s.recycle()
            val sum = DoubleArray(3); val sq = DoubleArray(3); var n = 0
            for (c in px) {
                if ((c ushr 24) < 128) continue
                val r = (c shr 16 and 255).toDouble(); val g = (c shr 8 and 255).toDouble(); val bl = (c and 255).toDouble()
                sum[0] += r; sum[1] += g; sum[2] += bl; sq[0] += r * r; sq[1] += g * g; sq[2] += bl * bl; n++
            }
            if (n == 0) return ColorStats(floatArrayOf(128f, 128f, 128f), floatArrayOf(50f, 50f, 50f))
            val mean = FloatArray(3) { (sum[it] / n).toFloat() }
            val std = FloatArray(3) { kotlin.math.sqrt((sq[it] / n - mean[it] * mean[it]).coerceAtLeast(1.0)).toFloat() }
            return ColorStats(mean, std)
        }
    }
}

/** Takes on the colours and contrast of another photo, by [strength] (0 to 1). */
data class Match(val ref: ColorStats, val strength: Float) : PhotoStep

/** The subject of this photo put in front of another photo. */
data class Backdrop(val bg: Bitmap, val mask: Bitmap) : PhotoStep

/** Several steps at once, such as edits pasted from another photo. */
data class Many(val steps: List<PhotoStep>) : PhotoStep

/** Applies each change, the same way on the preview and the full photo. */
object PhotoRender {
    fun apply(src: Bitmap, step: PhotoStep): Bitmap = when (step) {
        is Geo -> geo(src, step)
        is Tone -> tone(src, step.a)
        is Strokes -> strokes(src, step.lines)
        is Words -> words(src, step.items)
        is Cut -> cut(src, step)
        is Frame -> frame(src, step)
        is Layer -> layer(src, step)
        is Match -> match(src, step)
        is Backdrop -> backdrop(src, step)
        is Many -> step.steps.fold(src) { acc, st -> apply(acc, st).also { if (it !== acc && acc !== src) acc.recycle() } }
    }

    fun layer(src: Bitmap, l: Layer): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val w = l.w * src.width; val h = w * l.pic.height / l.pic.width
        val m = Matrix().apply {
            postScale(w / l.pic.width, h / l.pic.height)
            postTranslate(-w / 2, -h / 2)
            postRotate(l.angle)
            postTranslate(l.x * src.width, l.y * src.height)
        }
        c.drawBitmap(l.pic, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = (l.opacity * 255).roundToInt() })
        return out
    }

    fun match(src: Bitmap, m: Match): Bitmap {
        val own = ColorStats.of(src)
        // Each channel c becomes c + s * (full - c), where full = aFull * c + bFull moves its mean and spread to the other photo's.
        val aFull = FloatArray(3) { (m.ref.std[it] / own.std[it]).coerceIn(0.4f, 2.5f) }
        val a = FloatArray(3) { 1f + (aFull[it] - 1f) * m.strength }
        val b = FloatArray(3) { m.strength * (m.ref.mean[it] - aFull[it] * own.mean[it]) }
        val cm = ColorMatrix(floatArrayOf(
            a[0], 0f, 0f, 0f, b[0],
            0f, a[1], 0f, 0f, b[1],
            0f, 0f, a[2], 0f, b[2],
            0f, 0f, 0f, 1f, 0f,
        ))
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
        return out
    }

    fun backdrop(src: Bitmap, d: Backdrop): Bitmap {
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        // The new background fills the picture, cut to fit.
        val k = max(w.toFloat() / d.bg.width, h.toFloat() / d.bg.height)
        c.drawBitmap(d.bg, Matrix().apply { postScale(k, k); postTranslate((w - d.bg.width * k) / 2, (h - d.bg.height * k) / 2) }, Paint(Paint.FILTER_BITMAP_FLAG))
        val subject = cut(src, Cut(CutMode.CLEAR, 0, d.mask))
        c.drawBitmap(subject, 0f, 0f, null)
        subject.recycle()
        return out
    }

    fun geo(src: Bitmap, g: Geo, withCrop: Boolean = true): Bitmap {
        val m = Matrix().apply { postRotate(90f * (g.turns % 4)); postScale(if (g.flipH) -1f else 1f, if (g.flipV) -1f else 1f) }
        var b = if (g.turns % 4 == 0 && !g.flipH && !g.flipV) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (g.angle != 0f) {
            val k = PixelOps.straightenScale(b.width, b.height, g.angle)
            val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
            Canvas(out).apply {
                translate(b.width / 2f, b.height / 2f); rotate(g.angle); scale(1f / k, 1f / k)
                drawBitmap(b, -b.width / 2f, -b.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            }
            b = out
        }
        if (!withCrop) return b
        val (l, t, r, bt) = g.crop
        if (l == 0f && t == 0f && r == 1f && bt == 1f) return b
        val x = (b.width * l).roundToInt().coerceIn(0, b.width - 1); val y = (b.height * t).roundToInt().coerceIn(0, b.height - 1)
        val w = (b.width * (r - l)).roundToInt().coerceIn(1, b.width - x); val h = (b.height * (bt - t)).roundToInt().coerceIn(1, b.height - y)
        return Bitmap.createBitmap(b, x, y, w, h)
    }

    /** Colour work in strips of rows, so a big photo doesn't need one huge block of memory. */
    fun tone(src: Bitmap, a: Adjust): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        if (a.isNeutral) return out
        val w = out.width; val h = out.height
        val strip = max(1, 1_000_000 / w)
        val plain = a.copy(sharpen = 0f)
        var y = 0
        while (y < h) {
            val rows = min(strip, h - y)
            val px = IntArray(w * rows)
            out.getPixels(px, 0, w, 0, y, w, rows)
            PixelOps.adjust(px, w, rows, plain, seed = 7L, top = y, fullHeight = h, withSharpen = false)
            out.setPixels(px, 0, w, 0, y, w, rows)
            y += rows
        }
        if (a.sharpen > 0f) {
            val copy = out.copy(Bitmap.Config.ARGB_8888, false)
            y = 0
            while (y < h) {
                val rows = min(strip, h - y)
                val from = max(0, y - 1); val to = min(h, y + rows + 1)
                val px = IntArray(w * (to - from))
                copy.getPixels(px, 0, w, 0, from, w, to - from)
                PixelOps.sharpen(px, w, to - from, a.sharpen)
                out.setPixels(px, (y - from) * w, w, 0, y, w, rows)
                y += rows
            }
            copy.recycle()
        }
        return out
    }

    /** A soft copy for blurring: shrink, blur the small copy, grow back. */
    fun blurred(src: Bitmap, strength: Float = 1f): Bitmap {
        val f = (24 * strength).coerceAtLeast(4f)
        val sw = max(8, (src.width / f).roundToInt()); val sh = max(8, (src.height / f).roundToInt())
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val px = IntArray(sw * sh).also { small.getPixels(it, 0, sw, 0, 0, sw, sh) }
        val soft = PixelOps.blur(px, sw, sh, 2)
        small.setPixels(soft, 0, sw, 0, 0, sw, sh)
        return Bitmap.createScaledBitmap(small, src.width, src.height, true).also { small.recycle() }
    }

    fun pixelated(src: Bitmap): Bitmap {
        val block = max(6, src.width / 40)
        val small = Bitmap.createScaledBitmap(src, max(1, src.width / block), max(1, src.height / block), false)
        return Bitmap.createScaledBitmap(small, src.width, src.height, false).also { small.recycle() }
    }

    fun path(l: Line, w: Int, h: Int): Path = Path().apply {
        l.points.firstOrNull()?.let { (x, y) -> moveTo(x * w, y * h) }
        if (l.points.size == 1) lineTo(l.points[0].first * w + 0.1f, l.points[0].second * h)
        l.points.drop(1).forEach { (x, y) -> lineTo(x * w, y * h) }
    }

    fun linePaint(l: Line, w: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        strokeWidth = l.width * w
        color = if (l.brush == Brush.MARKER) (l.color and 0xFFFFFF) or 0x66000000 else l.color or 0xFF000000.toInt()
    }

    fun strokes(src: Bitmap, lines: List<Line>, soft: Bitmap? = null, blocks: Bitmap? = null): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val needSoft = lines.any { it.brush == Brush.BLUR }; val needBlocks = lines.any { it.brush == Brush.PIXELATE }
        val softB = if (needSoft) soft ?: blurred(src, 1.6f) else null
        val blockB = if (needBlocks) blocks ?: pixelated(src) else null
        for (l in lines) {
            val p = linePaint(l, out.width)
            when (l.brush) {
                Brush.BLUR -> p.shader = BitmapShader(softB!!, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                Brush.PIXELATE -> p.shader = BitmapShader(blockB!!, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                else -> {}
            }
            c.drawPath(path(l, out.width, out.height), p)
        }
        if (soft == null) softB?.recycle()
        if (blocks == null) blockB?.recycle()
        return out
    }

    fun textPaint(i: Words.Item, w: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = i.size * w; color = i.color or 0xFF000000.toInt()
        typeface = if (i.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        textAlign = Paint.Align.CENTER
        if (!i.box) setShadowLayer(textSize / 14f, 0f, textSize / 24f, 0x66000000)
    }

    /** Where an item's text sits, centred on its place. */
    fun bounds(i: Words.Item, w: Int, h: Int): RectF {
        val p = textPaint(i, w); val lines = i.text.split('\n')
        val tw = lines.maxOf { p.measureText(it) }; val lh = p.textSize * 1.2f
        val cx = i.x * w; val cy = i.y * h; val th = lh * lines.size
        val pad = p.textSize * 0.35f
        return RectF(cx - tw / 2 - pad, cy - th / 2 - pad, cx + tw / 2 + pad, cy + th / 2 + pad)
    }

    fun drawWords(c: Canvas, w: Int, h: Int, items: List<Words.Item>, selected: Int = -1) {
        items.forEachIndexed { idx, i ->
            val p = textPaint(i, w); val lines = i.text.split('\n'); val lh = p.textSize * 1.2f
            val r = bounds(i, w, h)
            if (i.box) {
                val lum = ((i.color shr 16 and 255) * 299 + (i.color shr 8 and 255) * 587 + (i.color and 255) * 114) / 1000
                c.drawRoundRect(r, p.textSize * 0.3f, p.textSize * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (lum > 140) 0xCC111522.toInt() else 0xE6FFFFFF.toInt() })
            }
            var y = r.top + p.textSize * 0.35f + p.textSize * 0.95f
            lines.forEach { line -> c.drawText(line, i.x * w, y, p); y += lh }
            if (idx == selected) c.drawRect(r, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = 0xFF1E5EFF.toInt() })
        }
    }

    fun words(src: Bitmap, items: List<Words.Item>): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        drawWords(Canvas(out), out.width, out.height, items)
        return out
    }

    fun cut(src: Bitmap, s: Cut): Bitmap {
        val w = src.width; val h = src.height
        val mask = if (s.mask.width == w && s.mask.height == h) s.mask else Bitmap.createScaledBitmap(s.mask, w, h, true)
        val subject = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(subject).apply {
            drawBitmap(src, 0f, 0f, null)
            drawBitmap(mask, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        }
        if (mask !== s.mask) mask.recycle()
        if (s.mode == CutMode.CLEAR) return subject
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        when (s.mode) {
            CutMode.WHITE -> c.drawColor(0xFFFFFFFF.toInt())
            CutMode.COLOR -> c.drawColor(s.color or 0xFF000000.toInt())
            CutMode.BLUR -> blurred(src, 2.2f).let { c.drawBitmap(it, 0f, 0f, null); it.recycle() }
            CutMode.MONO -> c.drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) })
            CutMode.CLEAR -> {}
        }
        c.drawBitmap(subject, 0f, 0f, null)
        subject.recycle()
        return out
    }

    fun frame(src: Bitmap, f: Frame): Bitmap {
        val w = src.width; val h = src.height
        return when (f.kind) {
            FrameKind.BORDER -> {
                val b = (max(w, h) * f.width).roundToInt().coerceAtLeast(1)
                Bitmap.createBitmap(w + 2 * b, h + 2 * b, Bitmap.Config.ARGB_8888).also { o ->
                    Canvas(o).apply { drawColor(f.color or 0xFF000000.toInt()); drawBitmap(src, b.toFloat(), b.toFloat(), null) }
                }
            }
            FrameKind.SQUARE_BLUR, FrameKind.SQUARE_PLAIN -> {
                val side = max(w, h)
                Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { o ->
                    val c = Canvas(o)
                    if (f.kind == FrameKind.SQUARE_PLAIN) c.drawColor(f.color or 0xFF000000.toInt())
                    else {
                        val k = side.toFloat() / min(w, h)
                        val fill = Bitmap.createScaledBitmap(src, (w * k).roundToInt().coerceAtLeast(side), (h * k).roundToInt().coerceAtLeast(side), true)
                        val soft = blurred(fill, 2.5f)
                        c.drawBitmap(soft, (side - fill.width) / 2f, (side - fill.height) / 2f, null)
                        fill.recycle(); soft.recycle()
                    }
                    c.drawBitmap(src, (side - w) / 2f, (side - h) / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
                }
            }
        }
    }
}
