package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.eng.Aperture
import com.gydlab.gydfile.core.eng.Board
import com.gydlab.gydfile.core.eng.Bom
import com.gydlab.gydfile.core.eng.BomReader
import com.gydlab.gydfile.core.eng.Gerber
import com.gydlab.gydfile.core.eng.Highlight
import com.gydlab.gydfile.core.eng.Layer
import com.gydlab.gydfile.core.eng.LayerKind
import com.gydlab.gydfile.core.eng.Prim
import com.gydlab.gydfile.core.office.OfficeReader
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.theme.LocalGyd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Code with keywords, strings, comments and numbers coloured. Plain text for files GydFile can't colour. */
fun highlighted(text: String, name: String, dark: Boolean): AnnotatedString {
    val lang = Highlight.languageOf(name) ?: return AnnotatedString(text)
    val colors = if (dark) mapOf(Highlight.Kind.KEYWORD to Color(0xFFC792EA), Highlight.Kind.STRING to Color(0xFFC3E88D), Highlight.Kind.COMMENT to Color(0xFF7F8C98),
        Highlight.Kind.NUMBER to Color(0xFFF78C6C), Highlight.Kind.TYPE to Color(0xFFFFCB6B), Highlight.Kind.TAG to Color(0xFF82AAFF))
    else mapOf(Highlight.Kind.KEYWORD to Color(0xFF7A3EC8), Highlight.Kind.STRING to Color(0xFF2E7D32), Highlight.Kind.COMMENT to Color(0xFF808890),
        Highlight.Kind.NUMBER to Color(0xFFC2410C), Highlight.Kind.TYPE to Color(0xFF9A6700), Highlight.Kind.TAG to Color(0xFF1C5FD6))
    val spans = Highlight.spans(text, lang)
    return buildAnnotatedString {
        append(text)
        for (s in spans) if (s.end <= text.length) addStyle(
            SpanStyle(color = colors.getValue(s.kind), fontStyle = if (s.kind == Highlight.Kind.COMMENT) FontStyle.Italic else null,
                fontWeight = if (s.kind == Highlight.Kind.KEYWORD) FontWeight.SemiBold else null), s.start, s.end)
    }
}

private fun layerColor(k: LayerKind): Color = when (k) {
    LayerKind.TOP_COPPER -> Color(0xFFD4A017); LayerKind.BOTTOM_COPPER -> Color(0xFF3F8EDE); LayerKind.INNER_COPPER -> Color(0xFF9A6BD8)
    LayerKind.TOP_MASK, LayerKind.BOTTOM_MASK -> Color(0x5523A455); LayerKind.TOP_SILK, LayerKind.BOTTOM_SILK -> Color(0xFFF4F4F4)
    LayerKind.TOP_PASTE, LayerKind.BOTTOM_PASTE -> Color(0xFFB0B0B0); LayerKind.OUTLINE -> Color(0xFFFFE066)
    LayerKind.DRILL -> Color(0xFF101010); LayerKind.OTHER -> Color(0xFFFF8A65)
}

