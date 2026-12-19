package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The pieces of MEGA's own encryption that GydFile needs. MEGA keys are lists of 32-bit words. */
object MegaCrypto {
    fun b64dec(s: String): ByteArray {
        val t = s.replace('-', '+').replace('_', '/').replace(",", "")
        return Base64.getDecoder().decode(t + "=".repeat((4 - t.length % 4) % 4))
    }
    fun b64enc(b: ByteArray): String = Base64.getEncoder().withoutPadding().encodeToString(b).replace('+', '-').replace('/', '_')

    fun toA32(b: ByteArray): IntArray {
        val padded = if (b.size % 4 == 0) b else b.copyOf(b.size + 4 - b.size % 4)
        val buf = ByteBuffer.wrap(padded)
        return IntArray(padded.size / 4) { buf.int }
    }
    fun toBytes(a: IntArray): ByteArray = ByteBuffer.allocate(a.size * 4).apply { a.forEach { putInt(it) } }.array()

    fun ecbEncrypt(key: ByteArray, data: ByteArray): ByteArray = Cipher.getInstance("AES/ECB/NoPadding").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")); doFinal(data) }
    fun ecbDecrypt(key: ByteArray, data: ByteArray): ByteArray = Cipher.getInstance("AES/ECB/NoPadding").run { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES")); doFinal(data) }
    private fun cbc(mode: Int, key: ByteArray, data: ByteArray) = Cipher.getInstance("AES/CBC/NoPadding").run { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16))); doFinal(data) }

    /** Password key for old (version 1) accounts. */
    fun prepareKey(password: String): ByteArray {
        val p = toA32(password.toByteArray(Charsets.UTF_8))
        var pkey = toBytes(intArrayOf(0x93C467E3.toInt(), 0x7DB0C7A4, 0xD1BE3F81.toInt(), 0x0152CB56))
        val keys = (p.indices step 4).map { j -> toBytes(IntArray(4) { k -> p.getOrElse(j + k) { 0 } }) }
        val ciphers = keys.map { k -> Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES")) } }
        repeat(0x10000) { for (c in ciphers) pkey = c.doFinal(pkey) }
        return pkey
    }

    /** The login hash for version 1 accounts. */
    fun userHash(email: String, pkey: ByteArray): String {
        val s = toA32(email.lowercase().toByteArray(Charsets.UTF_8))
        val h = IntArray(4)
        s.forEachIndexed { i, w -> h[i and 3] = h[i and 3] xor w }
        var hb = toBytes(h)
        val c = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(pkey, "AES")) }
        repeat(0x4000) { hb = c.doFinal(hb) }
        val r = toA32(hb)
        return b64enc(toBytes(intArrayOf(r[0], r[2])))
    }

    /** Version 2 accounts: PBKDF2-SHA512, the first half is the password key and the second half the login hash. */
    fun v2(password: String, salt: ByteArray): Pair<ByteArray, String> {
        val d = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(PBEKeySpec(password.toCharArray(), salt, 100_000, 256)).encoded
        return d.copyOfRange(0, 16) to b64enc(d.copyOfRange(16, 32))
    }

    /** Reads MEGA's big-number format: 2 bytes of bit length, then the number. */
    fun mpis(b: ByteArray, count: Int): List<BigInteger> {
        var i = 0
        return (0 until count).map {
            val bits = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
            val len = (bits + 7) / 8
            val v = BigInteger(1, b.copyOfRange(i + 2, i + 2 + len)); i += 2 + len; v
        }
    }

    fun mpi(v: BigInteger): ByteArray {
        val mag = v.toByteArray().let { if (it[0] == 0.toByte() && it.size > 1) it.copyOfRange(1, it.size) else it }
        val bits = v.bitLength()
        return byteArrayOf((bits shr 8).toByte(), bits.toByte()) + mag
    }

    /** The session id: the server's number unlocked with the account's private key. */
    fun sessionId(csid: String, privkDecrypted: ByteArray): String {
        val (p, q, d) = mpis(privkDecrypted, 3)
        val c = mpis(b64dec(csid), 1)[0]
        val m = c.modPow(d, p.multiply(q)).toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        return b64enc(m.copyOfRange(0, minOf(43, m.size)))
    }

    /** A file's 32-byte node key: AES key, CTR nonce and the MAC, folded the MEGA way. */
    data class FileKey(val key: ByteArray, val nonce: ByteArray, val mac: ByteArray)

    fun fileKey(nodeKey: ByteArray): FileKey {
        val k = toA32(nodeKey)
        return if (k.size >= 8) FileKey(toBytes(intArrayOf(k[0] xor k[4], k[1] xor k[5], k[2] xor k[6], k[3] xor k[7])), toBytes(intArrayOf(k[4], k[5])), toBytes(intArrayOf(k[6], k[7])))
        else FileKey(nodeKey.copyOf(16), ByteArray(8), ByteArray(8))
    }

    fun nodeKeyFor(key: ByteArray, nonce: ByteArray, metaMac: ByteArray): ByteArray {
        val k = toA32(key); val n = toA32(nonce); val m = toA32(metaMac)
        return toBytes(intArrayOf(k[0] xor n[0], k[1] xor n[1], k[2] xor m[0], k[3] xor m[1], n[0], n[1], m[0], m[1]))
    }

    fun decryptAttr(key: ByteArray, enc: String): JsonObject? = runCatching {
        val s = String(cbc(Cipher.DECRYPT_MODE, key, b64dec(enc)), Charsets.UTF_8).trimEnd('\u0000')
        if (!s.startsWith("MEGA{")) null else Json.parseToJsonElement(s.removePrefix("MEGA")).jsonObject
    }.getOrNull()

    fun encryptAttr(key: ByteArray, name: String): String {
        val json = buildJsonObject { put("n", name) }.toString()
        val raw = ("MEGA$json").toByteArray(Charsets.UTF_8)
        return b64enc(cbc(Cipher.ENCRYPT_MODE, key, raw.copyOf((raw.size + 15) / 16 * 16)))
    }

    fun ctr(mode: Int, key: ByteArray, nonce: ByteArray, offset: Long = 0): Cipher {
        val iv = ByteBuffer.allocate(16).put(nonce).putLong(offset / 16).array()
        return Cipher.getInstance("AES/CTR/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }
    }

    /** Where MEGA's upload pieces start: 128 KB, 256 KB … 1 MB, then 1 MB each. */
    fun chunks(size: Long): List<Pair<Long, Int>> {
        val out = ArrayList<Pair<Long, Int>>()
        var pos = 0L; var i = 1
        while (pos < size) {
            val len = minOf(if (i <= 8) i * 131072L else 1048576L, size - pos).toInt()
            out += pos to len; pos += len; i++
        }
        if (out.isEmpty()) out += 0L to 0
        return out
    }

    /** MEGA's file MAC: a CBC-MAC of each piece, then of the pieces' MACs, folded to 8 bytes. */
    class Mac(private val key: ByteArray, private val nonce: ByteArray) {
        private val enc = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        private var fileMac = ByteArray(16)
        fun chunk(data: ByteArray, len: Int) {
            var mac = nonce + nonce
            var i = 0
            while (i < len) {
                val block = ByteArray(16); System.arraycopy(data, i, block, 0, minOf(16, len - i))
                for (k in 0 until 16) block[k] = (block[k].toInt() xor mac[k].toInt()).toByte()
                mac = enc.doFinal(block); i += 16
            }
            val f = ByteArray(16) { (fileMac[it].toInt() xor mac[it].toInt()).toByte() }
            fileMac = enc.doFinal(f)
        }
        fun metaMac(): ByteArray { val m = toA32(fileMac); return toBytes(intArrayOf(m[0] xor m[1], m[2] xor m[3])) }
    }
}

