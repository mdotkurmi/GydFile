package com.gydlab.gydfile.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.analyze.BackupMatcher
import com.gydlab.gydfile.core.photos.GooglePhotos
import com.gydlab.gydfile.core.photos.PhotoPrint
import com.gydlab.gydfile.core.photos.PhotosTransfer
import com.gydlab.gydfile.core.photos.SimilarPhotos
import com.gydlab.gydfile.core.photos.SimilarSet
import com.gydlab.gydfile.core.types.Family
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.Vfs
import com.gydlab.gydfile.data.DriveAuth
import com.gydlab.gydfile.ui.Badge
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import com.gydlab.gydfile.ui.trashEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A picture from any place: phone files directly, others through the download cache. */
@Composable
fun PlaceThumb(fs: Vfs, e: VEntry, modifier: Modifier = Modifier) {
    val app = GydFileApp.app
    val model by produceState<Any?>(if (fs.kind == FsKind.LOCAL) File(e.path) else null, fs.id, e.path) {
        if (fs.kind != FsKind.LOCAL) value = runCatching { withContext(Dispatchers.IO) { app.materializer.local(fs, e) } }.getOrNull()
    }
    Box(modifier.background(LocalGyd.current.line)) {
        if (model != null) AsyncImage(model = model, contentDescription = e.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/** Lists of each place's photos, kept while the app is open, so going back shows them at once. */
object PlaceCache { val lists = java.util.concurrent.ConcurrentHashMap<String, List<VEntry>>() }

/** Every photo and video in one cloud or server, newest first. */
@Composable
fun PlacePhotosScreen(nav: Nav, s: Screen.PlacePhotos) {
    val app = GydFileApp.app
    val fs = remember { app.locations.get(s.fsId) }
    var count by remember { mutableStateOf(0) }
    var list by remember { mutableStateOf(PlaceCache.lists[s.fsId]) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(s.fsId) {
        if (fs == null) return@LaunchedEffect
        val media = extsOf(Family.IMAGE, Family.VIDEO)
        val fresh = runCatching {
            withContext(Dispatchers.IO) {
                BackupMatcher.index(fs, fs.root, limit = 20_000) { count = it }.filter { FileTypes.extensionOf(it.name) in media }.sortedByDescending { it.modified }
            }
        }.onFailure { if (list == null) error = it.message }.getOrNull()
        if (fresh != null) { list = fresh; PlaceCache.lists[s.fsId] = fresh }
    }
    Column(Modifier.fillMaxSize()) {
        Bar(fs?.title ?: "Photos", onBack = { nav.back() })
        val l = list
        when {
            fs == null -> Empty("This place isn't connected")
            error != null -> Empty("Couldn't read ${fs.title}: $error")
            l == null -> { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Looking through ${fs.title}: $count files so far", Modifier.padding(16.dp), color = LocalGyd.current.muted) }
            l.isEmpty() -> Empty("No photos or videos in ${fs.title}")
            else -> LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("${l.size} photos and videos. Each picture is downloaded when you scroll to it.", color = LocalGyd.current.muted, fontSize = 12.5.sp, modifier = Modifier.padding(4.dp))
                }
                items(l.take(3000), key = { it.path }) { e ->
                    PlaceThumb(fs, e, Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).clickable { nav.go(Screen.View(fs.id, e, l)) })
                }
            }
        }
    }
}

/** Near-identical shots (bursts, re-saved copies): keeps the sharpest of each set. */
@Composable
fun SimilarScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    var done by remember { mutableStateOf(0) }
    var total by remember { mutableStateOf(0) }
    var sets by remember { mutableStateOf<List<SimilarSet>?>(null) }
    val remove = remember { mutableStateListOf<String>() }
    var confirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        sets = withContext(Dispatchers.Default) {
            val photos = app.media.byExtensions(setOf("jpg", "jpeg", "png", "heic", "webp"), 4000)
            total = photos.size
            // Fingerprints are remembered per photo, so only new photos are read again.
            val prints = photos.mapNotNull { e -> runCatching { com.gydlab.gydfile.data.PhotoMemos.print(e) }.getOrNull().also { done++ } }
            com.gydlab.gydfile.data.PhotoMemos.prints.save(keep = photos.map { it.path }.toHashSet())
            SimilarPhotos.group(prints)
        }
        sets?.forEach { s -> s.photos.filter { it != s.best }.forEach { remove.add(it.path) } }
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Similar photos", onBack = { nav.back() })
        val l = sets
        when {
            l == null -> { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Comparing photos: $done of $total", Modifier.padding(16.dp), color = g.muted) }
            l.isEmpty() -> Empty("No near-identical photos found")
            else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                item {
                    val bytes = l.flatMap { it.photos }.filter { it.path in remove }.sumOf { it.bytes }
                    Card {
                        Column {
                            Text("${l.size} sets of similar photos", fontWeight = FontWeight.SemiBold)
                            Text("The sharpest of each set is kept (green). Tap a photo to keep or remove it. Selected: ${remove.size} photos, ${Sizes.human(bytes)}.", color = g.muted, fontSize = 12.5.sp)
                            Spacer(Modifier.height(8.dp))
                            Button(enabled = remove.isNotEmpty(), onClick = { confirm = true }) { Text("Move ${remove.size} to the recycle bin") }
                        }
                    }
                }
                items(l, key = { it.best.path }) { set ->
                    Section("${set.photos.size} similar · ${Sizes.human(set.photos.sumOf { it.bytes })}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(set.photos, key = { it.path }) { p ->
                            val out = p.path in remove
                            Box(Modifier.size(112.dp).clip(RoundedCornerShape(10.dp))
                                .border(3.dp, if (out) MaterialTheme.colorScheme.error else g.ok, RoundedCornerShape(10.dp))
                                .clickable { if (out) remove.remove(p.path) else remove.add(p.path) }) {
                                AsyncImage(model = File(p.path), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                Box(Modifier.align(Alignment.BottomStart).padding(4.dp)) {
                                    if (p == set.best) Badge("Best", g.ok, g.okSoft) else if (out) Badge("Remove", Color.White, MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
    if (confirm) {
        val chosen = sets.orEmpty().flatMap { it.photos }.filter { it.path in remove }
        ConfirmDialog("Move ${chosen.size} photos to the recycle bin?", "You can bring them back from the recycle bin for ${app.bin.keepDays} days.", "Move", { confirm = false }) {
            confirm = false
            scope.task("Couldn't move them") {
                trashEntries(app.locations.internal, chosen.map { val f = File(it.path); VEntry(f.name, f.path, false, it.bytes, f.lastModified()) })
                withContext(Dispatchers.Main) {
                    val gone = chosen.map { it.path }.toSet()
                    sets = sets?.map { s -> s.copy(photos = s.photos.filterNot { it.path in gone }) }?.filter { it.photos.size > 1 }
                    remove.clear(); toast("Moved ${chosen.size} photos to the recycle bin")
                }
            }
        }
    }
}


/**
 * Google Photos: pick photos in Google's own picker, then copy them to another Google account or
 * to any place. Google no longer lets apps read a whole library, so whole-library moves go
 * through Google's partner sharing (explained on screen).
 */
@Composable
fun GooglePhotosScreen(nav: Nav) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val g = LocalGyd.current
    val saved by app.connections.all.collectAsState()
    val accounts = saved.filter { it.kind == FsKind.GOOGLE_DRIVE && it.account.isNotBlank() }.map { it.account }.distinct()
    var from by remember { mutableStateOf(accounts.firstOrNull()) }
    var status by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<List<GooglePhotos.Picked>>(emptyList()) }
    var fromToken by remember { mutableStateOf("") }
    var copyTo by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun pick() {
        val acc = from ?: return
        status = "Opening Google Photos…"
        scope.launch(Dispatchers.IO) {
            try {
                val token = app.drive.tokenFor(acc, listOf(GooglePhotos.SCOPE_PICK))
                fromToken = token
                val gp = GooglePhotos { token }
                val session = gp.startPicking()
                withContext(Dispatchers.Main) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.pickerUri.trimEnd('/') + "/autoclose")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                status = "Pick photos in Google Photos, then press Done there. Waiting…"
                if (!gp.waitForPick(session)) throw IllegalStateException("No photos were picked in time")
                picked = gp.picked(session.id)
                gp.endPicking(session.id)
            } catch (e: DriveAuth.NeedsConsent) {
                problem = "Google needs your OK first. Allow it, then press Pick photos again."
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = explainGoogle(e.message ?: e.javaClass.simpleName)
            } finally { status = null }
        }
    }
    problem?.let { p ->
        androidx.compose.material3.AlertDialog(onDismissRequest = { problem = null }, title = { Text("Google Photos didn't open") },
            text = { androidx.compose.foundation.text.selection.SelectionContainer { Text(p, fontSize = 13.sp, modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) } },
            confirmButton = { TextButton(onClick = { problem = null }) { Text("OK") } })
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Google Photos", onBack = { nav.back() })
        LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxSize().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    if (accounts.isEmpty()) {
                        Empty("Add your Google accounts first (in Clouds and servers). Each one can then be used here.")
                        Button(onClick = { nav.go(Screen.Connections) }) { Text("Add a Google account") }
                        return@Column
                    }
                    Section("Copy from")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.take(3).forEach { a -> FilterChip(selected = from == a, onClick = { from = a; picked = emptyList() }, label = { Text(a, fontSize = 12.sp, maxLines = 1) }) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = status == null && from != null, onClick = { pick() }) { Text("Pick photos") }
                        OutlinedButton(onClick = { guide = true }) { Text("Move a whole library") }
                    }
                    status?.let { Spacer(Modifier.height(8.dp)); Text(it, color = g.muted, fontSize = 12.5.sp); LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp)) }
                    Text("Google lets apps read only the photos you pick, up to 2000 at a time.", color = g.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    if (picked.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Card {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${picked.size} picked", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                Button(onClick = { copyTo = true }) { Text("Copy to…") }
                            }
                        }
                    }
                }
            }
            items(picked, key = { it.id }) { p ->
                AsyncImage(
                    model = ImageRequest.Builder(context).data(p.thumbUrl(300)).addHeader("Authorization", "Bearer $fromToken").build(),
                    contentDescription = p.name, contentScale = ContentScale.Crop,
                    modifier = Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(g.line),
                )
            }
        }
    }

    if (copyTo) {
        val others = accounts.filter { it != from }
        val places = remember { app.locations.all() }
        AlertDialog(
            onDismissRequest = { copyTo = false },
            title = { Text("Copy ${picked.size} to") },
            text = {
                Column {
                    others.forEach { a ->
                        Text("Google Photos · $a", Modifier.fillMaxWidth().clickable {
                            copyTo = false
                            copyToAccount(a, from!!, fromToken, picked) { status = it }
                        }.padding(vertical = 12.dp))
                    }
                    places.forEach { fs ->
                        Text(fs.title, Modifier.fillMaxWidth().clickable {
                            copyTo = false
                            copyToPlace(fs, fromToken, picked) { status = it }
                        }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { copyTo = false }) { Text("Cancel") } },
        )
    }
    if (guide) {
        AlertDialog(
            onDismissRequest = { guide = false },
            title = { Text("Move a whole Google Photos library") },
            text = {
                Text("Google doesn't let apps read a whole library any more, but Google Photos can share one account's library with another:\n\n" +
                    "1. In the old account's Google Photos, open Settings, then Sharing, then Partner sharing, and invite the new account.\n" +
                    "2. In the new account, accept, and turn on \"Save to your account\" for all photos.\n" +
                    "3. Once they've all arrived, you can stop sharing.\n\nFor a smaller set, use Pick photos here instead.", fontSize = 13.5.sp)
            },
            confirmButton = {
                TextButton(onClick = {
                    guide = false
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://photos.google.com/settings")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Open Google Photos settings") }
            },
            dismissButton = { TextButton(onClick = { guide = false }) { Text("Close") } },
        )
    }
}

private fun copyToAccount(to: String, from: String, fromToken: String, items: List<GooglePhotos.Picked>, onStatus: (String?) -> Unit) {
    val app = GydFileApp.app
    app.scope.task("Copying to $to stopped") {
        try {
            val toToken = app.drive.tokenFor(to, listOf(GooglePhotos.SCOPE_ADD))
            val r = PhotosTransfer(GooglePhotos { fromToken }, GooglePhotos { toToken }).run(items, onProgress = { onStatus("Copying to $to: ${it.done} of ${it.total}") })
            app.journal.add("Copied ${r.done} photos to Google Photos", "From $from to $to" + if (r.failed.isNotEmpty()) " · ${r.failed.size} failed" else "",
                com.gydlab.gydfile.core.journal.Op.Note("google-photos"))
            withContext(Dispatchers.Main) { toast("Copied ${r.done} of ${r.total} to $to" + if (r.failed.isNotEmpty()) ". ${r.failed.first().second}" else "") }
        } finally { onStatus(null) }
    }
}

private fun copyToPlace(fs: Vfs, token: String, items: List<GooglePhotos.Picked>, onStatus: (String?) -> Unit) {
    val app = GydFileApp.app
    app.scope.task("Copying to ${fs.title} stopped") {
        try {
            val gp = GooglePhotos { token }
            val dir = fs.find(fs.root, "Google Photos") ?: fs.mkdir(fs.root, "Google Photos")
            var n = 0
            for (p in items) {
                onStatus("Copying to ${fs.title}: $n of ${items.size}")
                if (fs.find(dir.path, p.name) == null) gp.open(p).use { i -> fs.create(dir.path, p.name).use { o -> i.copyTo(o, 256 * 1024) } }
                n++
            }
            withContext(Dispatchers.Main) { toast("Copied $n photos to ${fs.title}, folder Google Photos") }
        } finally { onStatus(null) }
    }
}

/** Google's error in plain words first, then its own full message, so the cause is never cut off. */
internal fun explainGoogle(raw: String): String {
    val r = raw.lowercase()
    val plain = when {
        "has not been used in project" in r || "service_disabled" in r || "is disabled" in r ->
            "This Google API is turned off in your Google Cloud project. In Google Cloud, open APIs and services, turn on the Google Photos Picker API (and the Photos Library API for copying to another account), wait a few minutes, then try again."
        "insufficient" in r && "scope" in r ->
            "Google gave GydFile less access than it needs. In your Google Cloud project, add the Google Photos scopes on the OAuth consent screen (Data access), then sign in to the account again."
        "access_denied" in r || "not a test user" in r || "has not completed the google verification" in r ->
            "This Google account isn't on the app's tester list. In Google Cloud, add it under the OAuth consent screen's test users."
        else -> null
    }
    return listOfNotNull(plain, "What Google said:\n$raw").joinToString("\n\n")
}
