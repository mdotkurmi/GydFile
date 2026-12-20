package com.gydlab.gydfile.core.office

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * Simple editing of Word, Excel and PowerPoint files: the text of paragraphs, the values of cells
 * and the text in slides. Everything else in the file (styles, pictures, tables, charts) is kept as
 * it was; a changed paragraph takes the look of its first piece of text.
 */
internal object Xml {
    const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    const val S = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    const val A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    const val P = "http://schemas.openxmlformats.org/presentationml/2006/main"
    const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    const val PR = "http://schemas.openxmlformats.org/package/2006/relationships"

    fun parse(bytes: ByteArray): Document {
        // Office files never have a DOCTYPE; refuse one so no outside entity can be read in. Android's
        // parser doesn't know the setting (and never reads outside entities), so check the bytes ourselves.
        val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.UTF_8)
        if (head.contains("<!DOCTYPE", ignoreCase = true)) throw IOException("This file has an unexpected DOCTYPE")
        return DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { isExpandEntityReferences = false }
        }.newDocumentBuilder().parse(bytes.inputStream())
    }

    fun write(doc: Document): ByteArray = ByteArrayOutputStream().also { out ->
        TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8"); setOutputProperty(OutputKeys.STANDALONE, "yes")
        }.transform(DOMSource(doc), StreamResult(out))
    }.toByteArray()

    fun kids(e: Element, ns: String, local: String): List<Element> =
        (0 until e.childNodes.length).map { e.childNodes.item(it) }.filterIsInstance<Element>().filter { it.namespaceURI == ns && it.localName == local }

    fun all(e: Node, ns: String, local: String): List<Element> {
        val nl = if (e is Document) e.getElementsByTagNameNS(ns, local) else (e as Element).getElementsByTagNameNS(ns, local)
        return (0 until nl.length).map { nl.item(it) as Element }
    }

    /** Text of runs (w:r or a:r) inside a paragraph, tabs and breaks as characters. */
    fun paraText(p: Element, ns: String): String = buildString {
        for (r in all(p, ns, "r")) for (i in 0 until r.childNodes.length) {
            val c = r.childNodes.item(i) as? Element ?: continue
            when (c.localName) { "t" -> append(c.textContent); "tab" -> append('\t'); "br", "cr" -> append('\n') }
        }
    }

    /** Replaces a paragraph's text: the first run keeps its look, the other runs go. */
    fun setParaText(doc: Document, p: Element, ns: String, text: String) {
        val runs = all(p, ns, "r")
        val prefix = if (ns == W) "w" else "a"
        val keep = runs.firstOrNull()
        runs.drop(1).forEach { it.parentNode.removeChild(it) }
        val run = keep ?: doc.createElementNS(ns, "$prefix:r").also { r -> p.appendChild(r) }
        // Keep only the run's look (rPr); drop old text, tabs and breaks.
        (0 until run.childNodes.length).map { run.childNodes.item(it) }.filter { it is Element && it.localName != "rPr" }.forEach { run.removeChild(it) }
        text.split('\n').forEachIndexed { i, line ->
            if (i > 0) run.appendChild(doc.createElementNS(ns, "$prefix:br"))
            val t = doc.createElementNS(ns, "$prefix:t")
            if (ns == W) t.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve")
            t.textContent = line
            run.appendChild(t)
        }
    }

    fun rewrite(src: File, dst: File, replace: Map<String, ByteArray>, drop: Set<String> = emptySet()) {
        val tmp = File(dst.path + ".part")
        ZipFile(src).use { z ->
            ZipOutputStream(tmp.outputStream().buffered()).use { out ->
                val seen = HashSet<String>()
                for (e in z.entries()) {
                    if (e.name in drop || !seen.add(e.name)) continue
                    out.putNextEntry(ZipEntry(e.name))
                    val r = replace[e.name]
                    if (r != null) out.write(r) else z.getInputStream(e).use { it.copyTo(out) }
                    out.closeEntry()
                }
                for ((name, bytes) in replace) if (name !in seen) { out.putNextEntry(ZipEntry(name)); out.write(bytes); out.closeEntry() }
            }
        }
        if (dst.exists()) dst.delete()
        if (!tmp.renameTo(dst)) { tmp.copyTo(dst, true); tmp.delete() }
    }

    fun read(z: ZipFile, name: String): ByteArray? = z.getEntry(name)?.let { e -> z.getInputStream(e).use { it.readBytes() } }

    fun resolve(base: String, target: String): String {
        if (target.startsWith("/")) return target.trimStart('/')
        val parts = base.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() }.toMutableList()
        for (p in target.split('/')) when (p) { ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex); ".", "" -> {}; else -> parts += p }
        return parts.joinToString("/")
    }

    fun rels(z: ZipFile, part: String): Map<String, String> {
        val relName = part.substringBeforeLast('/', "").let { if (it.isEmpty()) "_rels/" else "$it/_rels/" } + part.substringAfterLast('/') + ".rels"
        val doc = read(z, relName)?.let { parse(it) } ?: return emptyMap()
        return all(doc, PR, "Relationship").associate { it.getAttribute("Id") to resolve(part, it.getAttribute("Target")) }
    }
}

