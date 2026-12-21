package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.gyd.DocFiler
import com.gydlab.gydfile.gyd.GydLink
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Gap
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.date
import com.gydlab.gydfile.ui.openEntry
import com.gydlab.gydfile.ui.theme.LocalGyd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Phase 3: documents filed with what GydCore remembers. Suggestions to file or skip, filed
 * documents (open, set a warranty), and warranties with how long is left.
 */
@Composable
fun FiledScreen(nav: Nav) {
    val ctx = LocalContext.current
    val app = GydFileApp.app
    val g = LocalGyd.current
    val scope = rememberCoroutineScope()
    val entries by DocFiler.entries.collectAsState()
    var linked by remember { mutableStateOf<Boolean?>(null) }
    var on by remember { mutableStateOf(DocFiler.on) }
    var auto by remember { mutableStateOf(DocFiler.auto) }
    var scanning by remember { mutableStateOf(false) }
    var warrantyFor by remember { mutableStateOf<DocFiler.Entry?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { DocFiler.load(ctx); linked = GydLink.available(ctx) }
    }

    fun open(e: DocFiler.Entry) {
        val f = File(e.path)
        if (f.exists()) openEntry(nav, scope, app.locations.internal, VEntry(f.name, f.path, false, f.length(), f.lastModified()))
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Filed documents", onBack = { nav.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            when (linked) {
                false -> Card {
                    Text(
                        if (!GydLink.supported()) "Filing with GydCore needs Android 12 or newer."
                        else "GydCore isn't installed, or isn't set up yet. GydFile files receipts, tickets and invoices with what GydCore remembers.",
                        color = g.muted,
                    )
                }
                else -> Card {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("File documents", fontWeight = FontWeight.SemiBold)
                                Text("Receipts, invoices, e-tickets and payment screenshots from Download and Screenshots, matched to purchases, bookings and payments in GydCore", color = g.muted, fontSize = 12.5.sp)
                            }
                            Switch(on, { on = it; DocFiler.on = it })
                        }
                        if (on) Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("File automatically", fontWeight = FontWeight.SemiBold)
                                Text("Off: GydFile asks first. Every filing can be undone from Activity.", color = g.muted, fontSize = 12.5.sp)
                            }
                            Switch(auto, { auto = it; DocFiler.auto = it })
                        }
                        if (on) OutlinedButton(enabled = !scanning, onClick = {
                            scanning = true
                            scope.launch {
                                val n = withContext(Dispatchers.IO) { DocFiler.scan(ctx, days = 14) }
                                note = if (n == 0) "Nothing new to file." else "$n new ${if (n == 1) "match" else "matches"}."
                                scanning = false
                            }
                        }) { Text(if (scanning) "Looking…" else "Look now") }
                        note?.let { Text(it, color = g.muted, fontSize = 12.5.sp) }
                    }
                }
            }

            val suggested = entries.filter { it.state == DocFiler.State.SUGGESTED && File(it.path).exists() }
            val filed = entries.filter { it.state == DocFiler.State.FILED }.sortedByDescending { it.seenAt }
            val warranties = filed.filter { it.warrantyEnds != null }.sortedBy { it.warrantyEnds }

            if (suggested.isNotEmpty()) {
                Section("To file")
                suggested.forEach { e ->
                    Card(Modifier.padding(bottom = 8.dp)) {
                        Column {
                            Text(e.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { open(e) })
                            Text("With ${e.itemTitle}", fontSize = 13.sp)
                            Text("Why: ${e.reasons.joinToString(", ")}", color = g.muted, fontSize = 12.sp)
                            e.warrantyMonths?.let { Text("$it months warranty found", color = g.ok, fontSize = 12.5.sp) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { scope.launch { DocFiler.file(ctx, e.path) } }) { Text("File in ${e.folder.substringAfter("Gyd/")}") }
                                OutlinedButton(onClick = { scope.launch { DocFiler.skip(ctx, e.path) } }) { Text("Skip") }
                            }
                        }
                    }
                }
            }

            if (warranties.isNotEmpty()) {
                Section("Warranties")
                val now = System.currentTimeMillis()
                warranties.forEach { e ->
                    val days = ((e.warrantyEnds!! - now) / 86_400_000L).toInt()
                    Card(Modifier.padding(bottom = 8.dp).clickable { warrantyFor = e }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(e.itemTitle, fontWeight = FontWeight.SemiBold)
                                Text("${e.warrantyMonths} months · ends ${date(e.warrantyEnds)}", color = g.muted, fontSize = 12.5.sp)
                            }
                            Text(
                                when { days < 0 -> "Ended"; days <= 30 -> "$days days left"; else -> "${days / 30} months left" },
                                color = if (days in 0..30) g.warn else g.muted, fontSize = 12.5.sp,
                            )
                        }
                    }
                }
            }

            Section("Filed")
            if (filed.isEmpty()) Empty("Nothing filed yet")
            filed.forEach { e ->
                Card(Modifier.padding(bottom = 8.dp).clickable { open(e) }) {
                    Column {
                        Text(e.name, fontWeight = FontWeight.SemiBold)
                        Text("${e.itemTitle} · Documents/${e.folder}", color = g.muted, fontSize = 12.5.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                e.warrantyEnds?.let { "Warranty to ${date(it)}" } ?: "No warranty",
                                fontSize = 12.5.sp, modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { warrantyFor = e }) { Text("Warranty…") }
                        }
                    }
                }
            }
            Gap(24)
        }
    }

    warrantyFor?.let { e ->
        val choices = listOf(6 to "6 months", 12 to "1 year", 24 to "2 years", 36 to "3 years", 60 to "5 years")
        AlertDialog(
            onDismissRequest = { warrantyFor = null },
            title = { Text("Warranty for ${e.itemTitle}") },
            text = {
                Column {
                    Text("From the purchase date${if (e.itemTs > 0) ", ${date(e.itemTs)}" else ""}. GydCore reminds you before it ends.", color = g.muted, fontSize = 13.sp)
                    Spacer(Modifier.width(4.dp))
                    choices.forEach { (m, label) ->
                        TextButton(onClick = { scope.launch { DocFiler.setWarranty(ctx, e.path, m) }; warrantyFor = null }, modifier = Modifier.fillMaxWidth()) {
                            Text(label + if (e.warrantyMonths == m) "  ✓" else "")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { scope.launch { DocFiler.setWarranty(ctx, e.path, null) }; warrantyFor = null }) { Text("No warranty") }
            },
            dismissButton = { TextButton(onClick = { warrantyFor = null }) { Text("Cancel") } },
        )
    }
}
