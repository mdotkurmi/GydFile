package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * pCloud. Paths are pCloud paths such as "/Photos/a.jpg"; the top is "/". Accounts live in the
 * US or the EU, and [host] is the one pCloud named at sign-in (api.pcloud.com or eapi.pcloud.com).
 */
class PCloudFs(override val id: String, override val title: String, private val host: String, token: suspend () -> String) : Vfs, Linkable {
    override val kind = FsKind.PCLOUD
    override val root = "/"
    private val api = CloudApi(token)
    private val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US)

    private fun url(method: String, vararg params: Pair<String, String>) =
        "https://$host/$method".toHttpUrl().newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build().toString()

    private suspend fun call(method: String, vararg params: Pair<String, String>): JsonObject {
        val o = api.get(url(method, *params), "pCloud $method")
        val result = o["result"]?.jsonPrimitive?.content ?: "0"
        if (result != "0") throw if (result == "2005" || result == "2009") java.io.FileNotFoundException(o["error"]?.jsonPrimitive?.content)
        else IOException("pCloud: ${o["error"]?.jsonPrimitive?.content ?: "error $result"}")
        return o
    }

    private fun entry(o: JsonObject) = VEntry(
        name = o["name"]!!.jsonPrimitive.content,
        path = o["path"]?.jsonPrimitive?.content ?: ("/" + o["name"]!!.jsonPrimitive.content),
        isDir = o["isfolder"]?.jsonPrimitive?.content == "true",
        size = o["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
        modified = o["modified"]?.jsonPrimitive?.content?.let { runCatching { fmt.parse(it)?.time }.getOrNull() } ?: 0,
    )

    override suspend fun list(dir: String): List<VEntry> {
        val o = call("listfolder", "path" to dir)
        return o["metadata"]?.jsonObject?.get("contents")?.jsonArray?.map { c ->
            val e = entry(c.jsonObject)
            if (c.jsonObject["path"] == null) e.copy(path = VPaths.join(dir, e.name)) else e
        } ?: emptyList()
    }

    override suspend fun stat(path: String): VEntry? {
        if (path == "/") return VEntry("pCloud", "/", true, 0, 0)
        return try {
            val parent = VPaths.parent(path) ?: "/"
            list(parent).firstOrNull { it.name == VPaths.name(path) }
        } catch (e: java.io.FileNotFoundException) { null }
    }

    override suspend fun find(dir: String, name: String): VEntry? = stat(VPaths.join(dir, name))

    override suspend fun openRead(path: String): InputStream {
        val o = call("getfilelink", "path" to path)
        val hostName = o["hosts"]!!.jsonArray.first().jsonPrimitive.content
        val link = "https://$hostName${o["path"]!!.jsonPrimitive.content}"
        return withContext(Dispatchers.IO) { Http.check(Http.client.newCall(Request.Builder().url(link).build()).execute(), "Downloading from pCloud").body!!.byteStream() }
    }

    override suspend fun create(dir: String, name: String): OutputStream = UploadOnClose { file ->
        runBlocking {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", name, file.asRequestBody("application/octet-stream".toMediaType())).build()
            val (_, o) = api.send(api.req(url("uploadfile", "path" to dir, "nopartial" to "1", "renameifexists" to "0")).post(body), "Uploading $name")
            if (o?.get("result")?.jsonPrimitive?.content?.let { it != "0" } == true) throw IOException("pCloud: ${o["error"]?.jsonPrimitive?.content}")
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry {
        val o = call("createfolderifnotexists", "path" to VPaths.join(dir, name))
        return entry(o["metadata"]!!.jsonObject).let { if (it.path.isEmpty()) it.copy(path = VPaths.join(dir, name)) else it }
    }

    override suspend fun delete(path: String) {
        val e = stat(path) ?: return
        if (e.isDir) call("deletefolderrecursive", "path" to path) else call("deletefile", "path" to path)
    }

    private suspend fun relocate(path: String, to: String): VEntry {
        val e = stat(path) ?: throw IOException("Not found in pCloud")
        val o = if (e.isDir) call("renamefolder", "path" to path, "topath" to "$to/") else call("renamefile", "path" to path, "topath" to to)
        return entry(o["metadata"]!!.jsonObject).copy(path = to)
    }

    override suspend fun rename(path: String, newName: String) = relocate(path, VPaths.join(VPaths.parent(path) ?: "/", newName))
    override suspend fun move(path: String, newParent: String) = relocate(path, VPaths.join(newParent, VPaths.name(path)))

    override suspend fun space(): Space? {
        val o = call("userinfo")
        val quota = o["quota"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null
        return Space(quota, quota - (o["usedquota"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0))
    }

    override suspend fun parentOf(path: String): String? = VPaths.parent(path)

    /** pCloud takes an end date on its links; free accounts may be refused one, so a plain link is the fallback. */
    override suspend fun shareLink(path: String, validSeconds: Long): ShareLink {
        val until = java.time.Instant.ofEpochMilli(System.currentTimeMillis() + validSeconds * 1000).toString().substringBefore('.').replace('T', ' ')
        val dated = api.get(url("getfilepublink", "path" to path, "expire" to until), "Making a pCloud link")
        val ok = dated["result"]?.jsonPrimitive?.content == "0"
        val o = if (ok) dated else api.get(url("getfilepublink", "path" to path), "Making a pCloud link")
        if (o["result"]?.jsonPrimitive?.content != "0") throw IOException("pCloud didn't make a link: ${o["error"]?.jsonPrimitive?.content ?: ""}")
        val link = o["link"]?.jsonPrimitive?.content ?: throw IOException("pCloud gave no link")
        return if (ok) ShareLink(link, System.currentTimeMillis() + validSeconds * 1000) else ShareLink(link, null, "pCloud didn't accept an end date for this account")
    }

    companion object {
        fun config(clientId: String, secret: String, redirect: String) = OAuthConfig(
            "https://my.pcloud.com/oauth2/authorize", "https://api.pcloud.com/oauth2_token", clientId, secret, emptyList(), redirect, tokenAsQuery = true,
        )
    }
}
