package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.time.Instant

/** OneDrive and SharePoint through Microsoft Graph. Paths are item ids; the top is "root". */
class OneDriveFs(override val id: String, override val title: String, token: suspend () -> String) : Vfs, Linkable {
    override val kind = FsKind.ONEDRIVE
    override val root = "root"
    private val api = CloudApi(token)
    private val g = "https://graph.microsoft.com/v1.0/me/drive"
    private val select = "id,name,size,lastModifiedDateTime,folder,file,parentReference"

    private fun entry(o: JsonObject) = VEntry(
        name = o["name"]!!.jsonPrimitive.content,
        path = o["id"]!!.jsonPrimitive.content,
        isDir = o["folder"] != null,
        size = o["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
        modified = o["lastModifiedDateTime"]?.jsonPrimitive?.content?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0,
        mime = o["file"]?.jsonObject?.get("mimeType")?.jsonPrimitive?.content,
    )

    override suspend fun list(dir: String): List<VEntry> {
        val out = mutableListOf<VEntry>()
        var url: String? = "$g/items/$dir/children?\$select=$select&\$top=999"
        while (url != null) {
            val o = api.get(url, "Listing OneDrive")
            o["value"]?.jsonArray?.forEach { out += entry(it.jsonObject) }
            url = o["@odata.nextLink"]?.jsonPrimitive?.content
        }
        return out
    }

    override suspend fun stat(path: String): VEntry? = try { entry(api.get("$g/items/$path?\$select=$select", "Reading OneDrive")) } catch (e: IOException) { null }

    override suspend fun openRead(path: String): InputStream = api.stream(api.req("$g/items/$path/content").get(), "Downloading from OneDrive")

    override suspend fun create(dir: String, name: String): OutputStream = UploadOnClose { file ->
        runBlocking {
            val enc = SigV4.encode(name, false)
            if (file.length() < 4L * 1024 * 1024) {
                api.send(api.req("$g/items/$dir:/$enc:/content").put(file.asRequestBody("application/octet-stream".toMediaType())), "Uploading $name")
                return@runBlocking
            }
            val session = api.post("$g/items/$dir:/$enc:/createUploadSession", """{"item":{"@microsoft.graph.conflictBehavior":"replace"}}""", "Starting upload of $name").second
            val upload = session?.get("uploadUrl")?.jsonPrimitive?.content ?: throw IOException("OneDrive gave no upload address")
            val chunk = 320 * 1024 * 32 // 10 MiB, a multiple of 320 KiB as OneDrive asks
            RandomAccessFile(file, "r").use { raf ->
                val total = raf.length()
                var pos = 0L
                val buf = ByteArray(chunk)
                while (pos < total) {
                    val n = minOf(chunk.toLong(), total - pos).toInt()
                    raf.seek(pos); raf.readFully(buf, 0, n)
                    val r = Request.Builder().url(upload).header("Content-Range", "bytes $pos-${pos + n - 1}/$total")
                        .put(buf.copyOf(n).toRequestBody("application/octet-stream".toMediaType())).build()
                    withContext(Dispatchers.IO) { Http.check(Http.client.newCall(r).execute(), "Uploading $name").close() }
                    pos += n
                }
            }
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry {
        find(dir, name)?.takeIf { it.isDir }?.let { return it }
        val body = buildJsonObject { put("name", name); putJsonObject("folder") {}; put("@microsoft.graph.conflictBehavior", "fail") }.toString()
        return entry(api.post("$g/items/$dir/children", body, "Making folder $name").second!!)
    }

    /** OneDrive keeps its own recycle bin for deleted items. */
    override suspend fun delete(path: String) { api.send(api.req("$g/items/$path").delete(), "Deleting from OneDrive", setOf(404)) }

    override suspend fun rename(path: String, newName: String): VEntry =
        entry(api.send(api.req("$g/items/$path").patch(api.body(buildJsonObject { put("name", newName) }.toString())), "Renaming").second!!)

    override suspend fun move(path: String, newParent: String): VEntry {
        val target = if (newParent == "root") api.get("$g/root?\$select=id", "Reading OneDrive")["id"]!!.jsonPrimitive.content else newParent
        val body = buildJsonObject { putJsonObject("parentReference") { put("id", target) } }.toString()
        return entry(api.send(api.req("$g/items/$path").patch(api.body(body)), "Moving").second!!)
    }

    override suspend fun space(): Space? {
        val q = api.get("$g?\$select=quota", "Reading OneDrive storage")["quota"]?.jsonObject ?: return null
        val total = q["total"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null
        return Space(total, q["remaining"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0)
    }

    override suspend fun parentOf(path: String): String? {
        if (path == root) return null
        val p = api.get("$g/items/$path?\$select=parentReference", "Reading OneDrive")["parentReference"]?.jsonObject ?: return null
        return if (p["path"]?.jsonPrimitive?.content?.endsWith("root:") == true) root else p["id"]?.jsonPrimitive?.content
    }

    /** Work accounts accept an end date; personal OneDrive links last until removed. */
    override suspend fun shareLink(path: String, validSeconds: Long): ShareLink {
        val until = java.time.Instant.ofEpochMilli(System.currentTimeMillis() + validSeconds * 1000).toString()
        val (code, o) = api.post("$g/items/$path/createLink", """{"type":"view","scope":"anonymous","expirationDateTime":"$until"}""", "Making a OneDrive link", setOf(400, 403))
        val link = o?.get("link")?.jsonObject?.get("webUrl")?.jsonPrimitive?.content
        if (code in 200..299 && link != null) return ShareLink(link, System.currentTimeMillis() + validSeconds * 1000)
        val o2 = api.post("$g/items/$path/createLink", """{"type":"view","scope":"anonymous"}""", "Making a OneDrive link").second
        val url = o2?.get("link")?.jsonObject?.get("webUrl")?.jsonPrimitive?.content ?: throw IOException("OneDrive gave no link")
        return ShareLink(url, null, "This OneDrive account doesn't allow an end date")
    }

    companion object {
        fun config(clientId: String, redirect: String) = OAuthConfig(
            "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
            "https://login.microsoftonline.com/common/oauth2/v2.0/token",
            clientId, null, listOf("Files.ReadWrite.All", "offline_access", "User.Read"), redirect,
        )
    }
}
