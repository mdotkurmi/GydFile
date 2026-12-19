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
}
