package com.gydlab.gydfile.core.office

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** A sheet as rows of cell text. */
data class Sheet(val name: String, val rows: List<List<String>>)

/**
 * Reads Word, Excel and PowerPoint files (the newer formats) and CSV, offline, into simple HTML
 * or text for GydFile's viewer. Layout is kept simple: headings, bold, italic, lists and tables.
 */
object OfficeReader {
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val S = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    private fun parse(zip: ZipFile, name: String): Element? {
        val e = zip.getEntry(name) ?: return null
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }
        return zip.getInputStream(e).use { f.newDocumentBuilder().parse(it).documentElement }
    }

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun Element.children(ns: String, local: String): List<Element> {
        val out = mutableListOf<Element>()
        var n: Node? = firstChild
        while (n != null) { if (n is Element && n.namespaceURI == ns && n.localName == local) out += n; n = n.nextSibling }
        return out
    }

    private fun Element.all(ns: String, local: String): List<Element> {
        val nl = getElementsByTagNameNS(ns, local)
        return (0 until nl.length).map { nl.item(it) as Element }
    }

    // ---- Word ----

    fun docxToHtml(file: File): String = ZipFile(file).use { zip ->
        val doc = parse(zip, "word/document.xml") ?: throw IOException("This isn't a Word file")
        val body = doc.all(W, "body").firstOrNull() ?: return@use ""
        val sb = StringBuilder()
        var inList = false
        fun runs(p: Element): String {
            val out = StringBuilder()
            var n: Node? = p.firstChild
            while (n != null) {
                if (n is Element && n.namespaceURI == W) when (n.localName) {
                    "r" -> {
                        val rp = n.children(W, "rPr").firstOrNull()
                        val b = rp?.children(W, "b")?.isNotEmpty() == true
                        val i = rp?.children(W, "i")?.isNotEmpty() == true
                        val text = StringBuilder()
                        var c: Node? = n.firstChild
                        while (c != null) {
                            if (c is Element) when (c.localName) {
                                "t" -> text.append(esc(c.textContent))
                                "tab" -> text.append("&emsp;")
                                "br" -> text.append("<br>")
                            }
                            c = c.nextSibling
                        }
                        var t = text.toString()
                        if (i) t = "<i>$t</i>"
                        if (b) t = "<b>$t</b>"
                        out.append(t)
                    }
                    "hyperlink", "ins", "smartTag" -> out.append(runs(n))
                }
                n = n.nextSibling
            }
            return out.toString()
        }
        fun para(p: Element) {
            val ppr = p.children(W, "pPr").firstOrNull()
            val style = ppr?.children(W, "pStyle")?.firstOrNull()?.getAttributeNS(W, "val")?.lowercase() ?: ""
            val isList = ppr?.children(W, "numPr")?.isNotEmpty() == true
            val text = runs(p)
            if (isList) { if (!inList) { sb.append("<ul>"); inList = true }; sb.append("<li>").append(text).append("</li>"); return }
            if (inList) { sb.append("</ul>"); inList = false }
            val tag = when {
                style == "title" -> "h1"
                style.startsWith("heading1") || style == "heading 1" -> "h1"
                style.startsWith("heading2") -> "h2"
                style.startsWith("heading") -> "h3"
                else -> "p"
            }
            sb.append("<$tag>").append(text.ifEmpty { "&nbsp;" }).append("</$tag>")
        }
        var n: Node? = body.firstChild
        while (n != null) {
            if (n is Element && n.namespaceURI == W) when (n.localName) {
                "p" -> para(n)
                "tbl" -> {
                    if (inList) { sb.append("</ul>"); inList = false }
                    sb.append("<table>")
                    n.children(W, "tr").forEach { tr ->
                        sb.append("<tr>")
                        tr.children(W, "tc").forEach { tc -> sb.append("<td>").append(tc.children(W, "p").joinToString("<br>") { runs(it) }).append("</td>") }
                        sb.append("</tr>")
                    }
                    sb.append("</table>")
                }
            }
            n = n.nextSibling
        }
        if (inList) sb.append("</ul>")
        sb.toString()
    }

    // ---- Excel ----

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) { if (!ch.isLetter()) break; n = n * 26 + (ch.uppercaseChar() - 'A' + 1) }
        return n - 1
    }

    fun xlsxSheets(file: File, maxRows: Int = 2000): List<Sheet> = ZipFile(file).use { zip ->
        val shared = parse(zip, "xl/sharedStrings.xml")?.children(S, "si")?.map { si -> si.all(S, "t").joinToString("") { it.textContent } } ?: emptyList()
        val wb = parse(zip, "xl/workbook.xml") ?: throw IOException("This isn't an Excel file")
        val rels = parse(zip, "xl/_rels/workbook.xml.rels")
        val relTarget = mutableMapOf<String, String>()
        if (rels != null) {
            val nl = rels.getElementsByTagName("Relationship")
            for (i in 0 until nl.length) { val r = nl.item(i) as Element; relTarget[r.getAttribute("Id")] = r.getAttribute("Target") }
        }
        wb.all(S, "sheet").mapIndexed { idx, s ->
            val rid = s.getAttributeNS(R, "id")
            val target = relTarget[rid]?.let { if (it.startsWith("/")) it.removePrefix("/") else "xl/$it" } ?: "xl/worksheets/sheet${idx + 1}.xml"
            val ws = parse(zip, target)
            val rows = mutableListOf<List<String>>()
            ws?.all(S, "row")?.take(maxRows)?.forEach { row ->
                val cells = mutableListOf<String>()
                row.children(S, "c").forEach { c ->
                    val col = colIndex(c.getAttribute("r").ifEmpty { "A" })
                    while (cells.size < col) cells += ""
                    val v = c.children(S, "v").firstOrNull()?.textContent ?: c.all(S, "t").joinToString("") { it.textContent }
                    cells += when (c.getAttribute("t")) {
                        "s" -> v.toIntOrNull()?.let { shared.getOrNull(it) } ?: v
                        "b" -> if (v == "1") "TRUE" else "FALSE"
                        else -> v
                    }
                }
                rows += cells
            }
            Sheet(s.getAttribute("name"), rows)
        }
    }

    // ---- CSV ----

    fun csvRows(file: File, maxRows: Int = 5000): List<List<String>> {
        val text = file.bufferedReader().use { r -> r.readText() }
        val sep = if (file.name.lowercase().endsWith(".tsv")) '\t' else if (text.lineSequence().firstOrNull()?.count { it == ';' } ?: 0 > (text.lineSequence().firstOrNull()?.count { it == ',' } ?: 0)) ';' else ','
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length && rows.size < maxRows) {
            val ch = text[i]
            when {
                quoted && ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == sep -> { row += cell.toString(); cell.clear() }
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row += cell.toString(); cell.clear(); rows += row; row = mutableListOf()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        return rows
    }

    fun tableHtml(rows: List<List<String>>, header: Boolean = true): String {
        val sb = StringBuilder("<table>")
        rows.forEachIndexed { i, r ->
            val tag = if (header && i == 0) "th" else "td"
            sb.append("<tr>"); r.forEach { sb.append("<$tag>").append(esc(it)).append("</$tag>") }; sb.append("</tr>")
        }
        return sb.append("</table>").toString()
    }

    // ---- PowerPoint ----

    /** The text of each slide, in order. */
    fun pptxSlides(file: File): List<List<String>> = ZipFile(file).use { zip ->
        val names = zip.entries().asSequence().map { it.name }
            .filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
            .sortedBy { it.removePrefix("ppt/slides/slide").removeSuffix(".xml").toInt() }.toList()
        if (names.isEmpty()) throw IOException("This isn't a PowerPoint file")
        names.map { n ->
            val s = parse(zip, n) ?: return@map emptyList()
            s.all(A, "p").map { p -> p.all(A, "t").joinToString("") { it.textContent } }.filter { it.isNotBlank() }
        }
    }
}
