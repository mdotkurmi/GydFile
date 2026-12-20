package com.gydlab.gydfile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.office.DocxEditor
import com.gydlab.gydfile.core.office.OfficeReader
import com.gydlab.gydfile.core.office.PptxEditor
import com.gydlab.gydfile.core.office.XlsxEditor
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private sealed interface OfficeDoc {
    class Word(val ed: DocxEditor) : OfficeDoc
    class Excel(val ed: XlsxEditor, val csv: Boolean) : OfficeDoc
    class Slides(val ed: PptxEditor) : OfficeDoc
}

/**
 * GydFile's Office editor. Word: change, add and delete paragraphs, bold, italic, underline,
 * size and alignment, find and replace. Excel (and CSV): a real grid with a formula bar, formulas
 * worked out as you type, inserting and deleting rows and columns. PowerPoint: change the words,
 * add and delete lines, copy, delete and move slides. The file's own look is kept, and a new copy
 * is saved beside the original.
 */
@Composable
fun OfficeEditScreen(nav: Nav, s: Screen.OfficeEdit) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    val ext = s.entry.name.substringAfterLast('.', "").lowercase()
    var doc by remember { mutableStateOf<OfficeDoc?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var changed by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var leave by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(s) {
        withContext(Dispatchers.IO) {
            runCatching {
                val fs = app.locations.get(s.fsId) ?: throw IllegalStateException("This place isn't connected")
                val f = app.materializer.local(fs, s.entry)
                val dir = File(app.cacheDir, "office-edit").apply { deleteRecursively(); mkdirs() }
                doc = when (ext) {
                    "docx" -> OfficeDoc.Word(DocxEditor.open(File(dir, "doc.docx").also { f.copyTo(it, true) }))
                    "xlsx" -> OfficeDoc.Excel(XlsxEditor.open(File(dir, "doc.xlsx").also { f.copyTo(it, true) }), csv = false)
                    "csv", "tsv" -> {
                        val work = File(dir, "doc.xlsx")
                        XlsxEditor.create(work, OfficeReader.csvRows(f))
                        OfficeDoc.Excel(XlsxEditor.open(work), csv = true)
                    }
                    "pptx" -> OfficeDoc.Slides(PptxEditor.open(File(dir, "doc.pptx").also { f.copyTo(it, true) }))
                    else -> throw IllegalStateException("GydFile can edit .docx, .xlsx, .csv and .pptx files. Older .doc, .xls and .ppt files can be viewed only.")
                }
            }.onFailure { failed = it.message ?: "Couldn't open this file" }
        }
    }

    fun save() {
        val d = doc ?: return
        saving = true
        scope.task("Couldn't save") {
            try {
                val out = editOutput(s.fsId, s.entry, "edited", ext)
                when (d) {
                    is OfficeDoc.Word -> d.ed.save(out)
                    is OfficeDoc.Excel -> if (d.csv) writeCsv(d.ed, out, if (ext == "tsv") '\t' else ',') else d.ed.save(out)
                    is OfficeDoc.Slides -> d.ed.save(out)
                }
                announce(out)
                withContext(Dispatchers.Main) { changed = false; toast("Saved as ${out.name}") }
            } finally { saving = false }
        }
    }

    fun edited() { changed = true; tick++ }

    BackHandler(enabled = changed) { leave = true }
    Column(Modifier.fillMaxSize()) {
        Bar("Edit ${s.entry.name}", onBack = { if (changed) leave = true else nav.back() }) {
            TextButton(enabled = changed && !saving, onClick = { save() }) { Text("Save copy") }
        }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        failed?.let { Empty(it); return@Column }
        when (val d = doc) {
            null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is OfficeDoc.Word -> WordEditor(d.ed, tick, ::edited)
            is OfficeDoc.Excel -> SheetEditor(d.ed, tick, ::edited)
            is OfficeDoc.Slides -> SlidesEditor(d.ed, tick, ::edited)
        }
    }
    if (leave) ConfirmDialog("Leave without saving?", "Your changes haven't been saved.", "Leave", { leave = false }) { leave = false; changed = false; nav.back() }
}

