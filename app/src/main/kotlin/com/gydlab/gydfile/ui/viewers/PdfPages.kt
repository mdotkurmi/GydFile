package com.gydlab.gydfile.ui.viewers

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.gydlab.gydfile.ui.theme.GydThread
import androidx.compose.ui.unit.sp
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.PDFRenderer
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.File

/**
 * Draws PDF pages. Android's own renderer is fast but leaves out annotations, which is where
 * most visible signatures (DigiLocker, Adobe-signed and e-Sign PDFs), stamps and filled-in form
 * boxes live. Pages that have any are drawn with PDFBox instead, so what's on them shows.
 */
class PdfSource(val file: File) : Closeable {
    private val fast: PdfRenderer? = runCatching { PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) }.getOrNull()
    private var full: PDDocument? = null
    private var fullRenderer: PDFRenderer? = null
    private val annotated = HashMap<Int, Boolean>()
    val error: String? = if (fast == null) runCatching { PDDocument.load(file).use { it.numberOfPages }; null }.getOrElse { it.message ?: "This PDF can't be read" } else null

    val pageCount: Int = fast?.pageCount ?: runCatching { doc().numberOfPages }.getOrDefault(0)

    @Synchronized private fun doc(): PDDocument = full ?: PDDocument.load(file).also { full = it; fullRenderer = PDFRenderer(it) }

    /** True when the page has things only PDFBox draws: signatures, stamps, form answers, notes. */
    @Synchronized fun hasAnnotations(i: Int): Boolean = annotated.getOrPut(i) {
        runCatching {
            doc().getPage(i).annotations.any { a ->
                val st = a.subtype
                st != "Link" && st != "Popup" && a.normalAppearanceStream != null && !a.isHidden && !a.isNoView &&
                    (a.rectangle?.let { it.width > 1f && it.height > 1f } ?: false)
            }
        }.getOrDefault(false)
    }

    /** Page [i] as a picture [width] pixels wide, on white. */
    @Synchronized fun render(i: Int, width: Int): Bitmap? = runCatching {
        if (fast == null || hasAnnotations(i)) {
            val d = doc(); val p = d.getPage(i)
            val shownW = if ((p.rotation / 90) % 2 == 1) p.cropBox.height else p.cropBox.width
            fullRenderer!!.renderImage(i, width / shownW.coerceAtLeast(1f))
        } else fast.openPage(i).use { p ->
            val h = (width.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
            Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888).also { b ->
                b.eraseColor(android.graphics.Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }.getOrNull()

    /** Width over height of page [i] as shown. */
    @Synchronized fun aspect(i: Int): Float = runCatching {
        if (fast != null) fast.openPage(i).use { it.width.toFloat() / it.height }
        else doc().getPage(i).let { p -> val w = p.cropBox.width; val h = p.cropBox.height; if ((p.rotation / 90) % 2 == 1) h / w else w / h }
    }.getOrDefault(0.707f)

    @Synchronized override fun close() {
        runCatching { fast?.close() }
        runCatching { full?.close() }
        full = null; fullRenderer = null
    }
}

/** The render width for a zoom level, kept to a few steps so pages aren't redrawn on every small pinch. */
fun pdfRenderWidth(scale: Float): Int = when {
    scale < 1.4f -> 1200
    scale < 2.2f -> 1800
    else -> 2600
}

/**
 * Pinch with two fingers to zoom (up to 5×); one finger scrolls up and down as usual and, when
 * zoomed in, sideways. The − and + buttons do the same for one hand. [content] gets the zoom.
 */
@Composable
fun PinchZoom(modifier: Modifier = Modifier, content: @Composable (Float) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    val h = rememberScrollState()
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.changes.count { it.pressed } >= 2) {
                    val zoom = ev.calculateZoom()
                    if (zoom != 1f && zoom.isFinite()) {
                        val old = scale
                        scale = (scale * zoom).coerceIn(1f, 5f)
                        val cx = ev.calculateCentroid(useCurrent = true).x
                        if (cx.isFinite() && old != scale) scope.launch { h.scrollTo(((h.value + cx) * scale / old - cx).toInt().coerceAtLeast(0)) }
                    }
                    ev.changes.forEach { it.consume() }
                }
            } while (ev.changes.any { it.pressed })
        }
    }) {
        val w = maxWidth * scale
        Box(Modifier.fillMaxSize().horizontalScroll(h, enabled = scale > 1f)) {
            Box(Modifier.width(w).fillMaxHeight()) { content(scale) }
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(RoundedCornerShape(14.dp)).background(GydThread.CardHigh.copy(alpha = 0.9f))) {
            TextButton(onClick = { scale = (scale / 1.5f).coerceAtLeast(1f) }) { Text("−", color = Color.White, fontSize = 18.sp) }
            TextButton(onClick = { scale = 1f; scope.launch { h.scrollTo(0) } }) { Text("${(scale * 100).toInt()}%", color = Color.White, fontSize = 13.sp) }
            TextButton(onClick = { scale = (scale * 1.5f).coerceAtMost(5f) }) { Text("+", color = Color.White, fontSize = 18.sp) }
        }
    }
}
