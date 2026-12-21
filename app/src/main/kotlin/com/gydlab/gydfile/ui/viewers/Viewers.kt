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
import com.gydlab.gydfile.ui.screens.InfoDialog
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ViewerScreen(nav: Nav, s: Screen.View) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val fs = remember(s.fsId) { app.locations.get(s.fsId) }
    val type = FileTypes.of(s.entry.name)
    var current by remember { mutableStateOf(s.entry) }
    var info by remember { mutableStateOf(false) }

    if (fs == null) { Column { Bar(s.entry.name, onBack = { nav.back() }); Empty("This location isn't connected") }; return }

    val images = remember(s) { s.siblings.filter { FileTypes.isImage(it.name) || FileTypes.isVideo(it.name) }.ifEmpty { listOf(s.entry) } }
    val dark = type.viewer == Viewer.IMAGE || type.viewer == Viewer.VIDEO
    Column(Modifier.fillMaxSize().background(if (dark) Color.Black else MaterialTheme.colorScheme.background)) {
        Bar(current.name, onBack = { nav.back() }) {
            IconButton(onClick = {
                scope.task("Couldn't share") { val f = app.materializer.local(fs, current); withContext(Dispatchers.Main) { app.openWith.share(listOf(f)) } }
            }) { GIcon(GI.share) }
            com.gydlab.gydfile.ui.screens.editorFor(fs, current)?.let { ed ->
                androidx.compose.material3.TextButton(onClick = { nav.go(ed) }) { Text("Edit") }
            }
            Box {
                var menu by remember { mutableStateOf(false) }
                IconButton(onClick = { menu = true }) { GIcon(GI.more) }
                androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Open with…") }, onClick = { menu = false; com.gydlab.gydfile.ui.screens.openWithChooser(scope, fs, current) })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Details") }, onClick = { menu = false; info = true })
                }
            }
        }
        val local by produceState<File?>(null, current) { value = runCatching { withContext(Dispatchers.IO) { app.materializer.local(fs, current) } }.getOrNull() }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (com.gydlab.gydfile.ui.screens.isInstaller(current.name)) { InstallPage(fs, current); return@Box }
            when (FileTypes.of(current.name).viewer) {
                Viewer.IMAGE, Viewer.VIDEO -> if (fs.kind == com.gydlab.gydfile.core.vfs.FsKind.LOCAL) MediaPager(images, s.entry) { current = it } else local?.let { MediaOne(it) } ?: Loading()
                Viewer.AUDIO -> local?.let { Player(it) } ?: Loading()
                Viewer.PDF -> local?.let { Pdf(it) } ?: Loading()
                Viewer.TEXT -> local?.let { TextView(it) } ?: Loading()
                Viewer.OFFICE_WORD -> local?.let { f -> Html(produceHtml(f) { OfficeReader.docxToHtml(it) }) } ?: Loading()
                Viewer.OFFICE_SHEET -> local?.let { Sheets(it) } ?: Loading()
                Viewer.OFFICE_SLIDES -> local?.let { Slides(it) } ?: Loading()
                else -> local?.let { Hex(it) } ?: Loading()
            }
        }
    }
    if (info) InfoDialog(fs, current) { info = false }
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

@Composable
private fun Pdf(f: File) {
    val src = remember(f) { PdfSource(f) }
    DisposableEffect(src) { onDispose { src.close() } }
    if (src.error != null) { Empty("Couldn't open this PDF: ${src.error}"); return }
    PinchZoom(Modifier.fillMaxSize().background(LocalGyd.current.line)) { scale ->
        val width = pdfRenderWidth(scale)
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("${src.pageCount} pages · pinch or use + to zoom", color = LocalGyd.current.muted, fontSize = 12.sp, modifier = Modifier.padding(8.dp)) }
            itemsIndexed(List(src.pageCount) { it }) { _, i -> PdfPage(src, i, width) }
        }
    }
}

@Composable
private fun PdfPage(src: PdfSource, i: Int, width: Int) {
    val aspect = remember(src, i) { src.aspect(i) }
    val bmp by produceState<Bitmap?>(null, src, i, width) { value = withContext(Dispatchers.IO) { src.render(i, width) } }
    val b = bmp
    if (b == null) Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(Color.White))
    else Image(b.asImageBitmap(), "Page ${i + 1}", Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height), contentScale = ContentScale.FillBounds)
}

@Composable
private fun TextView(f: File) {
    val text by produceState<String?>(null, f) {
        value = withContext(Dispatchers.IO) {
            val max = 2 * 1024 * 1024
            val bytes = f.inputStream().use { s -> s.readNBytesCompat(max) }
            String(bytes) + if (f.length() > max) "\n\n… only the first 2 MB is shown" else ""
        }
    }
    val t = text ?: return Loading()
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val styled = remember(t, dark) { com.gydlab.gydfile.ui.screens.highlighted(t, f.name, dark) }
    SelectionContainer {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Text(styled, fontFamily = FontFamily.Monospace, fontSize = 12.5.sp)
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
private fun Html(body: String?) {
    if (body == null) return Loading()
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val css = """body{font-family:sans-serif;font-size:15px;line-height:1.5;margin:14px;color:${if (dark) "#e9edf7" else "#111522"};background:${if (dark) "#0e1322" else "#fff"}}
table{border-collapse:collapse;font-size:13px}td,th{border:1px solid #9aa3b5;padding:4px 6px;vertical-align:top}th{background:${if (dark) "#1c2a52" else "#e6edff"}}h1{font-size:22px}h2{font-size:19px}h3{font-size:17px}"""
    AndroidView(factory = { WebView(it).apply { settings.javaScriptEnabled = false; settings.builtInZoomControls = true; settings.displayZoomControls = false } },
        update = { it.loadDataWithBaseURL(null, "<html><head><meta name=viewport content='width=device-width'><style>$css</style></head><body>$body</body></html>", "text/html", "utf-8", null) },
        modifier = Modifier.fillMaxSize())
}

@Composable
private fun Sheets(f: File) {
    val sheets by produceState<List<com.gydlab.gydfile.core.office.Sheet>?>(null, f) {
        value = runCatching {
            withContext(Dispatchers.IO) {
                if (f.name.lowercase().endsWith(".csv") || f.name.lowercase().endsWith(".tsv")) listOf(com.gydlab.gydfile.core.office.Sheet(f.name, OfficeReader.csvRows(f)))
                else OfficeReader.xlsxSheets(f)
            }
        }.getOrElse { listOf(com.gydlab.gydfile.core.office.Sheet("Error", listOf(listOf("Couldn't read this file: ${it.message}")))) }
    }
    val list = sheets ?: return Loading()
    var tab by remember { mutableIntStateOf(0) }
    Column {
        if (list.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            list.forEachIndexed { i, sh -> FilterChip(selected = i == tab, onClick = { tab = i }, label = { Text(sh.name) }) }
        }
        Html(OfficeReader.tableHtml(list.getOrNull(tab)?.rows ?: emptyList()))
    }
}

@Composable
private fun Slides(f: File) {
    val html = produceHtml(f) { file ->
        OfficeReader.pptxSlides(file).mapIndexed { i, lines ->
            "<h3>Slide ${i + 1}</h3>" + lines.joinToString("") { "<p>${OfficeReader.esc(it)}</p>" } + "<hr>"
        }.joinToString("").ifEmpty { "<p>No text in these slides.</p>" } + "<p style='color:#888'>GydFile shows the text of each slide. Pictures and layout come in a later phase.</p>"
    }
    Html(html)
}
