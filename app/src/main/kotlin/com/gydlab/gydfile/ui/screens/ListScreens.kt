package com.gydlab.gydfile.ui.screens

import androidx.compose.runtime.collectAsState

import androidx.compose.material3.AssistChip

import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.horizontalScroll

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.types.Family
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Block
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.EntryRow
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.icons.FileIcon
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.ui.openEntry
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.trashEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CategoryScreen(nav: Nav, s: Screen.Category) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val all by app.index.files.collectAsState()
    LaunchedEffect(s) { app.index.refresh() }
    val list = remember(all, s) { all?.let { com.gydlab.gydfile.data.MediaIndex.byExtensions(it, s.extensions) } }
    Column(Modifier.fillMaxSize()) {
        Bar(s.title, onBack = { nav.back() })
        val l = list
        when {
            l == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            l.isEmpty() -> Empty("No files of this kind")
            else -> {
                Text("${l.size} files · ${Sizes.human(l.sumOf { it.size })}", color = LocalGyd.current.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
                LazyColumn(Modifier.fillMaxSize().padding(12.dp).clip(RoundedCornerShape(18.dp)).background(LocalGyd.current.line), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    items(l, key = { it.path }) { e ->
                        EntryRow(e, subtitle = "${FileTypes.of(e.name).belongsTo} · ${Sizes.human(e.size)} · ${File(e.path).parentFile?.name ?: ""}") {
                            openEntry(nav, scope, app.locations.internal, e, l)
                        }
                    }
                }
            }
        }
    }
}

/** A list handed over by another screen (large files, junk, and so on), with delete. */
@Composable
fun FileListScreen(nav: Nav, s: Screen.FileList) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val gone = remember { mutableStateListOf<String>() }
    val selected = remember { mutableStateListOf<String>() }
    val list = s.files.filter { it.path !in gone }
    Column(Modifier.fillMaxSize()) {
        Bar(s.title, onBack = { nav.back() })
        if (s.note.isNotEmpty()) Text(s.note, color = LocalGyd.current.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
        Text("${list.size} files · ${Sizes.human(list.sumOf { it.size })}", color = LocalGyd.current.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        LazyColumn(Modifier.weight(1f).padding(12.dp).clip(RoundedCornerShape(18.dp)).background(LocalGyd.current.line), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            items(list, key = { it.path }) { e ->
                val sel = e.path in selected
                EntryRow(e, selected = sel, selecting = true, subtitle = "${Sizes.human(e.size)} · ${File(e.path).parent ?: ""}",
                    onClick = { if (sel) selected.remove(e.path) else selected.add(e.path) },
                    onLongClick = { openEntry(nav, scope, app.locations.internal, e) })
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (selected.size == list.size) selected.clear() else { selected.clear(); selected.addAll(list.map { it.path }) } }, Modifier.weight(1f)) {
                Text(if (selected.size == list.size && list.isNotEmpty()) "Select none" else "Select all")
            }
            Button(enabled = selected.isNotEmpty(), onClick = {
                val pick = list.filter { it.path in selected }
                scope.task("Couldn't delete") {
                    trashEntries(app.locations.internal, pick)
                    gone.addAll(pick.map { it.path }); selected.clear()
                }
            }, modifier = Modifier.weight(1f)) { Text("Move ${Sizes.human(list.filter { it.path in selected }.sumOf { it.size })} to bin") }
        }
    }
}

