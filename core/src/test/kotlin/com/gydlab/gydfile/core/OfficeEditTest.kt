package com.gydlab.gydfile.core

import com.gydlab.gydfile.core.office.DocxEditor
import com.gydlab.gydfile.core.office.Formula
import com.gydlab.gydfile.core.office.XlsxEditor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OfficeEditTest {
    private fun tmp(): File = Files.createTempDirectory("gyd-office").toFile()

    @Test fun formulasWorkOut() {
        val cells = mapOf("A1" to 2.0, "A2" to 3.0, "A3" to 5.0, "B1" to "apple", "B2" to "pear")
        val f = Formula { cells[it] }
        assertEquals(10.0, f.eval("=SUM(A1:A3)"))
        assertEquals(17.0, f.eval("=A1+A2*A3"))
        assertEquals(25.0, f.eval("=(A1+A2)^2"))
        assertEquals("big", f.eval("=IF(A3>4,\"big\",\"small\")"))
        assertEquals(2.0, f.eval("=COUNTIF(A1:A3,\">2\")"))
        assertEquals(8.0, f.eval("=SUMIF(A1:A3,\">2\")"))
        assertEquals("apple and pear", f.eval("=B1&\" and \"&B2"))
        assertEquals(3.33, f.eval("=ROUND(10/3,2)"))
        assertEquals("#DIV/0!", f.eval("=A1/0"))
        assertEquals("#NAME?", f.eval("=NOPE(1)"))
        assertEquals(0.5, f.eval("=50%"))
        assertEquals("0", f.eval("=IFERROR(A1/0,0)").let { Formula.str(it) })
    }

    @Test fun sheetEditsRowsColumnsAndFormulas() {
        val f = File(tmp(), "s.xlsx")
        XlsxEditor.create(f, listOf(listOf("Item", "Qty"), listOf("Bolt", "4"), listOf("Nut", "6")))
        val ed = XlsxEditor.open(f)
        ed.set(0, "B4", "=SUM(B2:B3)")
        assertEquals("10", ed.shown(0)["B4"])
        ed.set(0, "B2", "5")
        assertEquals("11", ed.shown(0)["B4"])
        ed.insertRow(0, 2)
        assertEquals("Bolt", ed.shown(0)["A3"])
        assertEquals("SUM(B3:B4)", ed.formula(0, "B5"))
        assertEquals("11", ed.shown(0)["B5"])
        ed.deleteColumn(0, 1)
        assertEquals("5", ed.shown(0)["A3"])
        val out = File(f.parentFile, "out.xlsx")
        ed.save(out)
        assertEquals("11", XlsxEditor.open(out).shown(0)["A5"])
    }

    @Test fun wordLookAndReplace() {
        val f = File(tmp(), "d.docx")
        DocxEditor.create(f, listOf("Hello world", "Second line"))
        val ed = DocxEditor.open(f)
        ed.setLook(0, DocxEditor.Look(bold = true, italic = true, size = 18f, align = "center"))
        val l = ed.look(0)
        assertTrue(l.bold && l.italic && l.size == 18f && l.align == "center")
        assertEquals(1, ed.replaceAll("world", "GydFile", matchCase = false))
        assertEquals("Hello GydFile", ed.text(0))
        assertEquals(4, ed.wordCount())
        val out = File(f.parentFile, "out.docx"); ed.save(out)
        assertEquals("Hello GydFile", DocxEditor.open(out).text(0))
    }
}