/** A Word document's paragraphs, in order, including those inside tables. */
class DocxEditor private constructor(private val file: File, private val doc: Document) {
    private val paras: MutableList<Element> = Xml.all(doc, Xml.W, "body").firstOrNull()?.let { Xml.all(it, Xml.W, "p") }?.toMutableList() ?: mutableListOf()
    val size get() = paras.size
    fun text(i: Int) = Xml.paraText(paras[i], Xml.W)
    fun texts() = paras.map { Xml.paraText(it, Xml.W) }
    /** The paragraph's style name, such as Heading1, when it has one. */
    fun style(i: Int): String? = Xml.kids(paras[i], Xml.W, "pPr").firstOrNull()?.let { Xml.kids(it, Xml.W, "pStyle").firstOrNull() }?.getAttributeNS(Xml.W, "val")?.ifBlank { null }
    fun inTable(i: Int): Boolean { var n: Node? = paras[i].parentNode; while (n != null) { if (n.localName == "tc") return true; n = n.parentNode }; return false }

    fun setText(i: Int, text: String) = Xml.setParaText(doc, paras[i], Xml.W, text)

    /** Adds a paragraph after [i] that looks like it. */
    fun insertAfter(i: Int, text: String): Int {
        val copy = paras[i].cloneNode(true) as Element
        paras[i].parentNode.insertBefore(copy, paras[i].nextSibling)
        paras.add(i + 1, copy)
        setText(i + 1, text)
        return i + 1
    }

    fun delete(i: Int) {
        val p = paras[i]
        // A table cell must keep one paragraph.
        if (p.parentNode.localName == "tc" && Xml.kids(p.parentNode as Element, Xml.W, "p").size == 1) { setText(i, ""); return }
        p.parentNode.removeChild(p); paras.removeAt(i)
    }

    /** Bold, italic, underline, size (points) and alignment of a paragraph, from its first piece of text. */
    data class Look(val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false, val size: Float? = null, val align: String? = null)

    private fun on(rPr: Element?, name: String): Boolean = rPr?.let { Xml.kids(it, Xml.W, name).firstOrNull() }?.let { el ->
        val v = el.getAttributeNS(Xml.W, "val"); v.isEmpty() || (v != "0" && v != "false" && v != "none")
    } ?: false

    fun look(i: Int): Look {
        val p = paras[i]
        val rPr = Xml.all(p, Xml.W, "r").firstOrNull()?.let { Xml.kids(it, Xml.W, "rPr").firstOrNull() }
        val pPr = Xml.kids(p, Xml.W, "pPr").firstOrNull()
        return Look(on(rPr, "b"), on(rPr, "i"), on(rPr, "u"),
            rPr?.let { Xml.kids(it, Xml.W, "sz").firstOrNull() }?.getAttributeNS(Xml.W, "val")?.toFloatOrNull()?.div(2),
            pPr?.let { Xml.kids(it, Xml.W, "jc").firstOrNull() }?.getAttributeNS(Xml.W, "val")?.ifBlank { null })
    }

