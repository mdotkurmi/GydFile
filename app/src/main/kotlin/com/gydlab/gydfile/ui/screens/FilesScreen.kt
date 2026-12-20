@file:OptIn(ExperimentalMaterial3Api::class)

package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.archive.Archives
import com.gydlab.gydfile.core.journal.Op
import com.gydlab.gydfile.core.transfer.TransferRequest
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.util.Hash
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.Vfs
import com.gydlab.gydfile.data.SortBy
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Block
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.EntryRow
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.TextDialog
import com.gydlab.gydfile.ui.date
import com.gydlab.gydfile.ui.dateTime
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

/** One side of the browser: a location, the folders opened in it, and what is selected. */
class PaneState(initial: Vfs) {
    var fs by mutableStateOf(initial)
    /** Folders opened, top first: (path, name). */
    val trail = mutableStateListOf(initial.root to initial.title)
    var entries by mutableStateOf<List<VEntry>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    val selected = mutableStateListOf<String>()
    var refresh by mutableIntStateOf(0)

    val path: String get() = trail.last().first

    fun show(f: Vfs, path: String? = null, title: String? = null) {
        fs = f
        trail.clear(); trail.add(f.root to f.title)
        if (path != null && path != f.root) {
            if (f.kind == FsKind.LOCAL && path.startsWith(f.root)) {
                var p = f.root
                path.removePrefix(f.root).trim('/').split('/').filter { it.isNotEmpty() }.forEach { seg -> p = "$p/$seg"; trail.add(p to seg) }
            } else trail.add(path to (title ?: path.substringAfterLast('/')))
        }
        selected.clear()
    }

    fun open(dir: VEntry) { trail.add(dir.path to dir.name); selected.clear() }
    fun up(): Boolean = if (trail.size > 1) { trail.removeAt(trail.lastIndex); selected.clear(); true } else false

    suspend fun load(showHidden: Boolean, sort: SortBy) {
        loading = true; error = null
        try {
            val list = withContext(Dispatchers.IO) { fs.list(path) }
                .filter { showHidden || !it.hidden }
            entries = list.sortedWith(compareBy<VEntry> { !it.isDir }.then(
                when (sort) {
                    SortBy.NAME -> compareBy { it.name.lowercase() }
                    SortBy.DATE -> compareByDescending { it.modified }
                    SortBy.SIZE -> compareByDescending { it.size }
                    SortBy.TYPE -> compareBy<VEntry> { FileTypes.extensionOf(it.name) }.thenBy { it.name.lowercase() }
                }
            ))
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
            entries = emptyList()
        } finally { loading = false }
    }
}

data class Clip(val fs: Vfs, val items: List<VEntry>, val sourceDir: String, val cut: Boolean)

class FilesState(app: GydFileApp) {
    val panes = listOf(PaneState(app.locations.internal), PaneState(app.locations.internal))
    var active by mutableIntStateOf(0)
    var dual by mutableStateOf(false)
    var clip by mutableStateOf<Clip?>(null)

    val pane: PaneState get() = panes[active]
    val other: PaneState get() = panes[1 - active]

    fun canGoUp() = pane.trail.size > 1 || pane.selected.isNotEmpty()
    fun goUp(): Boolean {
        if (pane.selected.isNotEmpty()) { pane.selected.clear(); return true }
        return pane.up()
    }
    fun refreshAll() { panes.forEach { it.refresh++ } }
}

