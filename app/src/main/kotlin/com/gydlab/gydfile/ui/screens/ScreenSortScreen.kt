package com.gydlab.gydfile.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import coil.compose.AsyncImage
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.journal.Op
import com.gydlab.gydfile.core.photos.PicInfo
import com.gydlab.gydfile.core.photos.PicKind
import com.gydlab.gydfile.core.photos.PicVerdict
import com.gydlab.gydfile.core.photos.ScreenSorter
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

private val folders = mapOf(PicKind.SCREENSHOT to "Pictures/Screenshots", PicKind.SCREEN_PHOTO to "Pictures/Photos of screens", PicKind.DOCUMENT to "Pictures/Documents")
private val titles = mapOf(PicKind.SCREENSHOT to "Screenshots", PicKind.SCREEN_PHOTO to "Photos of screens", PicKind.DOCUMENT to "Pictures of documents")

private fun screenSizes(c: Context): List<Pair<Int, Int>> {
    val out = mutableListOf<Pair<Int, Int>>()
    val wm = c.getSystemService(WindowManager::class.java)
    if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { out += it.width() to it.height() }
    @Suppress("DEPRECATION") DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }.let { out += it.widthPixels to it.heightPixels }
    c.resources.displayMetrics.let { out += it.widthPixels to it.heightPixels }
    return out.distinct()
}

