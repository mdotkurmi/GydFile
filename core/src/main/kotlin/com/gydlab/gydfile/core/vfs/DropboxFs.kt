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
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.time.Instant

/** Dropbox. Paths are Dropbox paths such as "/Photos/a.jpg"; the top is "/". */
class DropboxFs(override val id: String, override val title: String, token: suspend () -> String) : Vfs {
    override val kind = FsKind.DROPBOX
    override val root = "/"
    private val api = CloudApi(token)
    private val rpc = "https://api.dropboxapi.com/2"
    private val content = "https://content.dropboxapi.com/2"
    private val octet = "application/octet-stream".toMediaType()

    private fun dbx(path: String) = if (path == "/" || path.isEmpty()) "" else path

    private fun entry(o: JsonObject) = VEntry(
        name = o["name"]!!.jsonPrimitive.content,
        path = o["path_display"]?.jsonPrimitive?.content ?: ("/" + o["name"]!!.jsonPrimitive.content),
        isDir = o[".tag"]?.jsonPrimitive?.content == "folder",
        size = o["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
        modified = o["server_modified"]?.jsonPrimitive?.content?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0,
    )

    override suspend fun list(dir: String): List<VEntry> {
        val out = mutableListOf<VEntry>()
        var o = api.post("$rpc/files/list_folder", buildJsonObject { put("path", dbx(dir)); put("limit", 2000) }.toString(), "Listing Dropbox").second!!
        while (true) {
            o["entries"]?.jsonArray?.forEach { e -> e.jsonObject.takeIf { it[".tag"]?.jsonPrimitive?.content != "deleted" }?.let { out += entry(it) } }
            if (o["has_more"]?.jsonPrimitive?.content != "true") break
            o = api.post("$rpc/files/list_folder/continue", buildJsonObject { put("cursor", o["cursor"]!!.jsonPrimitive.content) }.toString(), "Listing Dropbox").second!!
        }
        return out
    }

    override suspend fun stat(path: String): VEntry? {
        if (dbx(path).isEmpty()) return VEntry("Dropbox", "/", true, 0, 0)
        val (code, o) = api.post("$rpc/files/get_metadata", buildJsonObject { put("path", path) }.toString(), "Reading Dropbox", setOf(409))
        return if (code == 409 || o == null) null else entry(o)
    }

    override suspend fun find(dir: String, name: String): VEntry? = stat(VPaths.join(dir, name))

    override suspend fun openRead(path: String): InputStream {
        val arg = headerJson(buildJsonObject { put("path", path) }.toString())
        return api.stream(api.req("$content/files/download").header("Dropbox-API-Arg", arg).post(ByteArray(0).toRequestBody(null)), "Downloading from Dropbox")
    }

    override suspend fun create(dir: String, name: String): OutputStream {
        val path = VPaths.join(dir, name)
        return UploadOnClose { file ->
            runBlocking {
                val commit = buildJsonObject { put("path", path); put("mode", "overwrite"); put("autorename", false); put("mute", true) }
                if (file.length() <= 140L * 1024 * 1024) {
                    api.send(api.req("$content/files/upload").header("Dropbox-API-Arg", headerJson(commit.toString())).post(file.asRequestBody(octet)), "Uploading $name")
                    return@runBlocking
                }
                val chunk = 64 * 1024 * 1024
                val buf = ByteArray(chunk)
                RandomAccessFile(file, "r").use { raf ->
                    val total = raf.length()
                    var pos = 0L
                    var session = ""
                    while (pos < total) {
                        val n = minOf(chunk.toLong(), total - pos).toInt()
                        raf.seek(pos); raf.readFully(buf, 0, n)
                        val part = buf.copyOf(n).toRequestBody(octet)
                        if (pos == 0L) {
                            session = api.send(api.req("$content/files/upload_session/start").header("Dropbox-API-Arg", "{\"close\":false}").post(part), "Uploading $name")
                                .second!!["session_id"]!!.jsonPrimitive.content
                        } else {
                            val arg = buildJsonObject { putJsonObject("cursor") { put("session_id", session); put("offset", pos) }; put("close", false) }
                            api.send(api.req("$content/files/upload_session/append_v2").header("Dropbox-API-Arg", arg.toString()).post(part), "Uploading $name")
                        }
                        pos += n
                    }
                    val fin = buildJsonObject {
                        putJsonObject("cursor") { put("session_id", session); put("offset", total) }
                        put("commit", commit)
                    }
                    api.send(api.req("$content/files/upload_session/finish").header("Dropbox-API-Arg", headerJson(fin.toString())).post(ByteArray(0).toRequestBody(octet)), "Finishing $name")
                }
            }
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry {
        val path = VPaths.join(dir, name)
        val (code, o) = api.post("$rpc/files/create_folder_v2", buildJsonObject { put("path", path); put("autorename", false) }.toString(), "Making folder $name", setOf(409))
        if (code == 409) return stat(path)?.takeIf { it.isDir } ?: throw IOException("A file called $name is already there")
        return entry(o!!["metadata"]!!.jsonObject).copy(isDir = true)
    }

    /** Dropbox keeps deleted files for its own restore period. */
    override suspend fun delete(path: String) {
        api.post("$rpc/files/delete_v2", buildJsonObject { put("path", path) }.toString(), "Deleting from Dropbox", setOf(409))
    }

    private suspend fun relocate(from: String, to: String): VEntry {
        val o = api.post("$rpc/files/move_v2", buildJsonObject { put("from_path", from); put("to_path", to); put("autorename", false) }.toString(), "Moving").second!!
        return entry(o["metadata"]!!.jsonObject)
    }

    override suspend fun rename(path: String, newName: String) = relocate(path, VPaths.join(VPaths.parent(path) ?: "/", newName))
    override suspend fun move(path: String, newParent: String) = relocate(path, VPaths.join(newParent, VPaths.name(path)))

    override suspend fun space(): Space? {
        val o = api.post("$rpc/users/get_space_usage", "null", "Reading Dropbox storage").second ?: return null
        val used = o["used"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null
        val alloc = o["allocation"]?.jsonObject?.get("allocated")?.jsonPrimitive?.content?.toLongOrNull() ?: return null
        return Space(alloc, alloc - used)
    }

    override suspend fun parentOf(path: String): String? = VPaths.parent(path)

    companion object {
        fun config(appKey: String, redirect: String) = OAuthConfig(
            "https://www.dropbox.com/oauth2/authorize", "https://api.dropboxapi.com/oauth2/token",
            appKey, null, emptyList(), redirect, extraAuth = mapOf("token_access_type" to "offline"),
        )
    }
}
