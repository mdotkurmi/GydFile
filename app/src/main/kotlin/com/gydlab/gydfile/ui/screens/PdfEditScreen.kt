@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.gydlab.gydfile.ui.screens

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.sign.Identity
import com.gydlab.gydfile.data.PdfField
import com.gydlab.gydfile.data.PdfOps
import com.gydlab.gydfile.data.PdfSignatureInfo
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.date
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class PdfMode(val label: String, val hint: String) {
    LOOK("Look", "Pick a tool below. Every change can be undone until you save."),
    TEXT("Add text", "Tap the page where the text should start."),
    SIGN("Signature", "Tap the page where your signature goes."),
    COVER("White-out", "Drag across what you want to cover with white."),
    MARK("Highlight", "Drag across the text to highlight it."),
    FORM("Fill form", "Fill the boxes, then tap Apply."),
    PAGES("Pages", "Turn, move or delete pages, or add pages from another PDF."),
}

private class Stamp(val id: Identity, val reason: String, val location: String, val drawn: Boolean)

/** A signature or stamp waiting to be placed: shown on the page, can be dragged, then placed with a tap on Place. */
private data class Placing(val page: Int, val fx: Float, val fy: Float, val width: Float, val aspect: Float, val stamp: Boolean)

/** GydFile's own PDF editor: text, a drawn signature, white-out, highlight, forms, pages, and signing with a certificate. */
@Composable
fun PdfEditScreen(nav: Nav, s: Screen.PdfEdit) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    val work = remember { File(app.cacheDir, "pdf-edit").apply { deleteRecursively(); mkdirs() } }
    var current by remember { mutableStateOf<File?>(null) }
    val history = remember { mutableStateListOf<File>() }
    var version by remember { mutableIntStateOf(0) }
    var mode by remember { mutableStateOf(PdfMode.LOOK) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    var existing by remember { mutableStateOf<List<PdfSignatureInfo>>(emptyList()) }
    var textAt by remember { mutableStateOf<Triple<Int, Float, Float>?>(null) }
    var pad by remember { mutableStateOf(false) }
    var mySig by remember { mutableStateOf(loadSignature()) }
    var sigWidth by remember { mutableFloatStateOf(0.3f) }
    var fields by remember { mutableStateOf<List<PdfField>?>(null) }
    var signDialog by remember { mutableStateOf(false) }
    var stamp by remember { mutableStateOf<Stamp?>(null) }
    var leave by remember { mutableStateOf(false) }
    var placing by remember { mutableStateOf<Placing?>(null) }

    LaunchedEffect(s) {
        withContext(Dispatchers.IO) {
            runCatching {
                val fs = app.locations.get(s.fsId) ?: throw IllegalStateException("This place isn't connected")
                val f = app.materializer.local(fs, s.entry)
                val start = File(work, "v0.pdf"); f.copyTo(start, overwrite = true)
                PdfOps.pageCount(start)
                existing = PdfOps.signatures(start)
                current = start
            }.onFailure { failed = it.message ?: "Couldn't open this PDF" }
        }
    }

    fun step(what: String, op: (File, File) -> Unit) {
        val src = current ?: return
        busy = true
        scope.task("Couldn't $what") {
            try {
                val dst = File(work, "v${System.nanoTime()}.pdf")
                op(src, dst)
                withContext(Dispatchers.Main) { history.add(src); current = dst; version++ }
            } finally { busy = false }
        }
    }

    fun undo() { if (history.isNotEmpty()) { current = history.removeAt(history.lastIndex); version++ } }

    fun saveCopy(then: () -> Unit = {}) {
        val f = current ?: return
        busy = true
        scope.task("Couldn't save") {
            try {
                val out = editOutput(s.fsId, s.entry, "edited", "pdf")
                f.copyTo(out); announce(out)
                withContext(Dispatchers.Main) { history.clear(); toast("Saved as ${out.name}"); then() }
            } finally { busy = false }
        }
    }

    val append = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) step("add the pages") { src, dst ->
            val other = File(work, "other-${System.nanoTime()}.pdf")
            app.contentResolver.openInputStream(uri)!!.use { i -> other.outputStream().use { i.copyTo(it) } }
            PdfOps.append(src, other, dst); other.delete()
        }
    }

    fun placeStamp(page: Int, fx: Float, fy: Float) {
        val st = stamp
        if (st != null) {
            val src = current ?: return
            stamp = null; busy = true
            scope.task("Couldn't sign") {
                try {
                    val out = editOutput(s.fsId, s.entry, "signed", "pdf")
                    PdfOps.sign(src, out, st.id, page, fx, fy, st.reason, st.location, if (st.drawn) mySig else null, work)
                    announce(out)
                    withContext(Dispatchers.Main) {
                        history.clear()
                        toast("Signed by ${st.id.name} and saved as ${out.name}")
                        // Show the signed copy, so the stamp can be seen straight away.
                        nav.replace(Screen.View("local", com.gydlab.gydfile.core.vfs.VEntry(out.name, out.path, false, out.length(), out.lastModified())))
                    }
                } finally { busy = false }
            }
        }
    }

    fun onTap(page: Int, fx: Float, fy: Float) {
        if (stamp != null) { placing = Placing(page, fx, fy, 0.42f, 3.2f, stamp = true); return }
        when (mode) {
            PdfMode.TEXT -> textAt = Triple(page, fx, fy)
            PdfMode.SIGN -> mySig?.let { b -> placing = Placing(page, fx, fy, sigWidth, b.width.toFloat() / b.height, stamp = false) } ?: run { pad = true }
            else -> {}
        }
    }

    fun confirmPlace() {
        val pl = placing ?: return
        placing = null
        if (pl.stamp) placeStamp(pl.page, pl.fx, pl.fy)
        else mySig?.let { b -> step("place the signature") { a, d -> PdfOps.addImage(a, d, pl.page, pl.fx, pl.fy, pl.width, b) } }
    }

    fun onDrag(page: Int, a: Offset, b: Offset) {
        when (mode) {
            PdfMode.COVER -> step("cover it") { x, y -> PdfOps.addBox(x, y, page, a.x, a.y, b.x, b.y, 0xFFFFFF, 1f) }
            PdfMode.MARK -> step("highlight it") { x, y -> PdfOps.addBox(x, y, page, a.x, a.y, b.x, b.y, 0xFFE81A, 0.35f) }
            else -> {}
        }
    }

    BackHandler(enabled = history.isNotEmpty()) { leave = true }

    Column(Modifier.fillMaxSize()) {
        Bar("Edit ${s.entry.name}", onBack = { if (history.isNotEmpty()) leave = true else nav.back() }) {
            TextButton(enabled = history.isNotEmpty() && !busy, onClick = { undo() }) { Text("Undo") }
            TextButton(enabled = current != null && !busy, onClick = { signDialog = true }) { Text("Sign") }
            TextButton(enabled = history.isNotEmpty() && !busy, onClick = { saveCopy() }) { Text("Save") }
        }
        failed?.let { Empty(it); return@Column }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val st = stamp
        Card(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Column {
                val pl = placing
                if (pl != null) {
                    Text("Drag the box to where it should go. Pinch to zoom for a closer look.", fontSize = 13.sp)
                    if (!pl.stamp) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Size", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                        Slider(pl.width, { placing = pl.copy(width = it); sigWidth = it }, valueRange = 0.08f..0.6f, modifier = Modifier.weight(1f))
                    }
                    Row {
                        TextButton(onClick = { placing = null }) { Text("Cancel") }
                        androidx.compose.material3.Button(onClick = { confirmPlace() }) { Text(if (pl.stamp) "Sign here" else "Place here") }
                    }
                } else
                Text(if (st != null) "Tap the page where the signature stamp goes. It will be signed by ${st.id.name}." else mode.hint, fontSize = 13.sp)
                if (existing.isNotEmpty() && st == null) Text("Already signed by ${existing.joinToString { it.name ?: "someone" }}. Any change shows that signature as broken in Adobe Reader.",
                    color = g.warn, fontSize = 12.sp)
                if (st != null && placing == null) TextButton(onClick = { stamp = null }) { Text("Cancel signing") }
            }
        }
        if (mode == PdfMode.SIGN && st == null) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            mySig?.let { Image(it.asImageBitmap(), "Your signature", Modifier.size(72.dp, 36.dp)) }
            Text("Size", Modifier.padding(horizontal = 8.dp), fontSize = 13.sp)
            Slider(sigWidth, { sigWidth = it }, valueRange = 0.12f..0.6f, modifier = Modifier.weight(1f))
            TextButton(onClick = { pad = true }) { Text(if (mySig == null) "Draw" else "Draw again") }
        }
        if (mode == PdfMode.PAGES) OutlinedButton(onClick = { append.launch(arrayOf("application/pdf")) }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Add pages from another PDF") }

        val file = current
        Box(Modifier.weight(1f).fillMaxWidth().background(g.line)) {
            if (file == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else EditablePages(file, version, mode, st != null, placing, mySig, { placing = it }, ::onTap, ::onDrag,
                onTurn = { p -> step("turn the page") { a, b -> PdfOps.turnPage(a, b, p) } },
                onMove = { p, to -> step("move the page") { a, b -> PdfOps.movePage(a, b, p, to) } },
                onDelete = { p -> step("delete the page") { a, b -> PdfOps.deletePage(a, b, p) } })
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PdfMode.entries.forEach { m ->
                FilterChip(mode == m, {
                    mode = m
                    if (m == PdfMode.FORM) current?.let { f -> scope.task("Couldn't read the form") { val l = PdfOps.fields(f); withContext(Dispatchers.Main) { if (l.isEmpty()) { toast("This PDF has no form boxes"); mode = PdfMode.LOOK } else fields = l } } }
                    if (m == PdfMode.SIGN && mySig == null) pad = true
                }, { Text(m.label) })
            }
        }
    }

    textAt?.let { (page, fx, fy) -> TextToAdd(onDismiss = { textAt = null }) { text, size, color ->
        textAt = null
        step("add the text") { a, b -> PdfOps.addText(a, b, page, fx, fy, text, size, color) }
    } }
    if (pad) SignaturePad(onDismiss = { pad = false }) { b -> pad = false; mySig = b }
    fields?.let { list -> FormDialog(list, onDismiss = { fields = null; mode = PdfMode.LOOK }) { values, flatten ->
        fields = null; mode = PdfMode.LOOK
        step("fill the form") { a, b -> PdfOps.fill(a, b, values, flatten) }
    } }
    if (signDialog) SignWithCertificate(nav, hasDrawn = mySig != null, onDismiss = { signDialog = false }) { st2 -> signDialog = false; stamp = st2 }
    if (leave) ConfirmDialog("Leave without saving?", "Your changes to this PDF haven't been saved.", "Leave", { leave = false }) { leave = false; history.clear(); nav.back() }
}

