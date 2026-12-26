package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.archive.Archives
import com.gydlab.gydfile.core.journal.Op
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.types.Viewer
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.Vfs
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.EntryRow
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.TextDialog
import com.gydlab.gydfile.ui.icon
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.ui.openEntry
import com.gydlab.gydfile.ui.renameEntry
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import com.gydlab.gydfile.ui.trashEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The file browser's state, so any list can open a folder in it. */
val LocalFiles = androidx.compose.runtime.staticCompositionLocalOf<FilesState?> { null }

/** Opens [e] in another app, with Android's "Open with" chooser. */
fun openWithChooser(scope: kotlinx.coroutines.CoroutineScope, fs: Vfs, e: VEntry) {
    val app = GydFileApp.app
    scope.task("Couldn't open ${e.name}") {
        val f = app.materializer.local(fs, e)
        withContext(Dispatchers.Main) { app.openWith.openOutside(f) }
    }
}

/** The editors GydFile has for a file, if any. */
fun editorFor(fs: Vfs, e: VEntry): Screen? = when (FileTypes.extensionOf(e.name)) {
    "jpg", "jpeg", "png", "webp", "heic", "bmp" -> Screen.Editor(fs.id, e)
    "pdf" -> Screen.PdfEdit(fs.id, e)
    "docx", "xlsx", "pptx", "csv" -> Screen.OfficeEdit(fs.id, e)
    "mp4", "mov", "m4v", "3gp", "webm", "mkv" -> Screen.VideoEdit(fs.id, e)
    "rtf" -> null
    else -> if (FileTypes.of(e.name).viewer == Viewer.TEXT) Screen.TextEdit(fs.id, e) else null
}

/**
 * A list of files where a tap opens a file and a long press starts choosing. While choosing, the
 * bar on top has Select all, and the bar below has the actions: share, delete, copy and move to a
 * folder, open with, rename, details, compress and edit.
 */
@Composable
fun ChoosableList(
    nav: Nav,
    fs: Vfs,
    files: List<VEntry>,
    modifier: Modifier = Modifier,
    selected: SnapshotStateList<String> = remember { mutableStateListOf() },
    subtitle: (VEntry) -> String? = { null },
    empty: String = "Nothing here",
    header: LazyListScope.() -> Unit = {},
    onChanged: (gone: List<String>) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val browser = LocalFiles.current
    val gone = remember { mutableStateListOf<String>() }
    val list = files.filter { it.path !in gone }
    Column(modifier) {
        if (selected.isNotEmpty()) SelectTopBar(selected.size, list.size,
            onAll = { selected.clear(); selected.addAll(list.map { it.path }) },
            onNone = { selected.clear() })
        if (list.isEmpty()) { Empty(empty); return@Column }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp).clip(RoundedCornerShape(18.dp)).background(LocalGyd.current.line),
            verticalArrangement = Arrangement.spacedBy(1.dp)) {
            header()
            items(list, key = { it.path }) { e ->
                val sel = e.path in selected
                EntryRow(e, selected = sel, selecting = selected.isNotEmpty(), subtitle = subtitle(e),
                    onLongClick = { if (!sel) selected.add(e.path) },
                    onClick = {
                        when {
                            selected.isNotEmpty() -> if (sel) selected.remove(e.path) else selected.add(e.path)
                            e.isDir && browser != null -> { browser.active = 0; browser.panes[0].show(fs, e.path, e.name); nav.tab(Screen.Files) }
                            else -> openEntry(nav, scope, fs, e, list)
                        }
                    })
            }
        }
        val picked = list.filter { it.path in selected }
        if (picked.isNotEmpty()) FileActionsBar(nav, fs, picked, onClear = { selected.clear() }) { removed ->
            gone.addAll(removed); selected.removeAll(removed.toSet()); onChanged(removed)
        }
    }
}

@Composable
fun SelectTopBar(count: Int, total: Int, onAll: () -> Unit, onNone: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$count of $total selected", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
        if (count < total) TextButton(onClick = onAll) { Text("Select all") }
        TextButton(onClick = onNone) { Text(if (count < total) "Cancel" else "Select none") }
    }
}

