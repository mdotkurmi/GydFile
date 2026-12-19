package com.gydlab.gydfile.ui.screens

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.S3Fs
import com.gydlab.gydfile.data.Cloud
import com.gydlab.gydfile.data.CloudAuth
import com.gydlab.gydfile.data.Connection
import com.gydlab.gydfile.data.NotSetUp
import com.gydlab.gydfile.ui.TextDialog
import com.gydlab.gydfile.data.SecretBox
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Block
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.PlaceRow
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.icon
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.kindName
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

@Composable
fun ConnectionsScreen(nav: Nav, files: FilesState) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val saved by app.connections.all.collectAsState()
    var adding by remember { mutableStateOf<FsKind?>(null) }
    var editing by remember { mutableStateOf<Connection?>(null) }
    var removing by remember { mutableStateOf<Connection?>(null) }
    var googleBusy by remember { mutableStateOf(false) }
    var setup by remember { mutableStateOf<Cloud?>(null) }
    var pasting by remember { mutableStateOf<Cloud?>(null) }

    fun signIn(c: Cloud, replacing: String? = null) {
        try { if (!app.clouds.start(c, replacing)) pasting = c } catch (e: NotSetUp) { setup = c } catch (e: Exception) { toast("Couldn't open ${c.label}: ${e.message}") }
    }

    suspend fun saveGoogle(token: String) {
        val email = withContext(Dispatchers.IO) {
            OkHttpClient().newCall(Request.Builder().url("https://www.googleapis.com/drive/v3/about?fields=user(emailAddress)")
                .header("Authorization", "Bearer $token").build()).execute().use { r ->
                JSONObject(r.body!!.string()).getJSONObject("user").getString("emailAddress")
            }
        }
        if (saved.any { it.kind == FsKind.GOOGLE_DRIVE && it.account.equals(email, ignoreCase = true) }) { toast("$email is already connected"); return }
        app.connections.upsert(Connection(kind = FsKind.GOOGLE_DRIVE, title = "Google Drive · $email", account = email))
        toast("Connected $email")
    }

    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        googleBusy = false
        if (r.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        scope.task("Google sign-in didn't finish") {
            val token = app.drive.finish(r.data).accessToken ?: throw IllegalStateException("no access")
            saveGoogle(token)
        }
    }

    // Step 1 of adding a Google account: the person picks which one (or adds a new one to the phone).
    val pickAccount = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val email = if (r.resultCode == Activity.RESULT_OK) app.drive.chosen(r.data) else null
        if (email == null) { googleBusy = false; return@rememberLauncherForActivityResult }
        if (saved.any { it.kind == FsKind.GOOGLE_DRIVE && it.account.equals(email, ignoreCase = true) }) {
            googleBusy = false; toast("$email is already connected"); return@rememberLauncherForActivityResult
        }
        // Step 2: Drive access for that exact account.
        scope.launch {
            try {
                val (token, pi) = app.drive.begin(email)
                if (token != null) { googleBusy = false; saveGoogle(token) }
                else if (pi != null) signIn.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            } catch (e: Exception) {
                googleBusy = false
                toast("Google sign-in didn't work: ${e.message}")
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Clouds and servers", onBack = { nav.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            if (saved.isNotEmpty()) {
                Section("Connected")
                Block {
                    saved.forEach { c ->
                        val fs = app.locations.forConnection(c)
                        val cloud = Cloud.of(c.kind)
                        PlaceRow(fs.icon, MaterialTheme.colorScheme.primary, c.title, fs.kindName + if (c.host.isNotEmpty() && cloud == null) " · ${c.host}" else "",
                            trailing = {
                                Row {
                                    if (cloud != null) TextButton(onClick = { signIn(cloud, c.id) }) { Text("Sign in") }
                                    if (c.kind == FsKind.SFTP) TextButton(onClick = { nav.go(Screen.ServerTools(c.id)) }) { Text("Tools") }
                                    TextButton(onClick = { removing = c }) { Text("Remove") }
                                }
                            }) {
                            files.active = 0; files.panes[0].show(fs); nav.tab(Screen.Files)
                        }
                    }
                }
            }
            Section("Cloud storage")
            Block {
                PlaceRow(GI.cloud, Color(0xFF2F9E44), "Google Drive", "Add each Google account you use; they all stay connected",
                    trailing = { if (googleBusy) CircularProgressIndicator(Modifier.padding(8.dp)) }) {
                    googleBusy = true
                    pickAccount.launch(app.drive.chooser())
                }
                val colors = mapOf(Cloud.ONEDRIVE to Color(0xFF1C5FD6), Cloud.DROPBOX to Color(0xFF0B6BD6), Cloud.BOX to Color(0xFF0B9BD6), Cloud.PCLOUD to Color(0xFF17A2B8))
                Cloud.entries.forEach { c ->
                    val ready = app.clouds.app(c) != null
                    PlaceRow(GI.cloud, colors.getValue(c), c.label, if (ready) "Sign in on ${c.label}'s own page; add as many accounts as you like" else "Needs a one-time app set-up first",
                        trailing = { TextButton(onClick = { setup = c }) { Text(if (ready) "Set-up" else "Set up") } }) { signIn(c) }
                }
                PlaceRow(GI.cloud, Color(0xFFE8622C), "S3 storage", "Amazon S3, Cloudflare R2, Backblaze B2, Wasabi, MinIO") { adding = FsKind.S3 }
                PlaceRow(GI.cloud, Color(0xFFD9272E), "MEGA", "Email and password; files stay encrypted the MEGA way") { adding = FsKind.MEGA }
            }
            Section("Servers and network")
            Block {
                PlaceRow(GI.server, Color(0xFFE8622C), "SMB (Windows share, NAS)", "SMB 2 and 3") { adding = FsKind.SMB }
                PlaceRow(GI.server, Color(0xFF8A4FD8), "SFTP", "SSH server, with a password or key") { adding = FsKind.SFTP }
                PlaceRow(GI.server, Color(0xFF5B6478), "FTP and FTPS", "Passive mode") { adding = FsKind.FTP }
                PlaceRow(GI.cloud, Color(0xFF0B9B8A), "WebDAV", "Nextcloud, ownCloud, Synology, Koofr") { adding = FsKind.WEBDAV }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    setup?.let { c ->
        CloudSetupDialog(c, onDismiss = { setup = null }) { id, secret, redirect ->
            app.clouds.saveApp(c, id, secret, redirect)
            setup = null
            signIn(c)
        }
    }
    pasting?.let { c ->
        TextDialog("Paste the ${c.label} code", label = "Code from ${c.label}'s page", confirm = "Connect", onDismiss = { pasting = null }) { code ->
            pasting = null
            scope.launch { app.clouds.finishPasted(code) }
        }
    }
    if ((adding ?: editing?.kind) == FsKind.S3) {
        S3Dialog(editing, onDismiss = { adding = null; editing = null }) { c ->
            adding = null; editing = null
            app.locations.forget(c.id)
            app.connections.upsert(c)
            scope.task("Saved, but couldn't open ${c.title}") {
                app.locations.forConnection(c).let { it.list(it.root) }
                withContext(Dispatchers.Main) { toast("Connected to ${c.title}") }
            }
        }
    } else (adding ?: editing?.kind)?.let { kind ->
        ServerDialog(kind, editing, onDismiss = { adding = null; editing = null }) { c ->
            adding = null; editing = null
            app.locations.forget(c.id)
            app.connections.upsert(c)
            scope.task("Saved, but couldn't open ${c.title}") {
                app.locations.forConnection(c).let { it.list(it.root) }
                withContext(Dispatchers.Main) { toast("Connected to ${c.title}") }
            }
        }
    }
    removing?.let { c ->
        ConfirmDialog("Remove ${c.title}?", "Only the connection is removed. Files on it stay where they are.", "Remove", { removing = null }) {
            removing = null
            app.locations.forget(c.id); app.connections.remove(c.id)
        }
    }
}

@Composable
private fun ServerDialog(kind: FsKind, existing: Connection?, onDismiss: () -> Unit, onSave: (Connection) -> Unit) {
    var title by remember { mutableStateOf(existing?.title ?: "") }
    var host by remember { mutableStateOf(existing?.host ?: "") }
    var port by remember { mutableStateOf(existing?.port?.takeIf { it > 0 }?.toString() ?: "") }
    var share by remember { mutableStateOf(existing?.share ?: "") }
    var user by remember { mutableStateOf(existing?.user ?: "") }
    var password by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var path by remember { mutableStateOf(existing?.path ?: "/") }
    var secure by remember { mutableStateOf(existing?.secure ?: false) }
    val name = when (kind) { FsKind.SMB -> "SMB share"; FsKind.SFTP -> "SFTP server"; FsKind.FTP -> "FTP server"; FsKind.WEBDAV -> "WebDAV"; FsKind.MEGA -> "MEGA account"; else -> "Server" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add $name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Name to show") }, singleLine = true)
                if (kind != FsKind.MEGA) OutlinedTextField(host, { host = it }, label = { Text(if (kind == FsKind.WEBDAV) "Address (https://…)" else "Server address or IP") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (kind == FsKind.SFTP || kind == FsKind.FTP) OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("Port (blank for the usual one)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (kind == FsKind.SMB) OutlinedTextField(share, { share = it }, label = { Text("Share name") }, singleLine = true)
                OutlinedTextField(user, { user = it }, label = { Text(when (kind) { FsKind.SMB -> "User (blank for guest)"; FsKind.MEGA -> "Email"; else -> "User" }) }, singleLine = true)
                if (kind == FsKind.MEGA) Text("Two-step sign-in on MEGA isn't supported yet.", color = LocalGyd.current.muted, fontSize = 12.sp)
                OutlinedTextField(password, { password = it }, label = { Text(if (existing != null) "Password (blank keeps the saved one)" else "Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
                if (kind == FsKind.SFTP) OutlinedTextField(key, { key = it }, label = { Text("Private key (optional, paste it)") }, minLines = 2, maxLines = 4)
                if (kind == FsKind.SFTP || kind == FsKind.FTP) OutlinedTextField(path, { path = it }, label = { Text("Start folder") }, singleLine = true)
                if (kind == FsKind.FTP) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(secure, { secure = it }); Text("Use FTPS (encrypted)") }
                Text("Passwords are kept encrypted on this phone.", color = LocalGyd.current.muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = (host.isNotBlank() || kind == FsKind.MEGA) && (kind != FsKind.SMB || share.isNotBlank()) && (kind != FsKind.MEGA || (user.contains('@') && (password.isNotEmpty() || existing != null))), onClick = {
                val base = existing ?: Connection(kind = kind, title = "")
                onSave(base.copy(
                    title = title.ifBlank { when (kind) { FsKind.SMB -> "$share on $host"; FsKind.MEGA -> "MEGA · ${user.trim()}"; else -> host } },
                    host = host.trim(), port = port.toIntOrNull() ?: 0, share = share.trim(), user = user.trim(),
                    sealedSecret = if (password.isNotEmpty()) SecretBox.seal(password) else base.sealedSecret,
                    sealedKey = if (key.isNotBlank()) SecretBox.seal(key.trim()) else base.sealedKey,
                    path = path.ifBlank { "/" }, secure = secure,
                ))
            }) { Text("Connect") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** One-time set-up of a cloud's sign-in: the ID (and secret) from registering GydFile on that cloud's developer site. */
@Composable
private fun CloudSetupDialog(c: Cloud, onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    val current = GydFileApp.app.clouds.app(c)
    var id by remember { mutableStateOf(current?.id ?: "") }
    var secret by remember { mutableStateOf("") }
    var redirect by remember { mutableStateOf(current?.redirect ?: CloudAuth.REDIRECT) }
    val g = LocalGyd.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set up ${c.label} sign-in") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${c.label} only lets apps sign in once the app is registered with it. Register GydFile once at ${c.console}, " +
                    "add ${CloudAuth.REDIRECT} as its redirect address, and copy its ${c.idLabel.lowercase()} here.", fontSize = 13.sp)
                OutlinedTextField(id, { id = it }, label = { Text(c.idLabel) }, singleLine = true)
                if (c.hasSecret) OutlinedTextField(secret, { secret = it }, label = { Text(if (current != null) "Client secret (blank keeps the saved one)" else "Client secret") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(redirect, { redirect = it }, label = { Text("Redirect address") }, singleLine = true)
                Text("If ${c.label} won't accept that redirect address, leave it blank: its page then shows a code to paste back here.", color = g.muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = id.isNotBlank() && (!c.hasSecret || secret.isNotBlank() || current != null), onClick = {
                onSave(id, secret.ifBlank { current?.secret ?: "" }, redirect)
            }) { Text("Save and sign in") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun S3Dialog(existing: Connection?, onDismiss: () -> Unit, onSave: (Connection) -> Unit) {
    val presets = S3Fs.presets.keys.toList()
    var preset by remember { mutableStateOf(presets.first()) }
    var title by remember { mutableStateOf(existing?.title ?: "") }
    var endpoint by remember { mutableStateOf(existing?.host ?: "") }
    var region by remember { mutableStateOf(existing?.region ?: "us-east-1") }
    var bucket by remember { mutableStateOf(existing?.share ?: "") }
    var access by remember { mutableStateOf(existing?.user ?: "") }
    var secret by remember { mutableStateOf("") }
    val g = LocalGyd.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add S3 storage") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (existing == null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { p ->
                        FilterChip(selected = preset == p, onClick = { preset = p; endpoint = "" }, label = { Text(p, fontSize = 12.sp) })
                    }
                }
                OutlinedTextField(title, { title = it }, label = { Text("Name to show") }, singleLine = true)
                OutlinedTextField(region, { region = it.trim() }, label = { Text("Region (auto for R2)") }, singleLine = true)
                OutlinedTextField(endpoint, { endpoint = it.trim() }, singleLine = true,
                    label = { Text("Address (blank fills it from the region)") },
                    placeholder = { Text(S3Fs.presets[preset] ?: "", fontSize = 12.sp) })
                OutlinedTextField(bucket, { bucket = it.trim() }, label = { Text("Bucket") }, singleLine = true)
                OutlinedTextField(access, { access = it.trim() }, label = { Text("Access key ID") }, singleLine = true)
                OutlinedTextField(secret, { secret = it.trim() }, label = { Text(if (existing != null) "Secret key (blank keeps the saved one)" else "Secret key") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                Text("For Cloudflare R2, put your account ID in the address: ACCOUNT.r2.cloudflarestorage.com. Keys are kept encrypted on this phone.", color = g.muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = bucket.isNotBlank() && access.isNotBlank() && (secret.isNotBlank() || existing != null), onClick = {
                val host = endpoint.ifBlank { (S3Fs.presets[preset] ?: "").replace("{region}", region) }
                val base = existing ?: Connection(kind = FsKind.S3, title = "")
                onSave(base.copy(
                    title = title.ifBlank { "$bucket · ${if (existing == null) preset else "S3"}" }, host = host, share = bucket, region = region, user = access,
                    sealedSecret = if (secret.isNotEmpty()) SecretBox.seal(secret) else base.sealedSecret,
                ))
            }) { Text("Connect") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