@Composable
fun FilesScreen(nav: Nav, st: FilesState) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val showHidden by app.settings.showHidden.collectAsState()
    val sortBy by app.settings.sortBy.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var places by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var newDoc by remember { mutableStateOf<String?>(null) }

    st.panes.forEach { p ->
        LaunchedEffect(p.fs.id, p.path, p.refresh, showHidden, sortBy) { p.load(showHidden, sortBy) }
    }

    Column(Modifier.fillMaxSize()) {
        Bar(st.pane.fs.title, onBack = if (st.pane.trail.size > 1) ({ st.pane.up() }) else null) {
            IconButton(onClick = { nav.go(Screen.Search) }) { GIcon(GI.search) }
            IconButton(onClick = { st.dual = !st.dual; if (!st.dual) st.active = 0 }) { GIcon(GI.split, tint = if (st.dual) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
            Box {
                IconButton(onClick = { menu = true }) { GIcon(GI.more) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Change location") }, onClick = { menu = false; places = true })
                    DropdownMenuItem(text = { Text("New folder") }, onClick = { menu = false; newFolder = true })
                    if (st.pane.fs.kind == com.gydlab.gydfile.core.vfs.FsKind.LOCAL) {
                        DropdownMenuItem(text = { Text("New Word document") }, onClick = { menu = false; newDoc = "docx" })
                        DropdownMenuItem(text = { Text("New Excel sheet") }, onClick = { menu = false; newDoc = "xlsx" })
                    }
                    SortBy.entries.forEach { s ->
                        DropdownMenuItem(text = { Text("Sort by ${s.name.lowercase()}" + if (s == sortBy) "  ✓" else "") }, onClick = { menu = false; app.settings.setSortBy(s) })
                    }
                    DropdownMenuItem(text = { Text(if (showHidden) "Hide hidden files" else "Show hidden files") }, onClick = { menu = false; app.settings.setShowHidden(!showHidden) })
                }
            }
        }

        val clip = st.clip
        if (clip != null) {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), shape = RoundedCornerShape(14.dp), color = LocalGyd.current.priSoft) {
                Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${if (clip.cut) "Moving" else "Copying"} ${clip.items.size} item(s) from ${clip.fs.title}", Modifier.weight(1f), fontSize = 13.sp)
                    TextButton(onClick = { st.clip = null }) { Text("Cancel") }
                    TextButton(onClick = {
                        val target = st.pane
                        startCopy(clip.fs, clip.items, target.fs, target.path, clip.cut, clip.sourceDir, target.trail.last().second) { st.refreshAll() }
                        st.clip = null
                    }) { Text("Paste here", fontWeight = FontWeight.Bold) }
                }
            }
        }

        if (st.pane.selected.isNotEmpty()) SelectTopBar(st.pane.selected.size, st.pane.entries.size,
            onAll = { st.pane.selected.clear(); st.pane.selected.addAll(st.pane.entries.map { it.path }) },
            onNone = { st.pane.selected.clear() })
        if (st.dual) {
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                st.panes.forEachIndexed { i, p ->
                    Pane(nav, st, p, i == st.active, Modifier.weight(1f).padding(vertical = 4.dp)) { st.active = i }
                }
            }
        } else {
            Pane(nav, st, st.pane, true, Modifier.weight(1f).padding(horizontal = 12.dp)) {}
        }

        if (st.pane.selected.isNotEmpty()) SelectionBar(nav, st)
    }

    if (places) PlacePicker(onDismiss = { places = false }, onAdd = { places = false; nav.go(Screen.Connections) }) { fs -> places = false; st.pane.show(fs) }
    newDoc?.let { ext ->
        TextDialog(if (ext == "docx") "New Word document" else "New Excel sheet", label = "Name", onDismiss = { newDoc = null }) { name ->
            newDoc = null
            val p = st.pane
            scope.task("Couldn't make the file") {
                val clean = name.trim().removeSuffix(".$ext").ifBlank { "New" }
                var f = java.io.File(p.path, "$clean.$ext"); var n = 2
                while (f.exists()) f = java.io.File(p.path, com.gydlab.gydfile.core.vfs.VPaths.numbered("$clean.$ext", n++))
                if (ext == "docx") com.gydlab.gydfile.core.office.DocxEditor.create(f, listOf("")) else com.gydlab.gydfile.core.office.XlsxEditor.create(f, listOf(listOf("")))
                announce(f)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    p.refresh++
                    nav.go(Screen.OfficeEdit(p.fs.id, com.gydlab.gydfile.core.vfs.VEntry(f.name, f.path, false, f.length(), f.lastModified())))
                }
            }
        }
    }
    if (newFolder) TextDialog("New folder", onDismiss = { newFolder = false }) { name ->
        newFolder = false
        val p = st.pane
        scope.task("Couldn't make the folder") {
            val d = p.fs.mkdir(p.path, name)
            app.journal.add("Made folder $name", p.fs.title, Op.Mkdir(p.fs.id, d.path))
            p.refresh++
        }
    }
}

