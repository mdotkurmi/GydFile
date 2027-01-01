@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.gydlab.gydfile.ui.viewers

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.WebView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.office.OfficeReader
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.types.Viewer
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.core.text.TextFind
import com.gydlab.gydfile.data.PageBox
import com.gydlab.gydfile.data.PdfText
import com.gydlab.gydfile.data.Printing
import com.gydlab.gydfile.ui.toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ViewerScreen(nav: Nav, s: Screen.View) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val fs = remember(s.fsId) { app.locations.get(s.fsId) }
    val type = FileTypes.of(s.entry.name)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var current by remember(s) { mutableStateOf(s.entry) }
    val find = remember(s) { FindState() }
    var goTo by remember(s) { mutableStateOf(false) }
    val pdf = remember(s) { PdfPlace() }
    var explain by remember(s) { mutableStateOf(false) }

    if (fs == null) { Column { Bar(s.entry.name, onBack = { leave(nav, ctx) }); Empty("This location isn't connected") }; return }

    val images = remember(s) { s.siblings.filter { FileTypes.isImage(it.name) || FileTypes.isVideo(it.name) }.ifEmpty { listOf(s.entry) } }
    val dark = type.viewer == Viewer.IMAGE || type.viewer == Viewer.VIDEO
    Column(Modifier.fillMaxSize().background(if (dark) Color.Black else MaterialTheme.colorScheme.background)) {
        Bar(current.name, onBack = { leave(nav, ctx) }) {
            val shows = FileTypes.of(current.name).viewer
            val canFind = shows in FINDABLE
            if (canFind) IconButton(onClick = { if (find.open) find.close() else find.open = true }, modifier = Modifier.semantics { contentDescription = "Find in this file" }) { GIcon(GI.search) }
            com.gydlab.gydfile.ui.screens.editorFor(fs, current)?.let { ed ->
                androidx.compose.material3.TextButton(onClick = { nav.go(ed) }) { Text("Edit") }
            }
            FileMenu(nav, fs, current, onRenamed = { r ->
                nav.replace(Screen.View(s.fsId, r, s.siblings.map { if (it.path == current.path) r else it }))
            }) { close ->
                if (canFind) DropdownMenuItem(text = { Text("Find") }, onClick = { close(); find.open = true })
                if (com.gydlab.gydfile.gyd.Explain.canExplain(shows)) DropdownMenuItem(text = { Text("Explain this file") }, onClick = { close(); explain = true })
                if (shows == Viewer.PDF) {
                    DropdownMenuItem(text = { Text("Go to page…") }, onClick = { close(); goTo = true })
                    DropdownMenuItem(text = { Text("Copy this page's text") }, onClick = {
                        close()
                        scope.task("Couldn't copy") {
                            val t = PdfText(app.materializer.local(fs, current)).use { it.text(pdf.page) }.trim()
                            withContext(Dispatchers.Main) { if (t.isEmpty()) toast("No text on page ${pdf.page + 1}. It may be a scan.") else { copyText(ctx, t); toast("Copied the text of page ${pdf.page + 1}") } }
                        }
                    })
                }
                if (shows in FINDABLE || shows == Viewer.IMAGE) DropdownMenuItem(text = { Text("Print") }, onClick = {
                    close()
                    scope.task("Couldn't print") { printFile(ctx.screen() ?: ctx, app.materializer.local(fs, current)) }
                })
            }
        }
        if (find.open) FindBar(find)
        val local by produceState<File?>(null, current) { value = runCatching { withContext(Dispatchers.IO) { app.materializer.local(fs, current) } }.getOrNull() }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (com.gydlab.gydfile.ui.screens.isInstaller(current.name)) { InstallPage(fs, current); return@Box }
            when (FileTypes.of(current.name).viewer) {
                Viewer.IMAGE, Viewer.VIDEO -> if (fs.kind == com.gydlab.gydfile.core.vfs.FsKind.LOCAL) MediaPager(images, s.entry) { current = it } else local?.let { MediaOne(it) } ?: Loading()
                Viewer.AUDIO -> local?.let { Player(it) } ?: Loading()
                Viewer.PDF -> local?.let { Pdf(it, find, pdf) } ?: Loading()
                Viewer.TEXT -> local?.let { TextView(it, find) } ?: Loading()
                Viewer.OFFICE_WORD -> local?.let { f -> Html(produceHtml(f) { OfficeReader.docxToHtml(it) }, find) } ?: Loading()
                Viewer.OFFICE_SHEET -> local?.let { Sheets(it, find) } ?: Loading()
                Viewer.OFFICE_SLIDES -> local?.let { Slides(it, find) } ?: Loading()
                else -> local?.let { Hex(it) } ?: Loading()
            }
        }
    }
    if (explain) ExplainDialog(fs, current) { explain = false }
    if (goTo) com.gydlab.gydfile.ui.TextDialog("Go to page", (pdf.page + 1).toString(), label = "Page, 1 to ${pdf.count}", confirm = "Go", onDismiss = { goTo = false }) { n ->
        goTo = false
        n.trim().toIntOrNull()?.takeIf { it in 1..pdf.count }?.let { pdf.jump = it - 1 } ?: toast("There's no page $n")
    }
}

