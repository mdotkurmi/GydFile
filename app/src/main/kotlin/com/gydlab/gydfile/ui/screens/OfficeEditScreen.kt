package com.gydlab.gydfile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.office.DocxEditor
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
import kotlinx.coroutines.withContext
import java.io.File

private sealed interface OfficeDoc {
    class Word(val ed: DocxEditor) : OfficeDoc
    class Excel(val ed: XlsxEditor) : OfficeDoc
    class Slides(val ed: PptxEditor) : OfficeDoc
}

/** What's being changed: a paragraph, a cell or a line on a slide. */
private data class Target(val title: String, val text: String, val note: String? = null, val canAdd: Boolean = false, val canDelete: Boolean = false, val apply: (String) -> Unit,
                          val add: () -> Unit = {}, val delete: () -> Unit = {})

/**
 * A simple Office editor that keeps the file's own look: it changes the words in Word paragraphs,
 * Excel cells and PowerPoint text, and leaves fonts, styles, tables and pictures as they were.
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
    var target by remember { mutableStateOf<Target?>(null) }
    var leave by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var sheet by remember { mutableIntStateOf(0) }
    var goTo by remember { mutableStateOf(false) }

    LaunchedEffect(s) {
        withContext(Dispatchers.IO) {
            runCatching {
                val fs = app.locations.get(s.fsId) ?: throw IllegalStateException("This place isn't connected")
                val f = app.materializer.local(fs, s.entry)
                val work = File(app.cacheDir, "office-edit").apply { deleteRecursively(); mkdirs() }.let { File(it, "doc.$ext") }
                f.copyTo(work, overwrite = true)
                doc = when (ext) {
                    "docx" -> OfficeDoc.Word(DocxEditor.open(work))
                    "xlsx" -> OfficeDoc.Excel(XlsxEditor.open(work))
                    "pptx" -> OfficeDoc.Slides(PptxEditor.open(work))
                    else -> throw IllegalStateException("GydFile can edit .docx, .xlsx and .pptx files. Older .doc, .xls and .ppt files can be viewed only.")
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
                when (d) { is OfficeDoc.Word -> d.ed.save(out); is OfficeDoc.Excel -> d.ed.save(out); is OfficeDoc.Slides -> d.ed.save(out) }
                announce(out)
                withContext(Dispatchers.Main) { changed = false; toast("Saved as ${out.name}") }
            } finally { saving = false }
        }
    }

    fun edited() { changed = true; tick++ }

    BackHandler(enabled = changed) { leave = true }
    Column(Modifier.fillMaxSize()) {
        Bar("Edit ${s.entry.name}", onBack = { if (changed) leave = true else nav.back() }) {
            if (doc is OfficeDoc.Excel) TextButton(onClick = { goTo = true }) { Text("Go to cell") }
            TextButton(enabled = changed && !saving, onClick = { save() }) { Text("Save copy") }
        }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        failed?.let { Empty(it); return@Column }
        val d = doc ?: run { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
        Text("Tap any part to change its words. Fonts, styles, tables and pictures stay as they are. The original isn't changed.",
            color = g.muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        when (d) {
            is OfficeDoc.Word -> {
                val texts = remember(tick) { d.ed.texts() }
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                    itemsIndexed(texts, key = { i, _ -> "$tick-$i" }) { i, t ->
                        val style = d.ed.style(i)
                        val heading = style?.lowercase()?.let { it.startsWith("heading") || it == "title" } == true
                        Column(Modifier.fillMaxWidth().clickable {
                            target = Target("Paragraph ${i + 1}", t, if (d.ed.inTable(i)) "This paragraph is in a table cell." else null, canAdd = true, canDelete = texts.size > 1,
                                apply = { d.ed.setText(i, it); edited() }, add = { d.ed.insertAfter(i, ""); edited() }, delete = { d.ed.delete(i); edited() })
                        }.padding(vertical = 6.dp)) {
                            if (style != null || d.ed.inTable(i)) Text(listOfNotNull(style, if (d.ed.inTable(i)) "table" else null).joinToString(" · "), color = g.muted, fontSize = 11.sp)
                            Text(t.ifEmpty { "(empty line)" }, fontSize = if (heading) 18.sp else 15.sp, fontWeight = if (heading) FontWeight.SemiBold else null,
                                color = if (t.isEmpty()) g.muted else androidx.compose.ui.graphics.Color.Unspecified)
                        }
                    }
                }
            }
            is OfficeDoc.Excel -> Column {
                if (d.ed.sheetNames.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    d.ed.sheetNames.forEachIndexed { i, n -> FilterChip(sheet == i, { sheet = i }, { Text(n) }) }
                }
                val cells = remember(tick, sheet) { d.ed.cells(sheet) }
                fun editCell(ref: String) {
                    val f = d.ed.formula(sheet, ref)
                    target = Target("Cell $ref", cells[ref].orEmpty(), f?.let { "This cell works out its value with a formula: =$it. Typing here replaces the formula." },
                        apply = { d.ed.set(sheet, ref, it); edited() })
                }
                Grid(cells, ::editCell)
                if (goTo) CellDialog(onDismiss = { goTo = false }) { ref -> goTo = false; editCell(ref) }
            }
            is OfficeDoc.Slides -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                items((0 until d.ed.slideCount).toList(), key = { "$tick-$it" }) { slide ->
                    Section("Slide ${slide + 1}")
                    val texts = d.ed.texts(slide)
                    if (texts.isEmpty()) Text("No text on this slide.", color = g.muted, fontSize = 13.sp)
                    texts.forEachIndexed { p, t ->
                        Text(t.ifEmpty { "(empty line)" }, Modifier.fillMaxWidth().clickable {
                            target = Target("Slide ${slide + 1}", t, apply = { d.ed.setText(slide, p, it); edited() })
                        }.padding(vertical = 6.dp), fontSize = 15.sp, color = if (t.isEmpty()) g.muted else androidx.compose.ui.graphics.Color.Unspecified)
                    }
                }
            }
        }
    }

    target?.let { t ->
        var text by remember(t) { mutableStateOf(t.text) }
        AlertDialog(onDismissRequest = { target = null }, title = { Text(t.title) }, text = {
            Column {
                t.note?.let { Text(it, color = g.muted, fontSize = 12.5.sp, modifier = Modifier.padding(bottom = 6.dp)) }
                OutlinedTextField(text, { text = it }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Row {
                    if (t.canAdd) TextButton(onClick = { t.apply(text); t.add(); target = null }) { Text("Add a line below") }
                    if (t.canDelete) TextButton(onClick = { t.delete(); target = null }) { Text("Delete") }
                }
            }
        }, confirmButton = { TextButton(onClick = { if (text != t.text) t.apply(text); target = null }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { target = null }) { Text("Cancel") } })
    }
    if (leave) ConfirmDialog("Leave without saving?", "Your changes haven't been saved.", "Leave", { leave = false }) { leave = false; changed = false; nav.back() }
}

@Composable
private fun Grid(cells: Map<String, String>, onCell: (String) -> Unit) {
    val g = LocalGyd.current
    val refs = cells.keys.mapNotNull { runCatching { XlsxEditor.split(it) }.getOrNull() }
    val cols = ((refs.maxOfOrNull { XlsxEditor.colIndex(it.first) } ?: 1) + 1).coerceIn(4, 40)
    val rows = ((refs.maxOfOrNull { it.second } ?: 1) + 3).coerceIn(10, 2000)
    val h: ScrollState = rememberScrollState()
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        Row(Modifier.horizontalScroll(h)) {
            Box(Modifier.width(40.dp))
            (1..cols).forEach { c -> Text(XlsxEditor.colName(c), Modifier.width(96.dp).padding(4.dp), color = g.muted, fontSize = 12.sp) }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items((1..rows).toList(), key = { it }) { r ->
                Row(Modifier.horizontalScroll(h), verticalAlignment = Alignment.CenterVertically) {
                    Text("$r", Modifier.width(40.dp), color = g.muted, fontSize = 12.sp)
                    (1..cols).forEach { c ->
                        val ref = XlsxEditor.colName(c) + r
                        Text(cells[ref].orEmpty(), Modifier.width(96.dp).height(34.dp).border(0.5.dp, g.line, RoundedCornerShape(0.dp))
                            .clickable { onCell(ref) }.background(androidx.compose.ui.graphics.Color.Transparent).padding(horizontal = 4.dp, vertical = 7.dp),
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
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
