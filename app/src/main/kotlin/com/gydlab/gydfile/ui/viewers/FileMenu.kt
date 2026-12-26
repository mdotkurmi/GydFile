package com.gydlab.gydfile.ui.viewers

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.Vfs
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.TextDialog
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.ui.renameEntry
import com.gydlab.gydfile.ui.screens.FolderPickerDialog
import com.gydlab.gydfile.ui.screens.InfoDialog
import com.gydlab.gydfile.ui.screens.openWithChooser
import com.gydlab.gydfile.ui.screens.startCopy
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.toast
import com.gydlab.gydfile.ui.trashEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

fun Context.screen(): Activity? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()

/** Goes back, or closes the screen when the file was opened from another app and there's nothing behind it. */
fun leave(nav: Nav, ctx: Context) { if (!nav.back()) ctx.screen()?.finish() }

/**
 * Share and the ⋮ menu, the same for every open file: open with, copy, move, rename, details and
 * the recycle bin. [extra] adds what only this kind of file can do. A file another app handed over
 * is only GydFile's own copy, so it can be saved somewhere but not moved, renamed or deleted.
 */
@Composable
fun FileMenu(nav: Nav, fs: Vfs, e: VEntry, onRenamed: (VEntry) -> Unit, extra: @Composable ColumnScope.(close: () -> Unit) -> Unit = {}) {
    val app = GydFileApp.app
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val handedOver = fs.id == "opened"
    var menu by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Boolean?>(null) }

    IconButton(onClick = {
        scope.task("Couldn't share") { val f = app.materializer.local(fs, e); withContext(Dispatchers.Main) { app.openWith.share(listOf(f)) } }
    }, modifier = Modifier.semantics { contentDescription = "Share" }) { GIcon(GI.share) }
    Box {
        IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "More actions" }) { GIcon(GI.more) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            extra { menu = false }
            DropdownMenuItem(text = { Text("Open with…") }, onClick = { menu = false; openWithChooser(scope, fs, e) })
            DropdownMenuItem(text = { Text(if (handedOver) "Save to…" else "Copy to…") }, onClick = { menu = false; target = false })
            if (!handedOver) {
                DropdownMenuItem(text = { Text("Move to…") }, onClick = { menu = false; target = true })
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; rename = true })
            }
            DropdownMenuItem(text = { Text("Details") }, onClick = { menu = false; info = true })
            if (!handedOver) DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; delete = true })
        }
    }

    if (info) InfoDialog(fs, e) { info = false }
    if (rename) TextDialog("Rename", e.name, onDismiss = { rename = false }) { n ->
        rename = false
        if (n != e.name) scope.task("Couldn't rename") { val r = renameEntry(fs, e, n); withContext(Dispatchers.Main) { onRenamed(r) } }
    }
    if (delete) ConfirmDialog(
        "Move ${e.name} to the recycle bin?",
        "It stays in the recycle bin for ${app.bin.keepDays} days, and you can undo this from Activity.",
        "Move to bin", { delete = false },
    ) {
        delete = false
        scope.task("Couldn't delete") {
            trashEntries(fs, listOf(e))
            withContext(Dispatchers.Main) { toast("Moved ${e.name} to the recycle bin"); leave(nav, ctx) }
        }
    }
    target?.let { move ->
        FolderPickerDialog(if (move) "Move ${e.name} to" else "Copy ${e.name} to", onDismiss = { target = null }) { toFs, toPath, toName ->
            target = null
            startCopy(fs, listOf(e), toFs, toPath, move, File(e.path).parent ?: fs.root, toName) {}
            if (move) leave(nav, ctx)
        }
    }
}