/** A PCB from its Gerber and drill files: a zip of them, or one file and the others in its folder. */
@Composable
fun PcbScreen(nav: Nav, s: Screen.Pcb) {
    val app = GydFileApp.app
    val g = LocalGyd.current
    var board by remember { mutableStateOf<Board?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val hidden = remember { mutableStateListOf<String>() }
    var bottom by remember { mutableStateOf(false) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(s) {
        runCatching {
            withContext(Dispatchers.IO) {
                val fs = app.locations.get(s.fsId) ?: throw IllegalStateException("This place isn't connected")
                if (s.entry.name.lowercase().endsWith(".zip")) Gerber.boardFromZip(app.materializer.local(fs, s.entry))
                else {
                    val dir = fs.parentOf(s.entry.path)
                    val siblings = dir?.let { d -> runCatching { fs.list(d) }.getOrNull() }.orEmpty()
                        .filter { !it.isDir && Gerber.isGerberLike(it.name) && it.size < 20L * 1024 * 1024 }.take(40)
                    val files = (siblings.ifEmpty { listOf(s.entry) }).map { e -> e.name to app.materializer.local(fs, e).readText() }
                    Gerber.board(files)
                }
            }
        }.onSuccess { b ->
            board = b
            // Start like a finished board seen from the top: hide the bottom side and the paste.
            hidden.addAll(b.layers.filter { it.kind in setOf(LayerKind.BOTTOM_SILK, LayerKind.BOTTOM_MASK, LayerKind.BOTTOM_PASTE, LayerKind.TOP_PASTE) }.map { it.name })
        }.onFailure { error = it.message }
    }

    Column(Modifier.fillMaxSize()) {
        Bar(s.entry.name, onBack = { nav.back() }) { TextButton(onClick = { bottom = !bottom; hidden.clear(); board?.let { b -> hidden.addAll(b.layers.filter { l -> isOtherSide(l.kind, bottom) }.map { it.name }) } }) { Text(if (bottom) "Top" else "Bottom") }
            app.locations.get(s.fsId)?.let { com.gydlab.gydfile.ui.viewers.FileMenu(nav, it, s.entry, { r -> nav.replace(s.copy(entry = r)) }) }
        }
        val b = board
        when {
            error != null -> Empty("Couldn't read the board: $error")
            b == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            b.layers.isEmpty() -> Empty("No Gerber or drill files found here")
            else -> {
                Box(Modifier.fillMaxWidth().weight(1f).background(Color(0xFF0E1A12)).pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ -> scale = (scale * zoom).coerceIn(0.5f, 40f); offset += pan }
                }) {
                    Canvas(Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)) {
                        drawBoard(b, b.layers.filter { it.name !in hidden }, bottom)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    b.layers.forEach { l ->
                        FilterChip(selected = l.name !in hidden, onClick = { if (l.name in hidden) hidden.remove(l.name) else hidden.add(l.name) },
                            leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(layerColor(l.kind).copy(alpha = 1f))) },
                            label = { Text(l.kind.label.takeIf { l.kind != LayerKind.OTHER } ?: l.name, fontSize = 12.sp) })
                    }
                }
                val bounds = b.bounds
                Text(buildString {
                    if (bounds != null) append("%.1f × %.1f mm".format(bounds.width, bounds.height))
                    append(" · ${b.copperLayers} copper layer${if (b.copperLayers == 1) "" else "s"}")
                    if (b.holes.isNotEmpty()) append(" · ${b.holes.size} holes in ${b.drillTable.size} sizes")
                    b.layers.flatMap { it.warnings }.distinct().firstOrNull()?.let { append(" · $it") }
                }, Modifier.padding(horizontal = 12.dp), color = g.muted, fontSize = 12.5.sp)
                if (b.drillTable.isNotEmpty()) Text("Drills: " + b.drillTable.entries.joinToString("  ") { "%.2f mm ×%d".format(it.key, it.value) },
                    Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), color = g.muted, fontSize = 12.sp)
            }
        }
    }
}

private fun isOtherSide(k: LayerKind, bottom: Boolean) = if (bottom) k in setOf(LayerKind.TOP_SILK, LayerKind.TOP_MASK, LayerKind.TOP_PASTE, LayerKind.BOTTOM_PASTE)
    else k in setOf(LayerKind.BOTTOM_SILK, LayerKind.BOTTOM_MASK, LayerKind.BOTTOM_PASTE, LayerKind.TOP_PASTE)

private fun DrawScope.drawBoard(board: Board, layers: List<Layer>, bottom: Boolean) {
    val bb = board.bounds ?: return
    val pad = 16f
    val k = min((size.width - 2 * pad) / bb.width.toFloat().coerceAtLeast(0.01f), (size.height - 2 * pad) / bb.height.toFloat().coerceAtLeast(0.01f))
    val ox = (size.width - bb.width.toFloat() * k) / 2; val oy = (size.height - bb.height.toFloat() * k) / 2
    fun px(x: Double) = if (bottom) size.width - (ox + ((x - bb.minX) * k).toFloat()) else ox + ((x - bb.minX) * k).toFloat()
    fun py(y: Double) = oy + ((bb.maxY - y) * k).toFloat()
    val order = if (bottom) layers.sortedByDescending { it.kind.order }.sortedBy { it.kind == LayerKind.DRILL || it.kind == LayerKind.OUTLINE } else layers
    for (layer in order) {
        val color = layerColor(layer.kind)
        drawIntoCanvas { canvas -> canvas.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, size), Paint()) }
        for (p in layer.prims) {
            val c = if (p.clear) Color.Black else color
            val blend = if (p.clear) BlendMode.Clear else BlendMode.SrcOver
            when (p) {
                is Prim.Track -> drawLine(c, Offset(px(p.x1), py(p.y1)), Offset(px(p.x2), py(p.y2)), (p.ap.a * k).toFloat().coerceAtLeast(1f),
                    if (p.ap.kind == Aperture.Kind.RECT) StrokeCap.Square else StrokeCap.Round, blendMode = blend)
                is Prim.Flash -> flash(p.ap, px(p.x), py(p.y), k, c, blend)
                is Prim.Region -> drawPath(Path().apply { p.points.forEachIndexed { i, pt -> if (i == 0) moveTo(px(pt.x), py(pt.y)) else lineTo(px(pt.x), py(pt.y)) }; close() }, c, blendMode = blend)
                is Prim.Hole -> drawCircle(color, (p.dia * k / 2).toFloat().coerceAtLeast(1f), Offset(px(p.x), py(p.y)))
            }
        }
        drawIntoCanvas { it.restore() }
    }
}

