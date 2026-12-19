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

    fun parse(bytes: ByteArray): Document = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        isExpandEntityReferences = false
    }.newDocumentBuilder().parse(bytes.inputStream())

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

    fun save(to: File = file) = Xml.rewrite(file, to, mapOf("word/document.xml" to Xml.write(doc)))

    companion object {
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

/** An Excel workbook's cells: shown values, and new values that are numbers or text. */
class XlsxEditor private constructor(private val file: File, val sheetNames: List<String>, private val sheetParts: List<String>, private val shared: List<String>) {
    private val docs = HashMap<Int, Document>()
    private val zipCache = HashMap<String, ByteArray>()

    private fun doc(i: Int): Document = docs.getOrPut(i) { ZipFile(file).use { z -> Xml.parse(Xml.read(z, sheetParts[i]) ?: throw IOException("Sheet missing")) } }

    private fun cellValue(c: Element): String {
        val v = Xml.kids(c, Xml.S, "v").firstOrNull()?.textContent
        return when (c.getAttribute("t")) {
            "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
            "inlineStr" -> Xml.kids(c, Xml.S, "is").firstOrNull()?.let { Xml.all(it, Xml.S, "t").joinToString("") { t -> t.textContent } } ?: ""
            "b" -> if (v == "1") "TRUE" else "FALSE"
            else -> v ?: ""
        }
    }

    /** Every filled cell of a sheet, by reference like "B3". */
    fun cells(sheet: Int): Map<String, String> = Xml.all(doc(sheet), Xml.S, "c").associate { it.getAttribute("r") to cellValue(it) }.filterValues { it.isNotEmpty() }

    fun formula(sheet: Int, ref: String): String? = Xml.all(doc(sheet), Xml.S, "c").firstOrNull { it.getAttribute("r") == ref }?.let { Xml.kids(it, Xml.S, "f").firstOrNull()?.textContent }

    fun set(sheet: Int, ref: String, value: String) {
        val d = doc(sheet)
        val (col, row) = split(ref)
        val data = Xml.all(d, Xml.S, "sheetData").firstOrNull() ?: throw IOException("Sheet has no cells")
        val rowEl = Xml.kids(data, Xml.S, "row").firstOrNull { it.getAttribute("r").toIntOrNull() == row }
            ?: d.createElementNS(Xml.S, "row").also { r ->
                r.setAttribute("r", row.toString())
                data.insertBefore(r, Xml.kids(data, Xml.S, "row").firstOrNull { (it.getAttribute("r").toIntOrNull() ?: 0) > row })
            }
        val cell = Xml.kids(rowEl, Xml.S, "c").firstOrNull { it.getAttribute("r") == ref }
            ?: d.createElementNS(Xml.S, "c").also { c ->
                c.setAttribute("r", ref)
                rowEl.insertBefore(c, Xml.kids(rowEl, Xml.S, "c").firstOrNull { colIndex(split(it.getAttribute("r")).first) > colIndex(col) })
            }
        (0 until cell.childNodes.length).map { cell.childNodes.item(it) }.forEach { cell.removeChild(it) }
        val num = value.trim().toDoubleOrNull()
        if (value.isEmpty()) cell.removeAttribute("t")
        else if (num != null) { cell.removeAttribute("t"); cell.appendChild(d.createElementNS(Xml.S, "v").also { it.textContent = value.trim() }) }
        else {
            cell.setAttribute("t", "inlineStr")
            val isEl = d.createElementNS(Xml.S, "is"); val t = d.createElementNS(Xml.S, "t")
            t.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve"); t.textContent = value
            isEl.appendChild(t); cell.appendChild(isEl)
        }
    }

    fun save(to: File = file) {
        val replace = docs.mapKeys { sheetParts[it.key] }.mapValues { Xml.write(it.value) }.toMutableMap()
        // Ask Excel to recalculate formulas when the file opens, and drop the old calculation order.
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
        fun colIndex(col: String) = col.fold(0) { a, ch -> a * 26 + (ch - 'A' + 1) }
        fun colName(index: Int): String { var n = index; val sb = StringBuilder(); while (n > 0) { val m = (n - 1) % 26; sb.insert(0, 'A' + m); n = (n - 1) / 26 }; return sb.toString() }

        fun open(file: File): XlsxEditor = ZipFile(file).use { z ->
            val wb = Xml.parse(Xml.read(z, "xl/workbook.xml") ?: throw IOException("Not an Excel workbook"))
            val rels = Xml.rels(z, "xl/workbook.xml")
            val sheets = Xml.all(wb, Xml.S, "sheet")
            val shared = Xml.read(z, "xl/sharedStrings.xml")?.let { s -> Xml.all(Xml.parse(s), Xml.S, "si").map { si -> Xml.all(si, Xml.S, "t").filter { t -> (t.parentNode as Element).localName != "rPh" }.joinToString("") { it.textContent } } } ?: emptyList()
            XlsxEditor(file, sheets.map { it.getAttribute("name") }, sheets.map { rels[it.getAttributeNS(Xml.R, "id")] ?: throw IOException("Sheet missing") }, shared)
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

/** The text in a PowerPoint's slides: each text box's paragraphs. */
class PptxEditor private constructor(private val file: File, private val parts: List<String>) {
    private val docs = HashMap<Int, Document>()
    val slideCount get() = parts.size
    private fun doc(i: Int) = docs.getOrPut(i) { ZipFile(file).use { z -> Xml.parse(Xml.read(z, parts[i]) ?: throw IOException("Slide missing")) } }
    private fun paras(slide: Int): List<Element> = Xml.all(doc(slide), Xml.P, "txBody").flatMap { Xml.kids(it, Xml.A, "p") }

    fun texts(slide: Int): List<String> = paras(slide).map { Xml.paraText(it, Xml.A) }
    fun setText(slide: Int, para: Int, text: String) = Xml.setParaText(doc(slide), paras(slide)[para], Xml.A, text)

    fun save(to: File = file) = Xml.rewrite(file, to, docs.mapKeys { parts[it.key] }.mapValues { Xml.write(it.value) })

    companion object {
        fun open(file: File): PptxEditor = ZipFile(file).use { z ->
            val pres = Xml.parse(Xml.read(z, "ppt/presentation.xml") ?: throw IOException("Not a PowerPoint file"))
            val rels = Xml.rels(z, "ppt/presentation.xml")
            PptxEditor(file, Xml.all(pres, Xml.P, "sldId").mapNotNull { rels[it.getAttributeNS(Xml.R, "id")] })
        }
    }
}
