package com.gydlab.gydfile.core.vfs

import com.gydlab.gydfile.core.util.Hash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.xml.parsers.DocumentBuilderFactory

/** AWS Signature Version 4, the signing every S3-compatible service accepts. */
object SigV4 {
    private fun hmac(key: ByteArray, data: String): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data.toByteArray()) }

    fun sha256Hex(data: ByteArray): String = Hash.hex(MessageDigest.getInstance("SHA-256").digest(data))

    fun signingKey(secret: String, date: String, region: String, service: String): ByteArray =
        hmac(hmac(hmac(hmac("AWS4$secret".toByteArray(), date), region), service), "aws4_request")

    /** URI-encodes like AWS wants: everything but A-Z a-z 0-9 - _ . ~ (and "/" in paths). */
    fun encode(s: String, keepSlash: Boolean): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~' || (keepSlash && ch == '/')) sb.append(ch)
            else sb.append('%').append("%02X".format(c))
        }
        return sb.toString()
    }

    /**
     * The Authorization header for a request. [headers] must hold host, x-amz-date and
     * x-amz-content-sha256, plus any other header to sign.
     */
    fun authorization(
        method: String, path: String, query: Map<String, String>, headers: Map<String, String>,
        payloadHash: String, accessKey: String, secret: String, region: String, service: String = "s3",
    ): String {
        val amzDate = headers.getValue("x-amz-date")
        val date = amzDate.substring(0, 8)
        val canonicalQuery = query.entries.map { encode(it.key, false) to encode(it.value, false) }.sortedWith(compareBy({ it.first }, { it.second }))
            .joinToString("&") { "${it.first}=${it.second}" }
        val sorted = headers.entries.map { it.key.lowercase() to it.value.trim().replace(Regex("\\s+"), " ") }.sortedBy { it.first }
        val canonicalHeaders = sorted.joinToString("") { "${it.first}:${it.second}\n" }
        val signed = sorted.joinToString(";") { it.first }
        val canonical = listOf(method, encode(path, true), canonicalQuery, canonicalHeaders, signed, payloadHash).joinToString("\n")
        val scope = "$date/$region/$service/aws4_request"
        val toSign = "AWS4-HMAC-SHA256\n$amzDate\n$scope\n${sha256Hex(canonical.toByteArray())}"
        val sig = Hash.hex(hmac(signingKey(secret, date, region, service), toSign))
        return "AWS4-HMAC-SHA256 Credential=$accessKey/$scope, SignedHeaders=$signed, Signature=$sig"
    }

    /**
     * Query parameters for a presigned GET: a link anyone can open until it expires (at most 7 days).
     * [path] is the request path as the server sees it, [host] the host header.
     */
    fun presign(path: String, host: String, accessKey: String, secret: String, region: String, amzDate: String, expires: Long, service: String = "s3"): Map<String, String> {
        val date = amzDate.substring(0, 8)
        val scope = "$date/$region/$service/aws4_request"
        val q = sortedMapOf(
            "X-Amz-Algorithm" to "AWS4-HMAC-SHA256", "X-Amz-Credential" to "$accessKey/$scope", "X-Amz-Date" to amzDate,
            "X-Amz-Expires" to expires.coerceIn(1, 604800).toString(), "X-Amz-SignedHeaders" to "host",
        )
        val canonicalQuery = q.entries.joinToString("&") { "${encode(it.key, false)}=${encode(it.value, false)}" }
        val canonical = listOf("GET", encode(path, true), canonicalQuery, "host:$host\n", "host", "UNSIGNED-PAYLOAD").joinToString("\n")
        val toSign = "AWS4-HMAC-SHA256\n$amzDate\n$scope\n${sha256Hex(canonical.toByteArray())}"
        return q + ("X-Amz-Signature" to Hash.hex(hmac(signingKey(secret, date, region, service), toSign)))
    }

    fun amzDate(now: Date = Date()): String =
        SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(now)
}

/**
 * Amazon S3 and services that speak its language: Cloudflare R2, Backblaze B2, Wasabi, MinIO.
 * Paths look like "/photos/2026/a.jpg" inside [bucket]; folders are key prefixes ending in "/".
 */