    /** Sets the look of a whole paragraph; Word's required order of settings is kept so the file stays valid. */
    fun setLook(i: Int, look: Look) {
        val p = paras[i]
        var runs = Xml.all(p, Xml.W, "r")
        if (runs.isEmpty()) { setText(i, ""); runs = Xml.all(p, Xml.W, "r") }
        for (r in runs) {
            val rPr = Xml.kids(r, Xml.W, "rPr").firstOrNull() ?: doc.createElementNS(Xml.W, "w:rPr").also { r.insertBefore(it, r.firstChild) }
            fun set(name: String, want: Boolean, value: String? = null) {
                Xml.kids(rPr, Xml.W, name).forEach { rPr.removeChild(it) }
                if (want) rPr.appendChild(doc.createElementNS(Xml.W, "w:$name").also { if (value != null) it.setAttributeNS(Xml.W, "w:val", value) })
            }
            set("b", look.bold); set("bCs", look.bold); set("i", look.italic); set("iCs", look.italic)
            set("u", look.underline, "single")
            val half = look.size?.let { (it * 2).toInt().toString() }
            set("sz", half != null, half); set("szCs", half != null, half)
            order(rPr, rPrOrder)
        }
        val pPr = Xml.kids(p, Xml.W, "pPr").firstOrNull() ?: doc.createElementNS(Xml.W, "w:pPr").also { p.insertBefore(it, p.firstChild) }
        Xml.kids(pPr, Xml.W, "jc").forEach { pPr.removeChild(it) }
        look.align?.let { a -> pPr.appendChild(doc.createElementNS(Xml.W, "w:jc").also { it.setAttributeNS(Xml.W, "w:val", a) }) }
        order(pPr, pPrOrder)
    }

    private fun order(parent: Element, names: List<String>) {
        val kids = (0 until parent.childNodes.length).map { parent.childNodes.item(it) }.filterIsInstance<Element>()
        val sorted = kids.sortedBy { names.indexOf(it.localName).let { i -> if (i < 0) names.size else i } }
        kids.forEach { parent.removeChild(it) }
        sorted.forEach { parent.appendChild(it) }
    }

    /** Replaces text everywhere; returns how many paragraphs changed. */
    fun replaceAll(find: String, with: String, matchCase: Boolean): Int {
        if (find.isEmpty()) return 0
        var n = 0
        for (i in paras.indices) {
            val t = text(i)
            if (t.contains(find, ignoreCase = !matchCase)) { setText(i, t.replace(find, with, ignoreCase = !matchCase)); n++ }
        }
        return n
    }

    fun wordCount(): Int = paras.sumOf { p -> Xml.paraText(p, Xml.W).split(Regex("\\s+")).count { it.isNotBlank() } }

    fun save(to: File = file) = Xml.rewrite(file, to, mapOf("word/document.xml" to Xml.write(doc)))

    companion object {
        private val rPrOrder = listOf("rStyle", "rFonts", "b", "bCs", "i", "iCs", "caps", "smallCaps", "strike", "dstrike", "outline", "shadow", "emboss",
            "imprint", "noProof", "snapToGrid", "vanish", "webHidden", "color", "spacing", "w", "kern", "position", "sz", "szCs", "highlight", "u", "effect",
            "bdr", "shd", "fitText", "vertAlign", "rtl", "cs", "em", "lang", "eastAsianLayout", "specVanish", "oMath", "rPrChange")
        private val pPrOrder = listOf("pStyle", "keepNext", "keepLines", "pageBreakBefore", "framePr", "widowControl", "numPr", "suppressLineNumbers", "pBdr",
            "shd", "tabs", "suppressAutoHyphens", "kinsoku", "wordWrap", "overflowPunct", "topLinePunct", "autoSpaceDE", "autoSpaceDN", "bidi",
            "adjustRightInd", "snapToGrid", "spacing", "ind", "contextualSpacing", "mirrorIndents", "suppressOverlap", "jc", "textDirection",
            "textAlignment", "textboxTightWrap", "outlineLvl", "divId", "cnfStyle", "rPr", "sectPr", "pPrChange")

        fun open(file: File): DocxEditor = ZipFile(file).use { z ->
            DocxEditor(file, Xml.parse(Xml.read(z, "word/document.xml") ?: throw IOException("Not a Word document")))
        }

        /** A new Word document with these paragraphs. */
        fun create(file: File, paragraphs: List<String>) {
            fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val body = paragraphs.ifEmpty { listOf("") }.joinToString("") { "<w:p><w:r><w:t xml:space=\"preserve\">${esc(it)}</w:t></w:r></w:p>" }
            ZipOutputStream(file.outputStream().buffered()).use { z ->
                fun put(n: String, s: String) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() }
                put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
                put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="${Xml.PR}"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
                put("word/document.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="${Xml.W}"><w:body>$body<w:sectPr/></w:body></w:document>""")
            }
        }
    }
}

