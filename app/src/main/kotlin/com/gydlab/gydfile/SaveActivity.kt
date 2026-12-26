package com.gydlab.gydfile

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.ui.theme.GydTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Where "Save to GydFile" can put shared files. */
enum class SaveTarget(val label: String, val note: String) {
    DOWNLOAD("Download", "GydFile checks receipts and tickets here and offers to file them"),
    SAVED("Documents/GydFile/Saved", "Kept apart from your downloads"),
}

/** Names for saved copies: no folder parts, and a number when the name is taken. */
object SaveNames {
    fun clean(name: String?, fallback: String): String {
        val n = name?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
        return (n ?: fallback).replace(Regex("""[\u0000-\u001f:*?"<>|]"""), "_").take(120)
    }

    fun free(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        var i = 2
        while (taken(VPaths.numbered(name, i))) i++
        return VPaths.numbered(name, i)
    }
}

/**
 * "Save to GydFile" in any app's share menu: copies the shared files (a PDF from WhatsApp, a
 * photo, a ticket from Gmail) into Download or Documents/GydFile/Saved. Files saved to Download
 * go through GydFile's receipt check, so a bill or ticket can be filed with what GydCore remembers.
 */
class SaveActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = sharedUris(intent)
        val names = uris.mapIndexed { i, u -> SaveNames.clean(displayName(u), "Shared file ${i + 1}") }
        val allowed = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
        setContent {
            GydTheme {
                var target by remember { mutableStateOf(SaveTarget.DOWNLOAD) }
                var busy by remember { mutableStateOf(false) }
                when {
                    uris.isEmpty() -> AlertDialog(
                        onDismissRequest = { finish() },
                        title = { Text("Nothing to save") },
                        text = { Text("The app didn't share a file GydFile can read.") },
                        confirmButton = { TextButton(onClick = { finish() }) { Text("Close") } },
                    )
                    !allowed -> AlertDialog(
                        onDismissRequest = { finish() },
                        title = { Text("Allow GydFile to save files") },
                        text = { Text("GydFile needs access to all files to save into Download and Documents. Turn it on, then share again.") },
                        confirmButton = {
                            TextButton(onClick = {
                                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) }
                                finish()
                            }) { Text("Open settings") }
                        },
                        dismissButton = { TextButton(onClick = { finish() }) { Text("Cancel") } },
                    )
                    else -> AlertDialog(
                        onDismissRequest = { if (!busy) finish() },
                        title = { Text(if (names.size == 1) "Save to GydFile" else "Save ${names.size} files to GydFile") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(names.take(3).joinToString("\n") + if (names.size > 3) "\nand ${names.size - 3} more" else "", style = MaterialTheme.typography.bodyMedium)
                                SaveTarget.entries.forEach { t ->
                                    androidx.compose.foundation.layout.Row(
                                        Modifier.selectable(selected = target == t, role = Role.RadioButton) { target = t },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(selected = target == t, onClick = null, modifier = Modifier.padding(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(t.label)
                                            Text(t.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch { save(uris, names, target) }
                            }) { Text(if (busy) "Saving…" else "Save") }
                        },
                        dismissButton = { TextButton(enabled = !busy, onClick = { finish() }) { Text("Cancel") } },
                    )
                }
            }
        }
    }

    private suspend fun save(uris: List<Uri>, names: List<String>, target: SaveTarget) {
        val dir = when (target) {
            SaveTarget.DOWNLOAD -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            SaveTarget.SAVED -> File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "GydFile/Saved")
        }
        val saved = withContext(Dispatchers.IO) {
            dir.mkdirs()
            uris.zip(names).count { (u, n) ->
                runCatching {
                    val dest = File(dir, SaveNames.free(n) { File(dir, it).exists() })
                    contentResolver.openInputStream(u)!!.use { input -> dest.outputStream().use { input.copyTo(it) } }
                    true
                }.getOrDefault(false)
            }
        }
        val failed = uris.size - saved
        Toast.makeText(
            this,
            when {
                failed == 0 -> "Saved to ${target.label}"
                saved == 0 -> "Couldn't save. The app may not let others read this file."
                else -> "Saved $saved, couldn't save $failed"
            },
            Toast.LENGTH_LONG,
        ).show()
        // Receipts and tickets saved to Download: look for a match in GydCore now, not at the next check.
        if (target == SaveTarget.DOWNLOAD && saved > 0 && com.gydlab.gydfile.gyd.DocFiler.on) {
            GydFileApp.app.scope.launch { runCatching { com.gydlab.gydfile.gyd.DocFiler.scan(applicationContext, days = 1) } }
        }
        finish()
    }

    private fun sharedUris(i: Intent?): List<Uri> = when (i?.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM),
        )
        Intent.ACTION_SEND_MULTIPLE -> (
            if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        ).orEmpty()
        else -> emptyList()
    }.filter { it.scheme == "content" }

    private fun displayName(u: Uri): String? = runCatching {
        contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
