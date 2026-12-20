package com.gydlab.gydfile.ui

import android.widget.Toast
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.journal.Op
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.types.Viewer
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.Vfs
import com.gydlab.gydfile.data.Opener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun toast(text: String) = Toast.makeText(GydFileApp.app, text, Toast.LENGTH_LONG).show()

/** Runs [block] off the main thread and shows a short message if it fails. */
fun CoroutineScope.task(failText: String = "That didn't work", block: suspend () -> Unit) = launch {
    try { withContext(Dispatchers.IO) { block() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
        withContext(Dispatchers.Main) { toast("$failText: ${e.message ?: e.javaClass.simpleName}") }
    }
}

/** Opens a file the best way: GydFile's viewer, an app on the phone, or the "no app" page. */
fun openEntry(nav: Nav, scope: CoroutineScope, fs: Vfs, e: VEntry, siblings: List<VEntry> = emptyList()) {
    val t = FileTypes.of(e.name)
    when {
        com.gydlab.gydfile.ui.screens.isInstaller(e.name) -> com.gydlab.gydfile.ui.screens.installApk(scope, fs, e)
        com.gydlab.gydfile.core.eng.Gerber.isGerberLike(e.name) -> nav.go(Screen.Pcb(fs.id, e))
        com.gydlab.gydfile.ui.screens.looksLikeBom(e.name) -> nav.go(Screen.Bom(fs.id, e))
        t.viewer == Viewer.ARCHIVE && t.family != com.gydlab.gydfile.core.types.Family.APP -> nav.go(Screen.Archive(fs.id, e))
        t.viewer != Viewer.NONE && t.viewer != Viewer.HEX -> nav.go(Screen.View(fs.id, e, siblings.filter { !it.isDir }))
        else -> when (GydFileApp.app.openWith.forName(e.name)) {
            is Opener.App -> scope.task("Couldn't open ${e.name}") {
                val f = GydFileApp.app.materializer.local(fs, e)
                withContext(Dispatchers.Main) { GydFileApp.app.openWith.openOutside(f) }
            }
            Opener.Gyd -> nav.go(Screen.View(fs.id, e))
            Opener.None -> nav.go(Screen.NoApp(fs.id, e))
        }
    }
}

suspend fun trashEntries(fs: Vfs, entries: List<VEntry>) {
    val app = GydFileApp.app
    val items = app.bin.trash(fs, entries)
    if (fs.kind == FsKind.LOCAL) app.index.forget(entries.map { it.path })
    app.journal.add(
        "Moved ${if (items.size == 1) entries[0].name else "${items.size} items"} to the recycle bin",
        fs.title + " · kept for ${app.bin.keepDays} days",
        Op.Trash(items),
    )
}

suspend fun renameEntry(fs: Vfs, e: VEntry, newName: String): VEntry {
    val r = fs.rename(e.path, newName)
    GydFileApp.app.journal.add("Renamed ${e.name}", "to $newName", Op.Rename(fs.id, r.path, e.name, newName))
    return r
}

val Vfs.icon: String
    get() = when (kind) {
        FsKind.LOCAL -> if (id == "local") com.gydlab.gydfile.ui.icons.GI.folder else com.gydlab.gydfile.ui.icons.GI.sd
        FsKind.GOOGLE_DRIVE, FsKind.WEBDAV, FsKind.ONEDRIVE, FsKind.DROPBOX, FsKind.BOX, FsKind.PCLOUD, FsKind.S3, FsKind.MEGA -> com.gydlab.gydfile.ui.icons.GI.cloud
        else -> com.gydlab.gydfile.ui.icons.GI.server
    }

val Vfs.kindName: String
    get() = when (kind) {
        FsKind.LOCAL -> "Phone"
        FsKind.SMB -> "SMB share"
        FsKind.SFTP -> "SFTP server"
        FsKind.FTP -> "FTP server"
        FsKind.WEBDAV -> "WebDAV"
        FsKind.GOOGLE_DRIVE -> "Google Drive"
        FsKind.ONEDRIVE -> "OneDrive"
        FsKind.DROPBOX -> "Dropbox"
        FsKind.BOX -> "Box"
        FsKind.PCLOUD -> "pCloud"
        FsKind.S3 -> "S3 storage"
        FsKind.ROOT -> "Root"
        FsKind.MEGA -> "MEGA"
    }