/**
 * An Excel workbook's cells: shown values (formulas worked out again as you type), new values,
 * new formulas, and inserting or deleting rows and columns. Styles, charts and pictures are kept.
 */
class XlsxEditor private constructor(
    private val file: File, val sheetNames: List<String>, private val sheetParts: List<String>, private val shared: List<String>,
    /** For each cell style number: true when it shows a date. */
    private val dateStyles: Set<Int>,
) {
    private val docs = HashMap<Int, Document>()

    private fun doc(i: Int): Document = docs.getOrPut(i) {
        ZipFile(file).use { z -> Xml.parse(Xml.read(z, sheetParts[i]) ?: throw IOException("Sheet missing")) }.also { normalize(it) }
    }

    /** Some programs leave out the row and cell addresses; give every row and cell its address. */
    private fun normalize(d: Document) {
        val data = Xml.all(d, Xml.S, "sheetData").firstOrNull() ?: return
        var row = 0
        for (r in Xml.kids(data, Xml.S, "row")) {
            row = r.getAttribute("r").toIntOrNull() ?: (row + 1)
            r.setAttribute("r", row.toString())
            var col = 0
            for (c in Xml.kids(r, Xml.S, "c")) {
                val ref = c.getAttribute("r")
                col = if (ref.isNotEmpty()) runCatching { colIndex(split(ref).first) }.getOrDefault(col + 1) else col + 1
                if (ref.isEmpty()) c.setAttribute("r", colName(col) + row)
            }
        }
    }

    private fun cellEls(sheet: Int): List<Element> = Xml.all(doc(sheet), Xml.S, "c")

    private fun rawValue(c: Element): String {
        val v = Xml.kids(c, Xml.S, "v").firstOrNull()?.textContent
        return when (c.getAttribute("t")) {
            "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
            "inlineStr" -> Xml.kids(c, Xml.S, "is").firstOrNull()?.let { Xml.all(it, Xml.S, "t").joinToString("") { t -> t.textContent } } ?: ""
            "b" -> if (v == "1") "TRUE" else "FALSE"
            "str", "e" -> v ?: ""
            else -> v ?: ""
        }
    }

    private fun isDate(c: Element) = c.getAttribute("s").toIntOrNull()?.let { it in dateStyles } == true && c.getAttribute("t").let { it.isEmpty() || it == "n" }

    /** Every filled cell's value as stored, by reference like "B3". */
    fun cells(sheet: Int): Map<String, String> = cellEls(sheet).associate { it.getAttribute("r") to rawValue(it) }.filterValues { it.isNotEmpty() }

    /**
     * What each cell shows: formulas worked out again from the other cells (so a changed number
     * updates its totals straight away), and dates as dates.
     */
    fun shown(sheet: Int): Map<String, String> {
        val els = cellEls(sheet)
        val stored = HashMap<String, String>(); val formulas = HashMap<String, String>(); val dates = HashSet<String>()
        for (c in els) {
            val r = c.getAttribute("r"); stored[r] = rawValue(c)
            Xml.kids(c, Xml.S, "f").firstOrNull()?.textContent?.takeIf { it.isNotBlank() }?.let { formulas[r] = it }
            if (isDate(c)) dates += r
        }
        val done = HashMap<String, Any?>(); val busy = HashSet<String>()
        lateinit var f: Formula
        fun value(ref: String): Any? {
            done[ref]?.let { return it }
            val fx = formulas[ref]
            val v: Any? = if (fx != null && !fx.contains('!') && !fx.contains('[')) {
                if (!busy.add(ref)) return "#CYCLE!"
                Formula { value(it) }.eval(fx).also { busy.remove(ref) }
            } else stored[ref]?.let { it.toDoubleOrNull() ?: it.takeIf { s -> s.isNotEmpty() } }
            done[ref] = v
            return v
        }
        f = Formula { value(it) }
        val out = HashMap<String, String>()
        for (ref in stored.keys + formulas.keys) {
            val v = value(ref)
            val text = if (ref in dates && v is Double) dateText(v) else Formula.str(v)
            if (text.isNotEmpty()) out[ref] = text
        }
        return out
    }

    private fun dateText(serial: Double): String {
        val days = kotlin.math.floor(serial).toLong()
        val ms = (days - 25569) * 86_400_000L + ((serial - days) * 86_400_000).toLong()
        val fmt = if (serial - days > 1e-9) "dd MMM yyyy HH:mm" else "dd MMM yyyy"
        return java.text.SimpleDateFormat(fmt, java.util.Locale.getDefault()).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(ms))
    }

    fun formula(sheet: Int, ref: String): String? = cellEls(sheet).firstOrNull { it.getAttribute("r") == ref }?.let { Xml.kids(it, Xml.S, "f").firstOrNull()?.textContent }

    /** What to put in the edit box for a cell: "=FORMULA" or its stored value. */
    fun raw(sheet: Int, ref: String): String = formula(sheet, ref)?.let { "=$it" } ?: cellEls(sheet).firstOrNull { it.getAttribute("r") == ref }?.let { rawValue(it) } ?: ""

    private fun rowEl(d: Document, row: Int, create: Boolean): Element? {
        val data = Xml.all(d, Xml.S, "sheetData").firstOrNull() ?: throw IOException("Sheet has no cells")
        return Xml.kids(data, Xml.S, "row").firstOrNull { it.getAttribute("r").toIntOrNull() == row }
            ?: if (!create) null else d.createElementNS(Xml.S, "row").also { r ->
                r.setAttribute("r", row.toString())
                data.insertBefore(r, Xml.kids(data, Xml.S, "row").firstOrNull { (it.getAttribute("r").toIntOrNull() ?: 0) > row })
            }
    }

    /** Sets a cell: a number, text, or a formula starting with "=". Empty clears it. */
    fun set(sheet: Int, ref: String, value: String) {
        val d = doc(sheet)
        val (col, row) = split(ref)
        val rowEl = rowEl(d, row, true)!!
        val cell = Xml.kids(rowEl, Xml.S, "c").firstOrNull { it.getAttribute("r") == ref }
            ?: d.createElementNS(Xml.S, "c").also { c ->
                c.setAttribute("r", ref)
                rowEl.insertBefore(c, Xml.kids(rowEl, Xml.S, "c").firstOrNull { colIndex(split(it.getAttribute("r")).first) > colIndex(col) })
            }
        (0 until cell.childNodes.length).map { cell.childNodes.item(it) }.forEach { cell.removeChild(it) }
        val num = value.trim().toDoubleOrNull()
        when {
            value.isEmpty() -> cell.removeAttribute("t")
            value.startsWith("=") && value.length > 1 -> {
                cell.removeAttribute("t")
                cell.appendChild(d.createElementNS(Xml.S, "f").also { it.textContent = value.substring(1).trim() })
                // A value for programs that don't work formulas out; Excel works it out again on opening.
                val v = shown(sheet)[ref]
                if (v != null) {
                    if (v.toDoubleOrNull() != null) cell.appendChild(d.createElementNS(Xml.S, "v").also { it.textContent = v })
                    else { cell.setAttribute("t", "str"); cell.appendChild(d.createElementNS(Xml.S, "v").also { it.textContent = v }) }
                }
            }
            num != null -> { cell.removeAttribute("t"); cell.appendChild(d.createElementNS(Xml.S, "v").also { it.textContent = value.trim() }) }
            else -> {
                cell.setAttribute("t", "inlineStr")
                val isEl = d.createElementNS(Xml.S, "is"); val t = d.createElementNS(Xml.S, "t")
                t.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve"); t.textContent = value
                isEl.appendChild(t); cell.appendChild(isEl)
            }
        }
    }

    private val refRx = Regex("""(?<![A-Za-z_!])(\$?)([A-Z]{1,3})(\$?)([0-9]{1,7})(?![0-9(])""")

    /** Moves cell addresses in a formula or range text after rows or columns are put in or taken out. */
    private fun shiftRefs(text: String, rowAt: Int, rowBy: Int, colAt: Int, colBy: Int): String = refRx.replace(text) { m ->
        var c = colIndex(m.groupValues[2]); var r = m.groupValues[4].toInt()
        if (rowBy != 0 && r >= rowAt) r = (r + rowBy).coerceAtLeast(1)
        if (colBy != 0 && c >= colAt) c = (c + colBy).coerceAtLeast(1)
        m.groupValues[1] + colName(c) + m.groupValues[3] + r
    }

    private fun shift(sheet: Int, rowAt: Int, rowBy: Int, colAt: Int, colBy: Int) {
        val d = doc(sheet)
        val data = Xml.all(d, Xml.S, "sheetData").firstOrNull() ?: return
        for (r in Xml.kids(data, Xml.S, "row")) {
            val row = r.getAttribute("r").toInt()
            val newRow = if (rowBy != 0 && row >= rowAt) row + rowBy else row
            r.setAttribute("r", newRow.toString())
            r.removeAttribute("spans")
            for (c in Xml.kids(r, Xml.S, "c")) {
                val (col, _) = split(c.getAttribute("r"))
                var ci = colIndex(col)
                if (colBy != 0 && ci >= colAt) ci += colBy
                c.setAttribute("r", colName(ci) + newRow)
            }
        }
        for (f in Xml.all(d, Xml.S, "f")) f.textContent = shiftRefs(f.textContent, rowAt, rowBy, colAt, colBy)
        for (m in Xml.all(d, Xml.S, "mergeCell")) m.setAttribute("ref", shiftRefs(m.getAttribute("ref"), rowAt, rowBy, colAt, colBy))
        Xml.all(d, Xml.S, "dimension").forEach { it.parentNode.removeChild(it) }
    }

    fun insertRow(sheet: Int, at: Int) = shift(sheet, at, 1, 0, 0)

    fun deleteRow(sheet: Int, row: Int) {
        val d = doc(sheet)
        rowEl(d, row, false)?.let { it.parentNode.removeChild(it) }
        shift(sheet, row + 1, -1, 0, 0)
    }

    fun insertColumn(sheet: Int, at: Int) = shift(sheet, 0, 0, at, 1)

    fun deleteColumn(sheet: Int, col: Int) {
        for (c in cellEls(sheet)) if (colIndex(split(c.getAttribute("r")).first) == col) c.parentNode.removeChild(c)
        shift(sheet, 0, 0, col + 1, -1)
    }

    /** The last used row and column of a sheet. */
    fun extent(sheet: Int): Pair<Int, Int> {
        var r = 0; var c = 0
        for (el in cellEls(sheet)) { val (col, row) = split(el.getAttribute("r")); r = maxOf(r, row); c = maxOf(c, colIndex(col)) }
        return r to c
    }

    fun save(to: File = file) {
        val replace = docs.mapKeys { sheetParts[it.key] }.mapValues { Xml.write(it.value) }.toMutableMap()
        // Ask Excel to work formulas out again when the file opens, and drop the old calculation order.
        ZipFile(file).use { z ->
            Xml.read(z, "xl/workbook.xml")?.let { wb ->
                val d = Xml.parse(wb)
                val calc = Xml.all(d, Xml.S, "calcPr").firstOrNull() ?: d.createElementNS(Xml.S, "calcPr").also { d.documentElement.appendChild(it) }
                calc.setAttribute("fullCalcOnLoad", "1")
                replace["xl/workbook.xml"] = Xml.write(d)
            }
        }
        Xml.rewrite(file, to, replace, drop = setOf("xl/calcChain.xml"))
    }

    companion object {
        fun split(ref: String): Pair<String, Int> = ref.takeWhile { it.isLetter() }.uppercase() to (ref.dropWhile { it.isLetter() }.toIntOrNull() ?: throw IOException("Bad cell $ref"))
        fun colIndex(col: String) = col.fold(0) { a, ch -> a * 26 + (ch.uppercaseChar() - 'A' + 1) }
        fun colName(index: Int): String { var n = index; val sb = StringBuilder(); while (n > 0) { val m = (n - 1) % 26; sb.insert(0, 'A' + m); n = (n - 1) / 26 }; return sb.toString() }

        private val builtInDates = (14..22).toSet() + setOf(27, 30, 36, 45, 46, 47, 50, 57)

        private fun dateStyles(z: ZipFile): Set<Int> {
            val d = Xml.read(z, "xl/styles.xml")?.let { Xml.parse(it) } ?: return emptySet()
            val custom = Xml.all(d, Xml.S, "numFmt").filter { f ->
                val code = f.getAttribute("formatCode").replace(Regex("\"[^\"]*\"|\\[[^\\]]*\\]"), "").lowercase()
                code.contains('d') || code.contains('y') || (code.contains('m') && !code.contains('0'))
            }.mapNotNull { it.getAttribute("numFmtId").toIntOrNull() }.toSet()
            val xfs = Xml.all(d, Xml.S, "cellXfs").firstOrNull()?.let { Xml.kids(it, Xml.S, "xf") } ?: return emptySet()
            return xfs.indices.filter { i -> xfs[i].getAttribute("numFmtId").toIntOrNull()?.let { it in builtInDates || it in custom } == true }.toSet()
        }

        fun open(file: File): XlsxEditor = ZipFile(file).use { z ->
            val wb = Xml.parse(Xml.read(z, "xl/workbook.xml") ?: throw IOException("Not an Excel workbook"))
            val rels = Xml.rels(z, "xl/workbook.xml")
            val sheets = Xml.all(wb, Xml.S, "sheet")
            val shared = Xml.read(z, "xl/sharedStrings.xml")?.let { s -> Xml.all(Xml.parse(s), Xml.S, "si").map { si -> Xml.all(si, Xml.S, "t").filter { t -> (t.parentNode as Element).localName != "rPh" }.joinToString("") { it.textContent } } } ?: emptyList()
            XlsxEditor(file, sheets.map { it.getAttribute("name") }, sheets.map { rels[it.getAttributeNS(Xml.R, "id")] ?: throw IOException("Sheet missing") }, shared,
                runCatching { dateStyles(z) }.getOrDefault(emptySet()))
        }

        /** A new workbook with one sheet of these rows. */
        fun create(file: File, rows: List<List<String>>) {
            ZipOutputStream(file.outputStream().buffered()).use { z ->
                fun put(n: String, s: String) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() }
                put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""")
                put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="${Xml.PR}"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
                put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="${Xml.S}" xmlns:r="${Xml.R}"><sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>""")
                put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="${Xml.PR}"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
                put("xl/worksheets/sheet1.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="${Xml.S}"><sheetData/></worksheet>""")
            }
            if (rows.isNotEmpty()) open(file).apply {
                rows.forEachIndexed { r, row -> row.forEachIndexed { c, v -> if (v.isNotEmpty()) set(0, colName(c + 1) + (r + 1), v) } }
                save()
            }
        }
    }
}

