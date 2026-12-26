package com.gydlab.gydfile.data

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

/** Android's print page, which also saves as PDF. [ctx] must be the screen, not the app. */
object Printing {
    private fun manager(ctx: Context) = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager

    fun pdf(ctx: Context, file: File, name: String = file.name) {
        manager(ctx).print(name, object : PrintDocumentAdapter() {
            override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, cb: LayoutResultCallback, extras: Bundle?) {
                if (cancel.isCanceled) cb.onLayoutCancelled()
                else cb.onLayoutFinished(PrintDocumentInfo.Builder(name.removeSuffix(".pdf") + ".pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), old != new)
            }
            override fun onWrite(pages: Array<out PageRange>, out: ParcelFileDescriptor, cancel: CancellationSignal, cb: WriteResultCallback) {
                thread {
                    runCatching { file.inputStream().use { i -> FileOutputStream(out.fileDescriptor).use { i.copyTo(it) } } }
                        .onSuccess { if (cancel.isCanceled) cb.onWriteCancelled() else cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) }
                        .onFailure { cb.onWriteFailed(it.message) }
                }
            }
        }, null)
    }

    // Kept while Android draws the pages; it would be thrown away halfway otherwise.
    private var page: WebView? = null

    /** Prints simple HTML in black on white, whatever the app's own colours are. */
    fun html(ctx: Context, body: String, name: String) {
        val css = "body{font-family:sans-serif;font-size:12pt;color:#000;background:#fff}table{border-collapse:collapse;font-size:9pt}td,th{border:1px solid #888;padding:3px 5px;vertical-align:top}pre{font-family:monospace;font-size:9pt;white-space:pre-wrap;overflow-wrap:anywhere}"
        val w = WebView(ctx)
        page = w
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                manager(ctx).print(name, view.createPrintDocumentAdapter(name), null)
                page = null
            }
        }
        w.loadDataWithBaseURL(null, "<html><head><meta charset=utf-8><style>$css</style></head><body>$body</body></html>", "text/html", "utf-8", null)
    }

    /** Puts a photo on one A4 page, the right way up, and returns the PDF to print. */
    suspend fun pictureAsPdf(ctx: Context, file: File): File {
        val r = ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(file).size(2400).allowHardware(false).build())
        val bmp = ((r as? SuccessResult)?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            ?: BitmapFactory.decodeFile(file.path) ?: throw IllegalStateException("This picture can't be printed")
        val wide = bmp.width > bmp.height
        val pw = if (wide) 842 else 595; val ph = if (wide) 595 else 842; val m = 24
        val k = minOf((pw - 2f * m) / bmp.width, (ph - 2f * m) / bmp.height)
        val w = (bmp.width * k).toInt(); val h = (bmp.height * k).toInt()
        val x = (pw - w) / 2; val y = (ph - h) / 2
        val out = File(File(ctx.cacheDir, "print").apply { mkdirs() }, "picture.pdf")
        val doc = PdfDocument()
        try {
            val p = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, 1).create())
            p.canvas.drawBitmap(bmp, null, Rect(x, y, x + w, y + h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            doc.finishPage(p)
            out.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
        return out
    }
}
