@file:OptIn(ExperimentalMaterial3Api::class)

package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.sort.DownloadTag
import com.gydlab.gydfile.core.sort.SortSuggestion
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.data.Opener
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Block
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.EntryRow
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.PlaceRow
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.icons.FileIcon
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.IconTile
import com.gydlab.gydfile.ui.openEntry
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.work.DownloadSort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val tagLook = mapOf(
    DownloadTag.PRIVATE to (GI.lock to Color(0xFFD6336C)),
    DownloadTag.WORK to (GI.brief to Color(0xFF1E5EFF)),
    DownloadTag.PUBLIC to (GI.globe to Color(0xFF2F9E44)),
)

private fun File.entry() = VEntry(name, path, isDirectory, if (isDirectory) 0 else length(), lastModified())

@Composable
fun DownloadsScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var unsorted by remember { mutableStateOf<List<File>>(emptyList()) }
    var sizes by remember { mutableStateOf<Map<DownloadTag, Pair<Int, Long>>>(emptyMap()) }
    var asking by remember { mutableStateOf<File?>(null) }
    var sorterOn by remember { mutableStateOf(app.settings.sorterOn) }
    val dir = DownloadSort.downloadDir

    LaunchedEffect(refresh) {
        withContext(Dispatchers.IO) {
            unsorted = DownloadSort.unsorted()
            sizes = DownloadTag.entries.associateWith { t ->
                val files = File(dir, t.folder).walkTopDown().filter { it.isFile }.toList()
                files.size to files.sumOf { it.length() }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Download", onBack = { nav.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadTag.entries.forEach { t ->
                    val (icon, color) = tagLook.getValue(t)
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                            .clickable { nav.go(Screen.FileList(t.folder, File(dir, t.folder).walkTopDown().filter { it.isFile }.map { it.entry() }.toList())) }
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        IconTile(icon, color, size = 38.dp)
                        Spacer(Modifier.height(5.dp))
                        Text(t.folder, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        val s = sizes[t]
                        Text(if (s == null) "…" else Sizes.human(s.second), color = LocalGyd.current.muted, fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ask where new downloads go", fontWeight = FontWeight.SemiBold)
                        Text("GydFile looks every 15 minutes and asks with a notification", color = LocalGyd.current.muted, fontSize = 12.5.sp)
                    }
                    Switch(sorterOn, { sorterOn = it; app.settings.sorterOn = it })
                }
            }
            Section(if (unsorted.isEmpty()) "Nothing to sort" else "${unsorted.size} not sorted yet · long-press to sort", "All downloads") {
                nav.go(Screen.FileList("All downloads", dir.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.map { it.entry() }.sortedByDescending { it.modified }.toList()))
            }
            if (unsorted.isEmpty()) Empty("Every download is in Private, Work or Public")
            else Block {
                unsorted.forEach { f ->
                    val e = f.entry()
                    EntryRow(e, onLongClick = { asking = f }) { openEntry(nav, scope, app.locations.internal, e) }
                }
            }
            val rules = app.sorter.rules()
            if (rules.isNotEmpty()) {
                Section("Always sorted")
                Block {
                    rules.forEach { r ->
                        PlaceRow(tagLook.getValue(r.tag).first, tagLook.getValue(r.tag).second, app.sorter.describe(r.key).replaceFirstChar { it.uppercase() },
                            "go to ${r.tag.folder} · tap to stop") { app.sorter.removeRule(r.key); refresh++ }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    asking?.let { f ->
        SortSheet(f, onDismiss = { asking = null }) { tag, always ->
            asking = null
            scope.task("Couldn't move ${f.name}") { DownloadSort.move(listOf(f), tag, always); refresh++ }
        }
    }
}

@Composable
private fun SortSheet(f: File, onDismiss: () -> Unit, onPick: (DownloadTag, Boolean) -> Unit) {
    val app = GydFileApp.app
    var suggestion by remember { mutableStateOf<SortSuggestion?>(null) }
    var source by remember { mutableStateOf<String?>(null) }
    var always by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf<DownloadTag?>(null) }
    LaunchedEffect(f) {
        withContext(Dispatchers.IO) {
            val info = DownloadSort.info(f)
            source = info.sourceApp
            suggestion = app.sorter.suggest(info)
            pick = suggestion?.tag
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 24.dp)) {
            Text("New download" + (source?.let { " · from $it" } ?: ""), color = LocalGyd.current.muted, fontSize = 13.sp)
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                FileIcon(f.name, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(f.name, fontWeight = FontWeight.SemiBold, maxLines = 2)
                    Text("${FileTypes.of(f.name).belongsTo} · ${Sizes.human(f.length())}", color = LocalGyd.current.muted, fontSize = 12.5.sp)
                }
            }
            Text("Where should this go?", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadTag.entries.forEach { t ->
                    val (icon, color) = tagLook.getValue(t)
                    val on = pick == t
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                            .background(if (on) LocalGyd.current.priSoft else MaterialTheme.colorScheme.background)
                            .border(2.dp, if (on) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(16.dp))
                            .clickable { pick = t }.padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        IconTile(icon, color, size = 38.dp)
                        Spacer(Modifier.height(5.dp))
                        Text(t.folder, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            }
            suggestion?.let { Text("Suggested: ${it.tag.folder}, because ${it.reason}", color = LocalGyd.current.muted, fontSize = 12.5.sp, modifier = Modifier.padding(top = 8.dp)) }
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(always, { always = it })
                Text(if (source != null) "Always sort files from $source this way" else "Always sort ${FileTypes.extensionOf(f.name).uppercase()} files this way", fontSize = 13.5.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Later") }
                Button(enabled = pick != null, onClick = { pick?.let { onPick(it, always) } }, modifier = Modifier.weight(1f)) {
                    Text(pick?.let { "Move to ${it.folder}" } ?: "Pick one")
                }
            }
        }
    }
}

/** What GydFile says when nothing on the phone opens a file. */
@Composable
fun NoAppScreen(nav: Nav, s: Screen.NoApp) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val t = FileTypes.of(s.entry.name)
    val ext = FileTypes.extensionOf(s.entry.name).ifEmpty { "this" }
    Column(Modifier.fillMaxSize()) {
        Bar(s.entry.name, onBack = { nav.back() })
        Column(Modifier.padding(horizontal = 14.dp)) {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FileIcon(s.entry.name, size = 56.dp)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(t.belongsTo, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text("${ext.uppercase()} · ${Sizes.human(s.entry.size)}", color = LocalGyd.current.muted, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Card {
                Column {
                    Text("No app on this phone opens ${ext.uppercase()} files", fontWeight = FontWeight.SemiBold)
                    Text(if (t == FileTypes.UNKNOWN) "GydFile doesn't know this kind of file yet." else "This file belongs to ${t.belongsTo}.",
                        color = LocalGyd.current.muted, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            Block {
                PlaceRow(GI.search, MaterialTheme.colorScheme.primary, "Find an app for ${ext.uppercase()} files", "Opens Google Play with a search") { app.openWith.findApp(ext) }
                PlaceRow(GI.eye, Color(0xFF5B6478), "Open as text or hex", "See what is inside, in GydFile") {
                    nav.replace(Screen.View(s.fsId, s.entry.copy(), emptyList()))
                }
                PlaceRow(GI.share, Color(0xFF0B9B8A), "Send it", "To a computer, a cloud or a chat") {
                    val fs = app.locations.get(s.fsId) ?: return@PlaceRow
                    scope.task("Couldn't share") {
                        val f = app.materializer.local(fs, s.entry)
                        withContext(Dispatchers.Main) { app.openWith.share(listOf(f)) }
                    }
                }
                PlaceRow(GI.check, Color(0xFF0B7D62), "Stop flagging ${ext.uppercase()} files", "Hides the No app flag for this type") {
                    app.settings.quietTypes = app.settings.quietTypes + ext
                    nav.back()
                }
            }
        }
    }
}