/** The text in a PowerPoint's slides, and the slides themselves: copy, delete and move. */
class PptxEditor private constructor(private val file: File, private val parts: MutableList<String>, private val relIds: MutableList<String>) {
    private val docs = HashMap<String, Document>()
    private val added = HashMap<String, ByteArray>()
    private var pres: Document? = null
    private var presRels: Document? = null
    private var types: Document? = null
    val slideCount get() = parts.size

    private fun read(name: String): ByteArray? = added[name] ?: ZipFile(file).use { z -> Xml.read(z, name) }
    private fun doc(i: Int) = docs.getOrPut(parts[i]) { Xml.parse(read(parts[i]) ?: throw IOException("Slide missing")) }
    private fun paras(slide: Int): List<Element> = Xml.all(doc(slide), Xml.P, "txBody").flatMap { Xml.kids(it, Xml.A, "p") }
    private fun presDoc() = pres ?: Xml.parse(read("ppt/presentation.xml")!!).also { pres = it }
    private fun relsDoc() = presRels ?: Xml.parse(read("ppt/_rels/presentation.xml.rels")!!).also { presRels = it }
    private fun typesDoc() = types ?: Xml.parse(read("[Content_Types].xml")!!).also { types = it }
    private fun sldIds(): List<Element> = Xml.all(presDoc(), Xml.P, "sldId")

