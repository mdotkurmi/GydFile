package com.gydlab.gydfile.core.share

import com.gydlab.gydfile.core.vfs.SftpFs
import java.io.IOException
import java.net.URI

/** Puts a value in single quotes for a POSIX shell, so names with spaces or symbols stay one word. */
fun shQuote(s: String): String = "'" + s.replace("'", "'\"'\"'") + "'"

/**
 * Work done on the person's own SSH server instead of through the phone: copies inside the server,
 * downloads straight to it, and (when the server has rclone) copies between clouds set up there.
 */
class ServerRelay(private val fs: SftpFs) {
    private suspend fun run(cmd: String, onLine: (String) -> Unit = {}): String {
        val (code, out) = fs.exec(cmd, onLine)
        if (code != 0) throw IOException(out.lines().lastOrNull { it.isNotBlank() }?.take(200) ?: "The server said no (code $code)")
        return out
    }

    /** Copies or moves within the server; nothing passes through the phone. */
    suspend fun copyInside(paths: List<String>, toDir: String, move: Boolean) {
        require(paths.isNotEmpty())
        val names = paths.joinToString(" ") { shQuote(it) }
        run(if (move) "mv -n -- $names ${shQuote(toDir)}/" else "cp -a -n -- $names ${shQuote(toDir)}/")
    }

    /** Has the server download a web address into [toDir]. Only http and https addresses are taken. */
    suspend fun fetch(url: String, toDir: String, onLine: (String) -> Unit = {}): String {
        val u = runCatching { URI(url.trim()) }.getOrNull()
        if (u?.scheme?.lowercase() !in setOf("http", "https") || u?.host.isNullOrBlank()) throw IOException("Only http and https addresses can be fetched")
        val q = shQuote(url.trim())
        return run("cd ${shQuote(toDir)} && (command -v curl >/dev/null && curl -fL --retry 3 -O -J -sS $q || wget -q --content-disposition $q) && ls -t | head -1", onLine).trim()
    }

    suspend fun hasRclone(): Boolean = runCatching { fs.exec("command -v rclone").first == 0 }.getOrDefault(false)

    /** Cloud accounts set up in rclone on the server, like "gdrive:". */
    suspend fun rcloneRemotes(): List<String> = run("rclone listremotes").lines().map { it.trim() }.filter { it.endsWith(":") }

    /** rclone copy from one remote path to another, on the server. Each progress line goes to [onLine]. */
    suspend fun rcloneCopy(from: String, to: String, onLine: (String) -> Unit = {}) {
        for (p in listOf(from, to)) if (!Regex("^[A-Za-z0-9_. -]+:.*").matches(p) && !p.startsWith("/")) throw IOException("Use remote:path or a server folder")
        run("rclone copy ${shQuote(from)} ${shQuote(to)} --stats 5s --stats-one-line -v 2>&1", onLine)
    }
}
