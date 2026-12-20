package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.analyze.Analyzer
import com.gydlab.gydfile.core.analyze.Destination
import com.gydlab.gydfile.core.analyze.DuplicateGroup
import com.gydlab.gydfile.core.analyze.Duplicates
import com.gydlab.gydfile.core.analyze.FileInfo
import com.gydlab.gydfile.core.analyze.ScanResult
import com.gydlab.gydfile.core.analyze.SpaceAdvisor
import com.gydlab.gydfile.core.analyze.Suggestion
import com.gydlab.gydfile.core.transfer.Conflict
import com.gydlab.gydfile.core.transfer.TransferRequest
import com.gydlab.gydfile.core.types.Family
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Block
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.EntryRow
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.PlaceRow
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.familyColor
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import com.gydlab.gydfile.ui.trashEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * The last storage scan and duplicate search, shared by Insights, Duplicates and Make room.
 * Both are kept between visits, and a slow check in the background keeps them fresh, so they show
 * straight away.
 */
object ScanStore {
    val scan = MutableStateFlow<ScanResult?>(null)
    val scanning = MutableStateFlow(false)
    val dups = MutableStateFlow<List<DuplicateGroup>?>(null)
    val dupProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    /** True while the background check is running. */
    val background = MutableStateFlow(false)
    private var loadTried = false
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val dir get() = File(GydFileApp.app.filesDir, "gydfile")
    private val scanFile get() = File(dir, "scan.json")
    private val dupFile get() = File(dir, "duplicates.json")
    private val dupSer = kotlinx.serialization.builtins.ListSerializer(DuplicateGroup.serializer())
    /** Checksums remembered per file, so a duplicate search only reads new or changed files. */
    val memo by lazy { com.gydlab.gydfile.core.analyze.HashMemo(File(dir, "checksums.tsv")) }

    /** Loads the kept results (once). */
    suspend fun loadSaved() {
        if (loadTried) return
        loadTried = true
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            // Duplicates first, so a screen waiting on the scan finds them already there.
            if (dups.value == null) runCatching { json.decodeFromString(dupSer, dupFile.readText()) }.getOrNull()?.let { dups.value = it }
            if (scan.value == null) runCatching { json.decodeFromString(ScanResult.serializer(), scanFile.readText()) }.getOrNull()?.let { scan.value = it }
        }
    }

    /** Shows the last scan straight away; scans only when there is none yet. */
    fun loadOrScan() {
        if (scan.value != null || scanning.value) return
        GydFileApp.app.scope.launch {
            loadSaved()
            if (scan.value == null) startScan()
        }
    }

    fun publishScan(r: ScanResult) {
        val sameFiles = scan.value?.files?.let { old -> old.size == r.files.size && old.zip(r.files).all { (a, b) -> a == b } } == true
        scan.value = r
        if (!sameFiles) {
            // Drop groups whose files changed or went away; the next search fills in the rest.
            val live = r.files.associateBy { it.path }
            dups.value = dups.value?.mapNotNull { g ->
                val still = g.files.filter { live[it.path] == it }
                if (still.size > 1) g.copy(files = still, keep = if (g.keep in still) g.keep else still.first()) else null
            }
        }
        runCatching { dir.mkdirs(); scanFile.writeText(json.encodeToString(ScanResult.serializer(), r)) }
    }

    fun publishDups(r: List<DuplicateGroup>) {
        dups.value = r
        runCatching { dir.mkdirs(); dupFile.writeText(json.encodeToString(dupSer, r)) }
    }

    fun startScan() {
        if (scanning.value) return
        val app = GydFileApp.app
        scanning.value = true
        app.scope.launch {
            try { publishScan(Analyzer.scan(File(app.locations.internal.root))) } catch (e: Exception) { } finally { scanning.value = false }
        }
    }

    fun startDuplicates() {
        val s = scan.value ?: return
        if (dupProgress.value != null) return
        dupProgress.value = 0 to 1
        GydFileApp.app.scope.launch(Dispatchers.Default) {
            try { publishDups(Duplicates.find(s.files, memo = memo) { d, t -> dupProgress.value = d to t }) }
            finally { dupProgress.value = null }
        }
    }
}

private fun FileInfo.entry() = VEntry(name, path, false, bytes, modified)