@Composable
fun SearchScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<VEntry>>(emptyList()) }
    LaunchedEffect(q) {
        if (q.length < 2) { results = emptyList(); return@LaunchedEffect }
        delay(250)
        results = withContext(Dispatchers.Default) { app.index.refresh(); com.gydlab.gydfile.data.MediaIndex.search(app.index.files.value.orEmpty(), q) }
    }
    Column(Modifier.fillMaxSize()) {
        Bar("Search", onBack = { nav.back() })
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 14.dp), placeholder = { Text("File name") },
            leadingIcon = { GIcon(GI.search) }, singleLine = true, shape = RoundedCornerShape(50))
        Text("Searching phone storage. Search in clouds and servers comes in the next phase.", color = LocalGyd.current.muted, fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp))
        LazyColumn(Modifier.fillMaxSize().padding(12.dp).clip(RoundedCornerShape(18.dp)).background(LocalGyd.current.line), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            items(results, key = { it.path }) { e ->
                EntryRow(e, subtitle = "${FileTypes.of(e.name).belongsTo} · ${File(e.path).parent?.removePrefix(app.locations.internal.root) ?: ""}") {
                    openEntry(nav, scope, app.locations.internal, e, results)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotosScreen(nav: Nav) {
    val app = GydFileApp.app
    val all by app.index.files.collectAsState()
    LaunchedEffect(Unit) { app.index.refresh() }
    val list = remember(all) { all?.let { com.gydlab.gydfile.data.MediaIndex.byExtensions(it, extsOf(Family.IMAGE, Family.VIDEO) - setOf("srt", "cr3", "nef")) } }
    val month = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }
    Column(Modifier.fillMaxSize()) {
        Bar("Photos")
        val saved by app.connections.all.collectAsState()
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip(onClick = { nav.go(Screen.GooglePhotos) }, label = { Text("Google Photos") })
            AssistChip(onClick = { nav.go(Screen.Similar) }, label = { Text("Similar photos") })
            AssistChip(onClick = { nav.go(Screen.ScreenSort) }, label = { Text("Sort screenshots and documents") })
            saved.filter { it.kind != com.gydlab.gydfile.core.vfs.FsKind.LOCAL }.forEach { c ->
                AssistChip(onClick = { nav.go(Screen.PlacePhotos(c.id)) }, label = { Text(c.title, maxLines = 1) })
            }
        }
        val l = list
        when {
            l == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            l.isEmpty() -> Empty("No photos or videos on this phone yet")
            else -> {
                val groups = l.groupBy { month.format(Date(it.modified)) }
                LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("${l.size} photos and videos on this phone. Tap a place above to see the photos kept there.",
                            color = LocalGyd.current.muted, fontSize = 12.5.sp, modifier = Modifier.padding(4.dp))
                    }
                    groups.forEach { (m, items) ->
                        item(span = { GridItemSpan(maxLineSpan) }) { Section(m) }
                        items(items, key = { it.path }) { e ->
                            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(LocalGyd.current.line)
                                .clickable { nav.go(Screen.View(app.locations.internal.id, e, l)) }) {
                                AsyncImage(model = File(e.path), contentDescription = e.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                if (FileTypes.isVideo(e.name)) Box(Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(3.dp)) {
                                    GIcon(GI.play, size = 12.dp, tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Every file type GydFile knows, with its icon. An orange dot marks types this phone has no app for. */
@Composable
fun TypesScreen(nav: Nav) {
    val app = GydFileApp.app
    val all = remember { FileTypes.known.sortedWith(compareBy({ it.family.ordinal }, { it.extension })) }
    Column(Modifier.fillMaxSize()) {
        Bar("File type icons", onBack = { nav.back() })
        LazyVerticalGrid(GridCells.Adaptive(78.dp), Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("${all.size} file types. The colour shows the group, the picture shows the kind, and the label shows the extension. An orange dot means no app on this phone opens that type.",
                    color = LocalGyd.current.muted, fontSize = 12.5.sp, modifier = Modifier.padding(4.dp))
            }
            items(all, key = { it.extension }) { t ->
                val none = app.openWith.forName("x.${t.extension}") == com.gydlab.gydfile.data.Opener.None
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box {
                        FileIcon("x.${t.extension}", size = 38.dp)
                        if (none) Box(Modifier.align(Alignment.TopEnd).width(11.dp).height(11.dp).clip(RoundedCornerShape(50)).background(LocalGyd.current.warn))
                    }
                    Text(".${t.extension}", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(t.belongsTo, fontSize = 10.sp, color = LocalGyd.current.muted, maxLines = 2, lineHeight = 12.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
}
