package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.analyze.BackedUp
import com.gydlab.gydfile.core.analyze.BackupMatcher
import com.gydlab.gydfile.core.analyze.FileInfo
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.ui.Badge
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.EntryRow
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import com.gydlab.gydfile.ui.trashEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Finds phone files that already have a copy in a cloud or server, so they can go from the phone with nothing lost. */
@Composable
fun FreeSpaceScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    val saved by app.connections.all.collectAsState()
    val places = saved.filter { it.kind != FsKind.LOCAL }
    var placeId by remember { mutableStateOf(places.firstOrNull()?.id) }
    val folders = remember {
        val root = app.locations.internal.root
        listOf("DCIM", "Pictures", "Movies", "Download", "Documents", "WhatsApp/Media", "Android/media/com.whatsapp/WhatsApp/Media")
            .map { File(root, it) }.filter { it.isDirectory }
    }
    val chosen = remember { mutableStateListOf<File>().apply { addAll(folders.take(3)) } }
    var progress by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<BackedUp>?>(null) }
    val picked = remember { mutableStateListOf<String>() }
    var confirm by remember { mutableStateOf(false) }

    fun scan() {
        val conn = saved.firstOrNull { it.id == placeId } ?: return
        found = null; picked.clear()
        progress = "Reading ${conn.title}…"
        scope.task("Couldn't finish the check") {
            try {
                val fs = app.locations.forConnection(conn)
                val remote = BackupMatcher.index(fs, fs.root) { n -> progress = "Reading ${conn.title}: $n files" }
                progress = "Comparing with the phone…"
                val local = chosen.flatMap { dir -> dir.walkTopDown().filter { it.isFile && !it.path.contains("/.") }.map { FileInfo(it.path, it.name, it.length(), it.lastModified()) }.toList() }
                val r = BackupMatcher.match(local, remote)
                found = r.sortedByDescending { it.local.bytes }
                picked.addAll(r.filter { it.checked }.map { it.local.path })
            } finally { progress = null }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Free space safely", onBack = { nav.back() })
        if (places.isEmpty()) {
            Empty("Connect a cloud or server first. GydFile then finds which phone files already have a copy there.")
            Button(onClick = { nav.go(Screen.Connections) }, modifier = Modifier.padding(16.dp)) { Text("Add a cloud or server") }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            item {
                Text("Pick where your copies are kept and which phone folders to check. A copy counts when the name and size match; " +
                    "where the place reports a checksum (Google Drive, S3) the content must match too.", color = g.muted, fontSize = 12.5.sp)
                Section("Copies are in")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    places.take(3).forEach { c -> FilterChip(selected = placeId == c.id, onClick = { placeId = c.id }, label = { Text(c.title, maxLines = 1, fontSize = 12.sp) }) }
                }
                if (places.size > 3) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    places.drop(3).take(3).forEach { c -> FilterChip(selected = placeId == c.id, onClick = { placeId = c.id }, label = { Text(c.title, maxLines = 1, fontSize = 12.sp) }) }
                }
                Section("Phone folders to check")
                folders.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(f in chosen, { if (it) chosen.add(f) else chosen.remove(f) })
                        Text(f.path.removePrefix(app.locations.internal.root + "/"))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(enabled = progress == null && chosen.isNotEmpty() && placeId != null, onClick = { scan() }) { Text("Find backed-up files") }
                progress?.let { Spacer(Modifier.height(8.dp)); Text(it, color = g.muted, fontSize = 12.5.sp); LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp)) }
            }
            found?.let { list ->
                item {
                    val checked = list.filter { it.checked }
                    val size = list.filter { it.local.path in picked }.sumOf { it.local.bytes }
                    Spacer(Modifier.height(12.dp))
                    Card {
                        Column {
                            Text(if (list.isEmpty()) "No phone files have a copy there yet" else "${list.size} phone files already have a copy", fontWeight = FontWeight.SemiBold)
                            if (list.isNotEmpty()) {
                                Text("${checked.size} with matching content, ${list.size - checked.size} matched by name and size only. Selected: ${picked.size} files, ${Sizes.human(size)}.",
                                    color = g.muted, fontSize = 12.5.sp)
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(enabled = picked.isNotEmpty(), onClick = { confirm = true }) { Text("Remove from phone") }
                                    OutlinedButton(onClick = { picked.clear(); picked.addAll(list.map { it.local.path }) }) { Text("Select all") }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                items(list, key = { it.local.path }) { b ->
                    val e = VEntry(b.local.name, b.local.path, false, b.local.bytes, b.local.modified)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(b.local.path in picked, { if (it) picked.add(b.local.path) else picked.remove(b.local.path) })
                        Column(Modifier.weight(1f)) {
                            EntryRow(e, subtitle = "${Sizes.human(b.local.bytes)} · copy at ${b.copy.path}") { picked.add(b.local.path) }
                        }
                        if (b.checked) Badge("Checked", g.ok, g.okSoft) else Badge("Name + size", g.warn, g.warnSoft)
                    }
                }
            }
        }
    }

    if (confirm) {
        val list = found.orEmpty().filter { it.local.path in picked }
        ConfirmDialog(
            "Remove ${list.size} files from the phone?",
            "Their copies stay in the cloud or server. They go to GydFile's recycle bin first, so you can bring them back for ${app.bin.keepDays} days; " +
                "empty the bin to get the space back straight away.",
            "Remove", { confirm = false },
        ) {
            confirm = false
            scope.task("Couldn't remove them") {
                trashEntries(app.locations.internal, list.map { VEntry(it.local.name, it.local.path, false, it.local.bytes, it.local.modified) })
                withContext(Dispatchers.Main) {
                    found = found?.filterNot { it.local.path in picked }; picked.clear()
                    toast("Moved ${list.size} files to the recycle bin")
                }
            }
        }
    }
}
