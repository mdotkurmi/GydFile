package com.gydlab.gydfile.core

import com.gydlab.gydfile.core.analyze.CrossDuplicates
import com.gydlab.gydfile.core.vfs.MegaCrypto
import com.gydlab.gydfile.core.vfs.VEntry
import kotlinx.coroutines.test.runTest
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateCrtKey
import javax.crypto.Cipher
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Phase4Test {
    @Test fun crossDuplicates() = runTest {
        fun e(name: String, size: Long, md5: String? = null, path: String = "/$name") = VEntry(name, path, false, size, 1000, md5 = md5)
        val phone = listOf(e("a.jpg", 500_000), e("b.mp4", 900_000), e("solo.txt", 200_000))
        val drive = listOf(e("a.jpg", 500_000, "aa"), e("other.jpg", 500_000, "bb"), e("b.mp4", 900_000, "cc"))
        val box = listOf(e("b.mp4", 900_000))
        val groups = CrossDuplicates.find(listOf("phone" to phone, "drive" to drive, "box" to box), md5Of = { f ->
            f.entry.md5 ?: if (f.place == "phone") mapOf("a.jpg" to "aa", "b.mp4" to "cc")[f.entry.name] else null
        })
        assertEquals(2, groups.size)
        val video = groups.first { it.size == 900_000L }
        assertEquals(setOf("phone", "drive", "box"), video.files.map { it.place }.toSet())
        assertEquals(false, video.checked) // Box has no checksum, so matched by name only
        assertEquals("phone", video.keep.place)
        val photo = groups.first { it.size == 500_000L }
        assertTrue(photo.checked); assertEquals(2, photo.files.size)
    }

    @Test fun megaHelpers() {
        val bytes = Random(1).nextBytes(32)
        assertContentEquals(bytes, MegaCrypto.b64dec(MegaCrypto.b64enc(bytes)))
        assertContentEquals(bytes, MegaCrypto.toBytes(MegaCrypto.toA32(bytes)))
        val key = Random(2).nextBytes(16)
        val attr = MegaCrypto.encryptAttr(key, "Résumé 2026.pdf")
        assertEquals("Résumé 2026.pdf", MegaCrypto.decryptAttr(key, attr)?.get("n")?.toString()?.trim('"'))
        // Node key folding round trip.
        val nonce = Random(3).nextBytes(8); val mac = Random(4).nextBytes(8)
        val fk = MegaCrypto.fileKey(MegaCrypto.nodeKeyFor(key, nonce, mac))
        assertContentEquals(key, fk.key); assertContentEquals(nonce, fk.nonce); assertContentEquals(mac, fk.mac)
        // Chunks: 128K, 256K … then 1 MB.
        val c = MegaCrypto.chunks(8_000_000)
        assertEquals(listOf(0L to 131072, 131072L to 262144), c.take(2))
        assertEquals(8_000_000L, c.sumOf { it.second.toLong() })
        assertEquals(1048576, c[8].second)
        // CTR from an offset matches CTR from the start.
        val data = Random(5).nextBytes(300_000)
        val whole = MegaCrypto.ctr(Cipher.ENCRYPT_MODE, key, nonce).doFinal(data)
        val tail = MegaCrypto.ctr(Cipher.ENCRYPT_MODE, key, nonce, 131072).doFinal(data.copyOfRange(131072, data.size))
        assertContentEquals(whole.copyOfRange(131072, whole.size), tail)
        val v2 = MegaCrypto.v2("secret", ByteArray(32) { it.toByte() })
        assertEquals(16, v2.first.size); assertEquals(22, v2.second.length)
    }

    @Test fun megaSessionIdFromRsa() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val k = kp.private as RSAPrivateCrtKey
        val sid = Random(6).nextBytes(43)
        val m = BigInteger(1, sid + Random(7).nextBytes(212))
        val c = m.modPow(k.publicExponent, k.modulus)
        val privk = MegaCrypto.mpi(k.primeP) + MegaCrypto.mpi(k.primeQ) + MegaCrypto.mpi(k.privateExponent) + MegaCrypto.mpi(k.crtCoefficient)
        assertEquals(MegaCrypto.b64enc(sid), MegaCrypto.sessionId(MegaCrypto.b64enc(MegaCrypto.mpi(c)), privk))
    }
}
