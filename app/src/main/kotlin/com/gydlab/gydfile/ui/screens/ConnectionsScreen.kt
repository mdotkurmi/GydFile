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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import com.gydlab.gydfile.data.Connection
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
                        PlaceRow(fs.icon, MaterialTheme.colorScheme.primary, c.title, fs.kindName + if (c.host.isNotEmpty()) " · ${c.host}" else "",
                            trailing = { TextButton(onClick = { removing = c }) { Text("Remove") } }) {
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
                PlaceRow(GI.cloud, Color(0xFF8A4FD8), "OneDrive, Dropbox, Box, pCloud, MEGA, S3", "Coming in the next phase") { toast("These arrive in Phase 2") }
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

    (adding ?: editing?.kind)?.let { kind ->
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
    val name = when (kind) { FsKind.SMB -> "SMB share"; FsKind.SFTP -> "SFTP server"; FsKind.FTP -> "FTP server"; FsKind.WEBDAV -> "WebDAV"; else -> "Server" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add $name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Name to show") }, singleLine = true)
                OutlinedTextField(host, { host = it }, label = { Text(if (kind == FsKind.WEBDAV) "Address (https://…)" else "Server address or IP") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (kind == FsKind.SFTP || kind == FsKind.FTP) OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("Port (blank for the usual one)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (kind == FsKind.SMB) OutlinedTextField(share, { share = it }, label = { Text("Share name") }, singleLine = true)
                OutlinedTextField(user, { user = it }, label = { Text(if (kind == FsKind.SMB) "User (blank for guest)" else "User") }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text(if (existing != null) "Password (blank keeps the saved one)" else "Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
                if (kind == FsKind.SFTP) OutlinedTextField(key, { key = it }, label = { Text("Private key (optional, paste it)") }, minLines = 2, maxLines = 4)
                if (kind == FsKind.SFTP || kind == FsKind.FTP) OutlinedTextField(path, { path = it }, label = { Text("Start folder") }, singleLine = true)
                if (kind == FsKind.FTP) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(secure, { secure = it }); Text("Use FTPS (encrypted)") }
                Text("Passwords are kept encrypted on this phone.", color = LocalGyd.current.muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = host.isNotBlank() && (kind != FsKind.SMB || share.isNotBlank()), onClick = {
                val base = existing ?: Connection(kind = kind, title = "")
                onSave(base.copy(
                    title = title.ifBlank { if (kind == FsKind.SMB) "$share on $host" else host },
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
