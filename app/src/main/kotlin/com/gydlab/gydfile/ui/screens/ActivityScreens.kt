package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.archive.ArchiveEntry
import com.gydlab.gydfile.core.archive.Archives
import com.gydlab.gydfile.core.archive.WrongPassword
import com.gydlab.gydfile.core.journal.JournalEntry
import com.gydlab.gydfile.core.journal.Op
import com.gydlab.gydfile.core.journal.TrashItem
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.data.JobState
import com.gydlab.gydfile.data.JobStatus
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.EntryRow
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.date
import com.gydlab.gydfile.ui.dateTime
import com.gydlab.gydfile.ui.icons.FileIcon
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ActivityScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val jobs by app.transfers.jobs.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<JournalEntry>>(emptyList()) }
    LaunchedEffect(tick, jobs.count { it.status == JobStatus.DONE || it.status == JobStatus.FAILED }) {
        entries = withContext(Dispatchers.IO) { app.journal.entries() }
    }
    Column(Modifier.fillMaxSize()) {
        Bar("Activity") {
            TextButton(onClick = { nav.go(Screen.Bin) }) { Text("Recycle bin") }
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (jobs.isNotEmpty()) {
                item { Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Copies and moves", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { app.transfers.clearFinished() }) { Text("Clear finished") }
                } }
                items(jobs, key = { it.id }) { j -> JobCard(j) }
            }
            item { Section("Timeline") }
            if (entries.isEmpty()) item { Empty("Nothing done yet. Copies, moves, renames and deletes show here, and most can be undone for 30 days.") }
            items(entries, key = { it.id }) { e ->
                Card {
                    Column {
                        Text(e.title, fontWeight = FontWeight.SemiBold)
                        Text(listOf(dateTime(e.time), e.detail).filter { it.isNotEmpty() }.joinToString(" · "), color = LocalGyd.current.muted, fontSize = 12.5.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        e.note?.let { Text(it, color = LocalGyd.current.warn, fontSize = 12.sp) }
                        if (e.undone) Text("Undone", color = LocalGyd.current.ok, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, modifier = Modifier.padding(top = 6.dp))
                        else if (e.op !is Op.Note) OutlinedButton(onClick = {
                            scope.task("Couldn't undo") {
                                app.undoer.undo(app.journal, e)
                                withContext(Dispatchers.Main) { toast("Undone"); tick++ }
                            }
                        }, modifier = Modifier.padding(top = 6.dp)) { GIcon(GI.undo, size = 18.dp); Spacer(Modifier.width(6.dp)); Text("Undo") }
                    }
                }
            }
            item { Spacer(Modifier.height(20.dp)) }
        }
    }
}

@Composable
private fun JobCard(j: JobState) {
    val app = GydFileApp.app
    Card {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(j.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 2)
                when (j.status) {
                    JobStatus.RUNNING -> IconButton(onClick = { app.transfers.pause(j.id) }) { GIcon(GI.pause) }
                    JobStatus.PAUSED -> IconButton(onClick = { app.transfers.resume(j.id) }) { GIcon(GI.play) }
                    else -> {}
                }
                if (j.status == JobStatus.RUNNING || j.status == JobStatus.PAUSED) IconButton(onClick = { app.transfers.cancel(j.id) }) { GIcon(GI.close) }
            }
            val p = j.progress
            if (j.status == JobStatus.RUNNING || j.status == JobStatus.PAUSED) {
                LinearProgressIndicator(progress = { if (p != null && p.bytesTotal > 0) p.bytesDone.toFloat() / p.bytesTotal else 0f }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                Text(if (p == null) "Getting ready…" else "${Sizes.human(p.bytesDone)} of ${Sizes.human(p.bytesTotal)} · ${Sizes.human(p.bytesPerSecond)}/s · ${p.current}" +
                    if (j.status == JobStatus.PAUSED) " · paused" else "", color = LocalGyd.current.muted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(
                    when (j.status) { JobStatus.DONE -> "Done"; JobStatus.FAILED -> "Not finished"; else -> "Stopped" } + if (j.message.isNotEmpty()) " · ${j.message}" else "",
                    color = if (j.status == JobStatus.DONE) LocalGyd.current.ok else LocalGyd.current.warn, fontSize = 12.5.sp,
                )
            }
        }
    }
}

@Composable
fun BinScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(app.bin.items()) }
    var confirmEmpty by remember { mutableStateOf(false) }
    fun reload() { items = app.bin.items() }
    Column(Modifier.fillMaxSize()) {
        Bar("Recycle bin", onBack = { nav.back() }) { if (items.isNotEmpty()) TextButton(onClick = { confirmEmpty = true }) { Text("Empty") } }
        Text("Deleted files stay here for ${app.bin.keepDays} days. ${Sizes.human(items.sumOf { it.size })} in the bin.", color = LocalGyd.current.muted, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp))
        if (items.isEmpty()) { Empty("The recycle bin is empty"); return@Column }
        LazyColumn(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items.sortedByDescending { it.deletedAt }, key = { it.id }) { t -> BinRow(t, onRestore = {
                scope.task("Couldn't restore") { app.bin.restore(t); withContext(Dispatchers.Main) { reload(); toast("Restored ${t.originalName}") } }
            }, onDelete = {
                scope.task("Couldn't delete") { app.bin.purge(t); withContext(Dispatchers.Main) { reload() } }
            }) }
        }
    }
    if (confirmEmpty) ConfirmDialog("Empty the recycle bin?", "${items.size} item(s), ${Sizes.human(items.sumOf { it.size })}, will be deleted for good.", "Empty", { confirmEmpty = false }) {
        confirmEmpty = false
        val all = items
        scope.task("Couldn't empty the bin") { all.forEach { app.bin.purge(it) }; withContext(Dispatchers.Main) { reload() } }
    }
}

