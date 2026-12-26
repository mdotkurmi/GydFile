package com.gydlab.gydfile.data

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.Closeable
import java.io.File
import java.io.StringWriter

/** A place on a page as shown: fractions of its width and height from the top left. */
data class PageBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** The words in a PDF and where they are on each page, for finding and copying. */
class PdfText(private val file: File) : Closeable {
    private class Page(val text: String, val boxes: Array<PageBox?>)

    private var doc: PDDocument? = null
    private val texts = HashMap<Int, String>()
    // Letter positions are big, so only the last few pages keep theirs.
    private val recent = object : LinkedHashMap<Int, Page>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Page>) = size > 6
    }

    @Synchronized private fun page(i: Int): Page = recent.getOrPut(i) {
        val d = doc ?: PDDocument.load(file).also { doc = it }
        val p = d.getPage(i)
        val w = p.cropBox.width.coerceAtLeast(1f)
        val h = p.cropBox.height.coerceAtLeast(1f)
        val turn = Math.floorMod(p.rotation, 360)
        val sb = StringBuilder()
        val boxes = ArrayList<PageBox?>()
        fun gap(s: String) { sb.append(s); repeat(s.length) { boxes.add(null) } }
        object : PDFTextStripper() {
            override fun writeString(text: String, positions: MutableList<TextPosition>) {
                for (t in positions) {
                    val u = t.unicode ?: continue
                    val b = box(t, w, h, turn)
                    sb.append(u); repeat(u.length) { boxes.add(b) }
                }
            }
            override fun writeWordSeparator() = gap(" ")
            override fun writeLineSeparator() = gap("\n")
        }.apply { sortByPosition = true; startPage = i + 1; endPage = i + 1 }.writeText(d, StringWriter())
        Page(sb.toString(), boxes.toTypedArray())
    }

    /**
     * The letter's box on the page as shown. It's worked out from where the letter starts and ends
     * on the unturned page, so it's right for turned pages and for text written sideways.
     */
    private fun box(t: TextPosition, w: Float, h: Float, turn: Int): PageBox {
        val x0 = t.textMatrix.translateX; val y0 = t.textMatrix.translateY
        val dx = t.endX - x0; val dy = t.endY - y0
        val len = kotlin.math.hypot(dx, dy)
        // Which way the text runs; up is a quarter turn from that.
        val ux = if (len > 0f) dx / len else 1f; val uy = if (len > 0f) dy / len else 0f
        val tall = t.height.coerceAtLeast(2f)
        val pts = listOf(-0.35f, 1.25f).flatMap { k -> listOf(x0 to y0, t.endX to t.endY).map { (x, y) -> x - uy * tall * k to y + ux * tall * k } }
            .map { (x, y) ->
                val fx = x / w; val fy = y / h
                when (turn) { 90 -> fy to fx; 180 -> 1 - fx to fy; 270 -> 1 - fy to 1 - fx; else -> fx to 1 - fy }
            }
        return PageBox(pts.minOf { it.first }, pts.minOf { it.second }, pts.maxOf { it.first }, pts.maxOf { it.second })
    }

    /** The words on page [i], from 0. Empty for a scanned page. */
    @Synchronized fun text(i: Int): String = texts.getOrPut(i) { page(i).text }

    /** Boxes to draw over the letters in [range] on page [i], one for each line it covers. */
    fun boxes(i: Int, range: IntRange): List<PageBox> {
        val all = page(i).boxes
        val out = ArrayList<PageBox>()
        for (k in range) {
            val b = all.getOrNull(k) ?: continue
            val last = out.lastOrNull()
            val mid = (b.top + b.bottom) / 2
            if (last != null && mid in last.top..last.bottom && b.left >= last.left)
                out[out.lastIndex] = PageBox(last.left, minOf(last.top, b.top), maxOf(last.right, b.right), maxOf(last.bottom, b.bottom))
            else out += b
        }
        return out
    }

    @Synchronized override fun close() { runCatching { doc?.close() }; doc = null; recent.clear(); texts.clear() }
}