/**
 * "Explain this file": GydCore's AI (Claude Haiku on the owner's key) says what the file is, its key
 * facts and anything to do, word by word. Closing the dialog stops it.
 */
@Composable
private fun ExplainDialog(fs: com.gydlab.gydfile.core.vfs.Vfs, entry: VEntry, onDismiss: () -> Unit) {
    val app = GydFileApp.app
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var answer by remember(entry) { mutableStateOf("") }
    var note by remember(entry) { mutableStateOf<String?>("Reading the file…") }
    var done by remember(entry) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(entry) {
        val viewer = FileTypes.of(entry.name).viewer
        val text = runCatching {
            withContext(Dispatchers.IO) { com.gydlab.gydfile.gyd.Explain.text(app.materializer.local(fs, entry), viewer) }
        }.getOrElse { note = "Couldn't read the file: ${it.message ?: "unknown error"}"; done = true; return@LaunchedEffect }
        if (text.isBlank()) { note = "There are no words in this file to explain. It may be a scan."; done = true; return@LaunchedEffect }
        note = if (text.length >= com.gydlab.gydfile.gyd.Explain.MAX_CHARS) "Asking GydCore (the first part of a long file)…" else "Asking GydCore…"
        com.gydlab.gydfile.gyd.Explain.stream(ctx, entry.name, entry.path, text).collect { e ->
            when (e) {
                is com.gydlab.platform.client.AiStreamEvent.Delta -> { answer += e.text; note = null }
                is com.gydlab.platform.client.AiStreamEvent.Done -> {
                    answer = e.text.ifBlank { answer }
                    note = listOfNotNull(e.provider?.let { "By $it" }, if (text.length >= com.gydlab.gydfile.gyd.Explain.MAX_CHARS) "from the first part only" else null).joinToString(", ").ifBlank { null }
                    done = true
                }
                is com.gydlab.platform.client.AiStreamEvent.Failed -> { note = e.message; done = true }
            }
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("About ${entry.name}") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (answer.isNotBlank()) Text(answer)
                note?.let { Text(it, color = LocalGyd.current.muted, fontSize = 13.sp) }
                if (!done) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = answer.isNotBlank(), onClick = { copyText(ctx, answer); toast("Copied") }) { Text("Copy") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(if (done) "Close" else "Stop") } },
    )
}

/** Viewers that show words, so they can be searched. */
private val FINDABLE = setOf(Viewer.PDF, Viewer.TEXT, Viewer.OFFICE_WORD, Viewer.OFFICE_SHEET, Viewer.OFFICE_SLIDES)

private fun copyText(ctx: android.content.Context, t: String) =
    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Text", t))

/** Prints any file GydFile shows as pages, words or a picture. Called off the main thread. */
private suspend fun printFile(ctx: android.content.Context, f: File) {
    val v = FileTypes.of(f.name).viewer
    if (v == Viewer.PDF) { withContext(Dispatchers.Main) { Printing.pdf(ctx, f) }; return }
    if (v == Viewer.IMAGE) { val p = Printing.pictureAsPdf(ctx, f); withContext(Dispatchers.Main) { Printing.pdf(ctx, p, f.name) }; return }
    val html = when (v) {
        Viewer.OFFICE_WORD -> OfficeReader.docxToHtml(f)
        Viewer.OFFICE_SHEET -> readSheets(f).joinToString("") { "<h3>${OfficeReader.esc(it.name)}</h3>" + OfficeReader.tableHtml(it.rows) }
        Viewer.OFFICE_SLIDES -> slidesHtml(f)
        else -> {
            if (f.length() > 2 * 1024 * 1024) throw IllegalStateException("this file is too long to print from GydFile")
            "<pre>" + OfficeReader.esc(f.readText()) + "</pre>"
        }
    }
    withContext(Dispatchers.Main) { Printing.html(ctx, html, f.name) }
}

