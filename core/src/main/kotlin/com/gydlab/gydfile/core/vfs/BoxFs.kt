package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.OffsetDateTime

/** Box. Paths are "folder:ID" or "file:ID"; the top is "folder:0". */
class BoxFs(override val id: String, override val title: String, token: suspend () -> String) : Vfs, Linkable {
    override val kind = FsKind.BOX
    override val root = "folder:0"
    private val api = CloudApi(token)
    private val b = "https://api.box.com/2.0"

    private fun idOf(path: String) = path.substringAfter(':')
    private fun isFolder(path: String) = path.startsWith("folder:")

    private fun entry(o: JsonObject): VEntry {
        val type = o["type"]!!.jsonPrimitive.content
        return VEntry(
            name = o["name"]!!.jsonPrimitive.content,
            path = "$type:${o["id"]!!.jsonPrimitive.content}",
            isDir = type == "folder",
            size = o["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
            modified = o["modified_at"]?.jsonPrimitive?.content?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0,
        )
    }

    override suspend fun list(dir: String): List<VEntry> {
        val out = mutableListOf<VEntry>()
        var offset = 0
        while (true) {
            val o = api.get("$b/folders/${idOf(dir)}/items?fields=id,name,type,size,modified_at&limit=1000&offset=$offset", "Listing Box")
            val items = o["entries"]?.jsonArray ?: break
            items.forEach { e -> if (e.jsonObject["type"]?.jsonPrimitive?.content != "web_link") out += entry(e.jsonObject) }
            offset += items.size
            val total = o["total_count"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
            if (items.isEmpty() || offset >= total) break
        }
        return out
    }

    override suspend fun stat(path: String): VEntry? = try {
        entry(api.get("$b/${if (isFolder(path)) "folders" else "files"}/${idOf(path)}?fields=id,name,type,size,modified_at", "Reading Box"))
    } catch (e: IOException) { null }

    override suspend fun openRead(path: String): InputStream = api.stream(api.req("$b/files/${idOf(path)}/content").get(), "Downloading from Box")

    override suspend fun create(dir: String, name: String): OutputStream {
        val existing = find(dir, name)?.takeIf { !it.isDir }
        return UploadOnClose { file ->
            runBlocking {
                val attrs = if (existing != null) "{}" else buildJsonObject { put("name", name); putJsonObject("parent") { put("id", idOf(dir)) } }.toString()
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("attributes", attrs)
                    .addFormDataPart("file", name, file.asRequestBody("application/octet-stream".toMediaType())).build()
                val url = if (existing != null) "https://upload.box.com/api/2.0/files/${idOf(existing.path)}/content" else "https://upload.box.com/api/2.0/files/content"
                api.send(api.req(url).post(body), "Uploading $name")
            }
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry {
        val body = buildJsonObject { put("name", name); putJsonObject("parent") { put("id", idOf(dir)) } }.toString()
        val (code, o) = api.post("$b/folders", body, "Making folder $name", setOf(409))
        if (code == 409) return find(dir, name)?.takeIf { it.isDir } ?: throw IOException("A file called $name is already there")
        return entry(o!!)
    }

    /** Box keeps deleted items in its own trash. */
    override suspend fun delete(path: String) {
        val url = if (isFolder(path)) "$b/folders/${idOf(path)}?recursive=true" else "$b/files/${idOf(path)}"
        api.send(api.req(url).delete(), "Deleting from Box", setOf(404))
    }

    private suspend fun update(path: String, body: String, what: String): VEntry =
        entry(api.send(api.req("$b/${if (isFolder(path)) "folders" else "files"}/${idOf(path)}?fields=id,name,type,size,modified_at").put(api.body(body)), what).second!!)

    override suspend fun rename(path: String, newName: String) = update(path, buildJsonObject { put("name", newName) }.toString(), "Renaming")
    override suspend fun move(path: String, newParent: String) = update(path, buildJsonObject { putJsonObject("parent") { put("id", idOf(newParent)) } }.toString(), "Moving")

    override suspend fun space(): Space? {
        val o = api.get("$b/users/me?fields=space_amount,space_used", "Reading Box storage")
        val total = o["space_amount"]?.jsonPrimitive?.content?.toDoubleOrNull()?.toLong() ?: return null
        val used = o["space_used"]?.jsonPrimitive?.content?.toDoubleOrNull()?.toLong() ?: 0
        return Space(total, total - used)
    }

    override suspend fun parentOf(path: String): String? {
        if (path == root) return null
        val o = api.get("$b/${if (isFolder(path)) "folders" else "files"}/${idOf(path)}?fields=parent", "Reading Box")
        return o["parent"]?.jsonObject?.get("id")?.jsonPrimitive?.content?.let { "folder:$it" }
    }

    /** An end date needs a paid Box plan; without one the link lasts until it's removed. */
    override suspend fun shareLink(path: String, validSeconds: Long): ShareLink {
        if (isFolder(path)) throw IOException("Links are for files")
        val until = java.time.Instant.ofEpochMilli(System.currentTimeMillis() + validSeconds * 1000).toString().substringBefore('.') + "Z"
        suspend fun put(body: String) = api.send(api.req("$b/files/${idOf(path)}?fields=shared_link").put(api.body(body)), "Making a Box link", setOf(400, 403))
        var (code, o) = put("""{"shared_link":{"access":"open","unshared_at":"$until"}}""")
        val dated = code in 200..299
        if (!dated) { val r = put("""{"shared_link":{"access":"open"}}"""); code = r.first; o = r.second }
        val url = o?.get("shared_link")?.jsonObject?.get("url")?.jsonPrimitive?.content
        if (code !in 200..299 || url == null) throw IOException("Box didn't make a link")
        return if (dated) ShareLink(url, System.currentTimeMillis() + validSeconds * 1000) else ShareLink(url, null, "Box allows an end date only on paid plans")
    }

    companion object {
        fun config(clientId: String, secret: String, redirect: String) = OAuthConfig(
            "https://account.box.com/api/oauth2/authorize", "https://api.box.com/oauth2/token", clientId, secret, emptyList(), redirect,
        )
    }
}