@Composable
private fun Pane(nav: Nav, st: FilesState, p: PaneState, active: Boolean, modifier: Modifier, onFocus: () -> Unit) {
    val scope = rememberCoroutineScope()
    var choosePlace by remember { mutableStateOf(false) }
    val border = if (active && st.dual) MaterialTheme.colorScheme.primary else Color.Transparent
    Column(modifier.clip(RoundedCornerShape(18.dp)).border(2.dp, border, RoundedCornerShape(18.dp)).clickable(onClick = onFocus)) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Tap the place to switch this side to the phone, an SD card or USB drive, or any cloud or server.
            Row(Modifier.clip(RoundedCornerShape(10.dp)).background(LocalGyd.current.priSoft).clickable { onFocus(); choosePlace = true }.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GIcon(p.fs.icon, size = 16.dp)
                Spacer(Modifier.width(4.dp))
                Text("▾", fontSize = 12.sp)
            }
            Spacer(Modifier.width(6.dp))
            p.trail.forEachIndexed { i, (_, name) ->
                if (i > 0) Text(" › ", color = LocalGyd.current.muted, fontSize = 13.sp)
                Text(
                    name, fontSize = 13.sp, fontWeight = if (i == p.trail.lastIndex) FontWeight.Bold else FontWeight.Normal, maxLines = 1,
                    modifier = Modifier.clickable { onFocus(); while (p.trail.size > i + 1) p.trail.removeAt(p.trail.lastIndex); p.selected.clear() },
                )
            }
            if (p.selected.isNotEmpty()) Text("   ${p.selected.size} selected", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
        }
        if (p.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        val err = p.error
        when {
            err != null -> Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(20.dp)) {
                Text("Couldn't open this folder", fontWeight = FontWeight.Bold)
                Text(err, color = LocalGyd.current.muted, fontSize = 13.sp)
                TextButton(onClick = { p.refresh++ }) { Text("Try again") }
            }
            !p.loading && p.entries.isEmpty() -> Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) { Empty("This folder is empty") }
            else -> LazyColumn(Modifier.fillMaxSize().background(LocalGyd.current.line), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                items(p.entries, key = { it.path }) { e ->
                    val sel = e.path in p.selected
                    EntryRow(
                        e, selected = sel, selecting = p.selected.isNotEmpty(),
                        onClick = {
                            onFocus()
                            when {
                                p.selected.isNotEmpty() -> if (sel) p.selected.remove(e.path) else p.selected.add(e.path)
                                e.isDir -> p.open(e)
                                else -> openEntry(nav, scope, p.fs, e, p.entries)
                            }
                        },
                        onLongClick = { onFocus(); if (!sel) p.selected.add(e.path) },
                    )
                }
            }
        }
    }
    if (choosePlace) PlacePicker(onDismiss = { choosePlace = false }, onAdd = { choosePlace = false; nav.go(Screen.Connections) }) { fs -> choosePlace = false; p.show(fs) }
}

