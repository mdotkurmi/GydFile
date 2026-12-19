package com.gydlab.gydfile.core.photos

import com.gydlab.gydfile.core.vfs.CloudApi
import com.gydlab.gydfile.core.vfs.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.InputStream
import java.io.IOException

/**
 * Google Photos as Google allows since 31 March 2025: the person picks photos in Google's own
 * picker (up to 2000 at a time), we read those, and we can add photos to an account. Reading a
 * whole library is no longer allowed for apps.
 *
 * Scopes: photospicker.mediaitems.readonly to pick, photoslibrary.appendonly to add.
 */
class GooglePhotos(token: suspend () -> String) {
    private val api = CloudApi(token)
    private val picker = "https://photospicker.googleapis.com/v1"
    private val library = "https://photoslibrary.googleapis.com/v1"

    data class PickSession(val id: String, val pickerUri: String, val pollMillis: Long, val expiresAt: String)
    data class Picked(val id: String, val name: String, val mime: String, val baseUrl: String, val created: String, val isVideo: Boolean, val width: Int, val height: Int) {
        /** Full original bytes: "=d" for photos, "=dv" for videos. */
        val downloadUrl get() = baseUrl + if (isVideo) "=dv" else "=d"
        fun thumbUrl(px: Int = 400) = "$baseUrl=w$px-h$px-c"
    }

    suspend fun startPicking(max: Int = 2000): PickSession {
        val body = buildJsonObject { put("pickingConfig", buildJsonObject { put("maxItemCount", max.coerceIn(1, 2000).toString()) }) }
        val o = api.post("$picker/sessions", body.toString(), "Opening Google Photos").second ?: throw IOException("Google Photos sent nothing back")
        return session(o)
    }

    private fun session(o: JsonObject): PickSession {
        val poll = o["pollingConfig"]?.jsonObject?.get("pollInterval")?.jsonPrimitive?.contentOrNull
        return PickSession(
            id = o.s("id"), pickerUri = o.s("pickerUri"),
            pollMillis = poll?.removeSuffix("s")?.toDoubleOrNull()?.let { (it * 1000).toLong() } ?: 3000,
            expiresAt = o.s("expireTime"),
        )
    }

    /** True once the person pressed Done in Google Photos. */
    suspend fun isPicked(id: String): Boolean =
        api.get("$picker/sessions/$id", "Checking Google Photos")["mediaItemsSet"]?.jsonPrimitive?.contentOrNull == "true"

    suspend fun waitForPick(s: PickSession, timeoutMillis: Long = 30 * 60_000L): Boolean {
        val end = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < end) { if (isPicked(s.id)) return true; delay(s.pollMillis) }
        return false
    }

    suspend fun picked(sessionId: String): List<Picked> {
        val out = mutableListOf<Picked>()
        var page: String? = null
        do {
            val url = "$picker/mediaItems?sessionId=$sessionId&pageSize=100" + (page?.let { "&pageToken=$it" } ?: "")
            val o = api.get(url, "Reading your picked photos")
            o["mediaItems"]?.jsonArray?.forEach { el ->
                val m = el.jsonObject
                val f = m["mediaFile"]?.jsonObject ?: return@forEach
                val meta = f["mediaFileMetadata"]?.jsonObject
                out += Picked(
                    id = m.s("id"), name = f.s("filename").ifBlank { m.s("id") }, mime = f.s("mimeType"), baseUrl = f.s("baseUrl"),
                    created = m.s("createTime"), isVideo = m.s("type") == "VIDEO" || f.s("mimeType").startsWith("video"),
                    width = meta?.s("width")?.toIntOrNull() ?: 0, height = meta?.s("height")?.toIntOrNull() ?: 0,
                )
            }
            page = o["nextPageToken"]?.jsonPrimitive?.contentOrNull
        } while (!page.isNullOrBlank())
        return out
    }

    suspend fun endPicking(id: String) { runCatching { api.send(api.req("$picker/sessions/$id").delete(), "Closing Google Photos", setOf(404)) } }

    suspend fun open(p: Picked): InputStream = api.stream(api.req(p.downloadUrl).get(), "Downloading ${p.name}")

    /** Adds one photo or video to the signed-in account. Returns the new item's id. */
    suspend fun upload(name: String, mime: String, size: Long, data: () -> InputStream, description: String = ""): String {
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = size
            override fun writeTo(sink: BufferedSink) { data().source().use { sink.writeAll(it) } }
        }
        val token = withContext(Dispatchers.IO) {
            val r = Http.client.newCall(api.req("$library/uploads").header("X-Goog-Upload-Content-Type", mime)
                .header("X-Goog-Upload-Protocol", "raw").header("X-Goog-Upload-File-Name", name.filter { it.code < 128 }).post(body).build()).execute()
            Http.check(r, "Uploading $name").use { it.body!!.string() }
        }
        val create = buildJsonObject {
            put("newMediaItems", buildJsonArray {
                add(buildJsonObject {
                    put("description", description.take(1000))
                    put("simpleMediaItem", buildJsonObject { put("uploadToken", token); put("fileName", name) })
                })
            })
        }
        val o = api.post("$library/mediaItems:batchCreate", create.toString(), "Adding $name to Google Photos").second
        val result = (o?.get("newMediaItemResults") as? JsonArray)?.firstOrNull()?.jsonObject ?: throw IOException("Google Photos didn't add $name")
        val status = result["status"]?.jsonObject
        val code = status?.get("code")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        if (code != 0) throw IOException("Google Photos didn't add $name: ${status?.s("message")}")
        return result["mediaItem"]?.jsonObject?.s("id") ?: ""
    }

    companion object {
        const val SCOPE_PICK = "https://www.googleapis.com/auth/photospicker.mediaitems.readonly"
        const val SCOPE_ADD = "https://www.googleapis.com/auth/photoslibrary.appendonly"
        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull ?: ""
    }
}

/** Copies picked photos from one Google account to another, one at a time, skipping ones already done. */
class PhotosTransfer(private val from: GooglePhotos, private val to: GooglePhotos) {
    data class Progress(val done: Int, val total: Int, val current: String, val failed: List<Pair<String, String>>)

    suspend fun run(items: List<GooglePhotos.Picked>, alreadyDone: Set<String> = emptySet(), onItem: (String) -> Unit = {}, onProgress: (Progress) -> Unit = {}): Progress {
        val failed = mutableListOf<Pair<String, String>>()
        var done = 0
        for (p in items) {
            if (p.id in alreadyDone) { done++; continue }
            onProgress(Progress(done, items.size, p.name, failed))
            try {
                // Size is unknown for picked items, so stage in a temp file first.
                val tmp = java.io.File.createTempFile("gyd-photo", ".bin")
                try {
                    withContext(Dispatchers.IO) { from.open(p).use { i -> tmp.outputStream().use { i.copyTo(it) } } }
                    to.upload(p.name, p.mime.ifBlank { "application/octet-stream" }, tmp.length(), { tmp.inputStream() })
                } finally { tmp.delete() }
                onItem(p.id)
                done++
            } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) {
                failed += p.name to (x.message ?: "failed")
            }
        }
        return Progress(done, items.size, "", failed).also(onProgress)
    }
}
