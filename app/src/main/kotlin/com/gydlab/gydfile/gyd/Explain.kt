package com.gydlab.gydfile.gyd

import android.content.Context
import com.gydlab.gydfile.core.office.OfficeReader
import com.gydlab.gydfile.core.types.Viewer
import com.gydlab.platform.client.AiStreamEvent
import com.gydlab.platform.client.CoreActions
import com.gydlab.platform.contract.AiJob
import com.gydlab.platform.contract.Space
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.io.File

/**
 * "Explain this file": the file's words go to GydCore's AI job EXPLAIN (Claude Haiku on the
 * owner's key), which answers what it is, the key facts and anything to do. GydFile itself never
 * calls a model; GydCore redacts, drops secret lines and applies the owner's cloud rules.
 */
object Explain {
    /** About 20,000 tokens, well under Haiku's 100,000-token price step. */
    const val MAX_CHARS = 80_000

    private val WITH_TEXT = setOf(Viewer.PDF, Viewer.TEXT, Viewer.OFFICE_WORD, Viewer.OFFICE_SHEET, Viewer.OFFICE_SLIDES)

    fun canExplain(viewer: Viewer) = GydLink.supported() && viewer in WITH_TEXT

    /** The file's words, at most [MAX_CHARS]. Empty for a scan. Call off the main thread. */
    fun text(f: File, viewer: Viewer): String = when (viewer) {
        Viewer.PDF -> PDDocument.load(f).use { d ->
            PDFTextStripper().apply { sortByPosition = true; startPage = 1; endPage = minOf(d.numberOfPages, 80) }.getText(d)
        }
        Viewer.TEXT -> f.bufferedReader().use { r -> CharArray(MAX_CHARS).let { buf -> String(buf, 0, r.read(buf).coerceAtLeast(0)) } }
        Viewer.OFFICE_WORD -> plain(OfficeReader.docxToHtml(f))
        Viewer.OFFICE_SHEET -> {
            val n = f.name.lowercase()
            val sheets = if (n.endsWith(".csv") || n.endsWith(".tsv")) listOf(com.gydlab.gydfile.core.office.Sheet(f.name, OfficeReader.csvRows(f, 800)))
                else OfficeReader.xlsxSheets(f, 800)
            sheets.joinToString("\n\n") { s -> "Sheet ${s.name}:\n" + s.rows.joinToString("\n") { it.joinToString("\t") } }
        }
        Viewer.OFFICE_SLIDES -> OfficeReader.pptxSlides(f).mapIndexed { i, lines -> "Slide ${i + 1}: " + lines.joinToString(" / ") }.joinToString("\n")
        else -> ""
    }.trim().take(MAX_CHARS)

    /**
     * Download/Private files never leave the phone for a cloud model, and Download/Work files
     * count as Work (GydCore keeps them off the cloud unless the owner allowed it).
     */
    fun privacy(path: String): Pair<Boolean, String?> {
        val p = path.replace('\\', '/').lowercase()
        return when {
            "/download/private/" in p -> true to null
            "/download/work/" in p -> false to Space.WORK.name
            else -> false to null
        }
    }

    fun stream(ctx: Context, name: String, path: String, text: String): Flow<AiStreamEvent> {
        if (!GydLink.supported()) return flowOf(AiStreamEvent.Failed("Needs Android 12 or later."))
        val (sensitive, space) = privacy(path)
        return CoreActions(ctx).aiStreamJob(AiJob.EXPLAIN, text, sensitive = sensitive, title = name, space = space)
    }

    private fun plain(html: String) = html
        .replace(Regex("(?i)<br\\s*/?>|</p>|</h[1-6]>|</li>|</tr>"), "\n")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        .replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n\\s*\\n+"), "\n\n")
}