/** The actions for chosen files, the same everywhere in the app. [onRemoved] gets the paths that left this list. */
@Composable
fun FileActionsBar(nav: Nav, fs: Vfs, items: List<VEntry>, onClear: () -> Unit, onRemoved: (List<String>) -> Unit) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    var more by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Boolean?>(null) }
    var rename by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var compress by remember { mutableStateOf(false) }
    val local = fs.kind == FsKind.LOCAL
    val one = items.singleOrNull()?.takeIf { !it.isDir }

    Surface(Modifier.fillMaxWidth().padding(10.dp), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            val fg = MaterialTheme.colorScheme.surface
            Text("${items.size} · ${Sizes.human(items.sumOf { it.size })}", color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                modifier = Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { target = false }) { GIcon(GI.copy, tint = fg) }
            IconButton(onClick = { target = true }) { GIcon(GI.move, tint = fg) }
            IconButton(onClick = {
                scope.task("Couldn't share") {
                    val files = items.filter { !it.isDir }.map { app.materializer.local(fs, it) }
                    withContext(Dispatchers.Main) { if (files.isNotEmpty()) app.openWith.share(files) }
                }
            }) { GIcon(GI.share, tint = fg) }
            IconButton(onClick = { confirmDelete = true }) { GIcon(GI.trash, tint = fg) }
            Box {
                IconButton(onClick = { more = true }) { GIcon(GI.more, tint = fg) }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    if (one != null) {
                        DropdownMenuItem(text = { Text("Open with…") }, onClick = { more = false; openWithChooser(scope, fs, one) })
                        if (isInstaller(one.name)) DropdownMenuItem(text = { Text("Install") }, onClick = { more = false; installApk(scope, fs, one) })
                        editorFor(fs, one)?.let { ed -> DropdownMenuItem(text = { Text("Edit") }, onClick = { more = false; onClear(); nav.go(ed) }) }
                    }
                    DropdownMenuItem(text = { Text("Copy to…") }, onClick = { more = false; target = false })
                    DropdownMenuItem(text = { Text("Move to…") }, onClick = { more = false; target = true })
                    if (items.size == 1) DropdownMenuItem(text = { Text("Rename") }, onClick = { more = false; rename = true })
                    if (local) DropdownMenuItem(text = { Text("Compress") }, onClick = { more = false; compress = true })
                    if (items.size == 1) DropdownMenuItem(text = { Text("Details") }, onClick = { more = false; info = true })
                }
            }
        }
    }

    if (confirmDelete) ConfirmDialog(
        "Move ${items.size} item(s) to the recycle bin?",
        "They stay in the recycle bin for ${app.bin.keepDays} days, and you can undo this from Activity.",
        "Move to bin", { confirmDelete = false },
    ) {
        confirmDelete = false
        scope.task("Couldn't delete") {
            trashEntries(fs, items)
            withContext(Dispatchers.Main) { onRemoved(items.map { it.path }); toast("Moved ${items.size} item(s) to the recycle bin") }
        }
    }
    target?.let { move ->
        FolderPickerDialog(if (move) "Move ${items.size} item(s) to" else "Copy ${items.size} item(s) to", onDismiss = { target = null }) { toFs, toPath, toName ->
            target = null
            startCopy(fs, items, toFs, toPath, move, File(items[0].path).parent ?: fs.root, toName) {}
            if (move) onRemoved(items.map { it.path }) else onClear()
        }
    }
    if (rename && items.size == 1) TextDialog("Rename", items[0].name, onDismiss = { rename = false }) { n ->
        rename = false
        scope.task("Couldn't rename") { renameEntry(fs, items[0], n); withContext(Dispatchers.Main) { onRemoved(listOf(items[0].path)) } }
    }
    if (compress) TextDialog("Compress ${items.size} item(s)", "Archive", label = "Name of the .zip", confirm = "Compress", onDismiss = { compress = false }) { name ->
        compress = false
        scope.task("Couldn't compress") {
            val dir = File(items[0].path).parentFile ?: throw IllegalStateException("No folder")
            val target = File(dir, name.trim().removeSuffix(".zip").ifBlank { "Archive" } + ".zip")
            Archives.zip(items.map { File(it.path) }, target, null)
            app.journal.add("Made ${target.name}", "${items.size} item(s) · ${Sizes.human(target.length())}", Op.Created(fs.id, listOf(target.path)))
            announce(target)
            withContext(Dispatchers.Main) { onClear(); toast("Made ${target.name}") }
        }
    }
    if (info && items.size == 1) InfoDialog(fs, items[0]) { info = false }
}

