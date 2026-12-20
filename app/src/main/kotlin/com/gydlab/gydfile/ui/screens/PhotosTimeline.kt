package com.gydlab.gydfile.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** One month of the timeline. */
private class MonthGroup(val key: Int, val title: String, val year: Int, val items: List<VEntry>)

/**
 * The phone's photos and videos as a timeline, newest first, grouped by the month and year each
 * one was taken. The month stays on screen while scrolling, the year bar jumps to a year, and a
 * long press starts choosing (a whole month at once, or everything).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotosScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val all by app.index.files.collectAsState()
    LaunchedEffect(Unit) { app.index.refresh() }
    val taken by produceState<Map<String, Long>?>(null, all) { value = withContext(Dispatchers.IO) { app.media.takenDates() } }
    val media = remember { extsOf(Family.IMAGE, Family.VIDEO) - setOf("srt", "cr3", "nef", "psd", "ai", "svg", "ico") }
    val groups by produceState<List<MonthGroup>?>(null, all, taken) {
        val a = all ?: return@produceState
        val t = taken ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val fmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
            val cal = Calendar.getInstance()
            fun whenOf(e: VEntry) = t[e.path] ?: e.modified
            com.gydlab.gydfile.data.MediaIndex.byExtensions(a, media, 50_000)
                .sortedByDescending { whenOf(it) }
                .groupBy { cal.timeInMillis = whenOf(it); cal.get(Calendar.YEAR) * 100 + cal.get(Calendar.MONTH) }
                .map { (k, items) -> cal.timeInMillis = whenOf(items[0]); MonthGroup(k, fmt.format(cal.time), k / 100, items) }
        }
    }
    val selected = remember { mutableStateListOf<String>() }
    val grid = rememberLazyGridState()

    Column(Modifier.fillMaxSize()) {
        Bar("Photos")
        val g = groups
        val flat = remember(g) { g?.flatMap { it.items }.orEmpty() }
        if (selected.isNotEmpty()) SelectTopBar(selected.size, flat.size,
            onAll = { selected.clear(); selected.addAll(flat.map { it.path }) }, onNone = { selected.clear() })
        else {
            val saved by app.connections.all.collectAsState()
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip(onClick = { nav.go(Screen.GooglePhotos) }, label = { Text("Google Photos") })
                AssistChip(onClick = { nav.go(Screen.Similar) }, label = { Text("Similar photos") })
                AssistChip(onClick = { nav.go(Screen.ScreenSort) }, label = { Text("Sort screenshots and documents") })
                saved.filter { it.kind != com.gydlab.gydfile.core.vfs.FsKind.LOCAL }.forEach { c ->
                    AssistChip(onClick = { nav.go(Screen.PlacePhotos(c.id)) }, label = { Text(c.title, maxLines = 1) })
                }
            }
        }
        when {
            g == null -> { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
            g.isEmpty() -> { Empty("No photos or videos on this phone yet"); return@Column }
        }
        // Where each month starts in the grid (one header item, then its photos).
        val starts = remember(g) { var i = 1; g!!.map { m -> i.also { i += 1 + m.items.size } } }
        val years = remember(g) { g!!.map { it.year }.distinct() }
        val current by remember(g) { derivedStateOf { val first = grid.firstVisibleItemIndex; g!!.getOrNull(starts.indexOfLast { it <= first }.coerceAtLeast(0)) } }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            years.forEach { y ->
                FilterChip(current?.year == y, { scope.launch { grid.scrollToItem(starts[g!!.indexOfFirst { it.year == y }]) } }, { Text("$y") })
            }
        }
        Box(Modifier.weight(1f)) {
            LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxSize().padding(horizontal = 12.dp), state = grid,
                horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("${flat.size} photos and videos, by the month they were taken. Long-press to choose.",
                        color = LocalGyd.current.muted, fontSize = 12.5.sp, modifier = Modifier.padding(4.dp))
                }
                g!!.forEach { m ->
                    item(span = { GridItemSpan(maxLineSpan) }, key = "m${m.key}") {
                        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp, start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                Text("${m.items.size} items", color = LocalGyd.current.muted, fontSize = 12.sp)
                            }
                            val allIn = m.items.all { it.path in selected }
                            TextButton(onClick = {
                                if (allIn) selected.removeAll(m.items.map { it.path }.toSet())
                                else m.items.forEach { if (it.path !in selected) selected.add(it.path) }
                            }) { Text(if (allIn) "Unselect month" else "Select month") }
                        }
                    }
                    items(m.items, key = { it.path }) { e ->
                        val sel = e.path in selected
                        Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(LocalGyd.current.line)
                            .then(if (sel) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)) else Modifier)
                            .combinedClickable(
                                onClick = { if (selected.isNotEmpty()) { if (sel) selected.remove(e.path) else selected.add(e.path) } else nav.go(Screen.View(app.locations.internal.id, e, flat)) },
                                onLongClick = { if (!sel) selected.add(e.path) },
                            )) {
                            AsyncImage(model = coil.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(File(e.path)).size(300).build(),
                                contentDescription = e.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            if (FileTypes.isVideo(e.name)) Box(Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(3.dp)) {
                                GIcon(GI.play, size = 12.dp, tint = Color.White)
                            }
                            if (selected.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (sel) MaterialTheme.colorScheme.primary else Color(0x66000000)), contentAlignment = Alignment.Center) {
                                if (sel) GIcon(GI.check, size = 12.dp, tint = Color.White)
                            }
                        }
                    }
                }
            }
            // The month and year being looked at, always on screen.
            current?.let { m ->
                Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xDD1B2235)).padding(horizontal = 12.dp, vertical = 5.dp)) {
                    Text(m.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        val picked = flat.filter { it.path in selected }
        if (picked.isNotEmpty()) {
            val copied = PhotoClipboard.edits
            if (copied != null && picked.any { FileTypes.isImage(it.name) }) Row(Modifier.padding(horizontal = 12.dp)) {
                TextButton(onClick = {
                    val photos = picked.filter { FileTypes.isImage(it.name) }
                    selected.clear()
                    scope.task("Couldn't apply the edits") {
                        val n = PhotoClipboard.applyTo(photos)
                        withContext(Dispatchers.Main) { toast("Applied the copied edits to $n photo(s). The edited copies are beside the originals.") }
                    }
                }) { Text("Paste copied edits on ${picked.count { FileTypes.isImage(it.name) }} photo(s)") }
            }
            FileActionsBar(nav, app.locations.internal, picked, onClear = { selected.clear() }) { removed ->
                selected.removeAll(removed.toSet()); app.index.forget(removed)
            }
        }
    }
}