/**
 * MEGA, signed in with its email and password. Files are encrypted on the phone the way MEGA's
 * own apps do it, so MEGA never sees their contents. Paths are MEGA node handles.
 */
class MegaFs(override val id: String, override val title: String, private val email: String, private val password: String) : Vfs {
    override val kind = FsKind.MEGA
    override var root: String = "root"; private set

    private class Node(val h: String, val parent: String, val type: Int, val name: String, val size: Long, val ts: Long, val key: ByteArray)

    private val json = Json { ignoreUnknownKeys = true }
    private val seq = AtomicLong(SecureRandom().nextInt(0x7fffffff).toLong())
    private val lock = Mutex()
    private var sid: String? = null
    private var master: ByteArray? = null
    private var userHandle = ""
    private var nodes: MutableMap<String, Node>? = null
    private var rubbish = ""

    private fun call(cmd: JsonObject): JsonElement {
        val url = "https://g.api.mega.co.nz/cs?id=${seq.incrementAndGet()}" + (sid?.let { "&sid=$it" } ?: "")
        var wait = 500L
        repeat(6) {
            val body = buildJsonArray { add(cmd) }.toString().toRequestBody("application/json".toMediaType())
            val text = Http.client.newCall(Request.Builder().url(url).post(body).build()).execute().use { r ->
                if (r.code == 500 || r.code == 503) null else r.body?.string()
            }
            val el = text?.let { json.parseToJsonElement(it) }
            val code = (el as? JsonPrimitive)?.intOrNull ?: ((el as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.intOrNull
            if (el != null && code != -3 && code != -4) {
                if (code != null && code < 0) throw IOException(errorText(code))
                return (el as? JsonArray)?.firstOrNull() ?: el
            }
            Thread.sleep(wait); wait *= 2
        }
        throw IOException("MEGA is busy; try again in a minute")
    }

    private fun errorText(code: Int) = when (code) {
        -2 -> "MEGA didn't accept the request"; -9 -> "Not found on MEGA"; -11 -> "MEGA refused access"; -15 -> "Sign in to MEGA again"
        -16 -> "This MEGA account is blocked"; -17 -> "Over the MEGA storage or transfer limit"; -18 -> "MEGA isn't available for a moment"
        -26 -> "Two-step sign-in on MEGA isn't supported yet"; -14 -> "MEGA couldn't decrypt it"
        else -> "MEGA said no (error $code)"
    }

    private suspend fun session() = lock.withLock {
        if (sid != null && nodes != null) return@withLock
        withContext(Dispatchers.IO) {
            if (sid == null) login()
            loadNodes()
        }
    }

    private fun login() {
        val pre = call(buildJsonObject { put("a", "us0"); put("user", email.lowercase()) }).jsonObject
        val (pkey, uh) = if (pre["v"]?.jsonPrimitive?.intOrNull == 2) MegaCrypto.v2(password, MegaCrypto.b64dec(pre["s"]!!.jsonPrimitive.content))
            else MegaCrypto.prepareKey(password).let { it to MegaCrypto.userHash(email, it) }
        val r = try { call(buildJsonObject { put("a", "us"); put("user", email.lowercase()); put("uh", uh) }).jsonObject }
            catch (e: IOException) { throw IOException(if (e.message?.contains("-9") == true || e.message?.contains("Not found") == true) "Wrong MEGA email or password" else e.message) }
        val mk = MegaCrypto.ecbDecrypt(pkey, MegaCrypto.b64dec(r["k"]!!.jsonPrimitive.content))
        master = mk
        userHandle = r["u"]?.jsonPrimitive?.contentOrNull ?: ""
        val csid = r["csid"]?.jsonPrimitive?.contentOrNull
        sid = if (csid != null) {
            val privk = MegaCrypto.ecbDecrypt(mk, MegaCrypto.b64dec(r["privk"]!!.jsonPrimitive.content))
            MegaCrypto.sessionId(csid, privk)
        } else {
            val tsid = r["tsid"]?.jsonPrimitive?.content ?: throw IOException("MEGA gave no session")
            val t = MegaCrypto.b64dec(tsid)
            if (!MegaCrypto.ecbEncrypt(mk, t.copyOfRange(0, 16)).contentEquals(t.copyOfRange(t.size - 16, t.size))) throw IOException("Wrong MEGA email or password")
            tsid
        }
    }

    private fun loadNodes() {
        val mk = master!!
        val r = call(buildJsonObject { put("a", "f"); put("c", 1) }).jsonObject
        val map = HashMap<String, Node>()
        for (el in r["f"]?.jsonArray.orEmpty()) {
            val o = el.jsonObject
            val h = o["h"]!!.jsonPrimitive.content
            val t = o["t"]?.jsonPrimitive?.intOrNull ?: 0
            when (t) {
                2 -> { root = h; map[h] = Node(h, "", 2, "MEGA", 0, 0, ByteArray(16)); continue }
                4 -> { rubbish = h; continue }
                3 -> continue
            }
            val kField = o["k"]?.jsonPrimitive?.contentOrNull ?: continue
            val own = kField.split('/').firstOrNull { it.substringBefore(':') == userHandle || userHandle.isEmpty() } ?: continue
            val nodeKey = runCatching { MegaCrypto.ecbDecrypt(mk, MegaCrypto.b64dec(own.substringAfter(':'))) }.getOrNull() ?: continue
            val attrKey = if (t == 0) MegaCrypto.fileKey(nodeKey).key else nodeKey.copyOf(16)
            val name = o["a"]?.jsonPrimitive?.contentOrNull?.let { MegaCrypto.decryptAttr(attrKey, it) }?.get("n")?.jsonPrimitive?.contentOrNull ?: continue
            map[h] = Node(h, o["p"]?.jsonPrimitive?.contentOrNull ?: "", t, name, o["s"]?.jsonPrimitive?.longOrNull ?: 0, (o["ts"]?.jsonPrimitive?.longOrNull ?: 0) * 1000, nodeKey)
        }
        nodes = map
    }

    private fun entry(n: Node) = VEntry(n.name, n.h, n.type != 0, n.size, n.ts)
    private suspend fun node(path: String): Node { session(); return nodes!![path] ?: throw IOException("Not found on MEGA") }

    override suspend fun list(dir: String): List<VEntry> { session(); return nodes!!.values.filter { it.parent == dir && it.type != 2 }.map { entry(it) } }
    override suspend fun stat(path: String): VEntry? { session(); return nodes!![path]?.let { entry(it) } }

    override suspend fun openRead(path: String): InputStream {
        val n = node(path)
        if (n.type != 0) throw IOException("${n.name} is a folder")
        return withContext(Dispatchers.IO) {
            val g = call(buildJsonObject { put("a", "g"); put("g", 1); put("n", n.h) }).jsonObject
            val url = g["g"]?.jsonPrimitive?.contentOrNull ?: throw IOException("MEGA gave no download address")
            val fk = MegaCrypto.fileKey(n.key)
            val stream = Http.check(Http.client.newCall(Request.Builder().url(url).get().build()).execute(), "Downloading ${n.name}").body!!.byteStream()
            CipherInputStream(stream, MegaCrypto.ctr(Cipher.DECRYPT_MODE, fk.key, fk.nonce))
        }
    }

    override suspend fun create(dir: String, name: String): OutputStream {
        session()
        return UploadOnClose { file -> runBlocking { upload(dir, name, file) } }
    }

    private suspend fun upload(dir: String, name: String, file: File) = withContext(Dispatchers.IO) {
        val mk = master!!
        val rnd = SecureRandom()
        val key = ByteArray(16).also { rnd.nextBytes(it) }
        val nonce = ByteArray(8).also { rnd.nextBytes(it) }
        val size = file.length()
        val u = call(buildJsonObject { put("a", "u"); put("s", size) }).jsonObject
        val url = u["p"]?.jsonPrimitive?.contentOrNull ?: throw IOException("MEGA gave no upload address")
        val mac = MegaCrypto.Mac(key, nonce)
        var handle = ""
        file.inputStream().buffered().use { input ->
            for ((offset, len) in MegaCrypto.chunks(size)) {
                val plain = ByteArray(len); var read = 0
                while (read < len) { val r = input.read(plain, read, len - read); if (r < 0) break; read += r }
                mac.chunk(plain, len)
                val enc = MegaCrypto.ctr(Cipher.ENCRYPT_MODE, key, nonce, offset).doFinal(plain)
                handle = Http.check(Http.client.newCall(Request.Builder().url("$url/$offset").post(enc.toRequestBody("application/octet-stream".toMediaType())).build()).execute(),
                    "Uploading $name").use { it.body!!.string() }
                if (handle.startsWith("-") && handle.length < 4) throw IOException(errorText(handle.toIntOrNull() ?: -1))
            }
        }
        val nodeKey = MegaCrypto.nodeKeyFor(key, nonce, mac.metaMac())
        val r = call(buildJsonObject {
            put("a", "p"); put("t", dir)
            put("n", buildJsonArray { add(buildJsonObject {
                put("h", handle); put("t", 0); put("a", MegaCrypto.encryptAttr(key, name)); put("k", MegaCrypto.b64enc(MegaCrypto.ecbEncrypt(mk, nodeKey)))
            }) })
        }).jsonObject
        val made = r["f"]?.jsonArray?.firstOrNull()?.jsonObject
        if (made != null) nodes?.put(made["h"]!!.jsonPrimitive.content, Node(made["h"]!!.jsonPrimitive.content, dir, 0, name, size, System.currentTimeMillis(), nodeKey))
    }

    override suspend fun mkdir(dir: String, name: String): VEntry {
        session()
        return withContext(Dispatchers.IO) {
            val key = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val r = call(buildJsonObject {
                put("a", "p"); put("t", dir)
                put("n", buildJsonArray { add(buildJsonObject {
                    put("h", "xxxxxxxx"); put("t", 1); put("a", MegaCrypto.encryptAttr(key, name)); put("k", MegaCrypto.b64enc(MegaCrypto.ecbEncrypt(master!!, key)))
                }) })
            }).jsonObject
            val h = r["f"]?.jsonArray?.firstOrNull()?.jsonObject?.get("h")?.jsonPrimitive?.content ?: throw IOException("MEGA didn't make the folder")
            val n = Node(h, dir, 1, name, 0, System.currentTimeMillis(), key)
            nodes!![h] = n
            entry(n)
        }
    }

    /** Moves to MEGA's rubbish bin, where MEGA keeps it for a while. */
    override suspend fun delete(path: String) {
        session()
        withContext(Dispatchers.IO) {
            if (rubbish.isNotEmpty()) call(buildJsonObject { put("a", "m"); put("n", path); put("t", rubbish) })
            else call(buildJsonObject { put("a", "d"); put("n", path) })
            val gone = HashSet<String>().apply { add(path) }
            var grew = true
            while (grew) { grew = false; nodes!!.values.forEach { if (it.parent in gone && gone.add(it.h)) grew = true } }
            gone.forEach { nodes!!.remove(it) }
        }
    }

    override suspend fun rename(path: String, newName: String): VEntry {
        val n = node(path)
        return withContext(Dispatchers.IO) {
            val attrKey = if (n.type == 0) MegaCrypto.fileKey(n.key).key else n.key
            call(buildJsonObject {
                put("a", "a"); put("n", n.h); put("attr", MegaCrypto.encryptAttr(attrKey, newName)); put("key", MegaCrypto.b64enc(MegaCrypto.ecbEncrypt(master!!, n.key)))
            })
            val m = Node(n.h, n.parent, n.type, newName, n.size, n.ts, n.key)
            nodes!![n.h] = m
            entry(m)
        }
    }

    override suspend fun move(path: String, newParent: String): VEntry {
        val n = node(path)
        return withContext(Dispatchers.IO) {
            call(buildJsonObject { put("a", "m"); put("n", n.h); put("t", newParent) })
            val m = Node(n.h, newParent, n.type, n.name, n.size, n.ts, n.key)
            nodes!![n.h] = m
            entry(m)
        }
    }

    override suspend fun space(): Space? = runCatching {
        session()
        withContext(Dispatchers.IO) {
            val q = call(buildJsonObject { put("a", "uq"); put("strg", 1) }).jsonObject
            val total = q["mstrg"]!!.jsonPrimitive.longOrNull!!; val used = q["cstrg"]!!.jsonPrimitive.longOrNull!!
            Space(total, total - used)
        }
    }.getOrNull()

    override suspend fun parentOf(path: String): String? { session(); return nodes!![path]?.parent?.takeIf { it.isNotEmpty() } }
}
