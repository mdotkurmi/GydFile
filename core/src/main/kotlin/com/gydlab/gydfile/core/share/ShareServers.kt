package com.gydlab.gydfile.core.share

import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.core.vfs.Vfs
import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PrintWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Turns a path the visitor asked for into one inside [root], or null when it tries to leave it. */
internal fun safeJoin(root: String, rel: String): String? {
    val parts = ArrayList<String>()
    for (p in rel.replace('\\', '/').split('/')) {
        when (p) { "", "." -> {}; ".." -> return null; else -> parts += p }
    }
    return parts.fold(root) { acc, p -> VPaths.join(acc, p) }
}

internal fun secret(len: Int, alphabet: String = "abcdefghjkmnpqrstuvwxyz23456789"): String {
    val r = SecureRandom(); return (1..len).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
}

/** What a share server reports to the app: who visited and what moved. */
fun interface ShareLog { fun line(text: String) }

/**
 * A small web server for sharing a folder over Wi-Fi: any browser on the same network can list,
 * download and (if allowed) upload. Every request needs the key in the link, so others on the
 * network can't look in.
 */
class HttpShare(
    private val fs: Vfs, private val root: String, private val allowUpload: Boolean,
    val key: String = secret(8), private val log: ShareLog = ShareLog {},
) {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    val port: Int get() = server?.localPort ?: 0
    val running get() = server?.isClosed == false
    val visits = AtomicInteger()

    fun start(port: Int = 0, bind: InetAddress? = null): Int {
        val s = ServerSocket(port, 50, bind)
        server = s
        pool.execute {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (e: SocketException) { break }
                pool.execute { runCatching { c.use { handle(it) } } }
            }
        }
        return s.localPort
    }

    fun stop() { runCatching { server?.close() }; pool.shutdownNow() }

    private fun handle(sock: Socket) {
        sock.soTimeout = 60_000
        val input = sock.getInputStream().buffered()
        val out = sock.getOutputStream().buffered()
        val requestLine = readLine(input) ?: return
        val headers = HashMap<String, String>()
        while (true) { val h = readLine(input) ?: break; if (h.isEmpty()) break; val k = h.substringBefore(':').trim().lowercase(); headers[k] = h.substringAfter(':').trim() }
        val (method, target) = requestLine.split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "/") }
        val pathPart = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { it.contains('=') }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val cookieKey = headers["cookie"]?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("gk=") }?.removePrefix("gk=")
        if (query["k"] != key && cookieKey != key) { respond(out, 403, "text/plain", "This share needs the full link with its key.".toByteArray()); return }
        val rel = URLDecoder.decode(pathPart, "UTF-8")
        val path = safeJoin(root, rel) ?: run { respond(out, 400, "text/plain", "Bad path".toByteArray()); return }
        val cookie = "Set-Cookie: gk=$key; Path=/; HttpOnly; SameSite=Strict"
        visits.incrementAndGet()
        runBlocking {
            when (method) {
                "GET", "HEAD" -> {
                    val e = if (path == root) VEntry("", root, true, 0, 0) else fs.stat(path)
                    when {
                        e == null -> respond(out, 404, "text/plain", "Not found".toByteArray())
                        e.isDir -> respond(out, 200, "text/html; charset=utf-8", page(rel, fs.list(path)).toByteArray(), cookie)
                        else -> sendFile(out, e, headers["range"], method == "HEAD", cookie)
                    }
                }
                "PUT" -> {
                    if (!allowUpload) { respond(out, 403, "text/plain", "Uploads are off for this share".toByteArray()); return@runBlocking }
                    val len = headers["content-length"]?.toLongOrNull() ?: run { respond(out, 411, "text/plain", "Length needed".toByteArray()); return@runBlocking }
                    val dir = VPaths.parent(path) ?: root
                    var name = VPaths.name(path); var n = 2
                    while (fs.find(dir, name) != null) name = VPaths.numbered(VPaths.name(path), n++)
                    fs.create(dir, name).use { o -> copyN(input, o, len) }
                    log.line("Received $name (${Sizes.human(len)})")
                    respond(out, 201, "text/plain", "Saved as $name".toByteArray())
                }
                else -> respond(out, 405, "text/plain", "Not allowed".toByteArray())
            }
        }
        out.flush()
    }

    private suspend fun sendFile(out: OutputStream, e: VEntry, range: String?, head: Boolean, cookie: String) {
        val type = java.net.URLConnection.guessContentTypeFromName(e.name) ?: "application/octet-stream"
        var start = 0L; var end = e.size - 1
        val partial = range?.startsWith("bytes=") == true && e.size > 0
        if (partial) {
            val r = range!!.removePrefix("bytes=").substringBefore(',')
            if (r.startsWith("-")) start = (e.size - r.drop(1).toLong()).coerceAtLeast(0)
            else { start = r.substringBefore('-').toLong(); r.substringAfter('-').toLongOrNull()?.let { end = it.coerceAtMost(e.size - 1) } }
        }
        val len = (end - start + 1).coerceAtLeast(0)
        val w = PrintWriter(out)
        w.print("HTTP/1.1 ${if (partial) "206 Partial Content" else "200 OK"}\r\nContent-Type: $type\r\nContent-Length: $len\r\nAccept-Ranges: bytes\r\n")
        if (partial) w.print("Content-Range: bytes $start-$end/${e.size}\r\n")
        w.print("Content-Disposition: inline; filename*=UTF-8''${URLEncoder.encode(e.name, "UTF-8").replace("+", "%20")}\r\n$cookie\r\nConnection: close\r\n\r\n")
        w.flush()
        if (head) return
        if (start == 0L && !partial) log.line("Sent ${e.name}")
        fs.openRead(e.path).use { i -> if (start > 0) skipFully(i, start); copyN(i, out, len) }
    }

    private fun page(rel: String, list: List<VEntry>): String {
        val sorted = list.filter { !it.hidden }.sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun href(e: VEntry) = (rel.trimEnd('/') + "/" + e.name).split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") } + if (e.isDir) "/" else ""
        val rows = sorted.joinToString("") { e ->
            "<a class='r' href='${href(e)}'><span>${if (e.isDir) "📁" else "📄"} ${esc(e.name)}</span><small>${if (e.isDir) "" else Sizes.human(e.size)}</small></a>"
        }
        val up = if (rel.trim('/').isEmpty()) "" else "<a class='r' href='../'><span>⬆ Up</span></a>"
        val upload = if (!allowUpload) "" else """
            <form id='f'><input type='file' id='i' multiple><button>Upload here</button></form><p id='s'></p>
            <script>document.getElementById('f').onsubmit=async e=>{e.preventDefault();const fs=document.getElementById('i').files,s=document.getElementById('s');
            for(let k=0;k<fs.length;k++){s.textContent='Sending '+fs[k].name+'…';const r=await fetch(location.pathname.replace(/\/?$/,'/')+encodeURIComponent(fs[k].name),{method:'PUT',body:fs[k]});
            s.textContent=await r.text();}location.reload();}</script>"""
        return """<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>GydFile share</title>
            <style>body{font-family:system-ui,sans-serif;margin:0 auto;max-width:760px;padding:16px;color:#1b2230}h1{font-size:18px}.r{display:flex;justify-content:space-between;
            padding:12px 10px;border-bottom:1px solid #e6e9ef;color:inherit;text-decoration:none}.r:hover{background:#f3f6fb}small{color:#6b7385}form{margin:14px 0}</style></head>
            <body><h1>GydFile · /${esc(rel.trim('/'))}</h1>$upload$up$rows<p><small>Shared from a phone with GydFile. The link stops working when sharing is turned off.</small></p></body></html>"""
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray, extra: String? = null) {
        val reason = mapOf(200 to "OK", 201 to "Created", 400 to "Bad Request", 403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed", 411 to "Length Required")[code] ?: "OK"
        out.write(("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" + (extra?.let { "$it\r\n" } ?: "") + "Connection: close\r\n\r\n").toByteArray())
        out.write(body); out.flush()
    }
}

