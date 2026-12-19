package com.gydlab.gydfile.core

import com.gydlab.gydfile.core.office.DocxEditor
import com.gydlab.gydfile.core.office.OfficeReader
import com.gydlab.gydfile.core.office.PptxEditor
import com.gydlab.gydfile.core.office.XlsxEditor
import com.gydlab.gydfile.core.sign.Certificates
import com.gydlab.gydfile.core.sign.CmsSigner
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class Phase5Test {
    private fun tmp(): File = Files.createTempDirectory("gyd5").toFile()

    @Test fun ownCertificateSignsAndVerifies() {
        val p12 = Certificates.makeOwn("Manish Test", "m@example.com", "GydLab", 3, "pw".toCharArray())
        assertFailsWith<IOException> { Certificates.open(p12, "nope".toCharArray()) }
        val id = Certificates.open(p12, "pw".toCharArray())
        assertEquals("Manish Test", id.name)
        assertEquals("m@example.com", id.email)
        assertTrue(id.selfSigned); assertTrue(!id.expired)
        val content = "the bytes Adobe hashes".toByteArray()
        val sig = CmsSigner.sign(content.inputStream(), id)
        val cms = CMSSignedData(CMSProcessableByteArray(content), sig)
        val signer = cms.signerInfos.signers.single()
        @Suppress("UNCHECKED_CAST") val cert = cms.certificates.getMatches(signer.sid as org.bouncycastle.util.Selector<X509CertificateHolder>).single()
        assertTrue(signer.verify(JcaSimpleSignerInfoVerifierBuilder().setProvider(BouncyCastleProvider()).build(cert)))
        // Changed content must fail.
        val bad = CMSSignedData(CMSProcessableByteArray("other".toByteArray()), sig).signerInfos.signers.single()
        assertTrue(runCatching { bad.verify(JcaSimpleSignerInfoVerifierBuilder().setProvider(BouncyCastleProvider()).build(cert)) }.getOrDefault(false).not())
    }

    @Test fun docxEdit() {
        val f = File(tmp(), "a.docx")
        DocxEditor.create(f, listOf("Title", "First line", "Second & <third>"))
        val d = DocxEditor.open(f)
        assertEquals(listOf("Title", "First line", "Second & <third>"), d.texts())
        d.setText(1, "Changed line")
        d.insertAfter(2, "Added")
        d.delete(0)
        val out = File(f.parentFile, "b.docx")
        d.save(out)
        assertEquals(listOf("Changed line", "Second & <third>", "Added"), DocxEditor.open(out).texts())
        val html = OfficeReader.docxToHtml(out)
        assertTrue("Changed line" in html && "Added" in html)
    }

    @Test fun xlsxEdit() {
        val f = File(tmp(), "a.xlsx")
        XlsxEditor.create(f, listOf(listOf("Part", "Qty"), listOf("R1", "4")))
        val x = XlsxEditor.open(f)
        assertEquals(listOf("Sheet1"), x.sheetNames)
        assertEquals(mapOf("A1" to "Part", "B1" to "Qty", "A2" to "R1", "B2" to "4"), x.cells(0))
        x.set(0, "B2", "10"); x.set(0, "C1", "Note"); x.set(0, "A5", "Last"); x.set(0, "AA1", "far")
        x.save()
        val y = XlsxEditor.open(f)
        assertEquals("10", y.cells(0)["B2"]); assertEquals("Note", y.cells(0)["C1"]); assertEquals("Last", y.cells(0)["A5"]); assertEquals("far", y.cells(0)["AA1"])
        val rows = OfficeReader.xlsxSheets(f).first().rows
        assertEquals("Note", rows[0][2])
        assertEquals(27, XlsxEditor.colIndex("AA")); assertEquals("AA", XlsxEditor.colName(27))
    }

    @Test fun pptxEdit() {
        val f = File(tmp(), "a.pptx")
        val p = "http://schemas.openxmlformats.org/presentationml/2006/main"
        val a = "http://schemas.openxmlformats.org/drawingml/2006/main"
        val r = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(n: String, s: String) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() }
            put("ppt/presentation.xml", """<p:presentation xmlns:p="$p" xmlns:r="$r"><p:sldIdLst><p:sldId id="256" r:id="rId2"/></p:sldIdLst></p:presentation>""")
            put("ppt/_rels/presentation.xml.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId2" Type="x" Target="slides/slide1.xml"/></Relationships>""")
            put("ppt/slides/slide1.xml", """<p:sld xmlns:p="$p" xmlns:a="$a"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:rPr b="1"/><a:t>Hello</a:t></a:r><a:r><a:t> world</a:t></a:r></a:p><a:p><a:r><a:t>Second</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>""")
        }
        val e = PptxEditor.open(f)
        assertEquals(1, e.slideCount)
        assertEquals(listOf("Hello world", "Second"), e.texts(0))
        e.setText(0, 0, "Hi there")
        e.save()
        assertEquals(listOf("Hi there", "Second"), PptxEditor.open(f).texts(0))
        assertTrue(OfficeReader.pptxSlides(f).first().any { "Hi there" in it })
    }

    @Test fun duplicateMemoSkipsUnchangedFiles() = kotlinx.coroutines.runBlocking {
        val d = tmp()
        val a = File(d, "a.bin").apply { writeBytes(ByteArray(5000) { 7 }) }
        val b = File(d, "b.bin").apply { writeBytes(ByteArray(5000) { 7 }) }
        val c = File(d, "c.bin").apply { writeBytes(ByteArray(5000) { 9 }) }
        fun infos() = listOf(a, b, c).map { com.gydlab.gydfile.core.analyze.FileInfo(it.path, it.name, it.length(), it.lastModified()) }
        val memoFile = File(d, "memo.tsv")
        val memo = com.gydlab.gydfile.core.analyze.HashMemo(memoFile)
        val first = com.gydlab.gydfile.core.analyze.Duplicates.find(infos(), memo = memo)
        assertEquals(1, first.size); assertEquals(2, first[0].files.size)
        assertTrue(memoFile.exists())
        // A fresh memo from disk answers without reading: change the bytes but keep size and time, and the answer stays.
        val again = com.gydlab.gydfile.core.analyze.HashMemo(memoFile)
        assertEquals(3, again.size)
        val t = c.lastModified(); c.writeBytes(ByteArray(5000) { 7 }); c.setLastModified(t)
        assertEquals(2, com.gydlab.gydfile.core.analyze.Duplicates.find(infos(), memo = again)[0].files.size)
        // A file that is gone is dropped from the memo.
        b.delete()
        com.gydlab.gydfile.core.analyze.Duplicates.find(infos().filter { File(it.path).exists() }, memo = again)
        assertEquals(2, com.gydlab.gydfile.core.analyze.HashMemo(memoFile).size)
    }

    @Test fun pictureAdjustments() {
        val w = 20; val h = 10
        val px = IntArray(w * h) { i -> (255 shl 24) or ((i * 7 % 256) shl 16) or ((i * 13 % 256) shl 8) or (i * 29 % 256) }
        val same = px.copyOf(); com.gydlab.gydfile.core.image.PixelOps.adjust(same, w, h, com.gydlab.gydfile.core.image.Adjust())
        assertTrue(same.contentEquals(px))
        val mono = px.copyOf(); com.gydlab.gydfile.core.image.PixelOps.adjust(mono, w, h, com.gydlab.gydfile.core.image.Look.MONO.adjust)
        mono.forEach { c -> val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255; assertTrue(kotlin.math.abs(r - g) <= 1 && kotlin.math.abs(g - b) <= 1) }
        val bright = px.copyOf(); com.gydlab.gydfile.core.image.PixelOps.adjust(bright, w, h, com.gydlab.gydfile.core.image.Adjust(exposure = 0.5f))
        assertTrue(bright.sumOf { it and 255 } > px.sumOf { it and 255 })
        val blurred = com.gydlab.gydfile.core.image.PixelOps.blur(px, w, h, 2)
        assertEquals(px.size, blurred.size)
        val block = com.gydlab.gydfile.core.image.PixelOps.pixelate(px, w, h, 5)
        assertEquals(block[0], block[4]); assertEquals(block[0], block[4 * w + 4])
        assertEquals(1f, com.gydlab.gydfile.core.image.PixelOps.straightenScale(400, 300, 0f), 0.0001f)
        assertTrue(com.gydlab.gydfile.core.image.PixelOps.straightenScale(400, 300, 10f) < 0.9f)
        val dark = IntArray(1000) { (255 shl 24) or (40 shl 16) or (40 shl 8) or 60 }
        for (i in 0 until 1000 step 3) dark[i] = (255 shl 24) or (90 shl 16) or (90 shl 8) or 110
        assertTrue(com.gydlab.gydfile.core.image.PixelOps.auto(dark).contrast > 0f)
    }

    @Test fun fileMemoRemembersUnchangedFiles() {
        val d = tmp(); val f = File(d, "memo.tsv")
        val m = com.gydlab.gydfile.core.util.FileMemo(f)
        m.put("/a.jpg", 10, 100, "SCREENSHOT\t0.9"); m.put("/b.jpg", 20, 200, "PHOTO\t0.5"); m.save()
        val again = com.gydlab.gydfile.core.util.FileMemo(f)
        assertEquals("SCREENSHOT\t0.9", again.get("/a.jpg", 10, 100))
        assertEquals(null, again.get("/a.jpg", 11, 100))
        again.save(keep = setOf("/b.jpg"))
        assertEquals(1, com.gydlab.gydfile.core.util.FileMemo(f).size)
    }
}
