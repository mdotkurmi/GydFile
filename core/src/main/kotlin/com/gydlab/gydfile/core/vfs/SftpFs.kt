package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.SecurityUtils
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import java.io.InputStream
import java.io.OutputStream
import java.security.PublicKey
import java.util.EnumSet

/**
 * An SSH server over SFTP. The server's key is remembered the first time (trust on first use):
 * [knownFingerprint] is the saved one, and [onNewFingerprint] is told about a first one to save.
 * A changed key stops the connection.
 */
class SftpFs(
    override val id: String,
    override val title: String,
    private val host: String,
    private val port: Int = 22,
    private val user: String,
    private val password: String? = null,
    private val privateKey: String? = null,
    private val knownFingerprint: String? = null,
    private val onNewFingerprint: (String) -> Unit = {},
    override val root: String = "/",
) : Vfs {
    override val kind = FsKind.SFTP

    private var ssh: SSHClient? = null
    private var sftp: SFTPClient? = null
    private val lock = Mutex()

    class HostKeyChanged(val expected: String, val actual: String) :
        java.io.IOException("The server's key changed (expected $expected, got $actual). Check the server before connecting.")

    private suspend fun client(): SFTPClient = lock.withLock {
        sftp?.takeIf { ssh?.isConnected == true } ?: withContext(Dispatchers.IO) {
            val c = SSHClient()
            c.addHostKeyVerifier(object : HostKeyVerifier {
                override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
                    val fp = SecurityUtils.getFingerprint(key)
                    if (knownFingerprint == null) { onNewFingerprint(fp); return true }
                    if (knownFingerprint != fp) throw HostKeyChanged(knownFingerprint, fp)
                    return true
                }
                override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()
            })
            c.connect(host, port)
            when {
                !privateKey.isNullOrBlank() -> c.authPublickey(user, c.loadKeys(privateKey, null, null))
                else -> c.authPassword(user, password ?: "")
            }
            val s = c.newSFTPClient()
            ssh = c; sftp = s
            s
        }
    }

    /** Runs a command on the server, for copies that stay on the server. Returns the exit code and output. */
    suspend fun exec(command: String, onLine: (String) -> Unit = {}): Pair<Int, String> {
        client()
        val c = ssh ?: throw java.io.IOException("Not connected")
        return withContext(Dispatchers.IO) {
            c.startSession().use { session ->
                val cmd = session.exec(command)
                val out = StringBuilder()
                val err = cmd.errorStream.bufferedReader()
                cmd.inputStream.bufferedReader().forEachLine { onLine(it); if (out.length < 200_000) out.append(it).append('\n') }
                val errText = err.readText()
                cmd.join(10, java.util.concurrent.TimeUnit.MINUTES)
                (cmd.exitStatus ?: -1) to (out.toString() + errText)
            }
        }
    }

    override suspend fun list(dir: String): List<VEntry> {
        val s = client()
        return withContext(Dispatchers.IO) {
            s.ls(dir).map {
                VEntry(it.name, it.path, it.isDirectory, it.attributes.size, it.attributes.mtime * 1000)
            }
        }
    }

    override suspend fun stat(path: String): VEntry? {
        val s = client()
        return withContext(Dispatchers.IO) {
            s.statExistence(path)?.let { VEntry(VPaths.name(path), path, it.type == FileMode.Type.DIRECTORY, it.size, it.mtime * 1000) }
        }
    }

    override suspend fun find(dir: String, name: String): VEntry? = stat(VPaths.join(dir, name))

    override suspend fun openRead(path: String): InputStream {
        val s = client()
        return withContext(Dispatchers.IO) {
            val rf = s.open(path, EnumSet.of(OpenMode.READ))
            object : java.io.FilterInputStream(rf.RemoteFileInputStream()) {
                override fun close() { try { super.close() } finally { rf.close() } }
            }
        }
    }

    override suspend fun create(dir: String, name: String): OutputStream {
        val s = client()
        return withContext(Dispatchers.IO) {
            val rf = s.open(VPaths.join(dir, name), EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC))
            object : java.io.FilterOutputStream(rf.RemoteFileOutputStream()) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() { try { super.close() } finally { rf.close() } }
            }
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry {
        val s = client()
        val path = VPaths.join(dir, name)
        withContext(Dispatchers.IO) { s.mkdirs(path) }
        return VEntry(name, path, true, 0, System.currentTimeMillis())
    }

    override suspend fun delete(path: String) {
        val s = client()
        withContext(Dispatchers.IO) { deleteTree(s, path) }
    }

    private fun deleteTree(s: SFTPClient, path: String) {
        val attrs = s.statExistence(path) ?: return
        if (attrs.type == FileMode.Type.DIRECTORY) {
            s.ls(path).forEach { deleteTree(s, it.path) }
            s.rmdir(path)
        } else s.rm(path)
    }

    override suspend fun rename(path: String, newName: String): VEntry {
        val target = VPaths.join(VPaths.parent(path) ?: "/", newName)
        val s = client()
        withContext(Dispatchers.IO) { s.rename(path, target) }
        return stat(target)!!
    }

    override suspend fun move(path: String, newParent: String): VEntry {
        val target = VPaths.join(newParent, VPaths.name(path))
        val s = client()
        withContext(Dispatchers.IO) { s.rename(path, target) }
        return stat(target)!!
    }

    override suspend fun parentOf(path: String): String? = if (path.trimEnd('/') == root.trimEnd('/')) null else VPaths.parent(path)

    override fun close() {
        runCatching { sftp?.close() }
        runCatching { ssh?.disconnect() }
    }
}