@Composable
private fun SelectionBar(nav: Nav, st: FilesState) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val p = st.pane
    val items = p.entries.filter { it.path in p.selected }
    var confirmDelete by remember { mutableStateOf(false) }
    var linkFor by remember { mutableStateOf<VEntry?>(null) }
    var rename by remember { mutableStateOf(false) }
    var compress by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var pickTarget by remember { mutableStateOf<Boolean?>(null) }
    val local = p.fs.kind == FsKind.LOCAL

    Surface(Modifier.fillMaxWidth().padding(10.dp), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            val fg = MaterialTheme.colorScheme.surface
            Text("${items.size} · ${Sizes.human(items.sumOf { it.size })}", color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                modifier = Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            @Composable fun B(d: String, label: String, onClick: () -> Unit) = IconButton(onClick = onClick) { GIcon(d, tint = fg) }
            if (st.dual) {
                B(GI.copy, "Copy to other side") { startTo(st, items, move = false) }
                B(GI.move, "Move to other side") { startTo(st, items, move = true) }
            } else {
                B(GI.copy, "Copy") { st.clip = Clip(p.fs, items, p.path, false); p.selected.clear(); toast("Open the folder to copy to, then tap Paste here") }
                B(GI.move, "Move") { st.clip = Clip(p.fs, items, p.path, true); p.selected.clear(); toast("Open the folder to move to, then tap Paste here") }
            }
            B(GI.share, "Share") {
                scope.task("Couldn't share") {
                    val files = items.filter { !it.isDir }.map { app.materializer.local(p.fs, it) }
                    withContext(Dispatchers.Main) { if (files.isNotEmpty()) app.openWith.share(files) }
                }
            }
            B(GI.trash, "Delete") { confirmDelete = true }
            Box {
                B(GI.more, "More") { more = true }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    val one = items.singleOrNull()?.takeIf { !it.isDir }
                    if (one != null) {
                        DropdownMenuItem(text = { Text("Open with…") }, onClick = { more = false; openWithChooser(scope, p.fs, one) })
                        if (isInstaller(one.name)) DropdownMenuItem(text = { Text("Install") }, onClick = { more = false; installApk(scope, p.fs, one) })
                        editorFor(p.fs, one)?.let { ed -> DropdownMenuItem(text = { Text("Edit") }, onClick = { more = false; p.selected.clear(); nav.go(ed) }) }
                    }
                    DropdownMenuItem(text = { Text("Copy to…") }, onClick = { more = false; pickTarget = false })
                    DropdownMenuItem(text = { Text("Move to…") }, onClick = { more = false; pickTarget = true })
                    if (items.size == 1) DropdownMenuItem(text = { Text("Rename") }, onClick = { more = false; rename = true })
                    if (local) DropdownMenuItem(text = { Text("Compress") }, onClick = { more = false; compress = true })
                    if (items.size == 1) DropdownMenuItem(text = { Text("Details") }, onClick = { more = false; info = true })
                    if (items.size == 1 && !items[0].isDir && p.fs is com.gydlab.gydfile.core.vfs.Linkable)
                        DropdownMenuItem(text = { Text("Make a link") }, onClick = { more = false; linkFor = items[0] })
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
        scope.task("Couldn't delete") { trashEntries(p.fs, items); p.selected.clear(); p.refresh++ }
    }
    if (rename && items.size == 1) TextDialog("Rename", items[0].name, onDismiss = { rename = false }) { n ->
        rename = false
        scope.task("Couldn't rename") { renameEntry(p.fs, items[0], n); p.selected.clear(); p.refresh++ }
    }
    if (compress) CompressDialog(items.size, onDismiss = { compress = false }) { name, password, tarGz ->
        compress = false
        scope.task("Couldn't compress") {
            val files = items.map { File(it.path) }
            val target = File(p.path, name + if (tarGz) ".tar.gz" else ".zip")
            if (tarGz) Archives.tarGz(files, target) else Archives.zip(files, target, password.ifEmpty { null })
            app.journal.add("Made ${target.name}", "${items.size} item(s) · ${Sizes.human(target.length())}", Op.Created(p.fs.id, listOf(target.path)))
            p.selected.clear(); p.refresh++
        }
    }
    if (info && items.size == 1) InfoDialog(p.fs, items[0]) { info = false }
    pickTarget?.let { move ->
        FolderPickerDialog(if (move) "Move ${items.size} item(s) to" else "Copy ${items.size} item(s) to", onDismiss = { pickTarget = null }) { toFs, toPath, toName ->
            pickTarget = null
            startCopy(p.fs, items, toFs, toPath, move, p.path, toName) { st.refreshAll() }
            p.selected.clear()
        }
    }
    linkFor?.let { e -> ShareLinkDialog(p.fs, e) { linkFor = null } }
}

private fun startTo(st: FilesState, items: List<VEntry>, move: Boolean) {
    val app = GydFileApp.app
    val from = st.pane
    val to = st.other
    startCopy(from.fs, items, to.fs, to.path, move, from.path, to.trail.last().second) { st.refreshAll() }
    from.selected.clear()
}

/** Copies or moves; inside one SSH server the server does it, so nothing passes through the phone. */
fun startCopy(fromFs: Vfs, items: List<VEntry>, toFs: Vfs, toPath: String, move: Boolean, sourceDir: String, toName: String, onDone: () -> Unit) {
    val app = GydFileApp.app
    val what = (if (move) "Move " else "Copy ") + "${items.size} item(s) to $toName"
    if (fromFs is com.gydlab.gydfile.core.vfs.SftpFs && fromFs.id == toFs.id) {
        app.scope.task("The server couldn't copy them") {
            com.gydlab.gydfile.core.share.ServerRelay(fromFs).copyInside(items.map { it.path }, toPath, move)
            app.journal.add(what, "Done on ${fromFs.title} itself", com.gydlab.gydfile.core.journal.Op.Note("server-copy"))
            withContext(Dispatchers.Main) { toast("${fromFs.title} did it on the server: $what"); onDone() }
        }
        toast("Asked ${fromFs.title} to do it on the server")
        return
    }
    app.transfers.start(
        TransferRequest(fromFs, items, toFs, toPath, move = move, verify = app.settings.verifyCopies, conflict = app.settings.conflict),
        what, sourceDir,
    ) { onDone() }
    toast("Started. Progress is in Activity.")
}

@Composable
fun PlacePicker(onDismiss: () -> Unit, onAdd: () -> Unit, onPick: (Vfs) -> Unit) {
    val app = GydFileApp.app
    val all = remember { app.locations.all() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a location") },
        text = {
            Column {
                all.forEach { fs ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(fs) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        GIcon(fs.icon); Spacer(Modifier.width(12.dp)); Text(fs.title)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onAdd) { Text("Add a cloud or server") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CompressDialog(count: Int, onDismiss: () -> Unit, onOk: (String, String, Boolean) -> Unit) {
    var name by remember { mutableStateOf("Archive") }
    var password by remember { mutableStateOf("") }
    var tarGz by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compress $count item(s)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                if (!tarGz) OutlinedTextField(password, { password = it }, label = { Text("Password (optional, AES-256)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(tarGz, { tarGz = it }); Text("Make a .tar.gz instead of a .zip") }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onOk(name.trim(), password, tarGz) }) { Text("Compress") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun InfoDialog(fs: Vfs, e: VEntry, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var sha by remember { mutableStateOf<String?>(null) }
    val t = FileTypes.of(e.name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(e.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                @Composable fun L(k: String, v: String) = Row { Text(k, Modifier.width(96.dp), color = LocalGyd.current.muted, fontSize = 13.sp); Text(v, fontSize = 13.sp) }
                L("Kind", if (e.isDir) "Folder" else t.belongsTo)
                if (!e.isDir) L("Size", "${Sizes.human(e.size)} (${"%,d".format(e.size)} bytes)")
                L("Changed", if (e.modified > 0) dateTime(e.modified) else "Unknown")
                L("Where", fs.title + " · " + e.path)
                if (!e.isDir) L("SHA-256", sha ?: "Tap Work out to see it")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            if (!e.isDir && sha == null) TextButton(onClick = {
                sha = "Working…"
                scope.task("Couldn't read the file") { sha = Hash.sha256(fs.openRead(e.path)) }
            }) { Text("Work out") }
        },
    )
}
