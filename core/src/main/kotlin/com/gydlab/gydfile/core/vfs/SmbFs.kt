package com.gydlab.gydfile.core.vfs

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet

/** A Windows share or NAS over SMB 2/3. Paths look like "/Projects/board.zip" inside the share. */
class SmbFs(
    override val id: String,
    override val title: String,
    private val host: String,
    private val shareName: String,
    private val user: String,
    private val password: String,
    private val domain: String = "",
) : Vfs {
    override val kind = FsKind.SMB
    override val root = "/"

    private val client = SMBClient()
    private var connection: Connection? = null
    private var session: Session? = null
    private var share: DiskShare? = null
    private val lock = Mutex()

    private suspend fun disk(): DiskShare = lock.withLock {
        share?.takeIf { it.isConnected } ?: withContext(Dispatchers.IO) {
            val c = client.connect(host)
            val auth = if (user.isBlank()) AuthenticationContext.guest()
            else AuthenticationContext(user, password.toCharArray(), domain.ifBlank { null })
            val s = c.authenticate(auth)
            val d = s.connectShare(shareName) as DiskShare
            connection = c; session = s; share = d
            d
        }
    }

    private fun smb(path: String) = path.trim('/').replace('/', '\\')

    private fun isDir(attrs: Long) = attrs and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L

    override suspend fun list(dir: String): List<VEntry> {
        val d = disk()
        return withContext(Dispatchers.IO) {
            d.list(smb(dir)).filter { it.fileName != "." && it.fileName != ".." }.map {
                VEntry(it.fileName, VPaths.join(dir, it.fileName), isDir(it.fileAttributes), it.endOfFile, it.lastWriteTime.toEpochMillis())
            }
        }
    }

    override suspend fun stat(path: String): VEntry? {
        val d = disk()
        return withContext(Dispatchers.IO) {
            if (path.trim('/').isEmpty()) return@withContext VEntry(shareName, "/", true, 0, 0)
            if (!d.fileExists(smb(path)) && !d.folderExists(smb(path))) return@withContext null
            val info = d.getFileInformation(smb(path))
            VEntry(VPaths.name(path), path, info.standardInformation.isDirectory, info.standardInformation.endOfFile,
                info.basicInformation.lastWriteTime.toEpochMillis())
        }
    }

    override suspend fun find(dir: String, name: String): VEntry? = stat(VPaths.join(dir, name))

    override suspend fun openRead(path: String): InputStream {
        val d = disk()
        return withContext(Dispatchers.IO) {
            val file = d.openFile(smb(path), EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN, null)
            object : java.io.FilterInputStream(file.inputStream) {
                override fun close() { try { super.close() } finally { file.close() } }
            }
        }
    }

    override suspend fun create(dir: String, name: String): OutputStream {
        val d = disk()
        return withContext(Dispatchers.IO) {
            val file = d.openFile(smb(VPaths.join(dir, name)), EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OVERWRITE_IF, null)
            object : java.io.FilterOutputStream(file.outputStream) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() { try { super.close() } finally { file.close() } }
            }
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry {
        val d = disk()
        val path = VPaths.join(dir, name)
        withContext(Dispatchers.IO) { if (!d.folderExists(smb(path))) d.mkdir(smb(path)) }
        return VEntry(name, path, true, 0, System.currentTimeMillis())
    }

    override suspend fun delete(path: String) {
        val d = disk()
        withContext(Dispatchers.IO) {
            if (d.folderExists(smb(path))) d.rmdir(smb(path), true) else d.rm(smb(path))
        }
    }

    private suspend fun moveTo(path: String, newPath: String): VEntry {
        val d = disk()
        return withContext(Dispatchers.IO) {
            val folder = d.folderExists(smb(path))
            d.open(smb(path), EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN, null).use { it.rename(smb(newPath)) }
            VEntry(VPaths.name(newPath), newPath, folder, 0, System.currentTimeMillis())
        }
    }

    override suspend fun rename(path: String, newName: String) = moveTo(path, VPaths.join(VPaths.parent(path) ?: "/", newName))
    override suspend fun move(path: String, newParent: String) = moveTo(path, VPaths.join(newParent, VPaths.name(path)))

    override suspend fun space(): Space? {
        val d = disk()
        return withContext(Dispatchers.IO) { d.shareInformation.let { Space(it.totalSpace, it.freeSpace) } }
    }

    override suspend fun parentOf(path: String): String? = VPaths.parent(path)

    override fun close() {
        runCatching { share?.close() }
        runCatching { session?.close() }
        runCatching { connection?.close() }
        runCatching { client.close() }
    }
}
