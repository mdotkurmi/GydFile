package com.gydlab.gydfile.ui.screens

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vault.VaultCrypto
import com.gydlab.gydfile.core.vault.VaultKeys
import com.gydlab.gydfile.core.vfs.LocalFs
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.EntryRow
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import javax.crypto.SecretKey

/** The vault's files live in GydFile's private folder, encrypted with a key made from the person's PIN. */
object Vault {
    private val app get() = GydFileApp.app
    val dir: File get() = File(app.filesDir, "vault").apply { mkdirs() }
    val openDir: File get() = File(app.cacheDir, "vault-open").apply { mkdirs() }
    private val prefs get() = app.getSharedPreferences("vault", Context.MODE_PRIVATE)
    var key: SecretKey? = null; private set
    val isSetUp get() = prefs.contains("salt")

    fun setUp(pin: String) {
        val salt = VaultKeys.newSalt()
        val k = VaultKeys.fromPassword(pin.toCharArray(), salt)
        val check = ByteArrayOutputStream().also { VaultCrypto.encrypt(ByteArrayInputStream(ByteArray(0)), it, k, "gydfile-vault") }.toByteArray()
        prefs.edit().putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP)).putString("check", Base64.encodeToString(check, Base64.NO_WRAP)).apply()
        key = k
    }

    fun unlock(pin: String): Boolean {
        val salt = Base64.decode(prefs.getString("salt", ""), Base64.NO_WRAP)
        val k = VaultKeys.fromPassword(pin.toCharArray(), salt)
        val ok = runCatching { VaultCrypto.nameOf(ByteArrayInputStream(Base64.decode(prefs.getString("check", ""), Base64.NO_WRAP)), k) == "gydfile-vault" }.getOrDefault(false)
        if (ok) key = k
        return ok
    }

    fun lock() { key = null; openDir.deleteRecursively() }

    data class Item(val file: File, val name: String)

    fun items(): List<Item> {
        val k = key ?: return emptyList()
        return dir.listFiles().orEmpty().filter { it.name.endsWith(".gydv") }.mapNotNull { f ->
            runCatching { Item(f, f.inputStream().buffered().use { VaultCrypto.nameOf(it, k) }) }.getOrNull()
        }.sortedBy { it.name.lowercase() }
    }

    fun add(context: Context, uri: Uri): String {
        val k = key ?: throw IllegalStateException("The vault is locked")
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "file"
        val out = File(dir, UUID.randomUUID().toString() + ".gydv")
        try {
            context.contentResolver.openInputStream(uri)!!.buffered().use { i -> out.outputStream().buffered().use { o -> VaultCrypto.encrypt(i, o, k, name) } }
            // Read it back before the original may be removed.
            out.inputStream().buffered().use { VaultCrypto.decrypt(it, NullOut, k) }
        } catch (e: Exception) { out.delete(); throw e }
        return name
    }

    fun open(item: Item): File {
        val k = key ?: throw IllegalStateException("The vault is locked")
        val f = File(File(openDir, item.file.nameWithoutExtension).apply { mkdirs() }, item.name)
        if (!f.exists()) item.file.inputStream().buffered().use { i -> f.outputStream().buffered().use { o -> VaultCrypto.decrypt(i, o, k) } }
        return f
    }

    fun export(item: Item): File {
        val k = key ?: throw IllegalStateException("The vault is locked")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GydFile vault export").apply { mkdirs() }
        var f = File(dir, item.name); var n = 2
        while (f.exists()) f = File(dir, com.gydlab.gydfile.core.vfs.VPaths.numbered(item.name, n++))
        item.file.inputStream().buffered().use { i -> f.outputStream().buffered().use { o -> VaultCrypto.decrypt(i, o, k) } }
        return f
    }

    private object NullOut : java.io.OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }
}

