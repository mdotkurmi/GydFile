package com.gydlab.gydfile.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import com.gydlab.gydfile.core.journal.FsResolver
import com.gydlab.gydfile.core.vfs.BoxFs
import com.gydlab.gydfile.core.vfs.DriveFs
import com.gydlab.gydfile.core.vfs.DropboxFs
import com.gydlab.gydfile.core.vfs.OneDriveFs
import com.gydlab.gydfile.core.vfs.PCloudFs
import com.gydlab.gydfile.core.vfs.S3Fs
import com.gydlab.gydfile.core.vfs.MegaFs
import com.gydlab.gydfile.core.vfs.ShellFs
import com.gydlab.gydfile.core.vfs.Shells
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.FtpFs
import com.gydlab.gydfile.core.vfs.LocalFs
import com.gydlab.gydfile.core.vfs.SftpFs
import com.gydlab.gydfile.core.vfs.SmbFs
import com.gydlab.gydfile.core.vfs.Vfs
import com.gydlab.gydfile.core.vfs.WebDavFs
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Every place GydFile can open: phone storage, SD cards and USB drives, and saved connections. */
class Locations(private val context: Context, private val store: ConnectionStore, private val drive: DriveAuth, private val clouds: CloudAuth) {
    val internal = LocalFs(Environment.getExternalStorageDirectory().absolutePath, "local", "Internal storage")
    /** Copies of files other apps hand over that only they can read. */
    val opened = LocalFs(File(context.filesDir, "opened").absolutePath, "opened", "Opened from another app")
    private val open = ConcurrentHashMap<String, Vfs>()

    /** SD cards and USB drives that are plugged in now. */
    fun volumes(): List<LocalFs> {
        val sm = context.getSystemService(StorageManager::class.java)
        val out = mutableListOf<LocalFs>()
        if (Build.VERSION.SDK_INT >= 30) {
            sm.storageVolumes.filter { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }.forEach { v ->
                val dir = v.directory ?: return@forEach
                out += LocalFs(dir.absolutePath, "vol-" + (v.uuid ?: dir.name), v.getDescription(context))
            }
        } else {
            context.getExternalFilesDirs(null).drop(1).filterNotNull().forEach { d ->
                val root = d.absolutePath.substringBefore("/Android/")
                out += LocalFs(root, "vol-" + File(root).name, "SD card")
            }
        }
        return out
    }

    fun forConnection(c: Connection): Vfs = open.getOrPut(c.id) {
        when (c.kind) {
            FsKind.SMB -> SmbFs(c.id, c.title, c.host, c.share, c.user, SecretBox.open(c.sealedSecret))
            FsKind.SFTP -> SftpFs(
                c.id, c.title, c.host, if (c.port > 0) c.port else 22, c.user,
                password = SecretBox.open(c.sealedSecret).ifEmpty { null },
                privateKey = SecretBox.open(c.sealedKey).ifEmpty { null },
                knownFingerprint = c.fingerprint,
                onNewFingerprint = { fp -> store.upsert(c.copy(fingerprint = fp)) },
                root = c.path.ifBlank { "/" },
            )
            FsKind.FTP -> FtpFs(c.id, c.title, c.host, if (c.port > 0) c.port else 21, c.user.ifBlank { "anonymous" },
                SecretBox.open(c.sealedSecret), c.secure, c.path.ifBlank { "/" })
            FsKind.WEBDAV -> WebDavFs(c.id, c.title, c.host, c.user, SecretBox.open(c.sealedSecret))
            FsKind.GOOGLE_DRIVE -> DriveFs(c.id, c.title) { drive.token(c.account) }
            FsKind.ONEDRIVE -> OneDriveFs(c.id, c.title) { clouds.token(store.get(c.id) ?: c) }
            FsKind.DROPBOX -> DropboxFs(c.id, c.title) { clouds.token(store.get(c.id) ?: c) }
            FsKind.BOX -> BoxFs(c.id, c.title) { clouds.token(store.get(c.id) ?: c) }
            FsKind.PCLOUD -> PCloudFs(c.id, c.title, c.host.ifBlank { "api.pcloud.com" }) { clouds.token(store.get(c.id) ?: c) }
            FsKind.S3 -> S3Fs(c.id, c.title, c.host, c.share, c.region.ifBlank { "us-east-1" }, c.user, SecretBox.open(c.sealedSecret))
            FsKind.ROOT -> ShellFs(c.id, c.title, c.path.ifBlank { "/" }, if (c.share == "shizuku") ShizukuShell.shell else Shells.root)
            FsKind.MEGA -> MegaFs(c.id, c.title, c.user, SecretBox.open(c.sealedSecret))
            FsKind.LOCAL -> LocalFs(c.path, c.id, c.title)
        }
    }

    /** Drops an open connection after its settings change. */
    fun forget(id: String) { open.remove(id)?.close() }

    fun get(id: String): Vfs? {
        if (id == internal.id) return internal
        if (id == opened.id) return opened
        volumes().firstOrNull { it.id == id }?.let { return it }
        return store.get(id)?.let { forConnection(it) }
    }

    fun all(): List<Vfs> = listOf(internal) + volumes() + store.all.value.map { forConnection(it) }

    val resolver = FsResolver { get(it) }
}