@Composable
private fun BinRow(t: TrashItem, onRestore: () -> Unit, onDelete: () -> Unit) {
    val app = GydFileApp.app
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (t.isDir) GIcon(GI.folder, size = 30.dp) else FileIcon(t.originalName, size = 32.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.originalName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${Sizes.human(t.size)} · deleted ${date(t.deletedAt)} · ${app.locations.get(t.fsId)?.title ?: "not connected"}", color = LocalGyd.current.muted, fontSize = 12.sp, maxLines = 1)
            }
            TextButton(onClick = onRestore) { Text("Restore") }
            IconButton(onClick = onDelete) { GIcon(GI.trash) }
        }
    }
}

@Composable
fun ArchiveScreen(nav: Nav, s: Screen.Archive) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<File?>(null) }
    var entries by remember { mutableStateOf<List<ArchiveEntry>?>(null) }
    var password by remember { mutableStateOf<String?>(null) }
    var askPassword by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picked = remember { mutableStateListOf<String>() }
    val find = remember(s) { com.gydlab.gydfile.ui.viewers.FindState() }

    LaunchedEffect(s, password) {
        try {
            val fs = app.locations.get(s.fsId) ?: throw IllegalStateException("Location isn't connected")
            val f = withContext(Dispatchers.IO) { app.materializer.local(fs, s.entry) }
            file = f
            entries = withContext(Dispatchers.IO) { Archives.list(f, password) }
            if (entries!!.any { it.encrypted } && password == null) askPassword = true
        } catch (e: WrongPassword) { askPassword = true } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
    }

    fun extract(only: Set<String>?) {
        val f = file ?: return
        val fs = app.locations.get(s.fsId)
        // Phone files are extracted next to the archive; others into Download/GydFile.
        val base = if (fs?.kind == FsKind.LOCAL) f.parentFile!! else File(app.locations.internal.root, "Download/GydFile")
        val dest = File(base, f.name.substringBefore('.'))
        scope.task("Couldn't extract") {
            try {
                val made = Archives.extract(f, dest, only, password)
                app.journal.add("Extracted ${f.name}", "${made.size} item(s) into ${dest.name}", Op.Created(app.locations.internal.id, listOf(dest.path)))
                withContext(Dispatchers.Main) { toast("Extracted into ${dest.path.removePrefix(app.locations.internal.root)}") }
            } catch (e: WrongPassword) { withContext(Dispatchers.Main) { askPassword = true } }
        }
    }

    Column(Modifier.fillMaxSize()) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Bar(s.entry.name, onBack = { com.gydlab.gydfile.ui.viewers.leave(nav, ctx) }) {
            app.locations.get(s.fsId)?.let { fs ->
                androidx.compose.material3.IconButton(onClick = { if (find.open) find.close() else find.open = true }, modifier = Modifier.semantics { contentDescription = "Find in this file" }) { com.gydlab.gydfile.ui.icons.GIcon(com.gydlab.gydfile.ui.icons.GI.search) }
                com.gydlab.gydfile.ui.viewers.FileMenu(nav, fs, s.entry, { r -> nav.replace(s.copy(entry = r)) })
            }
        }
        if (find.open) com.gydlab.gydfile.ui.viewers.FindBar(find)
        val list = entries
        // Finding in an archive shows only the files whose names match.
        val shown = remember(list, find.active) { list?.filter { find.active.isEmpty() || it.name.contains(find.active, ignoreCase = true) }.orEmpty() }
        LaunchedEffect(shown, find.active) { find.count = if (find.active.isEmpty()) 0 else shown.size; find.index = if (find.count > 0) 0 else -1 }
        when {
            error != null -> Empty("Couldn't open this archive: $error")
            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> {
                Card(Modifier.padding(horizontal = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FileIcon(s.entry.name, size = 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("${list.count { !it.isDir }} files · ${Sizes.human(s.entry.size)}", fontWeight = FontWeight.SemiBold)
                            val total = list.sumOf { it.size.coerceAtLeast(0) }
                            if (total > 0) Text("Unpacks to ${Sizes.human(total)}", color = LocalGyd.current.muted, fontSize = 12.5.sp)
                        }
                    }
                }
                if (s.entry.name.lowercase().endsWith(".zip") && list.count { com.gydlab.gydfile.core.eng.Gerber.isGerberLike(it.name.substringAfterLast('/')) } >= 2)
                    androidx.compose.material3.Button(onClick = { nav.go(Screen.Pcb(s.fsId, s.entry)) }, modifier = Modifier.padding(start = 14.dp, top = 8.dp)) { Text("View the PCB") }
                LazyColumn(Modifier.weight(1f).padding(14.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    items(shown, key = { it.name }) { a ->
                        val sel = a.name in picked
                        EntryRow(VEntry(a.name.trimEnd('/').substringAfterLast('/'), a.name, a.isDir, a.size.coerceAtLeast(0), 0), selected = sel, selecting = true, showOpener = false,
                            subtitle = a.name + if (a.encrypted) " · locked" else "") { if (sel) picked.remove(a.name) else picked.add(a.name) }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = picked.isNotEmpty(), onClick = { extract(picked.toSet()) }, modifier = Modifier.weight(1f)) { Text("Extract ${picked.size}") }
                    Button(onClick = { extract(null) }, modifier = Modifier.weight(1f)) { Text("Extract all") }
                }
            }
        }
    }
    if (askPassword) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { askPassword = false },
            title = { Text("This archive has a password") },
            text = { OutlinedTextField(text, { text = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation()) },
            confirmButton = { TextButton(onClick = { askPassword = false; password = text }) { Text("Open") } },
            dismissButton = { TextButton(onClick = { askPassword = false }) { Text("Cancel") } },
        )
    }
}
