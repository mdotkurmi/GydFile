package com.gydlab.gydfile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.share.ServerRelay
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.Linkable
import com.gydlab.gydfile.core.vfs.ShareLink
import com.gydlab.gydfile.core.vfs.SftpFs
import com.gydlab.gydfile.core.vfs.Shells
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.Vfs
import com.gydlab.gydfile.data.Connection
import com.gydlab.gydfile.service.ShareHub
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Block
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.PlaceRow
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.dateTime
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun qrBitmap(text: String, size: Int = 600): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val px = IntArray(size * size) { i -> if (m.get(i % size, i / size)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
fun QrImage(text: String, sizeDp: Int = 220) {
    val bmp = remember(text) { qrBitmap(text) }
    Image(bmp.asImageBitmap(), "QR code", Modifier.size(sizeDp.dp).background(Color.White).padding(6.dp))
}

private fun copyText(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    toast("Copied")
}

private fun shareText(context: Context, text: String) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share link").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Makes a link to one cloud file that others can open, with a QR code. */
@Composable
fun ShareLinkDialog(fs: Vfs, e: VEntry, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    val options = listOf("1 hour" to 3600L, "1 day" to 86_400L, "7 days" to 604_800L)
    var pick by remember { mutableStateOf(1) }
    var link by remember { mutableStateOf<ShareLink?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link to ${e.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val l = link
                if (l == null) {
                    Text("Anyone who has the link can open this file.", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        options.forEachIndexed { i, (label, _) -> FilterChip(selected = pick == i, onClick = { pick = i }, label = { Text(label) }) }
                    }
                    Text("Google Drive, and Dropbox and OneDrive on free plans, can't set an end date; those links last until you stop sharing.", color = g.muted, fontSize = 12.sp)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) { QrImage(l.url) }
                    SelectionContainer { Text(l.url, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
                    Text(l.expiresAt?.let { "Works until ${dateTime(it)}" } ?: "Works until you stop sharing it", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    if (l.note.isNotBlank()) Text(l.note, color = g.muted, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            val l = link
            if (l == null) TextButton(enabled = !busy, onClick = {
                busy = true
                scope.task("Couldn't make a link") {
                    try { link = (fs as Linkable).shareLink(e.path, options[pick].second) } finally { busy = false }
                }
            }) { Text("Make link") }
            else TextButton(onClick = { shareText(context, l.url) }) { Text("Send") }
        },
        dismissButton = {
            val l = link
            Row {
                if (l != null) TextButton(onClick = { copyText(context, "Link", l.url) }) { Text("Copy") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

/** Share a phone folder on Wi-Fi: in any browser, or to an FTP app on a computer or TV. */
@Composable
fun ShareScreen(nav: Nav) {
    val app = GydFileApp.app
    val context = LocalContext.current
    val g = LocalGyd.current
    val state by ShareHub.state.collectAsState()
    val running = state.http != null || state.ftp != null
    var place by remember { mutableStateOf<Vfs>(app.locations.internal) }
    var folder by remember { mutableStateOf("Download") }
    var web by remember { mutableStateOf(true) }
    var ftp by remember { mutableStateOf(false) }
    var write by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Bar("Share on Wi-Fi", onBack = { nav.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            if (!running) {
                Text("Other devices on the same Wi-Fi (or on this phone's hotspot) can open a folder from this phone, with no app and no cable. " +
                    "It stops when you press Stop.", color = g.muted, fontSize = 12.5.sp)
                Section("What to share")
                Block {
                    Column(Modifier.padding(12.dp)) {
                        TextButton(onClick = { picking = true }) { Text("Place: ${place.title}") }
                        OutlinedTextField(folder, { folder = it }, label = { Text("Folder (blank for all of it)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                }
                Section("How")
                Block {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(web, { web = it }); Text("In a web browser (any phone, computer or TV)") }
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(ftp, { ftp = it }); Text("As an FTP server (file managers, Kodi, computers)") }
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(write, { write = it }); Text("Let them add files too") }
                        Text("Plain FTP and web sharing aren't encrypted, so use them on a network you trust. Every link carries a key, and FTP needs a password.",
                            color = g.muted, fontSize = 12.sp)
                    }
                }
                Button(enabled = web || ftp, onClick = {
                    val dir = if (folder.isBlank()) place.root else com.gydlab.gydfile.core.vfs.VPaths.join(place.root, folder.trim('/'))
                    runCatching { ShareHub.start(context, place, dir, web, ftp, write) }.onFailure { toast("Couldn't start: ${it.message}") }
                }, modifier = Modifier.padding(vertical = 12.dp)) { Text("Start sharing") }
            } else {
                val ip = state.ip ?: "this phone's address"
                Card {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text("Sharing ${state.place}", fontWeight = FontWeight.SemiBold)
                        if (state.ip == null) Text("Turn on Wi-Fi or the hotspot; no network address was found.", color = g.warn, fontSize = 12.5.sp)
                        state.http?.let { h ->
                            val url = "http://$ip:${h.port}/?k=${h.key}"
                            Spacer(Modifier.height(8.dp))
                            QrImage(url)
                            Text("Scan, or type in a browser:", color = g.muted, fontSize = 12.5.sp)
                            SelectionContainer { Text(url, fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
                            Row { TextButton(onClick = { copyText(context, "Link", url) }) { Text("Copy") }; TextButton(onClick = { shareText(context, url) }) { Text("Send") } }
                        }
                        state.ftp?.let { f ->
                            Spacer(Modifier.height(8.dp))
                            Text("FTP", fontWeight = FontWeight.SemiBold)
                            SelectionContainer { Text("ftp://$ip:${f.port}\nUser ${f.user}\nPassword ${f.password}", fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { ShareHub.stop(context) }) { Text("Stop sharing") }
                    }
                }
                if (state.log.isNotEmpty()) {
                    Section("Activity")
                    state.log.forEach { Text(it, fontSize = 13.sp, modifier = Modifier.padding(vertical = 3.dp)) }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
    if (picking) PlacePicker(onDismiss = { picking = false }, onAdd = { picking = false; nav.go(Screen.Connections) }) { place = it; picking = false; folder = "" }
}

/** Work done on the person's own SSH server: downloads straight to it and rclone copies between clouds. */
@Composable
fun ServerToolsScreen(nav: Nav, s: Screen.ServerTools) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    val conn = remember { app.connections.get(s.connectionId) }
    val fs = remember { conn?.let { app.locations.forConnection(it) } as? SftpFs }
    var url by remember { mutableStateOf("") }
    var dir by remember { mutableStateOf(conn?.path?.ifBlank { "/" } ?: "/") }
    var rclone by remember { mutableStateOf<List<String>?>(null) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf<String>() }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(fs) {
        if (fs != null) rclone = withContext(Dispatchers.IO) { runCatching { val r = ServerRelay(fs); if (r.hasRclone()) r.rcloneRemotes() else emptyList() }.getOrDefault(emptyList()) }
    }
    fun work(what: String, block: suspend (ServerRelay) -> Unit) {
        val f = fs ?: return
        busy = true; lines.clear(); lines += what
        scope.task("The server stopped") {
            try { block(ServerRelay(f)); lines.add(0, "Done") } finally { busy = false }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Bar(conn?.title ?: "Server", onBack = { nav.back() })
        if (fs == null) { Empty("Server tools work with SFTP servers"); return@Column }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Text("These run on ${conn!!.title} itself, so big files never pass through the phone or use its data. " +
                "Copies inside this server, in Files, are done by the server too.", color = g.muted, fontSize = 12.5.sp)
            Section("Download to the server")
            Block {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(url, { url = it.trim() }, label = { Text("Web address (https://…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(dir, { dir = it }, label = { Text("Server folder") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(enabled = !busy && url.startsWith("http"), onClick = {
                        work("Downloading on the server…") { r -> val name = r.fetch(url, dir) { lines.add(it) }; lines.add(0, "Saved $name") }
                    }) { Text("Download there") }
                }
            }
            Section("Copy between clouds with rclone")
            Block {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val remotes = rclone
                    when {
                        remotes == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        remotes.isEmpty() -> Text("rclone isn't set up on this server. Once it is (rclone config), its clouds show here and copies between them run on the server.", fontSize = 13.sp)
                        else -> {
                            Text("Clouds on the server: ${remotes.joinToString(", ")}", fontSize = 13.sp)
                            OutlinedTextField(from, { from = it }, label = { Text("From (like gdrive:Photos)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(to, { to = it }, label = { Text("To (like onedrive:Backup/Photos)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Button(enabled = !busy && from.contains(':') && to.isNotBlank(), onClick = {
                                work("Copying with rclone…") { r -> r.rcloneCopy(from, to) { if (lines.size < 200) lines.add(it) } }
                            }) { Text("Copy on the server") }
                        }
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
            lines.take(60).forEach { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** Locked folders: Android/data and the like, through root or through Shizuku. */
@Composable
fun RootScreen(nav: Nav, files: FilesState) {
    val app = GydFileApp.app
    val g = LocalGyd.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var root by remember { mutableStateOf<Boolean?>(null) }
    var shizuku by remember { mutableStateOf(com.gydlab.gydfile.data.ShizukuShell.status()) }
    LaunchedEffect(Unit) { root = withContext(Dispatchers.IO) { Shells.rootWorks() } }
    val base = app.locations.internal.root
    fun open(title: String, path: String, via: String) {
        val existing = app.connections.all.value.firstOrNull { it.kind == FsKind.ROOT && it.path == path && it.share == via }
        val c = existing ?: Connection(kind = FsKind.ROOT, title = (if (via == "shizuku") "Shizuku · " else "Root · ") + title, path = path, share = via).also { app.connections.upsert(it) }
        files.active = 0; files.panes[0].show(app.locations.forConnection(c)); nav.tab(Screen.Files)
    }
    Column(Modifier.fillMaxSize()) {
        Bar("Locked folders", onBack = { nav.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Text("Android keeps Android/data and Android/obb closed to file managers. Root or the Shizuku app can open them.", color = g.muted, fontSize = 12.5.sp)
            Section("With Shizuku (no root)")
            Block {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (shizuku) {
                        com.gydlab.gydfile.data.ShizukuShell.Status.READY -> {
                            Text("Shizuku is on and GydFile may use it.", fontSize = 13.sp)
                            listOf("App data" to "$base/Android/data", "App downloads (obb)" to "$base/Android/obb").forEach { (t, p) ->
                                PlaceRow(GI.lock, Color(0xFF0B9B8A), t, p) { open(t, p, "shizuku") }
                            }
                        }
                        com.gydlab.gydfile.data.ShizukuShell.Status.NEEDS_PERMISSION -> {
                            Text("Shizuku is running. Allow GydFile to use it.", fontSize = 13.sp)
                            Button(onClick = { scope.task("Shizuku didn't answer") { com.gydlab.gydfile.data.ShizukuShell.ask(); shizuku = com.gydlab.gydfile.data.ShizukuShell.status() } }) { Text("Allow") }
                        }
                        com.gydlab.gydfile.data.ShizukuShell.Status.TOO_OLD -> Text("This Shizuku is too old. Update it from the Play Store.", fontSize = 13.sp)
                        com.gydlab.gydfile.data.ShizukuShell.Status.NOT_RUNNING -> {
                            Text("Install Shizuku from the Play Store, open it and press Start (it uses Wireless debugging, so no computer is needed on Android 11 and later). Then come back here.", fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }) { Text("Get Shizuku") }
                                TextButton(onClick = { shizuku = com.gydlab.gydfile.data.ShizukuShell.status() }) { Text("Check again") }
                            }
                        }
                    }
                }
            }
            Section("With root")
            when (root) {
                null -> { Text("Asking for root… allow GydFile if your root app asks.", color = g.muted); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                false -> Text("This phone isn't rooted, or root wasn't allowed.", color = g.muted, fontSize = 13.sp)
                true -> {
                    Text("Root is on. Changes to system folders can stop apps or the phone from working, and they don't go to the recycle bin.", color = g.warn, fontSize = 12.5.sp)
                    Block {
                        listOf("App data" to "$base/Android/data", "App downloads (obb)" to "$base/Android/obb", "Apps' private data" to "/data/data", "Whole phone" to "/").forEach { (title, path) ->
                            PlaceRow(GI.lock, Color(0xFFC4501D), title, path) { open(title, path, "root") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
