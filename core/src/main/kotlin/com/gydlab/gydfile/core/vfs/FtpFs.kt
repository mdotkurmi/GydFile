package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** An FTP or FTPS server. A file being read or written uses a connection of its own. */
class FtpFs(
    override val id: String,
    override val title: String,
    private val host: String,
    private val port: Int = 21,
    private val user: String = "anonymous",
    private val password: String = "",
    private val secure: Boolean = false,
    override val root: String = "/",
) : Vfs {
    override val kind = FsKind.FTP
    private var main: FTPClient? = null
    private val lock = Mutex()

    private fun connect(): FTPClient {
        val c = if (secure) FTPSClient(false) else FTPClient()
        c.controlEncoding = "UTF-8"
        c.connect(host, port)
        if (!FTPReply.isPositiveCompletion(c.replyCode)) { c.disconnect(); throw IOException("FTP server refused the connection") }
        if (!c.login(user, password)) { c.disconnect(); throw IOException("FTP sign-in failed") }
        if (c is FTPSClient) { c.execPBSZ(0); c.execPROT("P") }
        c.enterLocalPassiveMode()
        c.setFileType(FTP.BINARY_FILE_TYPE)
        return c
    }

    private suspend fun <T> withMain(block: (FTPClient) -> T): T = lock.withLock {
        withContext(Dispatchers.IO) {
            val c = main?.takeIf { it.isConnected && runCatching { it.sendNoOp() }.getOrDefault(false) } ?: connect().also { main = it }
            block(c)
        }
    }

    override suspend fun list(dir: String): List<VEntry> = withMain { c ->
        c.listFiles(dir).filter { it.name != "." && it.name != ".." }.map {
            VEntry(it.name, VPaths.join(dir, it.name), it.isDirectory, it.size, it.timestamp?.timeInMillis ?: 0)
        }
    }

    override suspend fun stat(path: String): VEntry? {
        val parent = VPaths.parent(path) ?: return VEntry("/", "/", true, 0, 0)
        return list(parent).firstOrNull { it.name == VPaths.name(path) }
    }

    override suspend fun openRead(path: String): InputStream = withContext(Dispatchers.IO) {
        val c = connect()
        val s = c.retrieveFileStream(path) ?: run { c.disconnect(); throw IOException("Can't read $path: ${c.replyString}") }
        object : FilterInputStream(s) {
            override fun close() {
                try { super.close(); c.completePendingCommand() } finally { runCatching { c.logout(); c.disconnect() } }
            }
        }
    }

    override suspend fun create(dir: String, name: String): OutputStream = withContext(Dispatchers.IO) {
        val c = connect()
        val s = c.storeFileStream(VPaths.join(dir, name)) ?: run { c.disconnect(); throw IOException("Can't write $name: ${c.replyString}") }
        object : FilterOutputStream(s) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                try {
                    super.close()
                    if (!c.completePendingCommand()) throw IOException("The server didn't finish saving $name")
                } finally { runCatching { c.logout(); c.disconnect() } }
            }
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry {
        val path = VPaths.join(dir, name)
        withMain { c -> c.makeDirectory(path) }
        return VEntry(name, path, true, 0, System.currentTimeMillis())
    }

    override suspend fun delete(path: String) {
        val e = stat(path) ?: return
        if (e.isDir) {
            list(path).forEach { delete(it.path) }
            withMain { c -> if (!c.removeDirectory(path)) throw IOException("Can't delete $path") }
        } else withMain { c -> if (!c.deleteFile(path)) throw IOException("Can't delete $path") }
    }

    override suspend fun rename(path: String, newName: String): VEntry {
        val to = VPaths.join(VPaths.parent(path) ?: "/", newName)
        withMain { c -> if (!c.rename(path, to)) throw IOException("Can't rename $path") }
        return stat(to)!!
    }

    override suspend fun move(path: String, newParent: String): VEntry {
        val to = VPaths.join(newParent, VPaths.name(path))
        withMain { c -> if (!c.rename(path, to)) throw IOException("Can't move $path") }
        return stat(to)!!
    }

    override suspend fun parentOf(path: String): String? = if (path.trimEnd('/') == root.trimEnd('/')) null else VPaths.parent(path)

    override fun close() { runCatching { main?.logout(); main?.disconnect() } }
}