@Composable
fun InsightsScreen(nav: Nav) {
    val scan by ScanStore.scan.collectAsState()
    val scanning by ScanStore.scanning.collectAsState()
    val g = LocalGyd.current
    LaunchedEffect(Unit) { if (ScanStore.scan.value == null) ScanStore.loadOrScan() }

    Column(Modifier.fillMaxSize()) {
        Bar("Insights") { TextButton(onClick = { ScanStore.startScan() }, enabled = !scanning) { Text("Scan again") } }
        if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        val s = scan
        if (s == null) { Empty(if (scanning) "Looking through your storage…" else "Tap Scan again"); return@Column }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Card {
                Column {
                    Text("Storage map", color = g.muted, fontSize = 13.sp)
                    Text("${Sizes.human(s.totalBytes)} in ${"%,d".format(s.fileCount)} files", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    val bg by ScanStore.background.collectAsState()
                    Text(if (bg) "Scanned ${com.gydlab.gydfile.ui.dateTime(s.scannedAt)}. Updating quietly in the background…"
                         else "Scanned ${com.gydlab.gydfile.ui.dateTime(s.scannedAt)}. GydFile checks again quietly every few hours.", color = g.muted, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    val fams = s.byFamily.entries.sortedByDescending { it.value }.take(6)
                    Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(g.line)) {
                        fams.forEach { (f, b) -> Box(Modifier.weight((b.toFloat() / s.totalBytes.coerceAtLeast(1)).coerceAtLeast(0.005f)).fillMaxHeight().background(familyColor[f] ?: Color.Gray)) }
                    }
                    Spacer(Modifier.height(8.dp))
                    fams.forEach { (f, b) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                            Box(Modifier.width(10.dp).height(10.dp).clip(RoundedCornerShape(3.dp)).background(familyColor[f] ?: Color.Gray))
                            Spacer(Modifier.width(8.dp))
                            Text(f.name.lowercase().replaceFirstChar { it.uppercase() }, Modifier.weight(1f), fontSize = 13.sp)
                            Text(Sizes.human(b), fontSize = 13.sp, color = g.muted)
                        }
                    }
                }
            }
            Section("Biggest folders")
            Card {
                Column {
                    val top = s.topFolders.take(8)
                    val max = top.firstOrNull()?.bytes?.coerceAtLeast(1) ?: 1
                    top.forEach { f ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            Text(f.name, Modifier.width(110.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Box(Modifier.weight(1f).height(10.dp)) {
                                Box(Modifier.fillMaxWidth((f.bytes.toFloat() / max).coerceIn(0.01f, 1f)).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.primary))
                            }
                            Text(Sizes.human(f.bytes), Modifier.width(64.dp).padding(start = 8.dp), fontSize = 12.5.sp)
                        }
                    }
                }
            }
            Section("Clean up")
            Block {
                PlaceRow(GI.bolt, g.warn, "Make room", "What to move where, and what to delete") { nav.go(Screen.Advisor) }
                PlaceRow(GI.shield, Color(0xFF2F9E44), "Free space safely", "Phone files that already have a copy in a cloud") { nav.go(Screen.FreeSpace) }
                PlaceRow(GI.img, Color(0xFFD6336C), "Similar photos", "Bursts and near-copies; keeps the sharpest") { nav.go(Screen.Similar) }
                PlaceRow(GI.img, Color(0xFF1C5FD6), "Screenshots and documents", "Move them out of the camera roll into their own folders") { nav.go(Screen.ScreenSort) }
                PlaceRow(GI.apk, Color(0xFF2B8A3E), "Apps", "Space per app, unused apps, save installers") { nav.go(Screen.Apps) }
                PlaceRow(GI.copy, Color(0xFFE8622C), "Duplicates", "Identical files found by checksum") { nav.go(Screen.Duplicates) }
                PlaceRow(GI.cloud, Color(0xFFE8622C), "Duplicates across places", "The same file on the phone and in clouds or servers") { nav.go(Screen.CrossDups) }
                PlaceRow(GI.doc, Color(0xFF8A4FD8), "Large files", "${s.largeFiles.size} over 100 MB · ${Sizes.human(s.largeFiles.sumOf { it.bytes })}") {
                    nav.go(Screen.FileList("Large files", s.largeFiles.map { it.entry() }))
                }
                PlaceRow(GI.clock, Color(0xFF5B6478), "Old files", "Not changed for a year · ${Sizes.human(s.oldFiles.sumOf { it.bytes })}") {
                    nav.go(Screen.FileList("Old files", s.oldFiles.map { it.entry() }, "Biggest first. Not changed for over a year."))
                }
                PlaceRow(GI.trash, Color(0xFF5B6478), "Junk", "Temporary files, logs, caches · ${Sizes.human(s.junk.sumOf { it.bytes })}") {
                    nav.go(Screen.FileList("Junk", s.junk.map { it.entry() }))
                }
                PlaceRow(GI.apk, Color(0xFF2B8A3E), "App installers", "${s.apks.size} APK files · ${Sizes.human(s.apks.sumOf { it.bytes })}") {
                    nav.go(Screen.FileList("App installers", s.apks.map { it.entry() }, "Installer files. Apps already installed don't need them."))
                }
                PlaceRow(GI.folder, Color(0xFF1E5EFF), "Empty folders", "${s.emptyFolders.size} folders") {
                    nav.go(Screen.FileList("Empty folders", s.emptyFolders.map { VEntry(File(it).name, it, true, 0, File(it).lastModified()) }))
                }
                PlaceRow(GI.trash, Color(0xFFC4501D), "Recycle bin", "Restore or empty") { nav.go(Screen.Bin) }
            }
            Spacer(Modifier.height(12.dp))
            val app = GydFileApp.app
            var quiet by remember { mutableStateOf(app.settings.backgroundChecks) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Check quietly in the background", fontSize = 14.sp)
                    Text("Every few hours, slowly, when the battery isn't low. Only new or changed files are read.", color = g.muted, fontSize = 12.sp)
                }
                androidx.compose.material3.Switch(quiet, { v ->
                    quiet = v; app.settings.backgroundChecks = v
                    if (v) com.gydlab.gydfile.work.InsightWorker.schedule(app) else com.gydlab.gydfile.work.InsightWorker.cancel(app)
                })
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
fun DuplicatesScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val scan by ScanStore.scan.collectAsState()
    val dups by ScanStore.dups.collectAsState()
    val progress by ScanStore.dupProgress.collectAsState()
    val remove = remember { mutableStateListOf<String>() }
    val gone = remember { mutableStateListOf<String>() }
    LaunchedEffect(scan) { if (scan == null) ScanStore.loadOrScan() else if (ScanStore.dups.value == null) ScanStore.startDuplicates() }
    LaunchedEffect(dups) { remove.clear(); dups?.forEach { g -> g.files.filter { it.path != g.keep.path }.forEach { remove.add(it.path) } } }

    Column(Modifier.fillMaxSize()) {
        Bar("Duplicates", onBack = { nav.back() }) { TextButton(onClick = { ScanStore.dups.value = null; ScanStore.startDuplicates() }, enabled = progress == null && scan != null) { Text("Search again") } }
        progress?.let { (d, t) -> LinearProgressIndicator(progress = { if (t > 0) d.toFloat() / t else 0f }, modifier = Modifier.fillMaxWidth()) }
        val list = dups?.map { g -> g.copy(files = g.files.filter { it.path !in gone }) }?.filter { it.files.size > 1 }
        if (list == null) { Empty(if (scan == null) "Scanning storage first…" else "Comparing files…"); return@Column }
        if (list.isEmpty()) { Empty("No duplicates found"); return@Column }
        val chosen = list.flatMap { it.files }.filter { it.path in remove }
        Text("${list.size} groups. A copy in its original folder (not WhatsApp, Telegram or Download) is kept. Tap a name to view it; tick the copies to remove.", color = LocalGyd.current.muted, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp)) {
            list.take(300).forEach { g ->
                Card {
                    Column {
                        Text("${g.files.size} copies · ${Sizes.human(g.size)} each", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                        g.files.forEach { f ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                                if (f.path in remove) remove.remove(f.path) else remove.add(f.path)
                            }) {
                                Checkbox(f.path in remove, { if (it) remove.add(f.path) else remove.remove(f.path) })
                                Column(Modifier.weight(1f).clickable { com.gydlab.gydfile.ui.openEntry(nav, scope, app.locations.internal, f.entry(), g.files.map { it.entry() }) }) {
                                    Text(f.name, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(File(f.path).parent?.removePrefix(app.locations.internal.root) ?: "", fontSize = 12.sp, color = LocalGyd.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (f.path == g.keep.path) Text("Keep", color = LocalGyd.current.ok, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        Button(enabled = chosen.isNotEmpty(), modifier = Modifier.fillMaxWidth().padding(12.dp), onClick = {
            val unsafe = list.any { g -> g.files.all { it.path in remove } }
            if (unsafe) { toast("Keep at least one copy in each group"); return@Button }
            scope.task("Couldn't delete") {
                trashEntries(app.locations.internal, chosen.map { it.entry() })
                gone.addAll(chosen.map { it.path })
            }
        }) { Text("Move ${Sizes.human(chosen.sumOf { it.bytes })} to the recycle bin") }
    }
}

@Composable
fun AdvisorScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val scan by ScanStore.scan.collectAsState()
    val dups by ScanStore.dups.collectAsState()
    var destinations by remember { mutableStateOf<List<Destination>?>(null) }
    val done = remember { mutableStateListOf<String>() }
    LaunchedEffect(Unit) {
        if (ScanStore.scan.value == null) ScanStore.loadOrScan()
        val list = mutableListOf<Destination>()
        (app.locations.volumes() + app.connections.all.value.map { app.locations.forConnection(it) }).forEach { fs ->
            runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { fs.space() } }.getOrNull()?.let { list += Destination(fs.id, fs.title, fs.kind, it.free) }
        }
        destinations = list
    }
    Column(Modifier.fillMaxSize()) {
        Bar("Make room", onBack = { nav.back() })
        val s = scan
        val d = destinations
        if (s == null || d == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); Empty("Looking at your storage and connected places…"); return@Column }
        val advice = remember(s, d, dups) { SpaceAdvisor.advise(s, d, dups ?: emptyList(), minBytes = 20L * 1024 * 1024) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Card {
                Column {
                    Text("Free space where files can go", color = LocalGyd.current.muted, fontSize = 13.sp)
                    if (d.isEmpty()) Text("Connect a NAS, server or Google Drive, or insert an SD card, to get suggestions for moving files.", fontSize = 13.5.sp)
                    d.forEach { Text("${it.title}: ${Sizes.human(it.freeBytes)} free", fontSize = 13.5.sp) }
                    if (dups == null) TextButton(onClick = { nav.go(Screen.Duplicates) }) { Text("Find duplicates too") }
                }
            }
            val moves = advice.suggestions.filterIsInstance<Suggestion.Move>()
            val deletes = advice.suggestions.filterIsInstance<Suggestion.Delete>()
            if (moves.isNotEmpty()) Section("Move")
            moves.forEach { m ->
                SuggestionCard(m.title, "${Sizes.human(m.bytes)} · to ${m.to.title}, because ${m.why}", "Move", m.title in done) {
                    val target = app.locations.get(m.to.fsId) ?: return@SuggestionCard
                    scope.task("Couldn't start the move") {
                        val dir = target.mkdir(target.root, "GydFile")
                        val folder = target.mkdir(dir.path, m.title.take(40))
                        // Each file keeps its own folder name grouping simple: files go into one folder per suggestion.
                        app.transfers.start(
                            TransferRequest(app.locations.internal, m.files.map { it.entry() }, target, folder.path, move = true, verify = true, conflict = Conflict.KEEP_BOTH),
                            "Move ${m.title.lowercase()} to ${target.title}", app.locations.internal.root,
                        ) { ScanStore.startScan() }
                        done += m.title
                        kotlinx.coroutines.withContext(Dispatchers.Main) { toast("Started. Each file is checked before it leaves the phone.") }
                    }
                }
            }
            if (deletes.isNotEmpty()) Section("Delete")
            deletes.forEach { x ->
                SuggestionCard(x.title, "${Sizes.human(x.bytes)} · ${x.why}", "Review", false) {
                    if (x.title == "Duplicates") nav.go(Screen.Duplicates) else nav.go(Screen.FileList(x.title, x.files.map { it.entry() }, x.why.replaceFirstChar { it.uppercase() }))
                }
            }
            if (advice.suggestions.isEmpty()) Empty("Nothing to suggest right now")
            else Card(color = LocalGyd.current.okSoft) {
                Text("After all of these: ${Sizes.human(advice.usedAfter.coerceAtLeast(0))} used instead of ${Sizes.human(advice.usedNow)}", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SuggestionCard(title: String, detail: String, action: String, done: Boolean, onClick: () -> Unit) {
    Card(Modifier.padding(bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(detail, color = LocalGyd.current.muted, fontSize = 12.5.sp)
            }
            if (done) Text("Started", color = LocalGyd.current.ok, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            else OutlinedButton(onClick = onClick) { Text(action) }
        }
    }
}