/** An app installer: never shown as bytes, always offered to Android's installer. */
@Composable
private fun InstallPage(fs: com.gydlab.gydfile.core.vfs.Vfs, e: VEntry) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(e.path) { com.gydlab.gydfile.ui.screens.installApk(scope, fs, e) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        GIcon(GI.apk, size = 72.dp, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text(e.name, fontSize = 16.sp)
        Text("Android app · ${Sizes.human(e.size)}", color = LocalGyd.current.muted)
        Spacer(Modifier.height(16.dp))
        androidx.compose.material3.Button(onClick = { com.gydlab.gydfile.ui.screens.installApk(scope, fs, e) }) { Text("Install") }
        androidx.compose.material3.TextButton(onClick = { com.gydlab.gydfile.ui.screens.openWithChooser(scope, fs, e) }) { Text("Open with…") }
    }
}

@Composable private fun Loading() = Column { LinearProgressIndicator(Modifier.fillMaxWidth()) }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaPager(items: List<VEntry>, start: VEntry, onPage: (VEntry) -> Unit) {
    val first = items.indexOfFirst { it.path == start.path }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = first) { items.size }
    LaunchedEffect(pager.currentPage) { onPage(items[pager.currentPage]) }
    HorizontalPager(pager, Modifier.fillMaxSize(), key = { items[it].path }) { i ->
        val e = items[i]
        if (FileTypes.isVideo(e.name)) { if (pager.currentPage == i) Video(File(e.path)) else Box(Modifier.fillMaxSize()) }
        else Zoomable(File(e.path))
    }
}

@Composable private fun MediaOne(f: File) = if (FileTypes.isVideo(f.name)) Video(f) else Zoomable(f)

@Composable
private fun Zoomable(f: File) {
    var scale by remember { mutableFloatStateOf(1f) }
    var ox by remember { mutableFloatStateOf(0f) }
    var oy by remember { mutableFloatStateOf(0f) }
    AsyncImage(
        model = f, contentDescription = f.name, contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize()
            .pointerInput(f) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    if (scale > 1f) { ox += pan.x; oy += pan.y } else { ox = 0f; oy = 0f }
                }
            }
            .graphicsLayer(scaleX = scale, scaleY = scale, translationX = ox, translationY = oy),
    )
}

@Composable
private fun Video(f: File) {
    AndroidView(factory = { ctx ->
        VideoView(ctx).apply {
            val mc = MediaController(ctx); mc.setAnchorView(this); setMediaController(mc)
            setVideoURI(Uri.fromFile(f)); setOnPreparedListener { start() }
        }
    }, modifier = Modifier.fillMaxSize(), onRelease = { it.stopPlayback() })
}

@Composable
private fun Player(f: File) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        GIcon(GI.mus, size = 72.dp, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text(f.name, fontSize = 16.sp)
        Text(Sizes.human(f.length()), color = LocalGyd.current.muted)
        Box(Modifier.fillMaxWidth().height(120.dp)) { Video(f) }
    }
}

private val FOUND = Color(0xFFFFE066)
private val FOUND_NOW = Color(0xFFFF9F40)

/** Where the reader is in a PDF. Setting [jump] goes to that page. */
@androidx.compose.runtime.Stable
private class PdfPlace {
    var page by mutableIntStateOf(0)
    var count by mutableIntStateOf(0)
    var jump by mutableStateOf<Int?>(null)
}

private data class PdfHit(val page: Int, val range: IntRange)