fun isInstaller(name: String) = FileTypes.extensionOf(name) == "apk"

/** Hands an APK to Android's installer. Android asks once to let GydFile install apps. */
fun installApk(scope: kotlinx.coroutines.CoroutineScope, fs: Vfs, e: VEntry) {
    val app = GydFileApp.app
    scope.task("Couldn't open the installer") {
        val f = app.materializer.local(fs, e)
        withContext(Dispatchers.Main) { app.openWith.install(f) }
    }
}

/** Pick any place (phone, SD card, USB drive, cloud or server) and then a folder in it. */
@Composable
fun FolderPickerDialog(title: String, onDismiss: () -> Unit, onPick: (Vfs, String, String) -> Unit) {
    val app = GydFileApp.app
    val places = remember { app.locations.all() }
    var fs by remember { mutableStateOf<Vfs?>(null) }
    val trail = remember { mutableStateListOf<Pair<String, String>>() }
    var dirs by remember { mutableStateOf<List<VEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val here = trail.lastOrNull()
    LaunchedEffect(fs, here, tick) {
        val f = fs ?: return@LaunchedEffect
        val p = here?.first ?: return@LaunchedEffect
        dirs = null; error = null
        runCatching { withContext(Dispatchers.IO) { f.list(p).filter { it.isDir && !it.hidden }.sortedBy { it.name.lowercase() } } }
            .onSuccess { dirs = it }.onFailure { error = it.message ?: "Couldn't open this folder" }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(Modifier.heightIn(max = 460.dp)) {
            val f = fs
            if (f == null) {
                LazyColumn {
                    items(places, key = { it.id }) { p ->
                        Row(Modifier.fillMaxWidth().clickable { fs = p; trail.clear(); trail.add(p.root to p.title) }.padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            GIcon(p.icon); Spacer(Modifier.width(12.dp)); Text(p.title)
                        }
                    }
                }
            } else {
                Text(trail.joinToString(" › ") { it.second }, fontSize = 13.sp, color = LocalGyd.current.muted, maxLines = 2)
                Row {
                    TextButton(onClick = { if (trail.size > 1) trail.removeAt(trail.lastIndex) else { fs = null; trail.clear() } }) { Text("Back") }
                    TextButton(onClick = { newFolder = true }) { Text("New folder") }
                }
                // Held here: the list is drawn a moment later, when opening the next folder has already emptied it.
                val found = dirs
                when {
                    error != null -> Text(error.orEmpty(), color = LocalGyd.current.warn, fontSize = 13.sp)
                    found == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    found.isEmpty() -> Text("No folders here. You can choose this one.", color = LocalGyd.current.muted, fontSize = 13.sp)
                    else -> LazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
                        items(found, key = { it.path }) { d ->
                            Row(Modifier.fillMaxWidth().clickable { trail.add(d.path to d.name) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                GIcon(GI.folder, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp)); Text(d.name, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        val f = fs
        TextButton(enabled = f != null && here != null, onClick = { if (f != null && here != null) onPick(f, here.first, here.second) }) { Text("Choose this folder") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
    if (newFolder) TextDialog("New folder", onDismiss = { newFolder = false }) { name ->
        newFolder = false
        val f = fs ?: return@TextDialog
        val p = here?.first ?: return@TextDialog
        scope.task("Couldn't make the folder") { val d = f.mkdir(p, name); withContext(Dispatchers.Main) { trail.add(d.path to d.name); tick++ } }
    }
}

/** True when GydFile shows this file itself (not another app). */
fun opensInGyd(name: String): Boolean = FileTypes.of(name).viewer.let { it != Viewer.NONE && it != Viewer.HEX }