private fun writeCsv(ed: XlsxEditor, out: File, sep: Char) {
    val shown = ed.shown(0)
    val (rows, cols) = ed.extent(0)
    out.bufferedWriter().use { w ->
        for (r in 1..rows) {
            w.append((1..cols).joinToString(sep.toString()) { c ->
                val v = shown[XlsxEditor.colName(c) + r].orEmpty()
                if (v.any { it == sep || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
            }).append('\n')
        }
    }
}

// ---------- Word ----------

@Composable
private fun WordEditor(ed: DocxEditor, tick: Int, edited: () -> Unit) {
    val g = LocalGyd.current
    var editing by remember { mutableStateOf<Int?>(null) }
    var find by remember { mutableStateOf(false) }
    val texts = remember(tick) { ed.texts() }
    Column {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${ed.wordCount()} words · tap a paragraph to change it", Modifier.weight(1f), color = g.muted, fontSize = 12.sp)
            TextButton(onClick = { find = true }) { Text("Find and replace") }
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            itemsIndexed(texts, key = { i, _ -> "$tick-$i" }) { i, t ->
                val look = remember(tick, i) { ed.look(i) }
                val style = ed.style(i)
                val heading = style?.lowercase()?.let { it.startsWith("heading") || it == "title" } == true
                Column(Modifier.fillMaxWidth().clickable { editing = i }.padding(vertical = 6.dp)) {
                    if (ed.inTable(i)) Text("table", color = g.muted, fontSize = 11.sp)
                    Text(t.ifEmpty { "(empty line)" },
                        Modifier.fillMaxWidth(),
                        fontSize = (look.size ?: if (heading) 18f else 15f).coerceIn(9f, 30f).sp,
                        fontWeight = if (look.bold || heading) FontWeight.Bold else null,
                        fontStyle = if (look.italic) FontStyle.Italic else null,
                        textDecoration = if (look.underline) TextDecoration.Underline else null,
                        textAlign = when (look.align) { "center" -> TextAlign.Center; "right", "end" -> TextAlign.End; "both" -> TextAlign.Justify; else -> TextAlign.Start },
                        color = if (t.isEmpty()) g.muted else Color.Unspecified)
                }
            }
        }
    }
    editing?.let { i ->
        var text by remember(i, tick) { mutableStateOf(texts.getOrElse(i) { "" }) }
        var look by remember(i, tick) { mutableStateOf(ed.look(i)) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("Paragraph ${i + 1}") }, text = {
            Column {
                OutlinedTextField(text, { text = it }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(look.bold, { look = look.copy(bold = !look.bold) }, { Text("B", fontWeight = FontWeight.Bold) })
                    FilterChip(look.italic, { look = look.copy(italic = !look.italic) }, { Text("I", fontStyle = FontStyle.Italic) })
                    FilterChip(look.underline, { look = look.copy(underline = !look.underline) }, { Text("U", textDecoration = TextDecoration.Underline) })
                    listOf(null to "Size as is", 10f to "10", 12f to "12", 14f to "14", 18f to "18", 24f to "24").forEach { (v, n) ->
                        FilterChip(look.size == v, { look = look.copy(size = v) }, { Text(n) })
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(null to "Left", "center" to "Centre", "right" to "Right", "both" to "Justify").forEach { (v, n) ->
                        FilterChip(look.align == v || (v == null && look.align == "left"), { look = look.copy(align = v) }, { Text(n) })
                    }
                }
                Row {
                    TextButton(onClick = { ed.setText(i, text); ed.setLook(i, look); ed.insertAfter(i, ""); editing = null; edited() }) { Text("Add a line below") }
                    if (texts.size > 1) TextButton(onClick = { ed.delete(i); editing = null; edited() }) { Text("Delete") }
                }
            }
        }, confirmButton = {
            TextButton(onClick = {
                if (text != texts.getOrNull(i)) ed.setText(i, text)
                if (look != ed.look(i)) ed.setLook(i, look)
                editing = null; edited()
            }) { Text("Done") }
        }, dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
    }
    if (find) {
        var what by remember { mutableStateOf("") }
        var with by remember { mutableStateOf("") }
        var matchCase by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { find = false }, title = { Text("Find and replace") }, text = {
            Column {
                OutlinedTextField(what, { what = it }, label = { Text("Find") }, singleLine = true)
                OutlinedTextField(with, { with = it }, label = { Text("Replace with") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(matchCase, { matchCase = it }); Text("Match capitals", fontSize = 13.sp) }
                val hits = texts.count { it.contains(what, ignoreCase = !matchCase) }
                if (what.isNotEmpty()) Text("Found in $hits paragraph(s)", color = LocalGyd.current.muted, fontSize = 12.sp)
            }
        }, confirmButton = {
            TextButton(enabled = what.isNotEmpty(), onClick = { val n = ed.replaceAll(what, with, matchCase); find = false; if (n > 0) edited(); toast("Replaced in $n paragraph(s)") }) { Text("Replace all") }
        }, dismissButton = { TextButton(onClick = { find = false }) { Text("Cancel") } })
    }
}

// ---------- Excel and CSV ----------

private val cellW = 104.dp
private val cellH = 36.dp
private val headW = 44.dp

@Composable
private fun SheetEditor(ed: XlsxEditor, tick: Int, edited: () -> Unit) {
    val g = LocalGyd.current
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableIntStateOf(0) }
    var sel by remember { mutableStateOf("A1") }
    val shown = remember(tick, sheet) { ed.shown(sheet) }
    var input by remember(sel, tick, sheet) { mutableStateOf(ed.raw(sheet, sel)) }
    var menu by remember { mutableStateOf(false) }
    var goTo by remember { mutableStateOf(false) }
    val (usedRows, usedCols) = remember(tick, sheet) { ed.extent(sheet) }
    val (selCol, selRow) = remember(sel) { XlsxEditor.split(sel).let { XlsxEditor.colIndex(it.first) to it.second } }
    val cols = maxOf(usedCols + 3, selCol + 2, 8).coerceAtMost(200)
    val rows = maxOf(usedRows + 20, selRow + 10, 40).coerceAtMost(100_000)
    val list = rememberLazyListState()
    val h = rememberScrollState()

    fun commit(next: String? = null) {
        if (input != ed.raw(sheet, sel)) { ed.set(sheet, sel, input); edited() }
        next?.let { sel = it }
    }

    Column(Modifier.fillMaxSize()) {
        if (ed.sheetNames.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ed.sheetNames.forEachIndexed { i, n -> FilterChip(sheet == i, { commit(); sheet = i; sel = "A1" }, { Text(n) }) }
        }
        // The formula bar: the chosen cell and what's in it. Enter saves and moves down.
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(sel, Modifier.width(56.dp).clickable { goTo = true }, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Value, text or =SUM(A1:A9)") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { commit(XlsxEditor.colName(selCol) + (selRow + 1)) }))
            TextButton(onClick = { commit() }) { Text("✓") }
            Box {
                TextButton(onClick = { menu = true }) { Text("⋮") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Insert row above $selRow") }, onClick = { menu = false; commit(); ed.insertRow(sheet, selRow); edited() })
                    DropdownMenuItem(text = { Text("Insert row below $selRow") }, onClick = { menu = false; commit(); ed.insertRow(sheet, selRow + 1); edited() })
                    DropdownMenuItem(text = { Text("Delete row $selRow") }, onClick = { menu = false; ed.deleteRow(sheet, selRow); edited() })
                    DropdownMenuItem(text = { Text("Insert column left of ${XlsxEditor.colName(selCol)}") }, onClick = { menu = false; commit(); ed.insertColumn(sheet, selCol); edited() })
                    DropdownMenuItem(text = { Text("Insert column right of ${XlsxEditor.colName(selCol)}") }, onClick = { menu = false; commit(); ed.insertColumn(sheet, selCol + 1); edited() })
                    DropdownMenuItem(text = { Text("Delete column ${XlsxEditor.colName(selCol)}") }, onClick = { menu = false; ed.deleteColumn(sheet, selCol); edited() })
                    DropdownMenuItem(text = { Text("Clear cell") }, onClick = { menu = false; input = ""; ed.set(sheet, sel, ""); edited() })
                    DropdownMenuItem(text = { Text("Sum of the column above") }, onClick = {
                        menu = false
                        if (selRow > 1) { input = "=SUM(${XlsxEditor.colName(selCol)}1:${XlsxEditor.colName(selCol)}${selRow - 1})"; commit() }
                    })
                    DropdownMenuItem(text = { Text("Go to cell") }, onClick = { menu = false; goTo = true })
                }
            }
        }
        Text("Tap a cell, type in the bar above. Formulas like =A1*B1 or =SUM(B2:B20) are worked out as you go.",
            color = g.muted, fontSize = 11.5.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
        // One sideways scroller for the whole grid, so the headings and every row move together.
        Box(Modifier.weight(1f).fillMaxWidth().horizontalScroll(h)) {
            Column(Modifier.width(headW + cellW * cols)) {
                Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
                    Box(Modifier.size(headW, 26.dp))
                    (1..cols).forEach { c ->
                        Text(XlsxEditor.colName(c), Modifier.width(cellW).height(26.dp).padding(top = 4.dp), textAlign = TextAlign.Center,
                            color = if (c == selCol) MaterialTheme.colorScheme.primary else g.muted, fontSize = 12.sp, fontWeight = if (c == selCol) FontWeight.Bold else null)
                    }
                }
                LazyColumn(Modifier.fillMaxSize(), state = list) {
                    items((1..rows).toList(), key = { it }) { r ->
                        Row {
                            Text("$r", Modifier.width(headW).height(cellH).background(MaterialTheme.colorScheme.surfaceContainer).padding(top = 9.dp), textAlign = TextAlign.Center,
                                color = if (r == selRow) MaterialTheme.colorScheme.primary else g.muted, fontSize = 12.sp)
                            for (c in 1..cols) {
                                val ref = XlsxEditor.colName(c) + r
                                val v = shown[ref].orEmpty()
                                val isSel = ref == sel
                                val numeric = v.toDoubleOrNull() != null
                                Text(v, Modifier.width(cellW).height(cellH)
                                    .border(if (isSel) 2.dp else 0.5.dp, if (isSel) MaterialTheme.colorScheme.primary else g.line)
                                    .clickable { commit(ref) }
                                    .padding(horizontal = 5.dp, vertical = 9.dp),
                                    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    textAlign = if (numeric) TextAlign.End else TextAlign.Start,
                                    color = if (v.startsWith("#")) g.warn else Color.Unspecified)
                            }
                        }
                    }
                }
            }
        }
    }
    if (goTo) CellDialog(onDismiss = { goTo = false }) { ref ->
        goTo = false; commit(ref)
        val r = XlsxEditor.split(ref).second
        scope.launch { list.scrollToItem((r - 3).coerceAtLeast(0)); h.scrollTo(((XlsxEditor.colIndex(XlsxEditor.split(ref).first) - 1) * 104 * 2.75f).toInt()) }
    }
}

@Composable
private fun CellDialog(onDismiss: () -> Unit, onGo: (String) -> Unit) {
    var ref by remember { mutableStateOf("") }
    val ok = Regex("^[A-Za-z]{1,3}[1-9][0-9]{0,6}$").matches(ref.trim())
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Go to cell") }, text = {
        OutlinedTextField(ref, { ref = it }, label = { Text("Cell, like D12") }, singleLine = true)
    }, confirmButton = { TextButton(enabled = ok, onClick = { onGo(ref.trim().uppercase()) }) { Text("Go") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

// ---------- PowerPoint ----------

@Composable
private fun SlidesEditor(ed: PptxEditor, tick: Int, edited: () -> Unit) {
    val g = LocalGyd.current
    var editing by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item { Text("${ed.slideCount} slides · tap a line to change it", color = g.muted, fontSize = 12.sp) }
        items((0 until ed.slideCount).toList(), key = { "$tick-$it" }) { slide ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(MaterialTheme.colorScheme.surfaceContainer).padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Section("Slide ${slide + 1}")
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                        TextButton(enabled = slide > 0, onClick = { ed.move(slide, slide - 1); edited() }) { Text("↑") }
                        TextButton(enabled = slide < ed.slideCount - 1, onClick = { ed.move(slide, slide + 1); edited() }) { Text("↓") }
                        TextButton(onClick = { ed.duplicate(slide); edited() }) { Text("Copy") }
                        TextButton(enabled = ed.slideCount > 1, onClick = { runCatching { ed.delete(slide) }.onFailure { toast(it.message ?: "") }; edited() }) { Text("Delete") }
                    }
                }
                val texts = ed.texts(slide)
                if (texts.isEmpty()) Text("No text on this slide.", color = g.muted, fontSize = 13.sp)
                texts.forEachIndexed { p, t ->
                    Text(t.ifEmpty { "(empty line)" }, Modifier.fillMaxWidth().clickable { editing = slide to p }.padding(vertical = 6.dp),
                        fontSize = if (p == 0) 17.sp else 15.sp, fontWeight = if (p == 0) FontWeight.SemiBold else null,
                        color = if (t.isEmpty()) g.muted else Color.Unspecified)
                }
            }
        }
    }
    editing?.let { (slide, p) ->
        var text by remember(slide, p, tick) { mutableStateOf(ed.texts(slide).getOrElse(p) { "" }) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("Slide ${slide + 1}") }, text = {
            Column {
                OutlinedTextField(text, { text = it }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Row {
                    TextButton(onClick = { ed.setText(slide, p, text); ed.insertAfter(slide, p, ""); editing = null; edited() }) { Text("Add a line below") }
                    TextButton(onClick = { ed.deletePara(slide, p); editing = null; edited() }) { Text("Delete line") }
                }
            }
        }, confirmButton = { TextButton(onClick = { ed.setText(slide, p, text); editing = null; edited() }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
    }
}