@Composable
private fun Pdf(f: File, find: FindState, place: PdfPlace) {
    val src = remember(f) { PdfSource(f) }
    val words = remember(f) { PdfText(f) }
    // Closing waits for a page that's still being read, so it's done off the main thread.
    DisposableEffect(src) { onDispose { src.close(); GydFileApp.app.scope.launch(Dispatchers.IO) { words.close() } } }
    if (src.error != null) { Empty("Couldn't open this PDF: ${src.error}"); return }
    val list = rememberLazyListState()
    var hits by remember(f) { mutableStateOf<List<PdfHit>>(emptyList()) }
    LaunchedEffect(src) { place.count = src.pageCount }
    LaunchedEffect(list) {
        snapshotFlow {
            val l = list.layoutInfo; val mid = (l.viewportStartOffset + l.viewportEndOffset) / 2
            l.visibleItemsInfo.firstOrNull { it.offset + it.size >= mid }?.index ?: 0
        }.collect { place.page = (it - 1).coerceIn(0, (src.pageCount - 1).coerceAtLeast(0)) }
    }
    LaunchedEffect(place.jump) { place.jump?.let { list.scrollToItem(it + 1); place.jump = null } }

    val q = find.active
    LaunchedEffect(f, q) {
        hits = emptyList(); find.clear()
        if (q.isEmpty()) return@LaunchedEffect
        find.busy = true
        delay(300)
        val from = place.page
        val all = ArrayList<PdfHit>()
        var anyText = false
        withContext(Dispatchers.IO) {
            for (i in 0 until src.pageCount) {
                if (!isActive || all.size >= TextFind.MAX) break
                val t = runCatching { words.text(i) }.getOrDefault("")
                if (t.isNotBlank()) anyText = true
                val m = TextFind.matches(t, q, TextFind.MAX - all.size)
                if (m.isEmpty()) continue
                all += m.map { PdfHit(i, it) }
                val now = all.toList()
                withContext(Dispatchers.Main) {
                    hits = now; find.count = now.size
                    if (find.index < 0 && i >= from) find.index = now.indexOfFirst { it.page >= from }
                }
            }
        }
        if (find.index < 0 && hits.isNotEmpty()) find.index = 0
        if (!anyText) find.note = "No text: this is a scan"
        find.busy = false
    }

    PinchZoom(Modifier.fillMaxSize().background(LocalGyd.current.line)) { scale ->
        val width = pdfRenderWidth(scale)
        val here = hits.getOrNull(find.index)
        LaunchedEffect(here) {
            val h = here ?: return@LaunchedEffect
            val box = withContext(Dispatchers.IO) { runCatching { words.boxes(h.page, h.range).firstOrNull() }.getOrNull() }
            val aspect = withContext(Dispatchers.IO) { src.aspect(h.page) }
            val view = list.layoutInfo.viewportSize
            // The page is as wide as the list, so its height is known before it's drawn.
            list.scrollToItem(h.page + 1, ((box?.top ?: 0f) * view.width / aspect - view.height / 3f).toInt())
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("${src.pageCount} pages · pinch or use + to zoom", color = LocalGyd.current.muted, fontSize = 12.sp, modifier = Modifier.padding(8.dp)) }
            itemsIndexed(List(src.pageCount) { it }) { _, i -> PdfPage(src, i, width, words, remember(hits, i) { hits.filter { it.page == i } }, here) }
        }
    }
}

@Composable
private fun PdfPage(src: PdfSource, i: Int, width: Int, words: PdfText, hits: List<PdfHit>, here: PdfHit?) {
    val aspect = remember(src, i) { src.aspect(i) }
    val bmp by produceState<Bitmap?>(null, src, i, width) { value = withContext(Dispatchers.IO) { src.render(i, width) } }
    val marks by produceState<List<Pair<PdfHit, List<PageBox>>>>(emptyList(), hits) {
        value = if (hits.isEmpty()) emptyList() else withContext(Dispatchers.IO) { hits.map { h -> h to runCatching { words.boxes(i, h.range) }.getOrDefault(emptyList()) } }
    }
    val b = bmp
    Box(Modifier.fillMaxWidth().aspectRatio(b?.let { it.width.toFloat() / it.height } ?: aspect).background(Color.White)) {
        if (b != null) Image(b.asImageBitmap(), "Page ${i + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        if (marks.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
            marks.forEach { (h, boxes) ->
                boxes.forEach { r ->
                    drawRect((if (h == here) FOUND_NOW else FOUND).copy(alpha = 0.45f), Offset(r.left * size.width, r.top * size.height),
                        Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.height))
                }
            }
        }
    }
}

