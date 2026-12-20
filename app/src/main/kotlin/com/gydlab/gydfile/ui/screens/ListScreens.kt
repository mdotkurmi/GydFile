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
    val all by app.index.files.collectAsState()
    LaunchedEffect(s) { app.index.refresh() }
    val list = remember(all, s) { all?.let { com.gydlab.gydfile.data.MediaIndex.byExtensions(it, s.extensions) } }
    Column(Modifier.fillMaxSize()) {
        Bar(s.title, onBack = { nav.back() })
        val l = list
        if (l == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
        Text("${l.size} files · ${Sizes.human(l.sumOf { it.size })} · long-press to choose", color = LocalGyd.current.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        ChoosableList(nav, app.locations.internal, l, Modifier.weight(1f), empty = "No files of this kind",
            subtitle = { e -> "${FileTypes.of(e.name).belongsTo} · ${Sizes.human(e.size)} · ${File(e.path).parentFile?.name ?: ""}" })
    }
}

/** Recently changed files on the phone, newest first, with choosing and actions. */
@Composable
fun RecentScreen(nav: Nav) {
    val app = GydFileApp.app
    val all by app.index.files.collectAsState()
    LaunchedEffect(Unit) { app.index.refresh() }
    val list = remember(all) { all?.let { com.gydlab.gydfile.data.MediaIndex.recent(it, 500) } }
    Column(Modifier.fillMaxSize()) {
        Bar("Recent", onBack = { nav.back() })
        val l = list
        if (l == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
        Text("The ${l.size} newest files · long-press to choose", color = LocalGyd.current.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        ChoosableList(nav, app.locations.internal, l, Modifier.weight(1f), empty = "No recent files",
            subtitle = { e -> "${Sizes.human(e.size)} · ${com.gydlab.gydfile.ui.dateTime(e.modified)} · ${File(e.path).parentFile?.name ?: ""}" })
    }
}

/** A list handed over by another screen (large files, junk, and so on): tap to view, long-press to choose. */
@Composable
fun FileListScreen(nav: Nav, s: Screen.FileList) {
    val app = GydFileApp.app
    Column(Modifier.fillMaxSize()) {
        Bar(s.title, onBack = { nav.back() })
        if (s.note.isNotEmpty()) Text(s.note, color = LocalGyd.current.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
        Text("${s.files.size} files · ${Sizes.human(s.files.sumOf { it.size })} · tap to view, long-press to choose", color = LocalGyd.current.muted, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        ChoosableList(nav, app.locations.internal, s.files, Modifier.weight(1f), empty = "Nothing left here",
            subtitle = { e -> "${Sizes.human(e.size)} · ${File(e.path).parent?.removePrefix(app.locations.internal.root) ?: ""}" })
    }
}

@Composable
fun SearchScreen(nav: Nav) {
    val app = GydFileApp.app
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
        Text("Searching phone storage. Long-press results to choose them.", color = LocalGyd.current.muted, fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp))
        ChoosableList(nav, app.locations.internal, results, Modifier.weight(1f), empty = if (q.length < 2) "Type at least two letters" else "Nothing found",
            subtitle = { e -> "${FileTypes.of(e.name).belongsTo} · ${File(e.path).parent?.removePrefix(app.locations.internal.root) ?: ""}" })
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
