package com.gydlab.gydfile.core

import com.gydlab.gydfile.core.eng.BomReader
import com.gydlab.gydfile.core.eng.Excellon
import com.gydlab.gydfile.core.eng.Gerber
import com.gydlab.gydfile.core.eng.Highlight
import com.gydlab.gydfile.core.eng.LayerKind
import com.gydlab.gydfile.core.eng.Prim
import com.gydlab.gydfile.core.share.FtpShare
import com.gydlab.gydfile.core.share.HttpShare
import com.gydlab.gydfile.core.share.shQuote
import com.gydlab.gydfile.core.vfs.LocalFs
import com.gydlab.gydfile.core.vfs.ShellFs
import com.gydlab.gydfile.core.vfs.Shells
import com.gydlab.gydfile.core.vfs.SigV4
import kotlinx.coroutines.test.runTest
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase3Test {
    private fun tmp(): File = Files.createTempDirectory("gyd3").toFile()

    private val gerber = """
        G04 test board*
        %FSLAX26Y26*%
        %MOMM*%
        %TF.FileFunction,Copper,L1,Top*%
        %ADD10C,0.250000*%
        %ADD11R,1.500000X1.000000*%
        D10*
        X0Y0D02*
        X10000000Y0D01*
        G75*
        G03X0Y10000000I-10000000J0D01*
        D11*
        X5000000Y5000000D03*
        G36*
        X20000000Y0D02*
        G01*
        X30000000Y0D01*
        X30000000Y10000000D01*
        X20000000Y0D01*
        G37*
        M02*
    """.trimIndent()

    @Test fun gerberParses() {
        val l = Gerber.parse("board-F_Cu.gbr", gerber)
        assertEquals(LayerKind.TOP_COPPER, l.kind)
        assertEquals(1, l.prims.count { it is Prim.Flash })
        assertEquals(1, l.prims.count { it is Prim.Region })
        val tracks = l.prims.filterIsInstance<Prim.Track>()
        assertTrue(tracks.size > 10) // one line plus a quarter circle in pieces
        val b = assertNotNull(l.bounds)
        assertEquals(30.0, b.maxX, 0.01)
        assertEquals(10.125, b.maxY, 0.01) // arc top plus half the track width
        val last = tracks.last()
        assertEquals(0.0, last.x2, 1e-6); assertEquals(10.0, last.y2, 1e-6)
        // The arc stays on the circle of radius 10.
        tracks.drop(1).forEach { assertEquals(10.0, Math.hypot(it.x2, it.y2), 1e-6) }
    }

    @Test fun inchFormatAndKinds() {
        val g = "%FSLAX24Y24*%%MOIN*%%ADD10C,0.010*%D10*X0Y0D02*X10000Y0D01*M02*"
        val l = Gerber.parse("x.gbl", g)
        assertEquals(LayerKind.BOTTOM_COPPER, l.kind)
        assertEquals(25.4, (l.prims[0] as Prim.Track).x2, 1e-9)
        assertEquals(LayerKind.OUTLINE, Gerber.kindOf("proj-Edge_Cuts.gm1"))
        assertEquals(LayerKind.TOP_SILK, Gerber.kindOf("TOP.GTO"))
        assertEquals(LayerKind.INNER_COPPER, Gerber.kindOf("board.g2"))
        assertTrue(Gerber.isGerberLike("a.GTL")); assertTrue(!Gerber.isGerberLike("a.pdf"))
    }

    @Test fun excellonReadsHoles() {
        val drl = """
            M48
            METRIC,TZ
            T1C0.800
            T2C3.200
            %
            T1
            X10.0Y5.0
            X20.0Y5.0
            T2
            X1.5Y1.5
            M30
        """.trimIndent()
        val l = Excellon.parse("board.drl", drl)
        assertEquals(3, l.holes.size)
        assertEquals(3.2, l.holes.last().dia, 1e-9)
        assertEquals(20.0, l.holes[1].x, 1e-9)
        val board = Gerber.board(listOf("board.drl" to drl, "b-F_Cu.gbr" to gerber))
        assertEquals(1, board.copperLayers)
        assertEquals(mapOf(0.8 to 2, 3.2 to 1), board.drillTable)
        val noDecimals = "M48\nINCH,LZ\nT1C0.0320\n%\nT1\nX01Y005\nM30"
        val h = Excellon.parse("x.drl", noDecimals).holes.single()
        assertEquals(25.4, h.x, 1e-6); assertEquals(12.7, h.y, 1e-6)
    }

    @Test fun bomGroups() {
        val rows = listOf(
            listOf("Project X BOM"),
            listOf("Designator", "Quantity", "Value", "Footprint", "Manufacturer Part Number"),
            listOf("R1, R2", "2", "10k", "0603", "RC0603FR-0710KL"),
            listOf("R5-R7", "3", "10k", "0603", "RC0603FR-0710KL"),
            listOf("C1", "2", "100n", "0402", ""),
            listOf("", "", "", "", ""),
        )
        val bom = assertNotNull(BomReader.read(rows))
        assertEquals(1, bom.headerRow)
        assertEquals(2, bom.uniqueParts)
        assertEquals(7, bom.totalParts)
        assertEquals(listOf("R1", "R2", "R5", "R6", "R7"), bom.lines.first { it.value == "10k" }.designators)
        assertEquals(1, bom.mismatched.size)
        assertEquals(1, bom.missingMpn.size)
        assertNull(BomReader.read(listOf(listOf("a", "b"), listOf("1", "2"))))
    }

    @Test fun highlightBasics() {
        val code = "fun main() { val s = \"hi // not\" // note\n  return 42 }"
        val sp = Highlight.spans(code, "kt")
        fun kindAt(text: String) = sp.first { code.substring(it.start, it.end) == text }.kind
        assertEquals(Highlight.Kind.KEYWORD, kindAt("fun"))
        assertEquals(Highlight.Kind.STRING, kindAt("\"hi // not\""))
        assertEquals(Highlight.Kind.COMMENT, kindAt("// note"))
        assertEquals(Highlight.Kind.NUMBER, kindAt("42"))
        assertEquals("py", Highlight.languageOf("a.py")); assertEquals("xml", Highlight.languageOf("x.svg")); assertNull(Highlight.languageOf("a.bin"))
        assertTrue(Highlight.spans("<a href=\"x\"><!-- c --></a>", "xml").any { it.kind == Highlight.Kind.COMMENT })
    }

    @Test fun presignMatchesAwsExample() {
        // AWS S3 documentation, "Example: Presigned URL".
        val q = SigV4.presign("/test.txt", "examplebucket.s3.amazonaws.com", "AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
            "us-east-1", "20130524T000000Z", 86400)
        assertEquals("aeeed9bbccd4d02ee5c0109b86d86835f995330da4c265957d157751f604d404", q["X-Amz-Signature"])
    }

    @Test fun httpShareServesAndGuards() {
        val root = tmp(); File(root, "docs").mkdirs(); File(root, "docs/a b.txt").writeText("hello world")
        val fs = LocalFs(root.path)
        val share = HttpShare(fs, root.path, allowUpload = true, key = "k3y")
        val port = share.start(0, InetAddress.getLoopbackAddress())
        try {
            fun get(path: String, range: String? = null): Pair<Int, String> {
                val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
                range?.let { c.setRequestProperty("Range", it) }
                val code = c.responseCode
                return code to ((if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: "")
            }
            assertEquals(403, get("/").first)
            val (code, page) = get("/docs/?k=k3y")
            assertEquals(200, code); assertTrue("a b.txt" in page)
            assertEquals("hello world", get("/docs/a%20b.txt?k=k3y").second)
            assertEquals(206 to "world", get("/docs/a%20b.txt?k=k3y", "bytes=6-").let { it })
            assertEquals(400, get("/../etc/passwd?k=k3y").first.let { if (it == 404) 400 else it })
            val put = URL("http://127.0.0.1:$port/docs/new.txt?k=k3y").openConnection() as HttpURLConnection
            put.requestMethod = "PUT"; put.doOutput = true; put.setFixedLengthStreamingMode(3)
            put.outputStream.use { it.write("abc".toByteArray()) }
            assertEquals(201, put.responseCode)
            assertEquals("abc", File(root, "docs/new.txt").readText())
        } finally { share.stop() }
    }

    @Test fun ftpShareWorksWithAClient() {
        val root = tmp(); File(root, "in.txt").writeText("from phone")
        val fs = LocalFs(root.path)
        val ftp = FtpShare(fs, root.path, allowWrite = true, password = "pw")
        val port = ftp.start(0, InetAddress.getLoopbackAddress())
        val c = FTPClient()
        try {
            c.connect("127.0.0.1", port)
            assertTrue(!c.login("gydfile", "wrong"))
            assertTrue(c.login("gydfile", "pw"))
            c.enterLocalPassiveMode(); c.setFileType(FTP.BINARY_FILE_TYPE)
            assertEquals(listOf("in.txt"), c.listNames().toList())
            val out = ByteArrayOutputStream(); assertTrue(c.retrieveFile("in.txt", out)); assertEquals("from phone", out.toString())
            assertTrue(c.makeDirectory("sub")); assertTrue(c.changeWorkingDirectory("sub"))
            assertTrue(c.storeFile("up.bin", ByteArrayInputStream(ByteArray(100_000) { it.toByte() })))
            assertEquals(100_000, File(root, "sub/up.bin").length())
            assertEquals("/sub", c.printWorkingDirectory())
            // Going above the shared folder stops at its top.
            assertTrue(c.changeWorkingDirectory("/../.."))
            assertEquals("/", c.printWorkingDirectory())
            assertTrue(c.rename("sub/up.bin", "moved.bin")); assertTrue(File(root, "moved.bin").exists())
            c.logout()
        } finally { runCatching { c.disconnect() }; ftp.stop() }
    }

    @Test fun shellQuotingAndShellFs() = runTest {
        val root = tmp()
        val odd = "it's a \"test\" \$(rm -rf x).txt"
        File(root, odd).writeText("x")
        val p = Shells.plain.start("cat ${shQuote(File(root, odd).path)}")
        assertEquals("x", p.inputStream.bufferedReader().readText())
        val fs = ShellFs("root", "Root", root.path, Shells.plain)
        fs.mkdir(root.path, "d")
        fs.create(root.path + "/d", "f.txt").use { it.write("hello".toByteArray()) }
        val names = fs.list(root.path).map { it.name }.toSet()
        assertEquals(setOf(odd, "d"), names)
        assertEquals("hello", fs.openRead(root.path + "/d/f.txt").bufferedReader().readText())
        assertEquals(5, fs.stat(root.path + "/d/f.txt")?.size)
        fs.rename(root.path + "/d/f.txt", "g.txt"); assertTrue(File(root, "d/g.txt").exists())
        fs.delete(root.path + "/d"); assertTrue(!File(root, "d").exists())
    }
}