@Composable
private fun TextView(f: File, find: FindState) {
    val text by produceState<String?>(null, f) {
        value = withContext(Dispatchers.IO) {
            val max = 2 * 1024 * 1024
            val bytes = f.inputStream().use { s -> s.readNBytesCompat(max) }
            String(bytes) + if (f.length() > max) "\n\n… only the first 2 MB is shown" else ""
        }
    }
    val t = text ?: return Loading()
    val dark = true // Gyd Thread look is always dark
    val styled = remember(t, dark) { com.gydlab.gydfile.ui.screens.highlighted(t, f.name, dark) }
    var hits by remember(t) { mutableStateOf<List<IntRange>>(emptyList()) }
    var laid by remember(t) { mutableStateOf<TextLayoutResult?>(null) }
    val down = rememberScrollState()
    val across = rememberScrollState()
    val q = find.active
    LaunchedEffect(t, q) {
        hits = emptyList(); find.clear()
        if (q.isEmpty()) return@LaunchedEffect
        find.busy = true
        delay(200)
        val m = withContext(Dispatchers.Default) { TextFind.matches(t, q) }
        val top = laid?.let { l -> l.getLineStart(l.getLineForVerticalPosition(down.value.toFloat())) } ?: 0
        hits = m; find.count = m.size; find.index = TextFind.firstFrom(m, top); find.busy = false
    }
    val here = hits.getOrNull(find.index)
    LaunchedEffect(here) {
        val l = laid ?: return@LaunchedEffect
        val r = here ?: return@LaunchedEffect
        val box = l.getBoundingBox(r.first.coerceAtMost(l.layoutInput.text.length - 1))
        down.scrollTo((box.top - down.viewportSize / 3f).toInt().coerceAtLeast(0))
        if (box.left < across.value || box.right > across.value + across.viewportSize) across.scrollTo((box.left - across.viewportSize / 3f).toInt().coerceAtLeast(0))
    }
    val marked = remember(styled, hits, here) {
        if (hits.isEmpty()) styled else buildAnnotatedString {
            append(styled)
            // Marking thousands of places is slow, so only those around the current one are marked.
            val at = find.index.coerceAtLeast(0)
            hits.subList((at - 300).coerceAtLeast(0), (at + 300).coerceAtMost(hits.size)).forEach { r -> addStyle(SpanStyle(background = if (r == here) FOUND_NOW else FOUND, color = Color.Black), r.first, r.last + 1) }
        }
    }
    SelectionContainer {
        Box(Modifier.fillMaxSize().verticalScroll(down).horizontalScroll(across).padding(12.dp)) {
            Text(marked, fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, onTextLayout = { laid = it })
        }
    }
}

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (out.size() < max) { val n = read(buf, 0, minOf(buf.size, max - out.size())); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}

@Composable
private fun Hex(f: File) {
    val lines by produceState<List<String>?>(null, f) {
        value = withContext(Dispatchers.IO) {
            val bytes = f.inputStream().use { it.readNBytesCompat(64 * 1024) }
            bytes.toList().chunked(16).mapIndexed { i, row ->
                "%08X  ".format(i * 16) + row.joinToString(" ") { "%02X".format(it) }.padEnd(48) + "  " +
                    row.map { b -> val c = b.toInt() and 0xFF; if (c in 32..126) c.toChar() else '.' }.joinToString("")
            }
        }
    }
    val l = lines ?: return Loading()
    Column {
        Text("${FileTypes.of(f.name).belongsTo} · first ${minOf(f.length(), 65536L)} bytes as hex", color = LocalGyd.current.muted, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
        LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            itemsIndexed(l) { _, line -> Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, softWrap = false) }
        }
    }
}

@Composable
private fun produceHtml(f: File, make: (File) -> String): String? {
    val html by produceState<String?>(null, f) { value = runCatching { withContext(Dispatchers.IO) { make(f) } }.getOrElse { "<p>Couldn't read this file: ${it.message}</p>" } }
    return html
}