private fun DrawScope.flash(ap: Aperture, x: Float, y: Float, k: Float, c: Color, blend: BlendMode) {
    val w = (ap.a * k).toFloat(); val h = (ap.b * k).toFloat()
    when (ap.kind) {
        Aperture.Kind.CIRCLE -> drawCircle(c, w / 2, Offset(x, y), blendMode = blend)
        Aperture.Kind.RECT -> drawRect(c, Offset(x - w / 2, y - h / 2), Size(w, h), blendMode = blend)
        Aperture.Kind.OBROUND -> drawRoundRect(c, Offset(x - w / 2, y - h / 2), Size(w, h), androidx.compose.ui.geometry.CornerRadius(min(w, h) / 2), blendMode = blend)
        Aperture.Kind.POLYGON -> drawPath(Path().apply {
            val n = ap.sides.coerceIn(3, 12); val r = w / 2
            for (i in 0 until n) { val a = Math.toRadians(ap.rotation + 360.0 * i / n); val px = x + r * cos(a).toFloat(); val py = y - r * sin(a).toFloat(); if (i == 0) moveTo(px, py) else lineTo(px, py) }
            close()
        }, c, blendMode = blend)
    }
}

/** A bill of materials from a CSV or Excel file: parts grouped, counts checked. */
@Composable
fun BomScreen(nav: Nav, s: Screen.Bom) {
    val app = GydFileApp.app
    val g = LocalGyd.current
    var bom by remember { mutableStateOf<Bom?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(s) {
        runCatching {
            withContext(Dispatchers.IO) {
                val fs = app.locations.get(s.fsId) ?: throw IllegalStateException("This place isn't connected")
                val f = app.materializer.local(fs, s.entry)
                val rows = when (FileTypes.extensionOf(s.entry.name)) {
                    "xlsx", "xlsm" -> OfficeReader.xlsxSheets(f).firstOrNull()?.rows.orEmpty()
                    else -> OfficeReader.csvRows(f)
                }
                BomReader.read(rows) ?: throw IllegalStateException("No BOM columns found (like Designator, Quantity, Value)")
            }
        }.onSuccess { bom = it }.onFailure { failed = it.message }
    }
    Column(Modifier.fillMaxSize()) {
        Bar(s.entry.name, onBack = { nav.back() }) { TextButton(onClick = { nav.replace(Screen.View(s.fsId, s.entry)) }) { Text("As table") }
            app.locations.get(s.fsId)?.let { com.gydlab.gydfile.ui.viewers.FileMenu(nav, it, s.entry, { r -> nav.replace(s.copy(entry = r)) }) }
        }
        val b = bom
        when {
            failed != null -> Empty(failed!!)
            b == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                item {
                    Card {
                        Column {
                            Text("${b.uniqueParts} different parts, ${b.totalParts} in all", fontWeight = FontWeight.SemiBold)
                            if (b.mismatched.isNotEmpty()) Text("${b.mismatched.size} lines where the quantity doesn't match the designators", color = g.warn, fontSize = 12.5.sp)
                            if (b.missingMpn.isNotEmpty() && b.columns.containsKey("mpn")) Text("${b.missingMpn.size} lines without a part number", color = g.warn, fontSize = 12.5.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                items(b.lines) { l ->
                    val bad = l in b.mismatched
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${l.qty}×", fontWeight = FontWeight.Bold, color = if (bad) g.warn else androidx.compose.ui.graphics.Color.Unspecified, modifier = Modifier.width(44.dp))
                            Column(Modifier.weight(1f)) {
                                Text(listOf(l.value, l.footprint).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { l.description.ifBlank { "Part" } }, fontWeight = FontWeight.SemiBold)
                                if (l.mpn.isNotBlank()) Text(l.mpn, color = g.muted, fontSize = 12.5.sp)
                                if (l.designators.isNotEmpty()) Text(l.designators.joinToString(", "), color = g.muted, fontSize = 12.sp, maxLines = 3)
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
}

/** Names of tables that look like a bill of materials. */
fun looksLikeBom(name: String) = Regex("(^|[^a-z])bom([^a-z]|$)|bill.?of.?materials", RegexOption.IGNORE_CASE).containsMatchIn(name) &&
    FileTypes.extensionOf(name) in setOf("csv", "xlsx", "xlsm", "tsv")
