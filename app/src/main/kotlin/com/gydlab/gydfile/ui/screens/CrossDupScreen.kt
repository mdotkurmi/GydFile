package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.analyze.BackupMatcher
import com.gydlab.gydfile.core.analyze.CrossDuplicates
import com.gydlab.gydfile.core.analyze.CrossGroup
import com.gydlab.gydfile.core.analyze.PlacedFile
import com.gydlab.gydfile.core.util.Hash
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.Vfs
import com.gydlab.gydfile.ui.Badge
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import com.gydlab.gydfile.ui.trashEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The same file kept in more than one place: phone, clouds, servers. */
@Composable
fun CrossDupScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    val places = remember { app.locations.all().filter { it.kind != FsKind.ROOT } }
    val chosen = remember { mutableStateListOf<String>().apply { addAll(places.take(3).map { it.id }) } }
    var progress by remember { mutableStateOf<String?>(null) }
    var groups by remember { mutableStateOf<List<CrossGroup>?>(null) }
    val remove = remember { mutableStateListOf<PlacedFile>() }
    var confirm by remember { mutableStateOf(false) }
    fun title(id: String) = places.firstOrNull { it.id == id }?.title ?: id

    fun scan() {
        groups = null; remove.clear()
        scope.task("Couldn't finish the check") {
            try {
                val lists = chosen.mapNotNull { id -> places.firstOrNull { it.id == id } }.map { fs ->
                    progress = "Reading ${fs.title}…"
                    fs.id to if (fs.kind == FsKind.LOCAL) {
                        File(fs.root).walkTopDown().onEnter { !it.name.startsWith(".") && it.name != "Android" }.filter { it.isFile }
                            .map { VEntry(it.name, it.path, false, it.length(), it.lastModified()) }.take(100_000).toList()
                    } else BackupMatcher.index(fs, fs.root, limit = 100_000) { n -> progress = "Reading ${fs.title}: $n files" }
                }
                val kindOf = places.associate { it.id to it.kind }
                val r = CrossDuplicates.find(lists, md5Of = { f ->
                    f.entry.md5 ?: if (kindOf[f.place] == FsKind.LOCAL) Hash.md5(File(f.entry.path)) else null
                }) { d, t -> progress = "Comparing: $d of $t" }
                groups = r
                r.forEach { gr -> remove.addAll(gr.files.filter { it != gr.keep }) }
            } finally { progress = null }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Duplicates across places", onBack = { nav.back() })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            item {
                Text("Tick the places to compare, most important first: the copy in the first place you tick is kept. " +
                    "Copies are matched by checksum where the place gives one, otherwise by name and size.", color = g.muted, fontSize = 12.5.sp)
                Section("Places")
                places.forEach { fs ->
                    Row(Modifier.fillMaxWidth().clickable { if (fs.id in chosen) chosen.remove(fs.id) else chosen.add(fs.id) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(fs.id in chosen, { if (it) chosen.add(fs.id) else chosen.remove(fs.id) })
                        Text(fs.title, Modifier.weight(1f))
                        if (fs.id in chosen) Text("#${chosen.indexOf(fs.id) + 1}", color = g.muted, fontSize = 12.sp)
                    }
                }
                Button(enabled = progress == null && chosen.size >= 1, onClick = { scan() }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Find duplicates") }
                progress?.let { Text(it, color = g.muted, fontSize = 12.5.sp); LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp)) }
            }
            groups?.let { list ->
                item {
                    if (list.isEmpty()) Empty("No file is kept twice in these places")
                    else Card {
                        Column {
                            Text("${list.size} files kept more than once", fontWeight = FontWeight.SemiBold)
                            Text("Selected to remove: ${remove.size} copies, ${Sizes.human(remove.sumOf { it.entry.size })}", color = g.muted, fontSize = 12.5.sp)
                            Spacer(Modifier.height(8.dp))
                            Button(enabled = remove.isNotEmpty(), onClick = { confirm = true }) { Text("Remove selected copies") }
                        }
                    }
                }
                items(list, key = { it.keep.place + it.keep.entry.path }) { gr ->
                    Column(Modifier.padding(top = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(gr.keep.entry.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (gr.checked) Badge("Checked", g.ok, g.okSoft) else Badge("Name + size", g.warn, g.warnSoft)
                        }
                        gr.files.forEach { f ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(f in remove, { if (it) remove.add(f) else remove.remove(f) })
                                Column(Modifier.weight(1f)) {
                                    Text(title(f.place) + if (f == gr.keep) " · kept" else "", fontSize = 13.sp)
                                    Text("${Sizes.human(f.entry.size)} · ${if (f.entry.path.length > 60) "…" + f.entry.path.takeLast(60) else f.entry.path}", color = g.muted, fontSize = 11.5.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }

    if (confirm) {
        val chosenFiles = remove.toList()
        ConfirmDialog("Remove ${chosenFiles.size} copies?",
            "Phone copies go to GydFile's recycle bin. Copies in clouds and servers are deleted there; most clouds keep deleted files in their own bin for a while.",
            "Remove", { confirm = false }) {
            confirm = false
            scope.task("Couldn't remove every copy") {
                var n = 0
                chosenFiles.groupBy { it.place }.forEach { (place, files) ->
                    val fs: Vfs = app.locations.get(place) ?: return@forEach
                    if (fs.kind == FsKind.LOCAL) { trashEntries(fs, files.map { it.entry }); n += files.size }
                    else files.forEach { runCatching { fs.delete(it.entry.path); n++ } }
                }
                withContext(Dispatchers.Main) {
                    val gone = chosenFiles.toSet()
                    groups = groups?.map { it.copy(files = it.files.filterNot { f -> f in gone }) }?.filter { it.files.size > 1 }
                    remove.clear(); toast("Removed $n of ${chosenFiles.size} copies")
                }
            }
        }
    }
}
