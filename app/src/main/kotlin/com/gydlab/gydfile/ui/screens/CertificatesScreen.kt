package com.gydlab.gydfile.ui.screens

import android.os.Environment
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.sign.Certificates
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.data.SavedCert
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.date
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The person's signing certificates for PDFs: make one, bring one in, share the public part, back up, remove. */
@Composable
fun CertificatesScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    val certs by app.certs.all.collectAsState()
    var make by remember { mutableStateOf(false) }
    var imported by remember { mutableStateOf<ByteArray?>(null) }
    var removing by remember { mutableStateOf<SavedCert?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.task("Couldn't read that file") {
            val bytes = app.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            withContext(Dispatchers.Main) { imported = bytes }
        }
    }

    fun saveTo(dirName: String, name: String, bytes: ByteArray): File {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), dirName).apply { mkdirs() }
        var f = File(dir, name); var n = 2
        while (f.exists()) f = File(dir, VPaths.numbered(name, n++))
        f.writeBytes(bytes); announce(f); return f
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Signing certificates", onBack = { nav.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Card {
                Column {
                    Text("Sign PDFs the way Adobe Acrobat does", fontWeight = FontWeight.SemiBold)
                    Text("A certificate proves who signed and that the PDF hasn't changed since. Adobe Reader shows a green tick only for certificates " +
                        "from authorities it already trusts. A certificate you make here signs properly, but readers see \"identity unknown\" " +
                        "until they add your public certificate to their trusted list. Certificates kept on a USB token can't be used from a phone; " +
                        "a .p12 or .pfx file can.", color = g.muted, fontSize = 12.5.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { make = true }) { Text("Make my own") }
                        OutlinedButton(onClick = { pick.launch(arrayOf("application/x-pkcs12", "application/octet-stream", "*/*")) }) { Text("Bring in .p12 / .pfx") }
                    }
                }
            }
            Section("Your certificates")
            if (certs.isEmpty()) Text("None yet.", color = g.muted, modifier = Modifier.padding(8.dp))
            certs.forEach { c ->
                Card(Modifier.padding(vertical = 4.dp)) {
                    Column {
                        Text(c.name, fontWeight = FontWeight.SemiBold)
                        c.email?.let { Text(it, fontSize = 13.sp) }
                        Text((if (c.selfSigned) "Made on this phone" else "Issued by ${c.issuer}") + " · valid until ${date(c.validUntil)}" +
                            if (c.validUntil < System.currentTimeMillis()) " (ran out)" else "", color = g.muted, fontSize = 12.sp)
                        Row {
                            TextButton(onClick = {
                                scope.task("Couldn't share it") {
                                    val f = File(app.cacheDir, "${c.name.replace(Regex("[^A-Za-z0-9 ._-]"), "_")}.cer").apply { writeBytes(app.certs.publicCert(c.id)) }
                                    withContext(Dispatchers.Main) { app.openWith.share(listOf(f)) }
                                }
                            }) { Text("Share public part") }
                            TextButton(onClick = {
                                scope.task("Couldn't save the backup") {
                                    val f = saveTo("GydFile", "${c.name.replace(Regex("[^A-Za-z0-9 ._-]"), "_")}.p12", app.certs.backup(c.id))
                                    withContext(Dispatchers.Main) { toast("Backup saved in Download/GydFile as ${f.name}. It opens only with your password.") }
                                }
                            }) { Text("Back up") }
                            TextButton(onClick = { removing = c }) { Text("Remove") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (make) MakeCertificate(onDismiss = { make = false }) { name, email, org, years, pw ->
        make = false
        scope.task("Couldn't make the certificate") {
            val p12 = Certificates.makeOwn(name, email, org, years, pw.toCharArray())
            app.certs.add(p12, pw.toCharArray(), madeHere = true)
            withContext(Dispatchers.Main) { toast("Certificate made for $name") }
        }
    }
    imported?.let { bytes ->
        var pw by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { imported = null }, title = { Text("Certificate password") }, text = {
            Column {
                Text("Type the password that came with this certificate file.", fontSize = 14.sp)
                PasswordField(pw, { pw = it; err = null })
                err?.let { Text(it, color = g.warn, fontSize = 13.sp) }
            }
        }, confirmButton = {
            TextButton(enabled = pw.isNotEmpty(), onClick = {
                scope.task("Couldn't add it") {
                    val r = runCatching { app.certs.add(bytes, pw.toCharArray()) }
                    withContext(Dispatchers.Main) { r.onSuccess { imported = null; toast("Added ${it.name}") }.onFailure { err = it.message } }
                }
            }) { Text("Add") }
        }, dismissButton = { TextButton(onClick = { imported = null }) { Text("Cancel") } })
    }
    removing?.let { c ->
        ConfirmDialog("Remove ${c.name}?", "PDFs you already signed stay signed. If this certificate came from elsewhere, keep your own copy of the file." +
            if (c.madeHere) " It was made on this phone, so it can't be made again: back it up first if you'll need it." else "", "Remove", { removing = null }) {
            app.certs.remove(c.id); removing = null
        }
    }
}

@Composable
private fun MakeCertificate(onDismiss: () -> Unit, onMake: (String, String, String, Int, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var org by remember { mutableStateOf("") }
    var years by remember { mutableIntStateOf(3) }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val ok = name.isNotBlank() && pw.length >= 6 && pw == pw2
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Make my own certificate") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name, { name = it }, label = { Text("Your name, as it should appear") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(email, { email = it }, label = { Text("Email (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(org, { org = it }, label = { Text("Company (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                listOf(1, 3, 5).forEach { y -> FilterChip(years == y, { years = y }, { Text("$y year" + if (y > 1) "s" else "") }) }
            }
            PasswordField(pw, { pw = it }, "Password (6 or more characters)")
            PasswordField(pw2, { pw2 = it }, "Password again")
            if (pw2.isNotEmpty() && pw != pw2) Text("The passwords don't match.", color = LocalGyd.current.warn, fontSize = 12.sp)
            Text("You'll type this password each time you sign. GydFile can't recover it.", color = LocalGyd.current.muted, fontSize = 12.sp)
        }
    }, confirmButton = { TextButton(enabled = ok, onClick = { onMake(name.trim(), email.trim(), org.trim(), years, pw) }) { Text("Make it") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