class S3Fs(
    override val id: String,
    override val title: String,
    endpoint: String,
    private val bucket: String,
    private val region: String,
    private val accessKey: String,
    private val secretKey: String,
) : Vfs, Linkable {
    override val kind = FsKind.S3
    override val root = "/"
    private val base = endpoint.trimEnd('/').let { if (it.startsWith("http")) it else "https://$it" }
    private val host = base.substringAfter("://").substringBefore('/')
    private val unsigned = "UNSIGNED-PAYLOAD"

    private fun key(path: String) = path.trim('/')
    private fun prefix(dir: String) = key(dir).let { if (it.isEmpty()) "" else "$it/" }

    private fun call(method: String, objectKey: String, query: Map<String, String> = emptyMap(), body: RequestBody? = null,
                     extra: Map<String, String> = emptyMap()): okhttp3.Response {
        val path = "/$bucket" + if (objectKey.isEmpty()) "" else "/$objectKey"
        val headers = mutableMapOf("host" to host, "x-amz-date" to SigV4.amzDate(), "x-amz-content-sha256" to unsigned)
        headers.putAll(extra.mapKeys { it.key.lowercase() })
        val auth = SigV4.authorization(method, path, query, headers, unsigned, accessKey, secretKey, region)
        val q = query.entries.joinToString("&") { "${SigV4.encode(it.key, false)}=${SigV4.encode(it.value, false)}" }
        val url = base + SigV4.encode(path, true) + if (q.isEmpty()) "" else "?$q"
        val b = Request.Builder().url(url).header("Authorization", auth)
        headers.forEach { (k, v) -> if (k != "host") b.header(k, v) }
        b.method(method, body ?: if (method == "PUT" || method == "POST") ByteArray(0).toRequestBody(null) else null)
        return Http.client.newCall(b.build()).execute()
    }

    private val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    private data class Page(val files: List<VEntry>, val dirs: List<String>, val next: String?)

    private fun listPage(prefix: String, delimiter: Boolean, token: String?): Page {
        val q = mutableMapOf("list-type" to "2", "prefix" to prefix)
        if (delimiter) q["delimiter"] = "/"
        if (token != null) q["continuation-token"] = token
        val xml = Http.check(call("GET", "", q), "Listing $bucket").use { it.body!!.bytes() }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.inputStream()).documentElement
        fun Element.t(tag: String) = getElementsByTagName(tag).item(0)?.textContent
        val contents = doc.getElementsByTagName("Contents")
        val files = (0 until contents.length).map { contents.item(it) as Element }.mapNotNull { c ->
            val k = c.t("Key") ?: return@mapNotNull null
            if (k == prefix) return@mapNotNull null
            val etag = c.t("ETag")?.trim('"')
            VEntry(k.removeSuffix("/").substringAfterLast('/'), "/$k".removeSuffix("/"), k.endsWith("/"), c.t("Size")?.toLongOrNull() ?: 0,
                c.t("LastModified")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0,
                md5 = etag?.takeIf { !it.contains('-') && it.length == 32 })
        }
        val cps = doc.getElementsByTagName("CommonPrefixes")
        val dirs = (0 until cps.length).mapNotNull { (cps.item(it) as Element).t("Prefix") }
        val next = if (doc.t("IsTruncated") == "true") doc.t("NextContinuationToken") else null
        return Page(files, dirs, next)
    }

    override suspend fun list(dir: String): List<VEntry> = withContext(Dispatchers.IO) {
        val p = prefix(dir)
        val out = mutableListOf<VEntry>()
        var token: String? = null
        do {
            val page = listPage(p, true, token)
            page.dirs.forEach { d -> out += VEntry(d.removeSuffix("/").substringAfterLast('/'), "/" + d.removeSuffix("/"), true, 0, 0) }
            out += page.files.filter { !it.isDir }
            token = page.next
        } while (token != null)
        out
    }

    override suspend fun stat(path: String): VEntry? = withContext(Dispatchers.IO) {
        if (key(path).isEmpty()) return@withContext VEntry(bucket, "/", true, 0, 0)
        val r = call("HEAD", key(path))
        if (r.isSuccessful) {
            r.close()
            return@withContext VEntry(VPaths.name(path), "/" + key(path), false, r.header("Content-Length")?.toLongOrNull() ?: 0,
                r.headers.getDate("Last-Modified")?.time ?: 0, r.header("Content-Type"), r.header("ETag")?.trim('"')?.takeIf { !it.contains('-') })
        }
        r.close()
        val page = listPage(prefix(path), false, null)
        if (page.files.isNotEmpty()) VEntry(VPaths.name(path), "/" + key(path), true, 0, 0) else null
    }

    override suspend fun find(dir: String, name: String): VEntry? = stat(VPaths.join(dir, name))

    override suspend fun openRead(path: String): InputStream = withContext(Dispatchers.IO) {
        Http.check(call("GET", key(path)), "Downloading ${VPaths.name(path)}").body!!.byteStream()
    }

    override suspend fun create(dir: String, name: String): OutputStream {
        val k = prefix(dir) + name
        return UploadOnClose { file ->
            Http.check(call("PUT", k, body = file.asRequestBody("application/octet-stream".toMediaType())), "Uploading $name").close()
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry = withContext(Dispatchers.IO) {
        val k = prefix(dir) + name + "/"
        Http.check(call("PUT", k), "Making folder $name").close()
        VEntry(name, "/" + k.removeSuffix("/"), true, 0, System.currentTimeMillis())
    }

    private fun allKeys(p: String): List<String> {
        val keys = mutableListOf<String>()
        var token: String? = null
        do {
            val page = listPage(p, false, token)
            keys += page.files.map { key(it.path) + if (it.isDir) "/" else "" }
            token = page.next
        } while (token != null)
        return keys
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val single = call("HEAD", key(path)).use { it.isSuccessful }
        val keys = if (single) listOf(key(path)) else allKeys(prefix(path)) + (prefix(path))
        for (k in keys) call("DELETE", k).use { if (!it.isSuccessful && it.code != 404) throw IOException("Deleting $k failed (${it.code})") }
    }

    private fun copyKey(from: String, to: String) {
        Http.check(call("PUT", to, extra = mapOf("x-amz-copy-source" to "/$bucket/" + SigV4.encode(from, true))), "Copying $from").close()
    }

    private suspend fun relocate(path: String, target: String): VEntry = withContext(Dispatchers.IO) {
        val single = call("HEAD", key(path)).use { it.isSuccessful }
        if (single) {
            copyKey(key(path), key(target)); call("DELETE", key(path)).close()
        } else {
            val from = prefix(path); val to = prefix(target)
            for (k in allKeys(from) + from) { copyKey(k, to + k.removePrefix(from)); call("DELETE", k).close() }
        }
        stat(target) ?: VEntry(VPaths.name(target), "/" + key(target), !single, 0, System.currentTimeMillis())
    }

    override suspend fun rename(path: String, newName: String) = relocate(path, VPaths.join(VPaths.parent(path) ?: "/", newName))
    override suspend fun move(path: String, newParent: String) = relocate(path, VPaths.join(newParent, VPaths.name(path)))
    override suspend fun parentOf(path: String): String? = VPaths.parent(path)

    override suspend fun shareLink(path: String, validSeconds: Long): ShareLink {
        val secs = validSeconds.coerceIn(60, 604800)
        val p = "/$bucket/" + key(path)
        val q = SigV4.presign(p, host, accessKey, secretKey, region, SigV4.amzDate(), secs)
        val url = base + SigV4.encode(p, true) + "?" + q.entries.joinToString("&") { "${SigV4.encode(it.key, false)}=${SigV4.encode(it.value, false)}" }
        return ShareLink(url, System.currentTimeMillis() + secs * 1000, if (validSeconds > secs) "S3 links last 7 days at most" else "")
    }

    companion object {
        /** Endpoints of common S3-compatible services; {region} and {account} are filled in by the person. */
        val presets = linkedMapOf(
            "Amazon S3" to "s3.{region}.amazonaws.com",
            "Cloudflare R2" to "{account}.r2.cloudflarestorage.com",
            "Backblaze B2" to "s3.{region}.backblazeb2.com",
            "Wasabi" to "s3.{region}.wasabisys.com",
            "MinIO or other" to "",
        )
    }
}
