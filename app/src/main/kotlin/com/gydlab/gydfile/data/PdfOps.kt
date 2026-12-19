package com.gydlab.gydfile.data

import android.graphics.Bitmap
import com.gydlab.gydfile.core.sign.CmsSigner
import com.gydlab.gydfile.core.sign.Identity
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureInterface
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** A fillable box in a PDF form. */
data class PdfField(val name: String, val kind: Kind, val value: String, val options: List<String> = emptyList(), val readOnly: Boolean = false) {
    enum class Kind { TEXT, CHECK, CHOICE, SIGNATURE, OTHER }
}

/** A signature already in a PDF. */
data class PdfSignatureInfo(val name: String?, val date: Date?, val reason: String?, val location: String?)

/**
 * The PDF editor's changes. Each takes a PDF and writes a new one, so every step can be undone by
 * going back to the file before it. Places on a page are given as fractions of the page as it's
 * shown (0,0 is the top left), whatever way the page is turned.
 */
object PdfOps {
    private fun open(f: File): PDDocument {
        val d = try { PDDocument.load(f) } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
            throw IOException("This PDF is locked with a password")
        }
        if (d.isEncrypted) d.isAllSecurityToBeRemoved = true
        return d
    }

    private inline fun edit(src: File, dst: File, block: (PDDocument) -> Unit) {
        open(src).use { d -> block(d); d.save(dst) }
    }

    fun pageCount(f: File): Int = open(f).use { it.numberOfPages }

    fun signatures(f: File): List<PdfSignatureInfo> = runCatching {
        open(f).use { d -> d.signatureDictionaries.map { PdfSignatureInfo(it.name, it.signDate?.time, it.reason, it.location) } }
    }.getOrDefault(emptyList())

    /** Page point (PDF units, origin bottom left of the unturned page) for a place on the page as shown. */
    private fun point(page: PDPage, fx: Float, fy: Float): Pair<Float, Float> {
        val b = page.cropBox
        val x0 = b.lowerLeftX; val y0 = b.lowerLeftY; val w = b.width; val h = b.height
        return when ((page.rotation % 360 + 360) % 360) {
            90 -> (x0 + fy * w) to (y0 + fx * h)
            180 -> (x0 + (1 - fx) * w) to (y0 + fy * h)
            270 -> (x0 + (1 - fy) * w) to (y0 + (1 - fx) * h)
            else -> (x0 + fx * w) to (y0 + (1 - fy) * h)
        }
    }

    /** Width of the page as shown, in PDF units. */
    private fun shownWidth(page: PDPage) = if ((page.rotation / 90) % 2 == 1) page.cropBox.height else page.cropBox.width

    private fun turned(page: PDPage) = Math.toRadians(((page.rotation % 360 + 360) % 360).toDouble())

    private fun font(d: PDDocument): PDFont {
        for (path in listOf("/system/fonts/Roboto-Regular.ttf", "/system/fonts/NotoSans-Regular.ttf", "/system/fonts/DroidSans.ttf")) {
            val f = File(path)
            if (f.canRead()) runCatching { return PDType0Font.load(d, f) }
        }
        return PDType1Font.HELVETICA
    }

    /** Characters the font can't draw become '?' rather than stopping the save. */
    private fun safe(font: PDFont, text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i); val s = String(Character.toChars(cp))
            append(if (runCatching { font.encode(s) }.isSuccess) s else "?")
            i += Character.charCount(cp)
        }
    }

    private fun stream(d: PDDocument, p: PDPage) = PDPageContentStream(d, p, PDPageContentStream.AppendMode.APPEND, true, true)

    private fun rgb(color: Int) = Triple((color shr 16 and 255) / 255f, (color shr 8 and 255) / 255f, (color and 255) / 255f)

    fun addText(src: File, dst: File, pageIndex: Int, fx: Float, fy: Float, text: String, size: Float, color: Int) = edit(src, dst) { d ->
        val p = d.getPage(pageIndex); val font = font(d)
        val (x, y) = point(p, fx, fy)
        stream(d, p).use { cs ->
            val (r, g, b) = rgb(color)
            cs.setNonStrokingColor(r, g, b)
            cs.beginText(); cs.setFont(font, size)
            cs.setTextMatrix(Matrix.getRotateInstance(turned(p), x, y))
            cs.newLineAtOffset(0f, -size)
            text.split('\n').forEachIndexed { i, line ->
                if (i > 0) cs.newLineAtOffset(0f, -size * 1.25f)
                cs.showText(safe(font, line))
            }
            cs.endText()
        }
    }

    /** Places a picture (a drawn signature, a stamp) with its top left at the tap; [widthFraction] of the page's shown width. */
    fun addImage(src: File, dst: File, pageIndex: Int, fx: Float, fy: Float, widthFraction: Float, bitmap: Bitmap) = edit(src, dst) { d ->
        val p = d.getPage(pageIndex)
        val img = LosslessFactory.createFromImage(d, bitmap)
        val w = shownWidth(p) * widthFraction; val h = w * bitmap.height / bitmap.width
        val (x, y) = point(p, fx, fy)
        stream(d, p).use { cs ->
            cs.saveGraphicsState()
            cs.transform(Matrix.getRotateInstance(turned(p), x, y))
            cs.drawImage(img, 0f, -h, w, h)
            cs.restoreGraphicsState()
        }
    }

    /** A filled box between two places: white to cover something up, or see-through yellow to highlight. */
    fun addBox(src: File, dst: File, pageIndex: Int, fx1: Float, fy1: Float, fx2: Float, fy2: Float, color: Int, alpha: Float) = edit(src, dst) { d ->
        val p = d.getPage(pageIndex)
        val (ax, ay) = point(p, minOf(fx1, fx2), minOf(fy1, fy2)); val (bx, by) = point(p, maxOf(fx1, fx2), maxOf(fy1, fy2))
        stream(d, p).use { cs ->
            cs.saveGraphicsState()
            if (alpha < 1f) cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = alpha })
            val (r, g, b) = rgb(color)
            cs.setNonStrokingColor(r, g, b)
            cs.addRect(minOf(ax, bx), minOf(ay, by), kotlin.math.abs(bx - ax), kotlin.math.abs(by - ay))
            cs.fill()
            cs.restoreGraphicsState()
        }
    }

    fun turnPage(src: File, dst: File, pageIndex: Int) = edit(src, dst) { d -> d.getPage(pageIndex).let { it.rotation = (it.rotation + 90) % 360 } }

    fun deletePage(src: File, dst: File, pageIndex: Int) = edit(src, dst) { d ->
        if (d.numberOfPages <= 1) throw IOException("A PDF needs at least one page")
        d.removePage(pageIndex)
    }

    fun movePage(src: File, dst: File, from: Int, to: Int) = edit(src, dst) { d ->
        val pages = d.pages
        if (to !in 0 until d.numberOfPages || from == to) return@edit
        val page = d.getPage(from); val target = d.getPage(to)
        pages.remove(page)
        if (to > from) pages.insertAfter(page, target) else pages.insertBefore(page, target)
    }

    /** Adds the pages of another PDF at the end. */
    fun append(src: File, other: File, dst: File) {
        open(src).use { d -> open(other).use { o -> for (page in o.pages) d.importPage(page); d.save(dst) } }
    }

    fun fields(f: File): List<PdfField> = open(f).use { d ->
        val form = d.documentCatalog.acroForm ?: return@use emptyList()
        form.fieldTree.filter { it !is PDNonTerminalField }.map { fd ->
            val kind = when (fd) {
                is PDTextField -> PdfField.Kind.TEXT
                is PDCheckBox -> PdfField.Kind.CHECK
                is PDChoice -> PdfField.Kind.CHOICE
                is PDSignatureField -> PdfField.Kind.SIGNATURE
                else -> PdfField.Kind.OTHER
            }
            PdfField(fd.fullyQualifiedName ?: fd.partialName ?: "Field", kind,
                if (fd is PDCheckBox) (if (fd.isChecked) "yes" else "") else fd.valueAsString ?: "",
                (fd as? PDChoice)?.optionsDisplayValues.orEmpty(), fd.isReadOnly)
        }
    }

    /** Fills form boxes. With [flatten], the answers become part of the page and can't be changed. */
    fun fill(src: File, dst: File, values: Map<String, String>, flatten: Boolean) = edit(src, dst) { d ->
        val form = d.documentCatalog.acroForm ?: throw IOException("This PDF has no form to fill")
        for (fd in form.fieldTree) {
            val v = values[fd.fullyQualifiedName ?: continue] ?: continue
            if (fd.isReadOnly) continue
            when (fd) {
                is PDCheckBox -> if (v.isNotEmpty()) fd.check() else fd.unCheck()
                is PDTextField, is PDChoice -> runCatching { fd.setValue(v) }
                else -> {}
            }
        }
        if (flatten) form.flatten() else runCatching { form.refreshAppearances() }
    }

    /**
     * Signs with a certificate, the way Adobe Acrobat does (adbe.pkcs7.detached): first a visible
     * stamp with the signer's name and the date (and their drawn signature, if given) is drawn at
     * the tapped place, then the signature itself is added as an incremental update. Any later
     * change to the file shows as a broken signature in Adobe Reader.
     */
    fun sign(src: File, dst: File, id: Identity, pageIndex: Int, fx: Float, fy: Float, reason: String, location: String,
             drawn: Bitmap?, work: File) {
        val now = Calendar.getInstance()
        val stamped = File(work, "stamped-${System.nanoTime()}.pdf")
        try {
            edit(src, stamped) { d ->
                val p = d.getPage(pageIndex); val font = font(d)
                val w = shownWidth(p) * 0.42f; val size = (w / 18f).coerceIn(6f, 11f)
                val lines = listOfNotNull(
                    "Digitally signed by ${id.name}",
                    "Date: " + SimpleDateFormat("yyyy-MM-dd HH:mm Z", Locale.US).format(now.time),
                    reason.takeIf { it.isNotBlank() }?.let { "Reason: $it" },
                    location.takeIf { it.isNotBlank() }?.let { "Location: $it" },
                )
                val imgH = if (drawn != null) w * 0.5f * drawn.height / drawn.width else 0f
                val textH = lines.size * size * 1.3f
                val h = maxOf(imgH, textH) + size
                val (x, y) = point(p, fx, fy)
                stream(d, p).use { cs ->
                    cs.saveGraphicsState()
                    cs.transform(Matrix.getRotateInstance(turned(p), x, y))
                    cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 0.12f })
                    cs.setNonStrokingColor(0.12f, 0.37f, 1f)
                    cs.addRect(0f, -h, w, h); cs.fill()
                    cs.restoreGraphicsState()
                    cs.saveGraphicsState()
                    cs.transform(Matrix.getRotateInstance(turned(p), x, y))
                    var textX = size * 0.5f
                    if (drawn != null) {
                        val iw = w * 0.5f
                        cs.drawImage(LosslessFactory.createFromImage(d, drawn), size * 0.3f, -h + (h - imgH) / 2, iw, imgH)
                        textX = iw + size * 0.6f
                    }
                    cs.setNonStrokingColor(0.07f, 0.08f, 0.13f)
                    cs.beginText(); cs.setFont(font, size)
                    cs.newLineAtOffset(textX, -size * 1.2f)
                    lines.forEachIndexed { i, l -> if (i > 0) cs.newLineAtOffset(0f, -size * 1.3f); cs.showText(safe(font, l)) }
                    cs.endText()
                    cs.restoreGraphicsState()
                }
            }
            PDDocument.load(stamped).use { d ->
                val sig = PDSignature().apply {
                    setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
                    setSubFilter(PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED)
                    name = id.name
                    if (reason.isNotBlank()) this.reason = reason
                    if (location.isNotBlank()) this.location = location
                    id.email?.let { contactInfo = it }
                    signDate = now
                }
                val opts = SignatureOptions().apply { setPreferredSignatureSize(SignatureOptions.DEFAULT_SIGNATURE_SIZE * 4); setPage(pageIndex) }
                opts.use {
                    d.addSignature(sig, SignatureInterface { content -> CmsSigner.sign(content, id) }, it)
                    dst.outputStream().use { out -> d.saveIncremental(out) }
                }
            }
        } finally { stamped.delete() }
    }
}