@Composable
private fun Html(body: String?, find: FindState? = null) {
    if (body == null) return Loading()
    val dark = true // Gyd Thread look is always dark
    val css = """body{font-family:sans-serif;font-size:15px;line-height:1.5;margin:14px;color:${if (dark) "#e9edf7" else "#111522"};background:${if (dark) "#0f1012" else "#fff"}}
table{border-collapse:collapse;font-size:13px}td,th{border:1px solid #9aa3b5;padding:4px 6px;vertical-align:top}th{background:${if (dark) "#1c2a52" else "#e6edff"}}h1{font-size:22px}h2{font-size:19px}h3{font-size:17px}"""
    var web by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    AndroidView(factory = {
        WebView(it).apply {
            settings.javaScriptEnabled = false; settings.builtInZoomControls = true; settings.displayZoomControls = false
            webViewClient = object : android.webkit.WebViewClient() { override fun onPageFinished(view: WebView, url: String?) { ready = true } }
        }
    },
        update = {
            web = it
            // Loading again would lose the place, so only when the page itself changed.
            if (it.tag != body) {
                it.tag = body; ready = false
                it.loadDataWithBaseURL(null, "<html><head><meta name=viewport content='width=device-width'><style>$css</style></head><body>$body</body></html>", "text/html", "utf-8", null)
            }
        },
        modifier = Modifier.fillMaxSize())
    val q = find?.active.orEmpty()
    LaunchedEffect(web, ready, q) {
        val w = web ?: return@LaunchedEffect
        if (find == null || !ready) return@LaunchedEffect
        find.clear()
        if (q.isEmpty()) { w.clearMatches(); return@LaunchedEffect }
        find.busy = true
        delay(200)
        w.setFindListener { at, n, done -> if (done) { find.count = n; find.index = if (n > 0) at else -1; find.busy = false } }
        w.findAllAsync(q)
    }
    DisposableEffect(find, web) {
        val w = web
        find?.stepper = if (w == null) null else { forward -> w.findNext(forward) }
        onDispose { find?.stepper = null }
    }
}

@Composable
private fun Sheets(f: File, find: FindState) {
    val sheets by produceState<List<com.gydlab.gydfile.core.office.Sheet>?>(null, f) {
        value = runCatching {
            withContext(Dispatchers.IO) {
                readSheets(f)
            }
        }.getOrElse { listOf(com.gydlab.gydfile.core.office.Sheet("Error", listOf(listOf("Couldn't read this file: ${it.message}")))) }
    }
    val list = sheets ?: return Loading()
    var tab by remember { mutableIntStateOf(0) }
    // How many cells match on each sheet, so a match on another sheet isn't missed.
    val q = find.active
    val found by produceState<List<Int>>(emptyList(), list, q) {
        value = if (q.isEmpty()) emptyList() else withContext(Dispatchers.Default) { list.map { sh -> sh.rows.sumOf { r -> r.count { it.contains(q, ignoreCase = true) } } } }
    }
    LaunchedEffect(found) { if (found.isNotEmpty() && (found.getOrNull(tab) ?: 0) == 0) found.indexOfFirst { it > 0 }.takeIf { it >= 0 }?.let { tab = it } }
    Column {
        if (list.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            list.forEachIndexed { i, sh -> FilterChip(selected = i == tab, onClick = { tab = i }, label = { Text(sh.name + (found.getOrNull(i)?.takeIf { it > 0 }?.let { " ($it)" } ?: "")) }) }
        }
        val page = remember(list, tab) { OfficeReader.tableHtml(list.getOrNull(tab)?.rows ?: emptyList()) }
        Html(page, find)
    }
}

@Composable
private fun Slides(f: File, find: FindState) = Html(produceHtml(f) { slidesHtml(it) + "<p style='color:#888'>GydFile shows the text of each slide. Pictures and layout come in a later phase.</p>" }, find)

private fun readSheets(f: File): List<com.gydlab.gydfile.core.office.Sheet> = f.name.lowercase().let { n ->
    if (n.endsWith(".csv") || n.endsWith(".tsv")) listOf(com.gydlab.gydfile.core.office.Sheet(f.name, OfficeReader.csvRows(f))) else OfficeReader.xlsxSheets(f)
}

private fun slidesHtml(f: File): String =
        OfficeReader.pptxSlides(f).mapIndexed { i, lines ->
            "<h3>Slide ${i + 1}</h3>" + lines.joinToString("") { "<p>${OfficeReader.esc(it)}</p>" } + "<hr>"
        }.joinToString("").ifEmpty { "<p>No text in these slides.</p>" }