    fun texts(slide: Int): List<String> = paras(slide).map { Xml.paraText(it, Xml.A) }
    fun setText(slide: Int, para: Int, text: String) = Xml.setParaText(doc(slide), paras(slide)[para], Xml.A, text)

    /** A new line after [para] in the same text box, looking like it. */
    fun insertAfter(slide: Int, para: Int, text: String) {
        val p = paras(slide)[para]
        val copy = p.cloneNode(true) as Element
        p.parentNode.insertBefore(copy, p.nextSibling)
        Xml.setParaText(doc(slide), copy, Xml.A, text)
    }

    fun deletePara(slide: Int, para: Int) {
        val p = paras(slide)[para]
        if (Xml.kids(p.parentNode as Element, Xml.A, "p").size <= 1) Xml.setParaText(doc(slide), p, Xml.A, "") else p.parentNode.removeChild(p)
    }

    /** Puts a copy of slide [i] right after it. */
    fun duplicate(i: Int) {
        val src = parts[i]
        val existing = ZipFile(file).use { z -> z.entries().toList().map { it.name } } + added.keys
        var n = parts.size + 1
        while ("ppt/slides/slide$n.xml" in existing) n++
        val name = "ppt/slides/slide$n.xml"
        added[name] = Xml.write(doc(i))
        val srcRels = src.substringBeforeLast('/') + "/_rels/" + src.substringAfterLast('/') + ".rels"
        read(srcRels)?.let { r ->
            val d = Xml.parse(r)
            // The copy doesn't share the speaker notes.
            Xml.all(d, Xml.PR, "Relationship").filter { it.getAttribute("Type").endsWith("/notesSlide") }.forEach { it.parentNode.removeChild(it) }
            added["ppt/slides/_rels/slide$n.xml.rels"] = Xml.write(d)
        }
        val t = typesDoc()
        t.documentElement.appendChild(t.createElementNS("http://schemas.openxmlformats.org/package/2006/content-types", "Override").also {
            it.setAttribute("PartName", "/$name"); it.setAttribute("ContentType", "application/vnd.openxmlformats-officedocument.presentationml.slide+xml")
        })
        val rels = relsDoc()
        val usedR = Xml.all(rels, Xml.PR, "Relationship").map { it.getAttribute("Id") }.toSet()
        var k = usedR.size + 1; while ("rId$k" in usedR) k++
        val rid = "rId$k"
        rels.documentElement.appendChild(rels.createElementNS(Xml.PR, "Relationship").also {
            it.setAttribute("Id", rid); it.setAttribute("Type", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide"); it.setAttribute("Target", "slides/slide$n.xml")
        })
        val ids = sldIds()
        val newId = maxOf(255L, ids.maxOfOrNull { it.getAttribute("id").toLongOrNull() ?: 0L } ?: 0L) + 1
        val after = ids[i]
        val el = presDoc().createElementNS(Xml.P, "p:sldId").also { it.setAttribute("id", newId.toString()); it.setAttributeNS(Xml.R, "r:id", rid) }
        after.parentNode.insertBefore(el, after.nextSibling)
        parts.add(i + 1, name); relIds.add(i + 1, rid)
    }

    /** Takes slide [i] out of the show (its file stays inside, unused). */
    fun delete(i: Int) {
        if (parts.size <= 1) throw IOException("A presentation needs at least one slide")
        val el = sldIds()[i]
        el.parentNode.removeChild(el)
        parts.removeAt(i); relIds.removeAt(i)
    }

    fun move(from: Int, to: Int) {
        if (to !in parts.indices || from == to) return
        val ids = sldIds()
        val el = ids[from]; val parent = el.parentNode
        parent.removeChild(el)
        val rest = sldIds()
        if (to >= rest.size) parent.appendChild(el) else parent.insertBefore(el, rest[to])
        parts.add(to, parts.removeAt(from)); relIds.add(to, relIds.removeAt(from))
    }

    fun save(to: File = file) {
        val replace = HashMap<String, ByteArray>(added)
        docs.forEach { (k, v) -> replace[k] = Xml.write(v) }
        pres?.let { replace["ppt/presentation.xml"] = Xml.write(it) }
        presRels?.let { replace["ppt/_rels/presentation.xml.rels"] = Xml.write(it) }
        types?.let { replace["[Content_Types].xml"] = Xml.write(it) }
        Xml.rewrite(file, to, replace)
    }

    companion object {
        fun open(file: File): PptxEditor = ZipFile(file).use { z ->
            val pres = Xml.parse(Xml.read(z, "ppt/presentation.xml") ?: throw IOException("Not a PowerPoint file"))
            val rels = Xml.rels(z, "ppt/presentation.xml")
            val ids = Xml.all(pres, Xml.P, "sldId").map { it.getAttributeNS(Xml.R, "id") }.filter { rels[it] != null }
            PptxEditor(file, ids.map { rels[it]!! }.toMutableList(), ids.toMutableList())
        }
    }
}
