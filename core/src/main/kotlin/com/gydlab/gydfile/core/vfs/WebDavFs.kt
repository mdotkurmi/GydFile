package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** WebDAV: Nextcloud, ownCloud, Synology, Koofr and others. Paths are below [baseUrl]. */
class WebDavFs(
    override val id: String,
    override val title: String,
    baseUrl: String,
    private val user: String,
    private val password: String,
) : Vfs {
    override val kind = FsKind.WEBDAV
    override val root = "/"
    private val base: HttpUrl = baseUrl.trimEnd('/').toHttpUrl()
    private val auth = Credentials.basic(user, password)

    private fun url(path: String, dir: Boolean = false): HttpUrl {
        val b = base.newBuilder()
        path.trim('/').split('/').filter { it.isNotEmpty() }.forEach { b.addPathSegment(it) }
        if (dir) b.addPathSegment("")
        return b.build()
    }

    private fun req(u: HttpUrl) = Request.Builder().url(u).header("Authorization", auth)

    private val propfindBody = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:getcontenttype/></d:prop></d:propfind>"""

    private fun propfind(path: String, depth: String, dir: Boolean): List<VEntry> {
        val r = Http.client.newCall(
            req(url(path, dir)).header("Depth", depth)
                .method("PROPFIND", propfindBody.toRequestBody("application/xml; charset=utf-8".toMediaType())).build()
        ).execute()
        if (r.code == 404) { r.close(); throw java.io.FileNotFoundException(path) }
        val xml = Http.check(r, "Reading $path").use { it.body!!.byteStream().readBytes() }
        return parse(xml)
    }

    private fun parse(xml: ByteArray): List<VEntry> {
        val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = f.newDocumentBuilder().parse(xml.inputStream())
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        val basePath = base.encodedPath.trimEnd('/')
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
        return (0 until responses.length).map { i ->
            val e = responses.item(i) as Element
            fun text(tag: String) = e.getElementsByTagNameNS("DAV:", tag).item(0)?.textContent?.trim()
            val href = URLDecoder.decode(text("href") ?: "", "UTF-8")
            var rel = href.substringAfter("://").let { if (href.contains("://")) "/" + it.substringAfter('/') else href }
            val decodedBase = URLDecoder.decode(basePath, "UTF-8")
            if (rel.startsWith(decodedBase)) rel = rel.removePrefix(decodedBase)
            val isDir = e.getElementsByTagNameNS("DAV:", "collection").length > 0
            val path = "/" + rel.trim('/')
            VEntry(
                name = VPaths.name(path).ifEmpty { title },
                path = path,
                isDir = isDir,
                size = text("getcontentlength")?.toLongOrNull() ?: 0,
                modified = text("getlastmodified")?.let { runCatching { fmt.parse(it)?.time }.getOrNull() } ?: 0,
                mime = text("getcontenttype"),
            )
        }
    }

    override suspend fun list(dir: String): List<VEntry> = withContext(Dispatchers.IO) {
        val self = "/" + dir.trim('/')
        propfind(dir, "1", true).filter { it.path != self }
    }

    override suspend fun stat(path: String): VEntry? = withContext(Dispatchers.IO) {
        try { propfind(path, "0", false).firstOrNull() } catch (e: java.io.FileNotFoundException) { null }
    }

    override suspend fun find(dir: String, name: String): VEntry? = stat(VPaths.join(dir, name))

    override suspend fun openRead(path: String): InputStream = withContext(Dispatchers.IO) {
        Http.check(Http.client.newCall(req(url(path)).get().build()).execute(), "Downloading $path").body!!.byteStream()
    }

    override suspend fun create(dir: String, name: String): OutputStream {
        val target = url(VPaths.join(dir, name))
        return UploadOnClose { file ->
            Http.check(Http.client.newCall(req(target).put(file.asRequestBody("application/octet-stream".toMediaType())).build()).execute(),
                "Uploading $name").close()
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry = withContext(Dispatchers.IO) {
        val path = VPaths.join(dir, name)
        val r = Http.client.newCall(req(url(path, true)).method("MKCOL", null).build()).execute()
        if (!r.isSuccessful && r.code != 405) Http.check(r, "Making folder $name") // 405: already there
        r.close()
        VEntry(name, path, true, 0, System.currentTimeMillis())
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val r = Http.client.newCall(req(url(path)).delete().build()).execute()
        if (r.code != 404) Http.check(r, "Deleting $path")
        r.close()
    }

    private suspend fun moveTo(path: String, newPath: String): VEntry = withContext(Dispatchers.IO) {
        Http.check(
            Http.client.newCall(
                req(url(path)).method("MOVE", null).header("Destination", url(newPath).toString()).header("Overwrite", "F").build()
            ).execute(), "Moving $path"
        ).close()
        stat(newPath) ?: throw IOException("Moved $path but can't see it at $newPath")
    }

    override suspend fun rename(path: String, newName: String) = moveTo(path, VPaths.join(VPaths.parent(path) ?: "/", newName))
    override suspend fun move(path: String, newParent: String) = moveTo(path, VPaths.join(newParent, VPaths.name(path)))
    override suspend fun parentOf(path: String): String? = VPaths.parent(path)
}
