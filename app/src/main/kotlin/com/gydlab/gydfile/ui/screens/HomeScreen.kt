package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.analyze.Forecast
import com.gydlab.gydfile.core.types.Family
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.Space
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.ui.Badge
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Block
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.EntryRow
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.PlaceRow
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.icon
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.ui.icons.IconTile
import com.gydlab.gydfile.ui.kindName
import com.gydlab.gydfile.ui.openEntry
import com.gydlab.gydfile.ui.theme.LocalGyd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun extsOf(vararg families: Family): Set<String> = FileTypes.known.filter { it.family in families }.map { it.extension }.toSet()

@Composable
fun HomeScreen(nav: Nav, files: FilesState) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    var space by remember { mutableStateOf<Space?>(null) }
    var forecast by remember { mutableStateOf<Double?>(null) }
    var recent by remember { mutableStateOf<List<VEntry>>(emptyList()) }
    val connections by app.connections.all.collectAsState()
    val volumes = remember { app.locations.volumes() }
    val g = LocalGyd.current

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val s = app.locations.internal.space()
            app.settings.recordUsage(s.used)
            space = s
            forecast = Forecast.daysUntilFull(app.settings.usage(), s.total)
        }
    }
    val indexed by app.index.files.collectAsState()
    LaunchedEffect(Unit) { app.index.refresh() }
    LaunchedEffect(indexed) { indexed?.let { recent = com.gydlab.gydfile.data.MediaIndex.recent(it, 8) } }

    Column(Modifier.fillMaxSize()) {
        Bar("GydFile") {
            IconButton(onClick = { nav.go(Screen.Search) }) { GIcon(GI.search) }
            IconButton(onClick = { nav.go(Screen.Types) }) { GIcon(GI.grid) }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Card {
                Column {
                    val s = space
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Text("Internal storage", color = g.muted, fontSize = 13.sp)
                            Text(if (s != null) "${Sizes.human(s.used)} of ${Sizes.human(s.total)}" else "…", style = MaterialTheme.typography.headlineSmall)
                        }
                        forecast?.let { d ->
                            val text = when { d < 1 -> "Full today"; d < 60 -> "Full in about ${d.toInt()} days"; d < 730 -> "Full in about ${(d / 30).toInt()} months"; else -> null }
                            if (text != null) Badge(text, g.warn, g.warnSoft)
                        }
                    }
                    if (s != null) {
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(g.line)) {
                            Box(Modifier.fillMaxWidth((s.used.toFloat() / s.total.coerceAtLeast(1)).coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("${Sizes.human(s.free)} free" + if (forecast == null) " · the forecast appears after a few days of use" else "", color = g.muted, fontSize = 12.5.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(Modifier.clickable { nav.go(Screen.Advisor) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(GI.bolt, g.warn)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Make room", fontWeight = FontWeight.SemiBold)
                        Text("See what to move to places with space, and what you can delete safely", color = g.muted, fontSize = 12.5.sp)
                    }
                }
            }
            // Phase 3: documents filed with GydCore, and warranties.
            if (com.gydlab.gydfile.gyd.GydLink.supported()) {
                val filing by com.gydlab.gydfile.gyd.DocFiler.entries.collectAsState()
                LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.gydlab.gydfile.gyd.DocFiler.load(GydFileApp.app) } }
                val toFile = filing.count { it.state == com.gydlab.gydfile.gyd.DocFiler.State.SUGGESTED }
                val soon = filing.count { e -> e.warrantyEnds?.let { it - System.currentTimeMillis() in 0..30 * 86_400_000L } == true }
                Spacer(Modifier.height(12.dp))
                Card(Modifier.clickable { nav.go(Screen.Filed) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconTile(GI.flag, Color(0xFF1C5FD6))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Filed documents and warranties", fontWeight = FontWeight.SemiBold)
                            Text(
                                listOfNotNull(
                                    if (toFile > 0) "$toFile to file" else null,
                                    if (soon > 0) "$soon ${if (soon == 1) "warranty ends" else "warranties end"} this month" else null,
                                ).joinToString(" · ").ifEmpty { "Receipts, tickets and invoices, kept with what GydCore remembers" },
                                color = g.muted, fontSize = 12.5.sp,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            val tiles = listOf(
                Triple(GI.img, "Photos", Color(0xFFD6336C)) to { nav.tab(Screen.Photos) },
                Triple(GI.vid, "Videos", Color(0xFF9C36B5)) to { nav.go(Screen.Category("Videos", extsOf(Family.VIDEO))) },
                Triple(GI.mus, "Audio", Color(0xFF6741D9)) to { nav.go(Screen.Category("Audio", extsOf(Family.AUDIO))) },
                Triple(GI.doc, "Docs", Color(0xFF1C5FD6)) to { nav.go(Screen.Category("Documents", extsOf(Family.PDF, Family.WORD, Family.SHEET, Family.SLIDE, Family.TEXT, Family.BOOK))) },
                Triple(GI.dl, "Download", Color(0xFF2F9E44)) to { nav.go(Screen.Downloads) },
                Triple(GI.zip, "Archives", Color(0xFF9C6B00)) to { nav.go(Screen.Category("Archives", extsOf(Family.ARCHIVE))) },
                Triple(GI.apk, "APKs", Color(0xFF2B8A3E)) to { nav.go(Screen.Category("App installers", extsOf(Family.APP))) },
                Triple(GI.split, "Engineer", Color(0xFF3B5BDB)) to { nav.go(Screen.Category("Electronics and CAD", extsOf(Family.ELECTRONICS, Family.CAD))) },
            )
            tiles.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (t, go) ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable { go() }.padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            IconTile(t.first, t.third, size = 38.dp)
                            Spacer(Modifier.height(5.dp))
                            Text(t.second, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1)
                        }
                    }
                }
            }
            Section("Tools")
            Block {
                PlaceRow(GI.refresh, Color(0xFF1C5FD6), "Flows", "Copy, move, rename and sync new files by themselves") { nav.go(Screen.Flows) }
                PlaceRow(GI.lock, Color(0xFF5B6478), "Vault", "Files encrypted with your PIN") { nav.go(Screen.Vault) }
                PlaceRow(GI.shield, Color(0xFF2F9E44), "Free space safely", "Remove phone files that are already backed up") { nav.go(Screen.FreeSpace) }
                PlaceRow(GI.apk, Color(0xFF2B8A3E), "Apps", "Space per app and unused apps") { nav.go(Screen.Apps) }
                PlaceRow(GI.wifi, Color(0xFF0B9B8A), "Share on Wi-Fi", "Open a folder from a browser or FTP app on another device") { nav.go(Screen.Share) }
                PlaceRow(GI.shield, Color(0xFFC4501D), "Locked folders", "Android/data and Android/obb, with Shizuku or root") { nav.go(Screen.Root) }
            }
            Section("Locations", "Add") { nav.go(Screen.Connections) }
            Block {
                val places = listOf(app.locations.internal) + volumes + connections.map { app.locations.forConnection(it) }
                places.forEach { fs ->
                    PlaceRow(fs.icon, MaterialTheme.colorScheme.primary, fs.title, if (fs.id == "local" && space != null) "${Sizes.human(space!!.free)} free" else fs.kindName) {
                        files.active = 0; files.panes[0].show(fs); nav.tab(Screen.Files)
                    }
                }
            }
            if (recent.isNotEmpty()) {
                Section("Recent", "See all") { nav.go(Screen.Recent) }
                Block { recent.forEach { e -> EntryRow(e, onLongClick = { nav.go(Screen.Recent) }, onClick = { openEntry(nav, scope, app.locations.internal, e, recent) }) } }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