@Composable
fun VaultScreen(nav: Nav) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    var unlocked by remember { mutableStateOf(Vault.key != null) }
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<Vault.Item>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var askDelete by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var removing by remember { mutableStateOf<Vault.Item?>(null) }
    var deleting by remember { mutableStateOf<Vault.Item?>(null) }

    LaunchedEffect(unlocked, tick) { if (unlocked) items = withContext(Dispatchers.IO) { Vault.items() } }
    DisposableEffect(Unit) { onDispose { if (nav.current !is Screen.View) Vault.lock() } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.task("Couldn't add to the vault") {
            try {
                uris.forEachIndexed { i, u -> busy = "Encrypting ${i + 1} of ${uris.size}…"; Vault.add(context, u) }
                askDelete = uris
            } finally { busy = null; tick++ }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Vault", onBack = { nav.back() }) { if (unlocked) TextButton(onClick = { Vault.lock(); unlocked = false; items = null }) { Text("Lock") } }
        if (!unlocked) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (Vault.isSetUp) "Enter your vault PIN" else "Choose a PIN for your vault", fontWeight = FontWeight.SemiBold)
                Text("Files in the vault are encrypted with a key made from this PIN and kept in GydFile's private folder. " +
                    "No one can open them without it, and that includes you: a forgotten PIN can't be recovered.", color = g.muted, fontSize = 12.5.sp)
                OutlinedTextField(pin, { pin = it }, label = { Text("PIN or password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                if (!Vault.isSetUp) OutlinedTextField(pin2, { pin2 = it }, label = { Text("Same again") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                Button(enabled = pin.length >= 4 && busy == null, onClick = {
                    scope.task("Couldn't open the vault") {
                        busy = "Checking…"
                        try {
                            if (!Vault.isSetUp) {
                                if (pin != pin2) { withContext(Dispatchers.Main) { toast("The two PINs don't match") }; return@task }
                                Vault.setUp(pin); unlocked = true
                            } else if (Vault.unlock(pin)) unlocked = true
                            else withContext(Dispatchers.Main) { toast("That PIN isn't right") }
                        } finally { busy = null; pin = ""; pin2 = "" }
                    }
                }) { Text(if (Vault.isSetUp) "Unlock" else "Make the vault") }
                Text("Use at least 4 characters; a longer one is much stronger.", color = g.muted, fontSize = 12.sp)
                busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
            return@Column
        }
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = busy == null, onClick = { picker.launch(arrayOf("*/*")) }) { Text("Add files") }
        }
        busy?.let { Text(it, Modifier.padding(14.dp), color = g.muted); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        val l = items
        when {
            l == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            l.isEmpty() -> Empty("The vault is empty. Add files to encrypt them here.")
            else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                item { Text("${l.size} files · ${Sizes.human(l.sumOf { it.file.length() })} · tap to open, hold for more", color = g.muted, fontSize = 12.5.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                items(l, key = { it.file.name }) { item ->
                    EntryRow(VEntry(item.name, item.file.path, false, item.file.length(), item.file.lastModified()), onLongClick = { removing = item }) {
                        scope.task("Couldn't open ${item.name}") {
                            val f = Vault.open(item)
                            withContext(Dispatchers.Main) { nav.go(Screen.View(GydFileApp.app.locations.internal.id, VEntry(f.name, f.path, false, f.length(), f.lastModified()))) }
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }

    if (askDelete.isNotEmpty()) {
        ConfirmDialog("Remove the originals?", "${askDelete.size} files are now encrypted in the vault. Remove the unencrypted originals from where they were?", "Remove", { askDelete = emptyList() }) {
            val list = askDelete; askDelete = emptyList()
            scope.task("Couldn't remove every original") {
                var n = 0
                list.forEach { u -> if (runCatching { DocumentsContract.deleteDocument(context.contentResolver, u) }.getOrDefault(false)) n++ }
                withContext(Dispatchers.Main) { toast(if (n == list.size) "Originals removed" else "Removed $n of ${list.size}; remove the rest in Files") }
            }
        }
    }
    removing?.let { item ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(item.name) },
            text = { Text("Take a decrypted copy out to Download, or delete it from the vault for good.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.task("Couldn't take it out") { val f = Vault.export(item); withContext(Dispatchers.Main) { toast("Saved to ${f.parentFile?.name}") } }
                }) { Text("Take out a copy") }
            },
            dismissButton = { TextButton(onClick = { removing = null; deleting = item }) { Text("Delete for good") } },
        )
    }
    deleting?.let { item ->
        ConfirmDialog("Delete ${item.name} for good?", "Vault files don't go to the recycle bin, so this can't be undone.", "Delete", { deleting = null }) {
            deleting = null; item.file.delete(); tick++
        }
    }
}
