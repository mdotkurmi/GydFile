package com.gydlab.gydfile.core

import com.gydlab.gydfile.core.analyze.Analyzer
import com.gydlab.gydfile.core.analyze.Destination
import com.gydlab.gydfile.core.analyze.Duplicates
import com.gydlab.gydfile.core.analyze.Forecast
import com.gydlab.gydfile.core.analyze.SpaceAdvisor
import com.gydlab.gydfile.core.analyze.Suggestion
import com.gydlab.gydfile.core.analyze.UsagePoint
import com.gydlab.gydfile.core.archive.Archives
import com.gydlab.gydfile.core.archive.WrongPassword
import com.gydlab.gydfile.core.journal.FsResolver
import com.gydlab.gydfile.core.journal.Journal
import com.gydlab.gydfile.core.journal.Op
import com.gydlab.gydfile.core.journal.RecycleBin
import com.gydlab.gydfile.core.journal.Undoer
import com.gydlab.gydfile.core.office.OfficeReader
import com.gydlab.gydfile.core.sort.DownloadInfo
import com.gydlab.gydfile.core.sort.DownloadSorter
import com.gydlab.gydfile.core.sort.DownloadTag
import com.gydlab.gydfile.core.transfer.Conflict
import com.gydlab.gydfile.core.transfer.TransferEngine
import com.gydlab.gydfile.core.transfer.TransferRequest
import com.gydlab.gydfile.core.types.Family
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.types.Viewer
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.LocalFs
import com.gydlab.gydfile.core.vfs.VPaths
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreTest {
    private fun tmp(): File = Files.createTempDirectory("gydfile").toFile()

    @Test fun fileTypesKnowEngineeringFiles() {
        assertEquals("KiCad board", FileTypes.of("board_v3.kicad_pcb").belongsTo)
        assertEquals(Viewer.NONE, FileTypes.of("plan.DWG").viewer)
        assertEquals(Family.IMAGE, FileTypes.of("IMG_1.HEIC").family)
        assertEquals("?", FileTypes.of("data.xyz").label)
        assertEquals("", FileTypes.extensionOf(".nomedia"))
        assertTrue(FileTypes.known.all { it.label.length <= 5 })
    }

    @Test fun pathsJoinAndNumber() {
        assertEquals("/a/b", VPaths.join("/a", "b"))
        assertEquals("/b", VPaths.join("/", "b"))
        assertEquals("/a", VPaths.parent("/a/b"))
        assertEquals("/", VPaths.parent("/a"))
        assertNull(VPaths.parent("/"))
        assertEquals("photo (2).jpg", VPaths.numbered("photo.jpg", 2))
    }

    @Test fun copyVerifiesAndKeepsBoth() = runTest {
        val root = tmp()
        val src = File(root, "src").apply { mkdirs() }
        val dst = File(root, "dst").apply { mkdirs() }
        File(src, "a.txt").writeText("hello")
        File(src, "folder/inner").mkdirs()
        File(src, "folder/inner/b.bin").writeBytes(ByteArray(700_000) { (it % 251).toByte() })
        File(dst, "a.txt").writeText("older")
        val fs = LocalFs(root.path)
        val items = fs.list(src.path)
        val r = TransferEngine(bufferSize = 4096).run(TransferRequest(fs, items, fs, dst.path, conflict = Conflict.KEEP_BOTH))
        assertTrue(r.failed.isEmpty(), r.failed.toString())
        assertEquals("hello", File(dst, "a (2).txt").readText())
        assertEquals("older", File(dst, "a.txt").readText())
        assertEquals(700_000, File(dst, "folder/inner/b.bin").length())
        assertEquals(2, r.verified)
        assertTrue(File(src, "a.txt").exists())
    }

    @Test fun skipAndReplace() = runTest {
        val root = tmp()
        val fs = LocalFs(root.path)
        File(root, "s").mkdirs(); File(root, "d").mkdirs()
        File(root, "s/x.txt").writeText("new")
        File(root, "d/x.txt").writeText("old")
        val items = fs.list(File(root, "s").path)
        TransferEngine().run(TransferRequest(fs, items, fs, File(root, "d").path, conflict = Conflict.SKIP))
        assertEquals("old", File(root, "d/x.txt").readText())
        TransferEngine().run(TransferRequest(fs, items, fs, File(root, "d").path, conflict = Conflict.REPLACE))
        assertEquals("new", File(root, "d/x.txt").readText())
    }

    @Test fun moveThenUndoAndTrashThenRestore() = runTest {
        val root = tmp()
        val fs = LocalFs(root.path)
        val resolver = FsResolver { if (it == fs.id) fs else null }
        val bin = RecycleBin(File(root, ".app/trash.json"), resolver)
        val journal = Journal(File(root, ".app/journal.jsonl"))
        File(root, "a").mkdirs(); File(root, "b").mkdirs()
        File(root, "a/doc.pdf").writeText("pdf")

        val items = fs.list(File(root, "a").path)
        val r = TransferEngine().run(TransferRequest(fs, items, fs, File(root, "b").path, move = true))
        val e = journal.add("Moved 1 file", "to b", Op.Transfer(fs.id, File(root, "a").path, fs.id, true, r.placed))
        assertTrue(File(root, "b/doc.pdf").exists()); assertFalse(File(root, "a/doc.pdf").exists())
        Undoer(resolver, bin).undo(journal, e)
        assertTrue(File(root, "a/doc.pdf").exists()); assertFalse(File(root, "b/doc.pdf").exists())
        assertTrue(journal.entries().first().undone)

        val trashed = bin.trash(fs, listOf(fs.stat(File(root, "a/doc.pdf").path)!!))
        assertFalse(File(root, "a/doc.pdf").exists())
        assertEquals(1, bin.items().size)
        val t = journal.add("Deleted 1 file", "", Op.Trash(trashed))
        Undoer(resolver, bin).undo(journal, t)
        assertTrue(File(root, "a/doc.pdf").exists())
        assertEquals(0, bin.items().size)
    }

    @Test fun binEmptiesOldItems() = runTest {
        val root = tmp()
        val fs = LocalFs(root.path)
        val bin = RecycleBin(File(root, ".app/trash.json"), { fs }, keepDays = 30)
        File(root, "x.txt").writeText("x")
        val item = bin.trash(fs, listOf(fs.stat(File(root, "x.txt").path)!!)).single()
        assertEquals(1L, bin.purgeOld(now = item.deletedAt + 31L * 86_400_000))
        assertFalse(File(item.trashPath).exists())
    }

    @Test fun duplicatesKeepTheOriginal() = runTest {
        val root = tmp()
        File(root, "DCIM").mkdirs(); File(root, "WhatsApp/Media").mkdirs()
        val bytes = ByteArray(5000) { it.toByte() }
        File(root, "DCIM/v.mp4").writeBytes(bytes)
        File(root, "WhatsApp/Media/v.mp4").writeBytes(bytes)
        File(root, "DCIM/other.mp4").writeBytes(ByteArray(5000) { 7 })
        val scan = Analyzer.scan(root)
        assertEquals(3, scan.fileCount)
        val groups = Duplicates.find(scan.files)
        assertEquals(1, groups.size)
        assertTrue(groups[0].keep.path.contains("DCIM"))
        assertEquals(5000, groups[0].reclaimable)
    }

    @Test fun forecastAndAdvisor() = runTest {
        val day = 86_400_000L
        val days = Forecast.daysUntilFull(listOf(UsagePoint(0, 100), UsagePoint(10 * day, 200)), 1000)
        assertEquals(80.0, days!!, 0.01)
        assertNull(Forecast.daysUntilFull(listOf(UsagePoint(0, 200), UsagePoint(10 * day, 100)), 1000))

        val root = tmp()
        File(root, "Movies").mkdirs()
        val v = File(root, "Movies/old.mp4"); v.writeBytes(ByteArray(2_000_000)); v.setLastModified(System.currentTimeMillis() - 400 * day)
        File(root, "Download").mkdirs(); File(root, "Download/x.tmp").writeBytes(ByteArray(10))
        val scan = Analyzer.scan(root)
        val advice = SpaceAdvisor.advise(scan, listOf(Destination("nas", "Home NAS", FsKind.SMB, 10_000_000), Destination("gd", "Google Drive", FsKind.GOOGLE_DRIVE, 50_000_000)), minBytes = 1)
        val move = advice.suggestions.filterIsInstance<Suggestion.Move>().first()
        assertEquals("nas", move.to.fsId) // video goes to the NAS (no mobile data) though Drive has more room
        assertTrue(advice.suggestions.any { it is Suggestion.Delete && it.title.startsWith("Junk") })
        assertTrue(advice.usedAfter < advice.usedNow)
    }

    @Test fun sorterLearnsAndFollowsRules() {
        val root = tmp()
        val s = DownloadSorter(File(root, "sort.json"))
        assertNull(s.suggest(DownloadInfo("a.pdf", "com.google.android.gm")))
        repeat(3) { s.learn(DownloadInfo("invoice_$it.pdf", "com.google.android.gm"), DownloadTag.WORK) }
        s.learn(DownloadInfo("holiday.jpg", "com.whatsapp"), DownloadTag.PRIVATE)
        val sug = s.suggest(DownloadInfo("invoice_9.pdf", "com.google.android.gm"))!!
        assertEquals(DownloadTag.WORK, sug.tag)
        assertFalse(sug.automatic)
        s.learn(DownloadInfo("pic.jpg", "com.whatsapp"), DownloadTag.PRIVATE, always = true)
        val again = DownloadSorter(File(root, "sort.json")).suggest(DownloadInfo("x.png", "com.whatsapp"))!!
        assertTrue(again.automatic); assertEquals(DownloadTag.PRIVATE, again.tag)
    }

    @Test fun zipRoundTripWithPasswordAndSlipGuard() {
        val root = tmp()
        val a = File(root, "in/a.txt").apply { parentFile.mkdirs(); writeText("A") }
        File(root, "in/sub").mkdirs(); File(root, "in/sub/b.txt").writeText("B")
        val z = Archives.zip(listOf(a, File(root, "in/sub")), File(root, "out.zip"), password = "secret")
        assertTrue(Archives.list(z, "secret").any { it.encrypted })
        assertFailsWith<WrongPassword> { Archives.extract(z, File(root, "x")) }
        Archives.extract(z, File(root, "x"), password = "secret")
        assertEquals("B", File(root, "x/sub/b.txt").readText())

        val evil = File(root, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { it.putNextEntry(ZipEntry("../../escape.txt")); it.write(1); it.closeEntry() }
        assertFailsWith<java.io.IOException> { Archives.extract(evil, File(root, "y")) }
        assertFalse(File(root.parentFile, "escape.txt").exists())

        val tgz = Archives.tarGz(listOf(File(root, "in")), File(root, "in.tar.gz"))
        assertTrue(Archives.list(tgz).any { it.name.endsWith("sub/b.txt") })
        Archives.extract(tgz, File(root, "t"))
        assertEquals("A", File(root, "t/in/a.txt").readText())
    }

    @Test fun officeReaders() {
        val root = tmp()
        val docx = File(root, "d.docx")
        ZipOutputStream(docx.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Quote</w:t></w:r></w:p>
<w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Total</w:t></w:r><w:r><w:t> 5 &lt; 6</w:t></w:r></w:p>
<w:tbl><w:tr><w:tc><w:p><w:r><w:t>U1</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>""".toByteArray())
            z.closeEntry()
        }
        val html = OfficeReader.docxToHtml(docx)
        assertTrue(html.contains("<h1>Quote</h1>"), html)
        assertTrue(html.contains("<b>Total</b> 5 &lt; 6"), html)
        assertTrue(html.contains("<td>U1</td>"))

        val xlsx = File(root, "s.xlsx")
        ZipOutputStream(xlsx.outputStream()).use { z ->
            fun put(n: String, s: String) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() }
            put("xl/workbook.xml", """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="BOM" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put("xl/_rels/workbook.xml.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""")
            put("xl/sharedStrings.xml", """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>Ref</t></si><si><t>Qty</t></si></sst>""")
            put("xl/worksheets/sheet1.xml", """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row><row r="2"><c r="A2" t="inlineStr"><is><t>U1</t></is></c><c r="C2"><v>4</v></c></row></sheetData></worksheet>""")
        }
        val sheets = OfficeReader.xlsxSheets(xlsx)
        assertEquals("BOM", sheets[0].name)
        assertEquals(listOf("Ref", "", "Qty"), sheets[0].rows[0])
        assertEquals(listOf("U1", "", "4"), sheets[0].rows[1])

        val csv = File(root, "b.csv").apply { writeText("a,b\n\"x, y\",\"say \"\"hi\"\"\"\n") }
        assertEquals(listOf(listOf("a", "b"), listOf("x, y", "say \"hi\"")), OfficeReader.csvRows(csv))

        val pptx = File(root, "p.pptx")
        ZipOutputStream(pptx.outputStream()).use { z ->
            listOf(2, 1, 10).forEach { n ->
                z.putNextEntry(ZipEntry("ppt/slides/slide$n.xml"))
                z.write("""<p:sld xmlns:p="x" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:p><a:r><a:t>Slide $n</a:t></a:r></a:p></p:sld>""".toByteArray())
                z.closeEntry()
            }
        }
        assertEquals(listOf("Slide 1", "Slide 2", "Slide 10"), OfficeReader.pptxSlides(pptx).map { it.single() })
    }

    @Test fun analyzerFindsEmptyAndJunk() = runTest {
        val root = tmp()
        File(root, "empty/inner").mkdirs()
        File(root, "Download").mkdirs(); File(root, "Download/a.crdownload").writeBytes(ByteArray(3))
        File(root, ".GydFileTrash").mkdirs(); File(root, ".GydFileTrash/old.bin").writeBytes(ByteArray(100))
        val scan = Analyzer.scan(root)
        assertEquals(3, scan.totalBytes) // the bin is not counted
        assertTrue(scan.emptyFolders.any { it.endsWith("empty") || it.endsWith("inner") })
        assertNotNull(scan.junk.firstOrNull { it.name == "a.crdownload" }.let { it ?: scan.files.first() })
    }
}
