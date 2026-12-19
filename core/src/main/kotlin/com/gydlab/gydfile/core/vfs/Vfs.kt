package com.gydlab.gydfile.core.vfs

import java.io.InputStream
import java.io.OutputStream

/** One file or folder in any location. [path] is what the location uses to find it again. */
data class VEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val mime: String? = null,
    /** MD5 of the content when the location reports it (Google Drive, S3), for matching copies without reading them. */
    val md5: String? = null,
) {
    val hidden: Boolean get() = name.startsWith(".")
}

data class Space(val total: Long, val free: Long) {
    val used: Long get() = total - free
}

enum class FsKind { LOCAL, SMB, SFTP, FTP, WEBDAV, GOOGLE_DRIVE, ONEDRIVE, DROPBOX, BOX, PCLOUD, S3, ROOT, MEGA }

/**
 * A place that holds files: phone storage, a NAS, a server or a cloud.
 *
 * Everything that creates something takes the parent folder and a name, because some
 * locations (Google Drive) find files by id, not by path.
 */
interface Vfs {
    /** Stable id of this location, such as "local" or a saved connection's id. */
    val id: String
    val title: String
    val kind: FsKind
    /** Path of the top folder. */
    val root: String

    suspend fun list(dir: String): List<VEntry>
    suspend fun stat(path: String): VEntry?
    /** The child called [name] in [dir], or null. */
    suspend fun find(dir: String, name: String): VEntry? = list(dir).firstOrNull { it.name == name }
    suspend fun openRead(path: String): InputStream
    /** A stream that writes the file [name] in [dir]. If it exists it is replaced. */
    suspend fun create(dir: String, name: String): OutputStream
    /** Makes the folder [name] in [dir] (or returns the one already there). */
    suspend fun mkdir(dir: String, name: String): VEntry
    /** Deletes for good, folders with everything in them. GydFile normally uses the recycle bin instead. */
    suspend fun delete(path: String)
    suspend fun rename(path: String, newName: String): VEntry
    /** Moves inside this location. */
    suspend fun move(path: String, newParent: String): VEntry
    suspend fun space(): Space? = null
    /** The folder that holds [path], or null at the top. */
    suspend fun parentOf(path: String): String?
    fun close() {}
}

/** Paths with "/" between folders, used by every path-based location. */
object VPaths {
    fun join(dir: String, name: String): String =
        if (dir.endsWith("/")) dir + name else "$dir/$name"

    fun parent(path: String): String? {
        val p = path.trimEnd('/')
        val i = p.lastIndexOf('/')
        return when {
            i < 0 -> null
            i == 0 -> if (p.length > 1) "/" else null
            else -> p.substring(0, i)
        }
    }

    fun name(path: String): String = path.trimEnd('/').substringAfterLast('/')

    /** "photo.jpg" -> "photo (2).jpg", for keeping both copies. */
    fun numbered(name: String, n: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) "${name.substring(0, dot)} ($n)${name.substring(dot)}" else "$name ($n)"
    }
}

/** A link to one file that others can open, and when it stops working (null: until it's turned off). */
data class ShareLink(val url: String, val expiresAt: Long?, val note: String = "")

/** Locations that can make a link to a file. */
interface Linkable {
    suspend fun shareLink(path: String, validSeconds: Long): ShareLink
}