/** Sorts screenshots, camera photos of screens and pictures of documents out of the camera roll. */
@Composable
fun ScreenSortScreen(nav: Nav) {
    val app = GydFileApp.app
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    var lookInside by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<PicVerdict>?>(null) }
    val picked = remember { mutableStateListOf<String>() }
    var checksMissing by remember { mutableStateOf(false) }

    fun scan() {
        found = null; picked.clear(); checksMissing = false
        scope.task("Couldn't finish sorting") {
            val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.4f).build())
            val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                val root = app.locations.internal.root
                val skip = folders.values.map { "$root/$it/".lowercase() }
                val pics = app.media.byExtensions(setOf("jpg", "jpeg", "png", "heic", "webp"), 6000).filter { e ->
                    val p = e.path.lowercase()
                    (p.startsWith("$root/dcim/".lowercase()) || p.startsWith("$root/pictures/".lowercase())) && skip.none { p.startsWith(it) }
                }
                val screens = screenSizes(context)
                val out = ArrayList<PicVerdict>()
                pics.forEachIndexed { i, e ->
                    progress = "Looking at ${i + 1} of ${pics.size}"
                    val f = File(e.path)
                    val exif = runCatching { ExifInterface(f.path) }.getOrNull()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }
                    val info = PicInfo(f.path, f.name, bounds.outWidth, bounds.outHeight, exif?.getAttribute(ExifInterface.TAG_MAKE)?.takeIf { it.isNotBlank() },
                        exif?.getAttribute(ExifInterface.TAG_EXPOSURE_TIME) != null, app.media.ownerApp(f.path))
                    var verdict = ScreenSorter.judge(info, screens)
                    if (verdict.kind == PicKind.PHOTO && lookInside && (info.cameraMake != null || info.hasExposure)) {
                        val bmp = small(f) ?: return@forEachIndexed
                        try {
                            val img = InputImage.fromBitmap(bmp, 0)
                            val labels = runCatching { labeler.process(img).await().associate { it.text to it.confidence } }.onFailure { checksMissing = true }.getOrNull()
                            val text = runCatching { reader.process(img).await() }.onFailure { checksMissing = true }.getOrNull()
                            if (labels != null || text != null) {
                                val lines = text?.textBlocks?.sumOf { it.lines.size } ?: 0
                                verdict = ScreenSorter.judge(info, screens, labels.orEmpty(), text?.text?.count { !it.isWhitespace() } ?: 0, lines)
                            }
                        } finally { bmp.recycle() }
                    }
                    if (verdict.kind != PicKind.PHOTO) out += verdict
                }
                found = out
                picked.addAll(out.filter { it.kind == PicKind.SCREENSHOT || it.confidence >= 0.75f }.map { it.info.path })
            } finally { progress = null; labeler.close(); reader.close() }
        }
    }

    fun move() {
        val chosen = found.orEmpty().filter { it.info.path in picked }
        scope.task("Couldn't move every picture") {
            val root = app.locations.internal.root
            val moves = ArrayList<Pair<String, String>>()
            val scanned = ArrayList<String>()
            val movedFrom = HashSet<String>()
            for (v in chosen) {
                val dir = File(root, folders.getValue(v.kind)).apply { mkdirs() }
                val src = File(v.info.path)
                var dst = File(dir, src.name); var n = 2
                while (dst.exists()) dst = File(dir, VPaths.numbered(src.name, n++))
                if (src.renameTo(dst)) { moves += dst.path to src.parent!!; movedFrom += src.path; scanned += src.path; scanned += dst.path }
            }
            if (moves.isNotEmpty()) app.journal.add("Sorted ${moves.size} pictures", "Screenshots, photos of screens and documents moved into Pictures", Op.Moves(app.locations.internal.id, moves))
            MediaScannerConnection.scanFile(context, scanned.toTypedArray(), null, null)
            withContext(Dispatchers.Main) {
                found = found?.filterNot { it.info.path in movedFrom }
                picked.clear()
                toast("Moved ${moves.size} pictures. You can undo this in Activity.")
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Sort screenshots and documents", onBack = { nav.back() })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            item {
                Text("GydFile looks through DCIM and Pictures for screenshots, camera photos of screens, and pictures of documents, " +
                    "and moves the ones you tick into their own folders in Pictures. The pictures are checked on this phone; nothing is uploaded.",
                    color = g.muted, fontSize = 12.5.sp)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { lookInside = !lookInside }) {
                    Checkbox(lookInside, { lookInside = it }); Text("Look inside camera photos (finds screens and documents; slower)", fontSize = 13.sp)
                }
                Button(enabled = progress == null, onClick = { scan() }) { Text(if (found == null) "Look through my pictures" else "Look again") }
                progress?.let { Spacer(Modifier.height(6.dp)); Text(it, color = g.muted, fontSize = 12.5.sp); LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp)) }
                if (checksMissing) Text("Google Play services is still getting the picture checks ready, so photos of screens and documents may be missed. Try again in a few minutes on Wi-Fi.",
                    color = g.warn, fontSize = 12.5.sp)
            }
            found?.let { list ->
                item {
                    Spacer(Modifier.height(10.dp))
                    if (list.isEmpty()) Empty("Nothing to sort: no screenshots, photos of screens or documents among your camera photos")
                    else Card {
                        Column {
                            Text("${picked.size} of ${list.size} pictures ticked", fontWeight = FontWeight.SemiBold)
                            Text("Ticked ones go to ${folders.values.joinToString(", ")}.", color = g.muted, fontSize = 12.5.sp)
                            Spacer(Modifier.height(8.dp))
                            Button(enabled = picked.isNotEmpty(), onClick = { move() }) { Text("Move ${picked.size}") }
                        }
                    }
                }
                for (kind in listOf(PicKind.SCREENSHOT, PicKind.SCREEN_PHOTO, PicKind.DOCUMENT)) {
                    val group = list.filter { it.kind == kind }
                    if (group.isEmpty()) continue
                    item(key = kind.name) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { Section("${titles.getValue(kind)} · ${group.size}") }
                            TextButton(onClick = { val all = group.map { it.info.path }; if (picked.containsAll(all)) picked.removeAll(all.toSet()) else picked.addAll(all.filterNot { it in picked }) }) { Text("All") }
                        }
                    }
                    items(group, key = { it.info.path }) { v ->
                        Row(Modifier.fillMaxWidth().clickable { if (v.info.path in picked) picked.remove(v.info.path) else picked.add(v.info.path) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(v.info.path in picked, { if (it) picked.add(v.info.path) else picked.remove(v.info.path) })
                            AsyncImage(File(v.info.path), null, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(g.line), contentScale = ContentScale.Crop)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(v.info.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.5.sp)
                                Text(v.reason.replaceFirstChar { it.uppercase() } + if (v.kind != PicKind.SCREENSHOT) " (${(v.confidence * 100).toInt()}% sure)" else "",
                                    color = g.muted, fontSize = 12.sp, maxLines = 2)
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
}

/** A copy of about 640 px on its longer side, enough for the picture checks. */
private fun small(f: File): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    if (o.outWidth <= 0) return null
    var s = 1
    while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 640) s *= 2
    return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
}