@Composable
private fun EditablePages(file: File, version: Int, mode: PdfMode, signing: Boolean, placing: Placing?, sig: Bitmap?, onMovePlacing: (Placing) -> Unit,
                          onTap: (Int, Float, Float) -> Unit, onDrag: (Int, Offset, Offset) -> Unit,
                          onTurn: (Int) -> Unit, onMove: (Int, Int) -> Unit, onDelete: (Int) -> Unit) {
    val src = remember(version) { com.gydlab.gydfile.ui.viewers.PdfSource(file) }
    DisposableEffect(src) { onDispose { src.close() } }
    if (src.error != null) { Empty("Couldn't show this PDF: ${src.error}"); return }
    val count = src.pageCount
    com.gydlab.gydfile.ui.viewers.PinchZoom(Modifier.fillMaxSize()) { scale ->
        val width = com.gydlab.gydfile.ui.viewers.pdfRenderWidth(scale)
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp)) {
            items((0 until count).toList(), key = { "$version-$it" }) { i ->
                Column {
                    EditablePage(src, i, width, mode, signing, placing?.takeIf { it.page == i }, sig, onMovePlacing, onTap, onDrag)
                    if (mode == PdfMode.PAGES) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Page ${i + 1}", Modifier.weight(1f), fontSize = 13.sp)
                        TextButton(onClick = { onTurn(i) }) { Text("Turn") }
                        TextButton(enabled = i > 0, onClick = { onMove(i, i - 1) }) { Text("Up") }
                        TextButton(enabled = i < count - 1, onClick = { onMove(i, i + 1) }) { Text("Down") }
                        TextButton(enabled = count > 1, onClick = { onDelete(i) }) { Text("Delete") }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditablePage(src: com.gydlab.gydfile.ui.viewers.PdfSource, i: Int, width: Int, mode: PdfMode, signing: Boolean, placing: Placing?, sig: Bitmap?,
                         onMovePlacing: (Placing) -> Unit, onTap: (Int, Float, Float) -> Unit, onDrag: (Int, Offset, Offset) -> Unit) {
    val aspect = remember(src, i) { src.aspect(i) }
    val bmp by produceState<Bitmap?>(null, src, i, width) { value = withContext(Dispatchers.IO) { src.render(i, width) } }
    val latest by androidx.compose.runtime.rememberUpdatedState(placing)
    var dragA by remember { mutableStateOf<Offset?>(null) }
    var dragB by remember { mutableStateOf<Offset?>(null) }
    val tapping = placing == null && (signing || mode == PdfMode.TEXT || mode == PdfMode.SIGN)
    val dragging = placing == null && !signing && (mode == PdfMode.COVER || mode == PdfMode.MARK)
    val b = bmp
    Box(Modifier.fillMaxWidth().aspectRatio(b?.let { it.width.toFloat() / it.height } ?: aspect).background(Color.White)) {
        if (b != null) Image(b.asImageBitmap(), "Page ${i + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.fillMaxSize()
            .then(if (tapping) Modifier.pointerInput(mode, signing) { detectTapGestures { o -> onTap(i, o.x / size.width, o.y / size.height) } } else Modifier)
            .then(if (placing != null) Modifier.pointerInput(placing.page, placing.stamp) {
                // Drag the waiting signature to where it should go.
                var start: Placing = placing
                detectDragGestures(onDragStart = { latest?.let { start = it } }, onDrag = { ch, d ->
                    ch.consume()
                    start = start.copy(fx = (start.fx + d.x / size.width).coerceIn(0f, 0.98f), fy = (start.fy + d.y / size.height).coerceIn(0f, 0.98f))
                    onMovePlacing(start)
                })
            } else Modifier)
            .then(if (dragging) Modifier.pointerInput(mode) {
                detectDragGestures(
                    onDragStart = { dragA = it; dragB = it },
                    onDrag = { ch, _ -> dragB = ch.position },
                    onDragEnd = {
                        val a = dragA; val e = dragB
                        if (a != null && e != null) onDrag(i, Offset(a.x / size.width, a.y / size.height), Offset(e.x / size.width, e.y / size.height))
                        dragA = null; dragB = null
                    },
                    onDragCancel = { dragA = null; dragB = null },
                )
            } else Modifier)) {
            val a = dragA; val e = dragB
            if (a != null && e != null) {
                val tl = Offset(minOf(a.x, e.x), minOf(a.y, e.y)); val sz = Size(kotlin.math.abs(e.x - a.x), kotlin.math.abs(e.y - a.y))
                drawRect(if (mode == PdfMode.MARK) Color(0x66FFE81A) else Color(0xCCFFFFFF), tl, sz)
                drawRect(Color(0xFF1E5EFF), tl, sz, style = Stroke(2f))
            }
            if (placing != null) {
                val w = placing.width * size.width
                val h = w / placing.aspect
                val tl = Offset(placing.fx * size.width, placing.fy * size.height)
                drawRect(Color(0x221E5EFF), tl, Size(w, h))
                if (!placing.stamp && sig != null) {
                    drawImage(sig.asImageBitmap(), dstOffset = androidx.compose.ui.unit.IntOffset(tl.x.toInt(), tl.y.toInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)))
                }
                drawRect(Color(0xFF1E5EFF), tl, Size(w, h), style = Stroke(3f))
            }
        }
    }
}

@Composable
private fun TextToAdd(onDismiss: () -> Unit, onOk: (String, Float, Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    var size by remember { mutableFloatStateOf(12f) }
    var color by remember { mutableIntStateOf(0x111522) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Add text") }, text = {
        Column {
            OutlinedTextField(text, { text = it }, label = { Text("Text") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Text("Size ${size.toInt()}", fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            Slider(size, { size = it }, valueRange = 7f..36f)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Black" to 0x111522, "Blue" to 0x1E3FAE, "Red" to 0xC92A2A).forEach { (n, c) -> FilterChip(color == c, { color = c }, { Text(n) }) }
            }
        }
    }, confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onOk(text, size, color) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun FormDialog(list: List<PdfField>, onDismiss: () -> Unit, onApply: (Map<String, String>, Boolean) -> Unit) {
    val values = remember { mutableStateMapOf<String, String>().apply { list.forEach { put(it.name, it.value) } } }
    var flatten by remember { mutableStateOf(false) }
    val editable = list.filter { !it.readOnly && it.kind in setOf(PdfField.Kind.TEXT, PdfField.Kind.CHECK, PdfField.Kind.CHOICE) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Fill the form") }, text = {
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
            if (editable.isEmpty()) Text("This form has no boxes GydFile can fill.")
            editable.forEach { f ->
                when (f.kind) {
                    PdfField.Kind.CHECK -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(values[f.name].orEmpty().isNotEmpty(), { values[f.name] = if (it) "yes" else "" })
                        Text(f.name.substringAfterLast('.'), fontSize = 14.sp)
                    }
                    else -> {
                        OutlinedTextField(values[f.name].orEmpty(), { values[f.name] = it }, label = { Text(f.name.substringAfterLast('.')) }, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp))
                        if (f.options.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            f.options.forEach { o -> FilterChip(values[f.name] == o, { values[f.name] = o }, { Text(o) }) }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(flatten, { flatten = it })
                Text("Lock the answers into the page (they can't be changed later)", fontSize = 13.sp)
            }
        }
    }, confirmButton = { TextButton(enabled = editable.isNotEmpty(), onClick = { onApply(values.toMap(), flatten) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun SignWithCertificate(nav: Nav, hasDrawn: Boolean, onDismiss: () -> Unit, onReady: (Stamp) -> Unit) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val certs by app.certs.all.collectAsState()
    var chosen by remember { mutableStateOf(certs.firstOrNull()?.id) }
    var password by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("I approve this document") }
    var location by remember { mutableStateOf("") }
    var drawn by remember { mutableStateOf(hasDrawn) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Sign with a certificate") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (certs.isEmpty()) Text("You have no signing certificate yet. Make your own, or bring in a .p12 or .pfx file.", fontSize = 14.sp)
            certs.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { chosen = c.id }) {
                    RadioButton(chosen == c.id, { chosen = c.id })
                    Column {
                        Text(c.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text((if (c.selfSigned) "Made on this phone" else "From ${c.issuer}") + " · valid until ${date(c.validUntil)}", color = LocalGyd.current.muted, fontSize = 12.sp)
                    }
                }
            }
            TextButton(onClick = { onDismiss(); nav.go(Screen.Certificates) }) { Text("Manage certificates") }
            if (certs.isNotEmpty()) {
                PasswordField(password, { password = it; error = null }, "Certificate password")
                OutlinedTextField(reason, { reason = it }, label = { Text("Reason") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(location, { location = it }, label = { Text("Place (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (hasDrawn) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(drawn, { drawn = it }); Text("Show my drawn signature in the stamp", fontSize = 13.sp) }
                error?.let { Text(it, color = LocalGyd.current.warn, fontSize = 13.sp) }
                Spacer(Modifier.height(4.dp))
                Text("Next you tap where the stamp goes. The signed copy is saved beside the original.", color = LocalGyd.current.muted, fontSize = 12.sp)
            }
        }
    }, confirmButton = {
        TextButton(enabled = chosen != null && password.isNotEmpty(), onClick = {
            val id = chosen ?: return@TextButton
            scope.task("Couldn't open the certificate") {
                val identity = runCatching { app.certs.open(id, password.toCharArray()) }
                withContext(Dispatchers.Main) {
                    identity.onSuccess { idn ->
                        if (idn.expired) error = "This certificate ran out on ${date(idn.validUntil.time)}. Signatures made with it show as not valid."
                        else onReady(Stamp(idn, reason.trim(), location.trim(), drawn && hasDrawn))
                    }.onFailure { error = it.message ?: "Wrong password" }
                }
            }
        }) { Text("Next") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