internal fun readLine(i: InputStream): String? {
    val sb = StringBuilder()
    while (true) {
        val b = i.read()
        if (b < 0) return if (sb.isEmpty()) null else sb.toString()
        if (b == '\n'.code) return sb.toString().trimEnd('\r')
        sb.append(b.toChar())
        if (sb.length > 8192) return null
    }
}

internal fun copyN(i: InputStream, o: OutputStream, n: Long) {
    val buf = ByteArray(64 * 1024); var left = n
    while (left > 0) { val r = i.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (r < 0) break; o.write(buf, 0, r); left -= r }
}

internal fun skipFully(i: InputStream, n: Long) {
    var left = n
    while (left > 0) { val s = i.skip(left); if (s <= 0) { if (i.read() < 0) return; left-- } else left -= s }
}

/**
 * The phone as an FTP server, for computers and TVs that speak FTP. Passive mode only, one user
 * name and a generated password. Plain FTP isn't encrypted, so it's meant for a home network.
 */
class FtpShare(
    private val fs: Vfs, private val root: String, private val allowWrite: Boolean,
    val user: String = "gydfile", val password: String = secret(8), private val log: ShareLog = ShareLog {},
) {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    val port: Int get() = server?.localPort ?: 0
    val running get() = server?.isClosed == false

    fun start(port: Int = 0, bind: InetAddress? = null): Int {
        val s = ServerSocket(port, 20, bind)
        server = s
        pool.execute {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (e: SocketException) { break }
                pool.execute { runCatching { c.use { Session(it).run() } } }
            }
        }
        return s.localPort
    }

    fun stop() { runCatching { server?.close() }; pool.shutdownNow() }

    private inner class Session(private val sock: Socket) {
        private val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
        private val writer = PrintWriter(sock.getOutputStream().bufferedWriter(Charsets.UTF_8), true)
        private var cwd = "/"
        private var loggedIn = false
        private var name = ""
        private var passive: ServerSocket? = null
        private var renameFrom: String? = null
        private var restart = 0L

        private fun reply(s: String) { writer.print("$s\r\n"); writer.flush() }
        private fun real(arg: String): String? {
            val virt = if (arg.startsWith("/")) arg else (cwd.trimEnd('/') + "/" + arg)
            return safeJoin(root, virt)
        }
        private fun virtOf(arg: String): String? {
            val virt = if (arg.startsWith("/")) arg else (cwd.trimEnd('/') + "/" + arg)
            val parts = ArrayList<String>()
            for (p in virt.split('/')) when (p) { "", "." -> {}; ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex); else -> parts += p }
            return "/" + parts.joinToString("/")
        }
        private fun data(): Socket? {
            val p = passive ?: run { reply("425 Use PASV first"); return null }
            passive = null
            return p.use { it.soTimeout = 30_000; it.accept() }
        }
        private val fmt = SimpleDateFormat("MMM dd HH:mm", Locale.US)
        private val mdtm = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

        fun run() = runBlocking {
            reply("220 GydFile FTP ready")
            while (true) {
                val line = reader.readLine() ?: break
                val cmd = line.substringBefore(' ').uppercase()
                val arg = line.substringAfter(' ', "").trim()
                if (!loggedIn && cmd !in setOf("USER", "PASS", "QUIT", "FEAT", "SYST", "OPTS", "AUTH")) { reply("530 Log in first"); continue }
                try {
                    when (cmd) {
                        "USER" -> { name = arg; reply("331 Password please") }
                        "PASS" -> if (name == user && arg == password) { loggedIn = true; log.line("A computer connected"); reply("230 Logged in") } else { Thread.sleep(800); reply("530 Wrong user or password") }
                        "SYST" -> reply("215 UNIX Type: L8")
                        "FEAT" -> { reply("211-Features"); reply(" UTF8"); reply(" SIZE"); reply(" MDTM"); reply(" PASV"); reply(" EPSV"); reply(" REST STREAM"); reply("211 End") }
                        "OPTS" -> reply("200 OK")
                        "AUTH" -> reply("502 Plain FTP only")
                        "NOOP" -> reply("200 OK")
                        "TYPE", "MODE", "STRU" -> reply("200 OK")
                        "PWD", "XPWD" -> reply("257 \"$cwd\"")
                        "CWD", "XCWD" -> { val v = virtOf(arg); val r = v?.let { real(it) }; if (r != null && (r == root || fs.stat(r)?.isDir == true)) { cwd = v!!; reply("250 OK") } else reply("550 No such folder") }
                        "CDUP" -> { cwd = virtOf("..") ?: "/"; reply("250 OK") }
                        "PASV" -> {
                            passive?.close()
                            val ps = ServerSocket(0, 1, sock.localAddress).also { passive = it }
                            val ip = sock.localAddress.hostAddress.replace('.', ',')
                            reply("227 Entering Passive Mode ($ip,${ps.localPort shr 8},${ps.localPort and 255})")
                        }
                        "EPSV" -> { passive?.close(); val ps = ServerSocket(0, 1, sock.localAddress).also { passive = it }; reply("229 Entering Extended Passive Mode (|||${ps.localPort}|)") }
                        "LIST", "NLST", "MLSD" -> {
                            val target = arg.split(' ').lastOrNull { !it.startsWith("-") }.orEmpty()
                            val r = real(target.ifEmpty { "." })
                            if (r == null) { reply("550 No"); continue }
                            val entries = fs.list(r)
                            reply("150 Here it comes")
                            data()?.use { d ->
                                val w = PrintWriter(d.getOutputStream().bufferedWriter(Charsets.UTF_8))
                                for (e in entries) {
                                    w.print(when (cmd) {
                                        "NLST" -> e.name
                                        "MLSD" -> "type=${if (e.isDir) "dir" else "file"};size=${e.size};modify=${mdtm.format(Date(e.modified))}; ${e.name}"
                                        else -> "${if (e.isDir) "drwxr-xr-x" else "-rw-r--r--"} 1 gydfile gydfile ${e.size} ${fmt.format(Date(e.modified))} ${e.name}"
                                    } + "\r\n")
                                }
                                w.flush()
                            }
                            reply("226 Done")
                        }
                        "SIZE" -> { val e = real(arg)?.let { fs.stat(it) }; if (e != null && !e.isDir) reply("213 ${e.size}") else reply("550 No such file") }
                        "MDTM" -> { val e = real(arg)?.let { fs.stat(it) }; if (e != null) reply("213 ${mdtm.format(Date(e.modified))}") else reply("550 No such file") }
                        "REST" -> { restart = arg.toLongOrNull() ?: 0; reply("350 Restarting at $restart") }
                        "RETR" -> {
                            val e = real(arg)?.let { fs.stat(it) }
                            if (e == null || e.isDir) { reply("550 No such file"); continue }
                            reply("150 Sending ${e.name}")
                            data()?.use { d -> fs.openRead(e.path).use { i -> if (restart > 0) skipFully(i, restart); i.copyTo(d.getOutputStream(), 64 * 1024) } }
                            restart = 0
                            log.line("Sent ${e.name}")
                            reply("226 Done")
                        }
                        "STOR", "APPE" -> {
                            if (!allowWrite) { reply("550 This share is read-only"); continue }
                            val r = real(arg)
                            if (r == null) { reply("550 Bad name"); continue }
                            val dir = VPaths.parent(r) ?: root
                            val n = VPaths.name(r)
                            fs.find(dir, n)?.let { fs.delete(it.path) }
                            reply("150 Send it")
                            data()?.use { d -> fs.create(dir, n).use { o -> d.getInputStream().copyTo(o, 64 * 1024) } }
                            log.line("Received $n")
                            reply("226 Saved")
                        }
                        "DELE" -> { if (!allowWrite) reply("550 Read-only") else { val r = real(arg); if (r != null && fs.stat(r)?.isDir == false) { fs.delete(r); reply("250 Deleted") } else reply("550 No such file") } }
                        "MKD", "XMKD" -> { val r = real(arg); if (!allowWrite) reply("550 Read-only") else if (r == null) reply("550 Bad name") else { fs.mkdir(VPaths.parent(r) ?: root, VPaths.name(r)); reply("257 \"${virtOf(arg)}\" made") } }
                        "RMD", "XRMD" -> { if (!allowWrite) reply("550 Read-only") else { val r = real(arg); if (r != null && r != root && fs.stat(r)?.isDir == true && fs.list(r).isEmpty()) { fs.delete(r); reply("250 Removed") } else reply("550 Only empty folders") } }
                        "RNFR" -> { renameFrom = real(arg)?.takeIf { fs.stat(it) != null }; if (renameFrom != null) reply("350 Ready") else reply("550 No such file") }
                        "RNTO" -> {
                            val from = renameFrom; renameFrom = null
                            val to = real(arg)
                            if (!allowWrite || from == null || to == null) reply("550 Can't rename")
                            else if (VPaths.parent(from) == VPaths.parent(to)) { fs.rename(from, VPaths.name(to)); reply("250 Renamed") }
                            else { val moved = fs.move(from, VPaths.parent(to) ?: root); if (moved.name != VPaths.name(to)) fs.rename(moved.path, VPaths.name(to)); reply("250 Moved") }
                        }
                        "QUIT" -> { reply("221 Bye"); break }
                        else -> reply("502 Not supported")
                    }
                } catch (e: Exception) {
                    reply("451 ${e.message?.take(80) ?: "Failed"}")
                }
            }
            passive?.close()
        }
    }
}
