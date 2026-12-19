package com.gydlab.gydfile.core

import com.gydlab.gydfile.core.analyze.BackupMatcher
import com.gydlab.gydfile.core.analyze.FileInfo
import com.gydlab.gydfile.core.flows.Filter
import com.gydlab.gydfile.core.flows.Flow
import com.gydlab.gydfile.core.flows.FlowRunner
import com.gydlab.gydfile.core.flows.FlowStore
import com.gydlab.gydfile.core.flows.FolderSync
import com.gydlab.gydfile.core.flows.Place
import com.gydlab.gydfile.core.flows.Step
import com.gydlab.gydfile.core.journal.FsResolver
import com.gydlab.gydfile.core.photos.PhotoPrint
import com.gydlab.gydfile.core.photos.SimilarPhotos
import com.gydlab.gydfile.core.util.Hash
import com.gydlab.gydfile.core.vault.VaultCrypto
import com.gydlab.gydfile.core.vault.VaultKeys
import com.gydlab.gydfile.core.vfs.LocalFs
import com.gydlab.gydfile.core.vfs.OAuth
import com.gydlab.gydfile.core.vfs.SigV4
import com.gydlab.gydfile.core.vfs.VEntry
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class Phase2Test {
    private fun tmp(): File = Files.createTempDirectory("gyd2").toFile()

    @Test fun sigV4MatchesAwsExample() {
        // AWS S3 documentation, "Example: GET Object".
        val auth = SigV4.authorization(
            method = "GET", path = "/test.txt", query = emptyMap(),
            headers = mapOf(
                "host" to "examplebucket.s3.amazonaws.com", "range" to "bytes=0-9",
                "x-amz-content-sha256" to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                "x-amz-date" to "20130524T000000Z",
            ),
            payloadHash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            accessKey = "AKIAIOSFODNN7EXAMPLE", secret = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY", region = "us-east-1",
        )
        assertEquals(
            "AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/us-east-1/s3/aws4_request, " +
                "SignedHeaders=host;range;x-amz-content-sha256;x-amz-date, Signature=f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41",
            auth,
        )
        assertEquals("a%20b/c%2Bd.txt", SigV4.encode("a b/c+d.txt", keepSlash = true))
    }

    @Test fun pkceChallenge() {
        // RFC 7636 appendix B.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", OAuth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun backupMatcherNeedsChecksumWhenOffered() {
        val d = tmp()
        val a = File(d, "a.jpg").apply { writeText("hello") }
        val b = File(d, "b.jpg").apply { writeText("world") }
        val c = File(d, "c.jpg").apply { writeText("other") }
        val local = listOf(a, b, c).map { FileInfo(it.path, it.name, it.length(), it.lastModified()) }
        val remote = listOf(
            VEntry("A.JPG", "/x/A.JPG", false, 5, 0, md5 = Hash.md5(a)),
            VEntry("b.jpg", "/x/b.jpg", false, 5, 0, md5 = "0".repeat(32)),
            VEntry("c.jpg", "/x/c.jpg", false, 5, 0),
        )
        val m = BackupMatcher.match(local, remote)
        assertEquals(listOf("a.jpg" to true, "c.jpg" to false), m.map { it.local.name to it.checked })
    }

    @Test fun similarPhotos() {
        val base = IntArray(72) { (it * 37) % 256 }
        val near = base.copyOf().also { it[5] = it[5] + 3 }
        val far = IntArray(72) { 255 - (it * 37) % 256 }
        val h1 = SimilarPhotos.dHash(base); val h2 = SimilarPhotos.dHash(near); val h3 = SimilarPhotos.dHash(far)
        assertTrue(SimilarPhotos.distance(h1, h2) <= 2)
        assertTrue(SimilarPhotos.distance(h1, h3) > 20)
        val sets = SimilarPhotos.group(listOf(
            PhotoPrint("/a", h1, 4000, 3000, 10, 5.0), PhotoPrint("/b", h2, 4000, 3000, 10, 9.0), PhotoPrint("/c", h3, 4000, 3000, 10, 1.0),
        ))
        assertEquals(1, sets.size)
        assertEquals("/b", sets[0].best.path)
    }

    @Test fun vaultRoundTripAndTamper() {
        val key = VaultKeys.fromPassword("1234".toCharArray(), VaultKeys.newSalt(), rounds = 1000)
        for (size in listOf(0, 10, 65536, 65536 * 2 + 7)) {
            val data = Random(size).nextBytes(size)
            val enc = ByteArrayOutputStream().also { VaultCrypto.encrypt(ByteArrayInputStream(data), it, key, "secret ü.pdf") }.toByteArray()
            val out = ByteArrayOutputStream()
            assertEquals("secret ü.pdf", VaultCrypto.decrypt(ByteArrayInputStream(enc), out, key))
            assertContentEquals(data, out.toByteArray())
            assertEquals("secret ü.pdf", VaultCrypto.nameOf(ByteArrayInputStream(enc), key))
            if (size > 65536) {
                // Cut off after the first piece: must be refused, not accepted as a shorter file.
                val cut = enc.copyOf(enc.size - 100)
                assertFailsWith<IOException> { VaultCrypto.decrypt(ByteArrayInputStream(cut), ByteArrayOutputStream(), key) }
            }
            val bad = enc.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
            assertFailsWith<IOException> { VaultCrypto.decrypt(ByteArrayInputStream(bad), ByteArrayOutputStream(), key) }
        }
        val other = VaultKeys.fromPassword("9999".toCharArray(), VaultKeys.newSalt(), rounds = 1000)
        val enc = ByteArrayOutputStream().also { VaultCrypto.encrypt(ByteArrayInputStream(byteArrayOf(1, 2)), it, key, "a") }.toByteArray()
        assertFailsWith<IOException> { VaultCrypto.decrypt(ByteArrayInputStream(enc), ByteArrayOutputStream(), other) }
    }

    @Test fun flowRenamesCopiesAndCleansUp() = runTest {
        val root = tmp()
        File(root, "in").mkdirs(); File(root, "out").mkdirs()
        val day = 86_400_000L
        val now = 1_800_000_000_000L
        File(root, "in/scan.pdf").apply { writeText("pdf"); setLastModified(now - 3 * day) }
        File(root, "in/note.txt").apply { writeText("txt"); setLastModified(now - 3 * day) }
        val fs = LocalFs(root.path, id = "local")
        val resolver = FsResolver { if (it == "local") fs else null }
        val runner = FlowRunner(resolver)
        assertTrue(Regex("scan \\d{4}-\\d{2}-\\d{2}\\.pdf").matches(runner.rename("{name} {date}", VEntry("scan.pdf", "/x", false, 1, now), now)))
        val flow = Flow(
            name = "PDFs to out", source = Place("local", fs.root + "/in"), filter = Filter(extensions = listOf("pdf")),
            steps = listOf(Step.Rename("done-{name}"), Step.CopyTo(Place("local", fs.root + "/out")), Step.DeleteAfter(7)),
        )
        val (after, report) = runner.run(flow, now)
        assertEquals(1, report.handled)
        assertTrue(File(root, "out/done-scan.pdf").exists())
        assertTrue(File(root, "in/done-scan.pdf").exists())
        assertTrue(File(root, "in/note.txt").exists())
        assertEquals(1, after.pendingDelete.size)
        // Second run: nothing new; original still waiting.
        val (after2, r2) = runner.run(after, now + day)
        assertEquals(0, r2.handled)
        assertTrue(File(root, "in/done-scan.pdf").exists())
        // After 7 days the original goes.
        val (_, r3) = runner.run(after2, now + 8 * day)
        assertEquals(1, r3.deleted)
        assertTrue(!File(root, "in/done-scan.pdf").exists())
        // Store round trip.
        val store = FlowStore(File(root, "flows.json"))
        store.upsert(after2)
        assertEquals(after2, store.all().single())
    }

    @Test fun folderSyncCopiesOnlyNewOrChanged() = runTest {
        val a = tmp(); val b = tmp()
        File(a, "x/y").mkdirs()
        File(a, "x/y/1.txt").writeText("one"); File(a, "2.txt").writeText("two")
        val fa = LocalFs(a.path, id = "a"); val fb = LocalFs(b.path, id = "b")
        val r1 = FolderSync().run(fa, fa.root, fb, fb.root)
        assertEquals(2, r1.handled)
        assertEquals("one", File(b, "x/y/1.txt").readText())
        val r2 = FolderSync().run(fa, fa.root, fb, fb.root)
        assertEquals(0, r2.handled)
        File(a, "2.txt").writeText("two changed")
        val r3 = FolderSync().run(fa, fa.root, fb, fb.root)
        assertEquals(1, r3.handled)
        assertEquals("two changed", File(b, "2.txt").readText())
    }
}
