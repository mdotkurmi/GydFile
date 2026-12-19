package com.gydlab.gydfile.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Environment
import android.media.MediaScannerConnection
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/** What the editor does to a photo, applied the same way to the preview and the saved copy. */
data class Edits(
    val turns: Int = 0, val flip: Boolean = false,
    /** Crop as fractions of each side to cut away. */
    val cutLeft: Float = 0f, val cutTop: Float = 0f, val cutRight: Float = 0f, val cutBottom: Float = 0f,
    val brightness: Float = 0f, val contrast: Float = 1f, val saturation: Float = 1f,
)

fun applyEdits(src: Bitmap, e: Edits): Bitmap {
    val m = Matrix().apply { postRotate(90f * e.turns); if (e.flip) postScale(-1f, 1f) }
    val turned = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    val x = (turned.width * e.cutLeft).toInt(); val y = (turned.height * e.cutTop).toInt()
    val w = max(1, (turned.width * (1 - e.cutLeft - e.cutRight)).toInt()); val h = max(1, (turned.height * (1 - e.cutTop - e.cutBottom)).toInt())
    val cropped = Bitmap.createBitmap(turned, x.coerceIn(0, turned.width - 1), y.coerceIn(0, turned.height - 1),
        w.coerceAtMost(turned.width - x), h.coerceAtMost(turned.height - y))
    val cm = ColorMatrix().apply { setSaturation(e.saturation) }
    val c = e.contrast; val b = e.brightness * 255f + (1 - c) * 128f
    cm.postConcat(ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, b, 0f, c, 0f, 0f, b, 0f, 0f, c, 0f, b, 0f, 0f, 0f, 1f, 0f)))
    val out = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(cropped, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) })
    return out
}

private fun decode(f: File, maxSide: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    var s = 1
    while (max(o.outWidth, o.outHeight) / s > maxSide) s *= 2
    val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
    // Turn it the way the camera recorded, so edits start from what the person sees.
    val deg = runCatching { ExifInterface(f.path).rotationDegrees }.getOrDefault(0)
    return if (deg == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
}

private val gpsTags = listOf(
    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
    ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION, ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_SPEED,
)

@Composable
fun EditorScreen(nav: Nav, s: Screen.Editor) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    var source by remember { mutableStateOf<File?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var edits by remember { mutableStateOf(Edits()) }
    var tool by remember { mutableIntStateOf(0) }
    var stripLocation by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(s) {
        withContext(Dispatchers.IO) {
            val fs = app.locations.get(s.fsId) ?: run { failed = true; return@withContext }
            val f = runCatching { app.materializer.local(fs, s.entry) }.getOrNull() ?: run { failed = true; return@withContext }
            source = f
            preview = decode(f, 1280) ?: run { failed = true; null }
        }
    }
    val shown = remember(preview, edits) { preview?.let { applyEdits(it, edits) } }

    fun save() {
        val f = source ?: return
        saving = true
        scope.task("Couldn't save the photo") {
            try {
                val full = decode(f, 4096) ?: throw IllegalStateException("Can't read the photo")
                val out = applyEdits(full, edits)
                val fs = app.locations.get(s.fsId)
                val dir = if (fs?.kind == FsKind.LOCAL) f.parentFile!! else File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "GydFile edits").apply { mkdirs() }
                val base = s.entry.name.substringBeforeLast('.') + " (edited).jpg"
                var target = File(dir, base); var n = 2
                while (target.exists()) target = File(dir, VPaths.numbered(base, n++))
                target.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                // Keep the camera details, without the turn (already applied) and, if asked, without the location.
                runCatching {
                    val old = ExifInterface(f.path); val new = ExifInterface(target.path)
                    listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
                        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH)
                        .plus(if (stripLocation) emptyList() else gpsTags)
                        .forEach { t -> old.getAttribute(t)?.let { new.setAttribute(t, it) } }
                    new.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                    new.saveAttributes()
                }
                target.setLastModified(System.currentTimeMillis())
                MediaScannerConnection.scanFile(app, arrayOf(target.path), null, null)
                withContext(Dispatchers.Main) { toast("Saved ${target.name}" + if (stripLocation) " without the location" else ""); nav.back() }
            } finally { saving = false }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Edit ${s.entry.name}", onBack = { nav.back() }) { TextButton(enabled = shown != null && !saving, onClick = { save() }) { Text("Save copy") } }
        if (failed) { Empty("This photo can't be edited here"); return@Column }
        Box(Modifier.fillMaxWidth().weight(1f).padding(12.dp), contentAlignment = Alignment.Center) {
            val b = shown
            if (b == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Turn", "Crop", "Light", "Colour").forEachIndexed { i, t -> FilterChip(selected = tool == i, onClick = { tool = i }, label = { Text(t) }) }
            TextButton(onClick = { edits = Edits() }) { Text("Reset") }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            when (tool) {
                0 -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { edits = edits.copy(turns = (edits.turns + 3) % 4) }) { Text("Left") }
                    OutlinedButton(onClick = { edits = edits.copy(turns = (edits.turns + 1) % 4) }) { Text("Right") }
                    OutlinedButton(onClick = { edits = edits.copy(flip = !edits.flip) }) { Text("Mirror") }
                }
                1 -> {
                    SliderRow("Left", edits.cutLeft, 0f..0.45f) { edits = edits.copy(cutLeft = it) }
                    SliderRow("Right", edits.cutRight, 0f..0.45f) { edits = edits.copy(cutRight = it) }
                    SliderRow("Top", edits.cutTop, 0f..0.45f) { edits = edits.copy(cutTop = it) }
                    SliderRow("Bottom", edits.cutBottom, 0f..0.45f) { edits = edits.copy(cutBottom = it) }
                }
                2 -> {
                    SliderRow("Brightness", edits.brightness, -0.5f..0.5f) { edits = edits.copy(brightness = it) }
                    SliderRow("Contrast", edits.contrast, 0.5f..1.8f) { edits = edits.copy(contrast = it) }
                }
                else -> SliderRow("Saturation", edits.saturation, 0f..2f) { edits = edits.copy(saturation = it) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(stripLocation, { stripLocation = it })
                Text("Leave out where the photo was taken", fontSize = 13.sp)
            }
            Text("The original stays as it is; the edit is saved as a new photo beside it.", color = g.muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    var v by remember(label, value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.padding(end = 8.dp), fontSize = 13.sp)
        Slider(v, { v = it }, valueRange = range, onValueChangeFinished = { onChange(v) }, modifier = Modifier.weight(1f))
    }
}
