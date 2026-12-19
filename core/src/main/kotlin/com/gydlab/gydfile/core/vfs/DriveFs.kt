package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant

/**
 * Google Drive through its web API. Files are found by id, so a path here is a file id and the
 * top is "root". [token] gives a fresh access token for the signed-in account; each Google
 * account is its own DriveFs, so several accounts can be open at once.
 */
class DriveFs(
    override val id: String,
    override val title: String,
    private val token: suspend () -> String,
) : Vfs, Linkable {
    override val kind = FsKind.GOOGLE_DRIVE
    override val root = "root"

    private val api = "https://www.googleapis.com/drive/v3"
    private val upload = "https://www.googleapis.com/upload/drive/v3"
    private val json = Json { ignoreUnknownKeys = true }
    private val fields = "id,name,mimeType,size,modifiedTime,parents,md5Checksum"
    private val folderMime = "application/vnd.google-apps.folder"

    /** Google Docs, Sheets and Slides have no file of their own; they are saved as Office files. */
    private val exports = mapOf(
        "application/vnd.google-apps.document" to ("application/vnd.openxmlformats-officedocument.wordprocessingml.document" to ".docx"),
        "application/vnd.google-apps.spreadsheet" to ("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to ".xlsx"),
        "application/vnd.google-apps.presentation" to ("application/vnd.openxmlformats-officedocument.presentationml.presentation" to ".pptx"),
        "application/vnd.google-apps.drawing" to ("application/pdf" to ".pdf"),
    )

    private suspend fun req(url: String) = Request.Builder().url(url).header("Authorization", "Bearer ${token()}")

    private fun entry(o: JsonObject): VEntry {
        val mime = o["mimeType"]?.jsonPrimitive?.content ?: ""
        var name = o["name"]?.jsonPrimitive?.content ?: ""
        exports[mime]?.let { if (!name.endsWith(it.second)) name += it.second }
        return VEntry(
            name = name,
            path = o["id"]!!.jsonPrimitive.content,
            isDir = mime == folderMime,
            size = o["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
            modified = o["modifiedTime"]?.jsonPrimitive?.content?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0,
            mime = mime,
            md5 = o["md5Checksum"]?.jsonPrimitive?.content,
        )
    }

    private suspend fun getJson(url: String, what: String): JsonObject = withContext(Dispatchers.IO) {
        Http.check(Http.client.newCall(req(url).get().build()).execute(), what).use {
            json.parseToJsonElement(it.body!!.string()).jsonObject
        }
    }

    private fun q(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

    override suspend fun list(dir: String): List<VEntry> {
        val out = mutableListOf<VEntry>()
        var page: String? = null
        do {
            val url = "$api/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", "'${q(dir)}' in parents and trashed=false")
                .addQueryParameter("fields", "nextPageToken,files($fields)")
                .addQueryParameter("pageSize", "1000")
                .addQueryParameter("supportsAllDrives", "true")
                .addQueryParameter("includeItemsFromAllDrives", "true")
                .apply { page?.let { addQueryParameter("pageToken", it) } }
                .build().toString()
            val o = getJson(url, "Listing Google Drive")
            o["files"]?.jsonArray?.forEach { out += entry(it.jsonObject) }
            page = o["nextPageToken"]?.jsonPrimitive?.content
        } while (page != null)
        return out
    }

    override suspend fun stat(path: String): VEntry? = try {
        entry(getJson("$api/files/$path?fields=$fields&supportsAllDrives=true", "Reading Google Drive"))
    } catch (e: IOException) { null }

    override suspend fun find(dir: String, name: String): VEntry? = list(dir).firstOrNull { it.name == name }

    override suspend fun openRead(path: String): InputStream {
        val e = stat(path) ?: throw IOException("Not found in Google Drive")
        val export = exports[e.mime]
        val url = if (export != null) "$api/files/$path/export?mimeType=${export.first}" else "$api/files/$path?alt=media&supportsAllDrives=true"
        val r = req(url).get().build()
        return withContext(Dispatchers.IO) { Http.check(Http.client.newCall(r).execute(), "Downloading ${e.name}").body!!.byteStream() }
    }

    override suspend fun create(dir: String, name: String): OutputStream {
        val existing = find(dir, name)?.takeIf { !it.isDir }
        return UploadOnClose { file ->
            runBlocking {
                val meta = buildJsonObject {
                    put("name", name)
                    if (existing == null) putJsonArray("parents") { add(dir) }
                }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val start = if (existing == null) req("$upload/files?uploadType=resumable&supportsAllDrives=true").post(meta)
                else req("$upload/files/${existing.path}?uploadType=resumable&supportsAllDrives=true").patch(meta)
                val location = withContext(Dispatchers.IO) {
                    Http.check(Http.client.newCall(start.build()).execute(), "Starting upload of $name").use { it.header("Location") }
                } ?: throw IOException("Google Drive gave no upload address")
                withContext(Dispatchers.IO) {
                    Http.check(Http.client.newCall(req(location).put(file.asRequestBody("application/octet-stream".toMediaType())).build()).execute(),
                        "Uploading $name").close()
                }
            }
        }
    }

    /** Lets anyone with the link view the file. Google allows an end date only on work accounts, so this link lasts until it's turned off. */
    override suspend fun shareLink(path: String, validSeconds: Long): ShareLink {
        val body = """{"role":"reader","type":"anyone"}""".toRequestBody("application/json".toMediaType())
        sendJson(req("$api/files/$path/permissions?supportsAllDrives=true").post(body), "Sharing on Google Drive")
        val o = sendJson(req("$api/files/$path?fields=webViewLink,webContentLink&supportsAllDrives=true").get(), "Reading the link")
        val url = o["webViewLink"]?.jsonPrimitive?.content ?: o["webContentLink"]?.jsonPrimitive?.content ?: throw IOException("Google Drive gave no link")
        return ShareLink(url, null, "Google Drive links last until you stop sharing the file in Drive")
    }

    private suspend fun sendJson(builder: Request.Builder, what: String): JsonObject = withContext(Dispatchers.IO) {
        Http.check(Http.client.newCall(builder.build()).execute(), what).use { json.parseToJsonElement(it.body!!.string()).jsonObject }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry {
        find(dir, name)?.takeIf { it.isDir }?.let { return it }
        val body = buildJsonObject { put("name", name); put("mimeType", folderMime); putJsonArray("parents") { add(dir) } }
            .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        return entry(sendJson(req("$api/files?fields=$fields&supportsAllDrives=true").post(body), "Making folder $name"))
    }

    /** Google Drive keeps its own trash, so "delete" moves to it and Drive keeps it for 30 days. */
    override suspend fun delete(path: String) {
        val body = """{"trashed":true}""".toRequestBody("application/json; charset=utf-8".toMediaType())
        sendJson(req("$api/files/$path?supportsAllDrives=true").patch(body), "Deleting from Google Drive")
    }

    override suspend fun rename(path: String, newName: String): VEntry {
        val body = buildJsonObject { put("name", newName) }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        return entry(sendJson(req("$api/files/$path?fields=$fields&supportsAllDrives=true").patch(body), "Renaming"))
    }

    override suspend fun move(path: String, newParent: String): VEntry {
        val old = getJson("$api/files/$path?fields=parents&supportsAllDrives=true", "Reading Google Drive")["parents"]
            ?.jsonArray?.joinToString(",") { it.jsonPrimitive.content } ?: ""
        val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
        return entry(sendJson(req("$api/files/$path?addParents=$newParent&removeParents=$old&fields=$fields&supportsAllDrives=true").patch(body), "Moving"))
    }

    override suspend fun space(): Space? {
        val q = getJson("$api/about?fields=storageQuota", "Reading Google Drive storage")["storageQuota"]?.jsonObject ?: return null
        val limit = q["limit"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null
        val usage = q["usage"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0
        return Space(limit, limit - usage)
    }

    override suspend fun parentOf(path: String): String? {
        if (path == root) return null
        return getJson("$api/files/$path?fields=parents&supportsAllDrives=true", "Reading Google Drive")["parents"]
            ?.jsonArray?.firstOrNull()?.jsonPrimitive?.content
    }
}
