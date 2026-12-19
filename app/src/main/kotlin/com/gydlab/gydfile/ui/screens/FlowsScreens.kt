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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.flows.Filter
import com.gydlab.gydfile.core.flows.Flow
import com.gydlab.gydfile.core.flows.Place
import com.gydlab.gydfile.core.flows.Step
import com.gydlab.gydfile.core.vfs.Vfs
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Block
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.dateTime
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import com.gydlab.gydfile.work.FlowWorker

/** Rules that look after files by themselves: rename, copy or move, sync, clean up. */
@Composable
fun FlowsScreen(nav: Nav) {
    val app = GydFileApp.app
    val context = LocalContext.current
    val g = LocalGyd.current
    var tick by remember { mutableIntStateOf(0) }
    val flows = remember(tick) { app.flows.all() }
    var removing by remember { mutableStateOf<Flow?>(null) }
    Column(Modifier.fillMaxSize()) {
        Bar("Flows", onBack = { nav.back() }) { TextButton(onClick = { nav.go(Screen.FlowEdit(null)) }) { Text("New") } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Text("A flow watches one folder and acts on new files there, about once an hour. Example: copy new camera photos to Google Drive, " +
                "then delete the phone copy after 30 days.", color = g.muted, fontSize = 12.5.sp)
            Spacer(Modifier.height(10.dp))
            if (flows.isEmpty()) {
                Empty("No flows yet")
                Button(onClick = { nav.go(Screen.FlowEdit(null)) }) { Text("Make a flow") }
            }
            flows.forEach { f ->
                Card(Modifier.padding(bottom = 10.dp).clickable { nav.go(Screen.FlowEdit(f.id)) }) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontWeight = FontWeight.SemiBold)
                                Text(describe(f), color = g.muted, fontSize = 12.5.sp)
                            }
                            Switch(f.enabled, { app.flows.upsert(f.copy(enabled = it)); tick++ })
                        }
                        Text(if (f.lastRun > 0) "Last run ${dateTime(f.lastRun)}: ${f.lastReport}" else "Hasn't run yet", color = g.muted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { FlowWorker.runNow(context, f.id); toast("Running ${f.name}") }) { Text("Run now") }
                            TextButton(onClick = { removing = f }) { Text("Delete") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
    removing?.let { f ->
        ConfirmDialog("Delete the flow ${f.name}?", "Files it already copied or moved stay where they are.", "Delete", { removing = null }) {
            app.flows.remove(f.id); removing = null; tick++
        }
    }
}

private fun describe(f: Flow): String {
    val what = if (f.filter.extensions.isEmpty()) "new files" else "new " + f.filter.extensions.joinToString(", ") + " files"
    val parts = f.steps.map { s ->
        when (s) {
            is Step.Rename -> "rename to ${s.pattern}"
            is Step.CopyTo -> "copy to ${s.to.title}"
            is Step.MoveTo -> "move to ${s.to.title}"
            is Step.SyncTo -> "keep ${s.to.title} in sync"
            is Step.DeleteAfter -> "delete the phone copy after ${s.days} days"
        }
    }
    return if (f.steps.any { it is Step.SyncTo }) "${f.source.title}: ${parts.joinToString()}" else "${f.source.title}, $what: ${parts.joinToString(", then ")}"
}

private enum class Action { COPY, MOVE, SYNC }

@Composable
fun FlowEditScreen(nav: Nav, s: Screen.FlowEdit) {
    val app = GydFileApp.app
    val g = LocalGyd.current
    val old = remember { s.id?.let { id -> app.flows.all().firstOrNull { it.id == id } } }
    val places = remember { app.locations.all() }
    fun placeOf(id: String?) = places.firstOrNull { it.id == id }
    fun rel(fs: Vfs?, dir: String?) = if (fs == null || dir == null) "" else dir.removePrefix(fs.root).trim('/')

    val oldTarget = old?.steps?.firstNotNullOfOrNull { when (it) { is Step.CopyTo -> it.to; is Step.MoveTo -> it.to; is Step.SyncTo -> it.to; else -> null } }
    var name by remember { mutableStateOf(old?.name ?: "") }
    var source by remember { mutableStateOf(placeOf(old?.source?.fsId) ?: places.first()) }
    var sourceDir by remember { mutableStateOf(old?.let { rel(placeOf(it.source.fsId), it.source.dir) } ?: "DCIM/Camera") }
    var exts by remember { mutableStateOf(old?.filter?.extensions?.joinToString(", ") ?: "") }
    var olderThan by remember { mutableStateOf(old?.filter?.olderThanDays?.takeIf { it > 0 }?.toString() ?: "") }
    var renameOn by remember { mutableStateOf(old?.steps?.any { it is Step.Rename } == true) }
    var pattern by remember { mutableStateOf(old?.steps?.filterIsInstance<Step.Rename>()?.firstOrNull()?.pattern ?: "{date} {name}") }
    var action by remember { mutableStateOf(when { old?.steps?.any { it is Step.MoveTo } == true -> Action.MOVE; old?.steps?.any { it is Step.SyncTo } == true -> Action.SYNC; else -> Action.COPY }) }
    var target by remember { mutableStateOf(placeOf(oldTarget?.fsId) ?: places.getOrElse(1) { places.first() }) }
    var targetDir by remember { mutableStateOf(rel(placeOf(oldTarget?.fsId), oldTarget?.dir).ifBlank { "GydFile" }) }
    var cleanupOn by remember { mutableStateOf(old?.steps?.any { it is Step.DeleteAfter } == true) }
    var cleanupDays by remember { mutableStateOf(old?.steps?.filterIsInstance<Step.DeleteAfter>()?.firstOrNull()?.days?.toString() ?: "30") }
    var wifi by remember { mutableStateOf(old?.wifiOnly ?: true) }
    var charging by remember { mutableStateOf(old?.chargingOnly ?: false) }
    var picking by remember { mutableStateOf(0) }

    fun save() {
        val src = Place(source.id, VPaths.join(source.root, sourceDir.trim('/')).let { if (sourceDir.isBlank()) source.root else it }, source.title)
        val dst = Place(target.id, if (targetDir.isBlank()) target.root else VPaths.join(target.root, targetDir.trim('/')), target.title)
        val steps = buildList {
            if (action != Action.SYNC && renameOn && pattern.isNotBlank()) add(Step.Rename(pattern))
            add(when (action) { Action.COPY -> Step.CopyTo(dst); Action.MOVE -> Step.MoveTo(dst); Action.SYNC -> Step.SyncTo(dst) })
            if (action == Action.COPY && cleanupOn) add(Step.DeleteAfter(cleanupDays.toIntOrNull()?.coerceAtLeast(1) ?: 30))
        }
        val filter = Filter(extensions = exts.split(',', ' ').map { it.trim().trim('.').lowercase() }.filter { it.isNotEmpty() }, olderThanDays = olderThan.toIntOrNull() ?: 0)
        val f = (old ?: Flow(name = "", source = src, steps = steps)).copy(
            name = name.ifBlank { "${source.title} to ${target.title}" }, source = src, filter = filter, steps = steps, wifiOnly = wifi, chargingOnly = charging,
        )
        app.flows.upsert(f)
        toast("Saved ${f.name}")
        nav.back()
    }

    Column(Modifier.fillMaxSize()) {
        Bar(if (old == null) "New flow" else "Edit flow", onBack = { nav.back() }) { TextButton(onClick = { save() }) { Text("Save") } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Section("Watch this folder")
            Block {
                Column(Modifier.padding(12.dp)) {
                    TextButton(onClick = { picking = 1 }) { Text("Place: ${source.title}") }
                    OutlinedTextField(sourceDir, { sourceDir = it }, label = { Text("Folder in it") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (action != Action.SYNC) {
                        OutlinedTextField(exts, { exts = it }, label = { Text("Only these types (blank for all), like jpg, mp4") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(olderThan, { olderThan = it.filter(Char::isDigit) }, label = { Text("Only files older than (days, blank for any)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            Section("Then")
            Block {
                Column(Modifier.padding(12.dp)) {
                    listOf(Action.COPY to "Copy each new file", Action.MOVE to "Move each new file", Action.SYNC to "Keep a copy of the whole folder in sync (one way)").forEach { (a, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(action == a, { action = a }); Text(label) }
                    }
                    TextButton(onClick = { picking = 2 }) { Text("To: ${target.title}") }
                    OutlinedTextField(targetDir, { targetDir = it }, label = { Text("Folder there") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (action != Action.SYNC) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(renameOn, { renameOn = it }); Text("Rename first") }
                        if (renameOn) OutlinedTextField(pattern, { pattern = it }, label = { Text("New name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            supportingText = { Text("{name} old name, {date} file date, {today} today's date") })
                    }
                    if (action == Action.COPY) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(cleanupOn, { cleanupOn = it }); Text("Then delete the original after") }
                        if (cleanupOn) OutlinedTextField(cleanupDays, { cleanupDays = it.filter(Char::isDigit) }, label = { Text("Days") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    }
                    Text("Every copy is read back and checked before anything is deleted.", color = g.muted, fontSize = 12.sp)
                }
            }
            Section("When")
            Block {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(wifi, { wifi = it }); Text("Only on Wi-Fi") }
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(charging, { charging = it }); Text("Only while charging") }
                }
            }
            Button(onClick = { save() }, modifier = Modifier.padding(vertical = 16.dp)) { Text("Save flow") }
        }
    }
    if (picking != 0) PlacePicker(onDismiss = { picking = 0 }, onAdd = { picking = 0; nav.go(Screen.Connections) }) { fs ->
        if (picking == 1) source = fs else target = fs
        picking = 0
    }
}
