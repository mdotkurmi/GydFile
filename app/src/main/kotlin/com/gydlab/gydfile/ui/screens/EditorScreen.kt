package com.gydlab.gydfile.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.image.Adjust
import com.gydlab.gydfile.core.image.Look
import com.gydlab.gydfile.core.image.PixelOps
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.TextDialog
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

private enum class Tool(val label: String) {
    CROP("Crop"), ADJUST("Adjust"), LOOKS("Filters"), AUTO("Auto"), DRAW("Draw"), TEXT("Text"), CUT("Cut-out"),
    LAYER("Add a photo"), MATCH("Match colours"), COPY("Copy edits"), FRAME("Frame"),
}

/**
 * Edits copied from one photo, to paste on another photo or on many at once from the Photos tab.
 * Only the looks travel (light, colour, filters, matched colours and frames), not crops or drawings.
 */
object PhotoClipboard {
    var edits by mutableStateOf<List<PhotoStep>?>(null)

    fun portable(steps: List<PhotoStep>): List<PhotoStep> = steps.flatMap { if (it is Many) it.steps else listOf(it) }
        .filter { it is Tone || it is Frame || it is Match }

    /** Makes an edited copy of each photo beside it; returns how many were done. */
    suspend fun applyTo(photos: List<com.gydlab.gydfile.core.vfs.VEntry>): Int {
        val steps = edits ?: return 0
        var n = 0
        for (e in photos) {
            val f = File(e.path)
            var img = decode(f, 4096) ?: continue
            val out = PhotoRender.apply(img, Many(steps))
            if (out !== img) img.recycle()
            img = out
            val target = editOutput("local", e, "edited", "jpg", picture = true)
            target.outputStream().use { img.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            img.recycle()
            runCatching {
                val old = ExifInterface(f.path); val new = ExifInterface(target.path)
                listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL).forEach { t -> old.getAttribute(t)?.let { new.setAttribute(t, it) } }
                new.saveAttributes()
            }
            announce(target); n++
        }
        return n
    }
}

/** Reads a picture another app hands over (the photo picker), no bigger than [maxSide]. */
private fun decodeUri(uri: android.net.Uri, maxSide: Int): Bitmap? {
    val cr = GydFileApp.app.contentResolver
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
    var sample = 1
    while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
    var bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
    if (max(bmp.width, bmp.height) > maxSide) {
        val k = maxSide.toFloat() / max(bmp.width, bmp.height)
        bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
    }
    val deg = runCatching { cr.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0 }.getOrDefault(0)
    return if (deg == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
}

/** The subject's outline (white where the subject is), found on the phone by Google Play services. */
private suspend fun subjectMask(b: Bitmap): Bitmap {
    val seg = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build())
    try {
        val r = runCatching { seg.process(InputImage.fromBitmap(b, 0)).await() }.getOrElse {
            throw IllegalStateException("Google Play services is still getting the cut-out tool ready. Try again in a minute")
        }
        val buf = r.foregroundConfidenceMask ?: throw IllegalStateException("No subject found")
        buf.rewind()
        val px = IntArray(b.width * b.height)
        for (i in px.indices) { val a = (buf.get().coerceIn(0f, 1f) * 255).toInt(); px[i] = (a shl 24) or 0xFFFFFF }
        return Bitmap.createBitmap(px, b.width, b.height, Bitmap.Config.ARGB_8888)
    } finally { seg.close() }
}

/** [src] with everything but its subject see-through, cut to the subject's edges. */
private fun subjectOnly(src: Bitmap, mask: Bitmap): Bitmap {
    val cut = PhotoRender.cut(src, Cut(CutMode.CLEAR, 0, mask))
    val px = IntArray(cut.width * cut.height).also { cut.getPixels(it, 0, cut.width, 0, 0, cut.width, cut.height) }
    var l = cut.width; var t = cut.height; var r = -1; var bt = -1
    for (y in 0 until cut.height) for (x in 0 until cut.width) if ((px[y * cut.width + x] ushr 24) > 40) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > bt) bt = y }
    if (r < l || bt < t) return cut
    return Bitmap.createBitmap(cut, l, t, r - l + 1, bt - t + 1).also { if (it !== cut) cut.recycle() }
}

private val palette = listOf(0xFFFFFF, 0x111522, 0xE03131, 0xF59F00, 0xFFE81A, 0x2F9E44, 0x1E5EFF, 0x9C36B5, 0xF783AC)
private val stickers = listOf("😀", "😂", "😍", "🥳", "👍", "🔥", "❤️", "⭐", "✅", "📌", "🎉", "🙏")

private class AdjustKnob(val label: String, val get: (Adjust) -> Float, val set: (Adjust, Float) -> Adjust, val min: Float = -1f)
private val knobs = listOf(
    AdjustKnob("Exposure", { it.exposure }, { a, v -> a.copy(exposure = v) }),
    AdjustKnob("Brightness", { it.brightness }, { a, v -> a.copy(brightness = v) }),
    AdjustKnob("Contrast", { it.contrast }, { a, v -> a.copy(contrast = v) }),
    AdjustKnob("Highlights", { it.highlights }, { a, v -> a.copy(highlights = v) }),
    AdjustKnob("Shadows", { it.shadows }, { a, v -> a.copy(shadows = v) }),
    AdjustKnob("Saturation", { it.saturation }, { a, v -> a.copy(saturation = v) }),
    AdjustKnob("Vibrance", { it.vibrance }, { a, v -> a.copy(vibrance = v) }),
    AdjustKnob("Warmth", { it.warmth }, { a, v -> a.copy(warmth = v) }),
    AdjustKnob("Tint", { it.tint }, { a, v -> a.copy(tint = v) }),
    AdjustKnob("Fade", { it.fade }, { a, v -> a.copy(fade = v) }, 0f),
    AdjustKnob("Vignette", { it.vignette }, { a, v -> a.copy(vignette = v) }, 0f),
    AdjustKnob("Sharpen", { it.sharpen }, { a, v -> a.copy(sharpen = v) }, 0f),
    AdjustKnob("Grain", { it.grain }, { a, v -> a.copy(grain = v) }, 0f),
)

private fun decode(f: File, maxSide: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    var s = 1
    while (max(o.outWidth, o.outHeight) / (s * 2) >= maxSide) s *= 2
    var bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s; inMutable = false }) ?: return null
    if (max(bmp.width, bmp.height) > maxSide) {
        val k = maxSide.toFloat() / max(bmp.width, bmp.height)
        bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
    }
    // Turn it the way the camera recorded, so edits start from what the person sees.
    val deg = runCatching { ExifInterface(f.path).rotationDegrees }.getOrDefault(0)
    return if (deg == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
}

private val gpsTags = listOf(
    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
    ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION, ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_SPEED,
)

private fun col(rgb: Int) = Color(0xFF000000.toInt() or rgb)

/**
 * GydFile's photo editor: crop with set shapes and straighten, light and colour sliders, filters,
 * one-tap fix, drawing, blur or pixelate to hide things, text and stickers, cut-out of the subject
 * (see-through, new background, blurred background, colour pop) and frames. Every step can be
 * undone; the original photo isn't changed.
 */
@Composable
fun EditorScreen(nav: Nav, s: Screen.Editor) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    var source by remember { mutableStateOf<File?>(null) }
    var original by remember { mutableStateOf<Bitmap?>(null) }
    val steps = remember { mutableStateListOf<PhotoStep>() }
    val results = remember { mutableStateListOf<Bitmap>() }
    val redo = remember { mutableStateListOf<PhotoStep>() }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf<Tool?>(null) }
    var comparing by remember { mutableStateOf(false) }
    var saveDialog by remember { mutableStateOf(false) }
    var leave by remember { mutableStateOf(false) }

    // Drafts for the open tool.
    var geo by remember { mutableStateOf(Geo()) }
    var ratio by remember { mutableStateOf<Float?>(null) }
    var adjust by remember { mutableStateOf(Adjust()) }
    var knob by remember { mutableIntStateOf(0) }
    var look by remember { mutableStateOf(Look.ORIGINAL) }
    var lookStrength by remember { mutableFloatStateOf(1f) }
    val lines = remember { mutableStateListOf<Line>() }
    var brush by remember { mutableStateOf(Brush.PEN) }
    var ink by remember { mutableIntStateOf(0xE03131) }
    var brushSize by remember { mutableFloatStateOf(0.012f) }
    val texts = remember { mutableStateListOf<Words.Item>() }
    var selectedText by remember { mutableIntStateOf(-1) }
    var addText by remember { mutableStateOf(false) }
    var editText by remember { mutableStateOf(false) }
    var mask by remember { mutableStateOf<Bitmap?>(null) }
    var cutMode by remember { mutableStateOf(CutMode.CLEAR) }
    var cutColor by remember { mutableIntStateOf(0x1E5EFF) }
    var frameKind by remember { mutableStateOf(FrameKind.BORDER) }
    var frameWidth by remember { mutableFloatStateOf(0.04f) }
    var frameColor by remember { mutableIntStateOf(0xFFFFFF) }
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    var layer by remember { mutableStateOf<Layer?>(null) }
    var matchRef by remember { mutableStateOf<ColorStats?>(null) }
    var matchThumb by remember { mutableStateOf<Bitmap?>(null) }
    var matchStrength by remember { mutableFloatStateOf(0.8f) }
    var backdropBg by remember { mutableStateOf<Bitmap?>(null) }
    var pickFor by remember { mutableStateOf("") }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val purpose = pickFor
        scope.task("Couldn't read that photo") {
            val bmp = decodeUri(uri, if (purpose == "match") 400 else 1600) ?: throw IllegalStateException("Not a photo")
            withContext(Dispatchers.Main) {
                when (purpose) {
                    "layer" -> layer = Layer(bmp, 0.5f, 0.5f, 0.45f, 0f)
                    "match" -> { matchRef = ColorStats.of(bmp); matchThumb = bmp }
                    "backdrop" -> backdropBg = bmp
                }
            }
        }
    }
    fun pick(purpose: String) { pickFor = purpose; picker.launch("image/*") }
    var soft by remember { mutableStateOf<Bitmap?>(null) }
    var blocks by remember { mutableStateOf<Bitmap?>(null) }

    val base: Bitmap? = results.lastOrNull() ?: original

    LaunchedEffect(s) {
        withContext(Dispatchers.IO) {
            val fs = app.locations.get(s.fsId) ?: run { failed = true; return@withContext }
            val f = runCatching { app.materializer.local(fs, s.entry) }.getOrNull() ?: run { failed = true; return@withContext }
            source = f
            original = decode(f, 1600) ?: run { failed = true; null }
        }
    }

    fun draft(): PhotoStep? = when (tool) {
        Tool.CROP -> geo.takeIf { !it.isNeutral }
        Tool.ADJUST -> Tone(adjust).takeIf { !adjust.isNeutral }
        Tool.LOOKS -> Tone(look.adjust.scaled(lookStrength)).takeIf { look != Look.ORIGINAL }
        Tool.DRAW -> Strokes(lines.toList()).takeIf { lines.isNotEmpty() }
        Tool.TEXT -> Words(texts.toList()).takeIf { texts.isNotEmpty() }
        Tool.CUT -> mask?.let { m -> backdropBg?.let { Backdrop(it, m) } ?: Cut(cutMode, cutColor, m) }
        Tool.FRAME -> Frame(frameKind, frameWidth, frameColor)
        Tool.LAYER -> layer
        Tool.MATCH -> matchRef?.let { Match(it, matchStrength) }
        else -> null
    }

    fun resetDrafts() {
        geo = Geo(); ratio = null; adjust = Adjust(); look = Look.ORIGINAL; lookStrength = 1f
        lines.clear(); texts.clear(); selectedText = -1; mask = null; layer = null; matchRef = null; matchThumb = null; backdropBg = null
        soft?.recycle(); blocks?.recycle(); soft = null; blocks = null
    }

    fun commit(step: PhotoStep, keepRedo: Boolean = false) {
        val b = base ?: return
        busy = true
        scope.task("Couldn't apply that") {
            try {
                val out = PhotoRender.apply(b, step)
                withContext(Dispatchers.Main) { steps.add(step); results.add(out); if (!keepRedo) redo.clear(); tool = null; resetDrafts(); shown = null }
            } finally { busy = false }
        }
    }

    fun open(t: Tool) {
        if (tool != null && tool != t) draft()?.let { commit(it); return }
        resetDrafts(); shown = null
        if (t == Tool.AUTO) {
            val b = base ?: return
            scope.task("Couldn't fix it") {
                val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
                val a = PixelOps.auto(px)
                withContext(Dispatchers.Main) { commit(Tone(a)) }
            }
            return
        }
        tool = t
        if (t == Tool.DRAW) base?.let { b -> scope.task { val so = PhotoRender.blurred(b, 1.6f); val bl = PhotoRender.pixelated(b); withContext(Dispatchers.Main) { soft = so; blocks = bl } } }
    }

    fun undo() {
        if (steps.isEmpty()) return
        redo.add(steps.removeAt(steps.lastIndex)); results.removeAt(results.lastIndex)
    }
    fun redoStep() { redo.removeLastOrNull()?.let { st -> commit(st, keepRedo = true) } }

    // Live preview of the open tool (crop shows the whole turned photo with the crop box over it).
    LaunchedEffect(tool, geo, adjust, look, lookStrength, lines.size, mask, cutMode, cutColor, frameKind, frameWidth, frameColor, base, soft, blocks, layer, matchRef, matchStrength, backdropBg) {
        val b = base ?: return@LaunchedEffect
        delay(40)
        shown = withContext(Dispatchers.Default) {
            runCatching {
                when (tool) {
                    Tool.CROP -> PhotoRender.geo(b, geo, withCrop = false)
                    Tool.ADJUST -> if (adjust.isNeutral) null else PhotoRender.tone(b, adjust)
                    Tool.LOOKS -> if (look == Look.ORIGINAL) null else PhotoRender.tone(b, look.adjust.scaled(lookStrength))
                    Tool.DRAW -> if (lines.isEmpty()) null else PhotoRender.strokes(b, lines.toList(), soft, blocks)
                    Tool.CUT -> mask?.let { m -> backdropBg?.let { PhotoRender.backdrop(b, Backdrop(it, m)) } ?: PhotoRender.cut(b, Cut(cutMode, cutColor, m)) }
                    Tool.FRAME -> PhotoRender.frame(b, Frame(frameKind, frameWidth, frameColor))
                    Tool.LAYER -> layer?.let { PhotoRender.layer(b, it) }
                    Tool.MATCH -> matchRef?.let { PhotoRender.match(b, Match(it, matchStrength)) }
                    else -> null
                }
            }.getOrNull()
        }
    }

    fun findSubject() {
        val b = base ?: return
        busy = true
        scope.task("Couldn't find the subject") {
            try { val m = subjectMask(b); withContext(Dispatchers.Main) { mask = m } } finally { busy = false }
        }
    }

    /** Keeps only the person, pet or thing of the added photo, so it can be put on this one. */
    fun cutLayer() {
        val l = layer ?: return
        busy = true
        scope.task("Couldn't find the subject") {
            try {
                val only = subjectOnly(l.pic, subjectMask(l.pic))
                withContext(Dispatchers.Main) { layer = l.copy(pic = only) }
            } finally { busy = false }
        }
    }

    fun save(maxSide: Int, format: Bitmap.CompressFormat, quality: Int, stripLocation: Boolean) {
        val f = source ?: return
        saveDialog = false; busy = true
        val all = steps.toList()
        scope.task("Couldn't save the photo") {
            try {
                var img = decode(f, maxSide) ?: throw IllegalStateException("Can't read the photo")
                for (st in all) { val next = PhotoRender.apply(img, st); if (next !== img) img.recycle(); img = next }
                val ext = when (format) { Bitmap.CompressFormat.PNG -> "png"; Bitmap.CompressFormat.JPEG -> "jpg"; else -> "webp" }
                val target = editOutput(s.fsId, s.entry, "edited", ext, picture = true)
                target.outputStream().use { img.compress(format, quality, it) }
                if (format == Bitmap.CompressFormat.JPEG) runCatching {
                    // Keep the camera details, without the turn (already applied) and, if asked, without the location.
                    val old = ExifInterface(f.path); val new = ExifInterface(target.path)
                    listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
                        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH)
                        .plus(if (stripLocation) emptyList() else gpsTags)
                        .forEach { t -> old.getAttribute(t)?.let { new.setAttribute(t, it) } }
                    new.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                    new.saveAttributes()
                }
                img.recycle()
                announce(target)
                withContext(Dispatchers.Main) { steps.clear(); results.clear(); toast("Saved ${target.name}"); nav.back() }
            } finally { busy = false }
        }
    }

    BackHandler(enabled = steps.isNotEmpty() || tool != null) { if (tool != null) { tool = null; resetDrafts(); shown = null } else leave = true }

    Column(Modifier.fillMaxSize().background(Color(0xFF0B0E17))) {
        Bar("Edit photo", onBack = { if (steps.isNotEmpty()) leave = true else nav.back() }) {
            TextButton(enabled = steps.isNotEmpty() && !busy && tool == null, onClick = { undo() }) { Text("Undo") }
            TextButton(enabled = redo.isNotEmpty() && !busy && tool == null, onClick = { redoStep() }) { Text("Redo") }
            TextButton(enabled = (steps.isNotEmpty() || draft() != null) && !busy, onClick = {
                draft()?.let { commit(it) }
                saveDialog = true
            }) { Text("Save") }
        }
        if (failed) { Empty("This photo can't be edited here"); return@Column }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val pic = if (comparing) original else (shown ?: base)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(10.dp), contentAlignment = Alignment.Center) {
            if (pic == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@BoxWithConstraints }
            val aspect = pic.width.toFloat() / pic.height
            val boxW = maxWidth; val boxH = maxHeight
            val (w, h) = if (boxW / boxH > aspect) (boxH * aspect) to boxH else boxW to (boxW / aspect)
            Box(Modifier.size(w, h)) {
                Image(pic.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                if (!comparing) when (tool) {
                    Tool.CROP -> CropOverlay(geo.crop, ratio?.let { r -> r / aspect }) { geo = geo.copy(crop = it) }
                    Tool.DRAW -> DrawOverlay(brush, ink, brushSize) { lines.add(it) }
                    Tool.TEXT -> TextOverlay(texts, selectedText, { selectedText = it }) { i, item -> texts[i] = item }
                    Tool.LAYER -> layer?.let { l -> LayerOverlay(l) { layer = it } }
                    else -> {}
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x33FFFFFF)).pointerInput(Unit) {
                detectTapGestures(onPress = { comparing = true; tryAwaitRelease(); comparing = false })
            }.padding(horizontal = 12.dp, vertical = 6.dp)) { Text("Hold to compare", color = Color.White, fontSize = 12.sp) }
            Text(if (steps.isEmpty()) "" else "${steps.size} change" + if (steps.size > 1) "s" else "", Modifier.weight(1f).padding(start = 10.dp), color = Color(0xFFAAB2C5), fontSize = 12.sp)
            if (tool != null) {
                TextButton(onClick = { tool = null; resetDrafts(); shown = null }) { Text("Cancel") }
                TextButton(enabled = draft() != null && !busy, onClick = { draft()?.let { commit(it) } }) { Text("Apply") }
            }
        }
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 6.dp)) {
            when (tool) {
                Tool.CROP -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val b0 = base ?: return@Row
                        val turned = if (geo.turns % 2 == 1) b0.height.toFloat() / b0.width else b0.width.toFloat() / b0.height
                        listOf("Free" to null, "Original" to turned, "Square" to 1f, "4:5" to 0.8f, "3:4" to 0.75f, "4:3" to 4f / 3, "16:9" to 16f / 9, "9:16" to 9f / 16).forEach { (n, r) ->
                            FilterChip(ratio == r, {
                                ratio = r
                                geo = geo.copy(crop = if (r == null) geo.crop else fitRatio(r / turned))
                            }, { Text(n) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { geo = geo.copy(turns = (geo.turns + 3) % 4, crop = listOf(0f, 0f, 1f, 1f)); ratio = null }) { Text("⟲") }
                        OutlinedButton(onClick = { geo = geo.copy(turns = (geo.turns + 1) % 4, crop = listOf(0f, 0f, 1f, 1f)); ratio = null }) { Text("⟳") }
                        OutlinedButton(onClick = { geo = geo.copy(flipH = !geo.flipH) }) { Text("Mirror") }
                        OutlinedButton(onClick = { geo = geo.copy(flipV = !geo.flipV) }) { Text("Flip") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Straighten ${"%.1f".format(geo.angle)}°", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                        Slider(geo.angle, { geo = geo.copy(angle = (it * 2).toInt() / 2f) }, valueRange = -30f..30f, modifier = Modifier.weight(1f))
                    }
                }
                Tool.ADJUST -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        knobs.forEachIndexed { i, k -> FilterChip(knob == i, { knob = i }, { Text(k.label + if (k.get(adjust) != 0f) " •" else "") }) }
                    }
                    val k = knobs[knob]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${k.label} ${(k.get(adjust) * 100).toInt()}", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                        Slider(k.get(adjust), { adjust = k.set(adjust, it) }, valueRange = k.min..1f, modifier = Modifier.weight(1f))
                        TextButton(onClick = { adjust = k.set(adjust, 0f) }) { Text("Reset") }
                    }
                }
                Tool.LOOKS -> {
                    val thumb = remember(base) { base?.let { b -> val k = 96f / max(b.width, b.height); Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) } }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Look.entries.forEach { l ->
                            val t = remember(thumb, l) { thumb?.let { PhotoRender.tone(it, l.adjust) } }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { look = l }) {
                                t?.let { Image(it.asImageBitmap(), l.label, Modifier.size(64.dp).clip(RoundedCornerShape(10.dp))
                                    .border(2.dp, if (look == l) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop) }
                                Text(l.label, fontSize = 11.sp)
                            }
                        }
                    }
                    if (look != Look.ORIGINAL) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Strength", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                        Slider(lookStrength, { lookStrength = it }, valueRange = 0f..1f, modifier = Modifier.weight(1f))
                    }
                }
                Tool.DRAW -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Brush.entries.forEach { b -> FilterChip(brush == b, { brush = b }, { Text(b.label) }) }
                        TextButton(enabled = lines.isNotEmpty(), onClick = { lines.removeAt(lines.lastIndex) }) { Text("Undo line") }
                    }
                    if (brush == Brush.PEN || brush == Brush.MARKER) Colours(ink) { ink = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Size", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                        Slider(brushSize, { brushSize = it }, valueRange = 0.004f..0.08f, modifier = Modifier.weight(1f))
                    }
                    if (brush == Brush.BLUR || brush == Brush.PIXELATE) Text("Paint over faces, number plates or names to hide them.", color = g.muted, fontSize = 12.sp)
                }
                Tool.TEXT -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { addText = true }) { Text("Add text") }
                        stickers.forEach { e ->
                            Text(e, fontSize = 24.sp, modifier = Modifier.clickable { texts.add(Words.Item(e, 0.5f, 0.5f, 0.12f, 0x000000, box = false, bold = false)); selectedText = texts.lastIndex })
                        }
                    }
                    val sel = texts.getOrNull(selectedText)
                    if (sel == null) Text("Tap a text to change it; drag it to move it.", color = g.muted, fontSize = 12.sp)
                    else {
                        Colours(sel.color) { texts[selectedText] = sel.copy(color = it) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Size", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                            Slider(sel.size, { texts[selectedText] = sel.copy(size = it) }, valueRange = 0.02f..0.3f, modifier = Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(sel.box, { texts[selectedText] = sel.copy(box = !sel.box) }, { Text("Label") })
                            FilterChip(sel.bold, { texts[selectedText] = sel.copy(bold = !sel.bold) }, { Text("Bold") })
                            TextButton(onClick = { editText = true }) { Text("Change words") }
                            TextButton(onClick = { texts.removeAt(selectedText); selectedText = -1 }) { Text("Remove") }
                        }
                    }
                }
                Tool.CUT -> {
                    if (mask == null) {
                        Text("GydFile finds the person, pet or thing in the photo, on this phone, and separates it from the background.", fontSize = 13.sp)
                        OutlinedButton(enabled = !busy, onClick = { findSubject() }) { Text("Find the subject") }
                    } else {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CutMode.entries.forEach { m -> FilterChip(cutMode == m, { cutMode = m }, { Text(m.label) }) }
                        }
                        if (backdropBg == null) {
                            if (cutMode == CutMode.COLOR) Colours(cutColor) { cutColor = it }
                            if (cutMode == CutMode.CLEAR) Text("Saved as a PNG so the background stays see-through.", color = g.muted, fontSize = 12.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { pick("backdrop") }) { Text(if (backdropBg == null) "Put another photo behind" else "Different photo behind") }
                            if (backdropBg != null) TextButton(onClick = { backdropBg = null }) { Text("Remove it") }
                        }
                    }
                }
                Tool.LAYER -> {
                    val l = layer
                    if (l == null) {
                        Text("Put another photo, or just the person or thing in it, on this one.", fontSize = 13.sp)
                        OutlinedButton(onClick = { pick("layer") }) { Text("Choose a photo") }
                    } else {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(enabled = !busy, onClick = { cutLayer() }) { Text("Keep only its subject") }
                            OutlinedButton(onClick = { pick("layer") }) { Text("Another photo") }
                        }
                        Text("Drag to move; pinch to resize and turn.", color = g.muted, fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Size", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                            Slider(l.w, { layer = l.copy(w = it) }, valueRange = 0.05f..1.5f, modifier = Modifier.weight(1f))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("See-through", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                            Slider(1f - l.opacity, { layer = l.copy(opacity = 1f - it) }, valueRange = 0f..0.9f, modifier = Modifier.weight(1f))
                        }
                    }
                }
                Tool.MATCH -> {
                    if (matchRef == null) {
                        Text("Give this photo the colours and light of another photo, such as one from the same trip or a look you like.", fontSize = 13.sp)
                        OutlinedButton(onClick = { pick("match") }) { Text("Choose the photo to match") }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            matchThumb?.let { Image(it.asImageBitmap(), "Matched photo", Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop) }
                            Text("Strength", fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp))
                            Slider(matchStrength, { matchStrength = it }, valueRange = 0f..1f, modifier = Modifier.weight(1f))
                        }
                        TextButton(onClick = { pick("match") }) { Text("Match a different photo") }
                    }
                }
                Tool.COPY -> {
                    val mine = PhotoClipboard.portable(steps)
                    Text("Copy this photo's light, colours, filters and frame, then paste them on another photo. To do many photos at once, long-press them in Photos and tap Paste copied edits.", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(enabled = mine.isNotEmpty(), onClick = { PhotoClipboard.edits = mine; toast("Copied ${mine.size} edit(s)"); tool = null }) { Text("Copy edits") }
                        OutlinedButton(enabled = PhotoClipboard.edits != null && !busy, onClick = { PhotoClipboard.edits?.let { commit(Many(it)) } }) { Text("Paste copied edits") }
                    }
                    if (mine.isEmpty()) Text("Adjust, use a filter, match colours or add a frame first.", color = g.muted, fontSize = 12.sp)
                }
                Tool.FRAME -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FrameKind.entries.forEach { k -> FilterChip(frameKind == k, { frameKind = k }, { Text(k.label) }) }
                    }
                    if (frameKind != FrameKind.SQUARE_BLUR) Colours(frameColor) { frameColor = it }
                    if (frameKind == FrameKind.BORDER) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Width", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                        Slider(frameWidth, { frameWidth = it }, valueRange = 0.005f..0.15f, modifier = Modifier.weight(1f))
                    }
                }
                else -> Text("Pick a tool. Nothing changes the original photo; Save makes a new copy.", color = g.muted, fontSize = 12.sp)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tool.entries.forEach { t -> FilterChip(tool == t, { if (!busy) open(t) }, { Text(t.label) }) }
            }
        }
    }

    if (addText) TextDialog("Add text", label = "Text", confirm = "Add", onDismiss = { addText = false }) { t ->
        addText = false
        if (t.isNotBlank()) { texts.add(Words.Item(t, 0.5f, 0.5f, 0.07f, 0xFFFFFF, box = false, bold = true)); selectedText = texts.lastIndex }
    }
    if (editText) texts.getOrNull(selectedText)?.let { sel ->
        TextDialog("Change words", initial = sel.text, label = "Text", onDismiss = { editText = false }) { t -> editText = false; if (t.isNotBlank()) texts[selectedText] = sel.copy(text = t) }
    }
    if (saveDialog) SavePhotoDialog(steps.any { it is Cut && it.mode == CutMode.CLEAR }, { saveDialog = false }) { side, fmt, q, strip -> save(side, fmt, q, strip) }
    if (leave) ConfirmDialog("Leave without saving?", "Your edits to this photo haven't been saved.", "Leave", { leave = false }) { leave = false; steps.clear(); results.clear(); nav.back() }
}

/** Moves, resizes and turns an added photo with the fingers. */
@Composable
private fun LayerOverlay(l: Layer, onChange: (Layer) -> Unit) {
    val latest by androidx.compose.runtime.rememberUpdatedState(l)
    Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
        detectTransformGestures { _, pan, zoom, rotation ->
            val c = latest
            onChange(c.copy(x = (c.x + pan.x / size.width).coerceIn(0f, 1f), y = (c.y + pan.y / size.height).coerceIn(0f, 1f),
                w = (c.w * zoom).coerceIn(0.05f, 1.5f), angle = c.angle + rotation))
        }
    }) {
        val w = l.w * size.width; val h = w * l.pic.height / l.pic.width
        drawContext.canvas.nativeCanvas.apply {
            save(); translate(l.x * size.width, l.y * size.height); rotate(l.angle)
            drawRect(-w / 2, -h / 2, w / 2, h / 2, android.graphics.Paint().apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f; color = 0xFF1E5EFF.toInt() })
            restore()
        }
    }
}

/** The biggest centred crop of the given shape; [r] is width over height as fractions of the picture's sides. */
private fun fitRatio(r: Float): List<Float> =
    if (r >= 1f) { val h = 1f / r; listOf(0f, (1 - h) / 2, 1f, (1 + h) / 2) } else { val w = r; listOf((1 - w) / 2, 0f, (1 + w) / 2, 1f) }

@Composable
private fun Colours(selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        palette.forEach { c ->
            Box(Modifier.size(28.dp).clip(CircleShape).background(col(c))
                .border(if (c == selected) 3.dp else 1.dp, if (c == selected) MaterialTheme.colorScheme.primary else Color(0x55888888), CircleShape)
                .clickable { onPick(c) })
        }
    }
}

/** The crop box: drag a corner to resize, drag inside to move. [fracRatio] keeps a set shape (width over height, in fractions). */
@Composable
private fun CropOverlay(crop: List<Float>, fracRatio: Float?, onChange: (List<Float>) -> Unit) {
    var grab by remember { mutableIntStateOf(-1) }
    val reach = with(LocalDensity.current) { 36.dp.toPx() }
    val current by androidx.compose.runtime.rememberUpdatedState(crop)
    Canvas(Modifier.fillMaxSize().pointerInput(fracRatio) {
        detectDragGestures(
            onDragStart = { p ->
                val (l, t, r, b) = current
                val corners = listOf(Offset(l, t), Offset(r, t), Offset(l, b), Offset(r, b)).map { Offset(it.x * size.width, it.y * size.height) }
                val near = corners.withIndex().minBy { hypot(it.value.x - p.x, it.value.y - p.y) }
                grab = if (hypot(near.value.x - p.x, near.value.y - p.y) < reach) near.index
                    else if (p.x in l * size.width..r * size.width && p.y in t * size.height..b * size.height) 4 else -1
            },
            onDrag = { ch, d ->
                val dx = d.x / size.width; val dy = d.y / size.height
                var (l, t, r, b) = current
                val min = 0.06f
                when (grab) {
                    4 -> { val w = r - l; val h = b - t; l = (l + dx).coerceIn(0f, 1f - w); t = (t + dy).coerceIn(0f, 1f - h); r = l + w; b = t + h }
                    0 -> { l = (l + dx).coerceIn(0f, r - min); t = (t + dy).coerceIn(0f, b - min) }
                    1 -> { r = (r + dx).coerceIn(l + min, 1f); t = (t + dy).coerceIn(0f, b - min) }
                    2 -> { l = (l + dx).coerceIn(0f, r - min); b = (b + dy).coerceIn(t + min, 1f) }
                    3 -> { r = (r + dx).coerceIn(l + min, 1f); b = (b + dy).coerceIn(t + min, 1f) }
                    else -> return@detectDragGestures
                }
                if (fracRatio != null && grab in 0..3) {
                    // Keep the shape: the height follows the width, from the corner that isn't moving.
                    var hNeed = (r - l) / fracRatio
                    val fromTop = grab == 2 || grab == 3
                    val room = if (fromTop) 1f - t else b
                    if (hNeed > room) { hNeed = room; val wNeed = hNeed * fracRatio; if (grab == 0 || grab == 2) l = r - wNeed else r = l + wNeed }
                    if (fromTop) b = t + hNeed else t = b - hNeed
                }
                ch.consume()
                onChange(listOf(l, t, r, b))
            },
            onDragEnd = { grab = -1 },
        )
    }) {
        val (l, t, r, b) = crop
        val x0 = l * size.width; val y0 = t * size.height; val x1 = r * size.width; val y1 = b * size.height
        val dim = Color(0x99000000)
        drawRect(dim, Offset.Zero, Size(size.width, y0))
        drawRect(dim, Offset(0f, y1), Size(size.width, size.height - y1))
        drawRect(dim, Offset(0f, y0), Size(x0, y1 - y0))
        drawRect(dim, Offset(x1, y0), Size(size.width - x1, y1 - y0))
        drawRect(Color.White, Offset(x0, y0), Size(x1 - x0, y1 - y0), style = Stroke(2.dp.toPx()))
        for (k in 1..2) {
            val gx = x0 + (x1 - x0) * k / 3; val gy = y0 + (y1 - y0) * k / 3
            drawLine(Color(0x88FFFFFF), Offset(gx, y0), Offset(gx, y1), 1f)
            drawLine(Color(0x88FFFFFF), Offset(x0, gy), Offset(x1, gy), 1f)
        }
        val c = 18.dp.toPx(); val sw = 4.dp.toPx()
        listOf(Offset(x0, y0) to Offset(1f, 1f), Offset(x1, y0) to Offset(-1f, 1f), Offset(x0, y1) to Offset(1f, -1f), Offset(x1, y1) to Offset(-1f, -1f)).forEach { (p, d) ->
            drawLine(Color.White, p, Offset(p.x + c * d.x, p.y), sw)
            drawLine(Color.White, p, Offset(p.x, p.y + c * d.y), sw)
        }
    }
}

@Composable
private fun DrawOverlay(brush: Brush, ink: Int, width: Float, onLine: (Line) -> Unit) {
    var pts by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    Canvas(Modifier.fillMaxSize().pointerInput(brush, ink, width) {
        detectDragGestures(
            onDragStart = { p -> pts = listOf(p.x / size.width to p.y / size.height) },
            onDrag = { ch, _ -> ch.consume(); pts = pts + (ch.position.x / size.width to ch.position.y / size.height) },
            onDragEnd = { if (pts.isNotEmpty()) onLine(Line(brush, ink, width, pts)); pts = emptyList() },
            onDragCancel = { pts = emptyList() },
        )
    }) {
        if (pts.isEmpty()) return@Canvas
        val l = Line(brush, if (brush == Brush.BLUR || brush == Brush.PIXELATE) 0xFFFFFF else ink, width, pts)
        val p = PhotoRender.linePaint(l, size.width.toInt())
        if (brush == Brush.BLUR || brush == Brush.PIXELATE) p.alpha = 110
        drawContext.canvas.nativeCanvas.drawPath(PhotoRender.path(l, size.width.toInt(), size.height.toInt()), p)
    }
}

@Composable
private fun TextOverlay(items: List<Words.Item>, selected: Int, onSelect: (Int) -> Unit, onMove: (Int, Words.Item) -> Unit) {
    val currentItems by androidx.compose.runtime.rememberUpdatedState(items)
    var dragging by remember { mutableIntStateOf(-1) }
    Canvas(Modifier.fillMaxSize()
        .pointerInput(Unit) {
            detectTapGestures { p ->
                val w = size.width; val h = size.height
                onSelect(currentItems.indices.lastOrNull { PhotoRender.bounds(currentItems[it], w, h).contains(p.x, p.y) } ?: -1)
            }
        }
        .pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { p ->
                    val w = size.width; val h = size.height
                    dragging = currentItems.indices.lastOrNull { PhotoRender.bounds(currentItems[it], w, h).contains(p.x, p.y) } ?: -1
                    if (dragging >= 0) onSelect(dragging)
                },
                onDrag = { ch, d ->
                    val i = dragging; if (i < 0) return@detectDragGestures
                    ch.consume()
                    val it0 = currentItems[i]
                    onMove(i, it0.copy(x = (it0.x + d.x / size.width).coerceIn(0f, 1f), y = (it0.y + d.y / size.height).coerceIn(0f, 1f)))
                },
                onDragEnd = { dragging = -1 },
            )
        }) {
        PhotoRender.drawWords(drawContext.canvas.nativeCanvas, size.width.toInt(), size.height.toInt(), items, selected)
    }
}

@Composable
private fun SavePhotoDialog(seeThrough: Boolean, onDismiss: () -> Unit, onSave: (Int, Bitmap.CompressFormat, Int, Boolean) -> Unit) {
    var side by remember { mutableIntStateOf(4096) }
    var fmt by remember { mutableStateOf(if (seeThrough) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG) }
    var quality by remember { mutableFloatStateOf(92f) }
    var strip by remember { mutableStateOf(true) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Save a copy") }, text = {
        Column {
            Text("Size", fontSize = 13.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Full" to 4096, "2048 px" to 2048, "1080 px" to 1080, "720 px" to 720).forEach { (n, v) -> FilterChip(side == v, { side = v }, { Text(n) }) }
            }
            Text("Kind", fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("JPEG" to Bitmap.CompressFormat.JPEG, "PNG" to Bitmap.CompressFormat.PNG, "WebP" to Bitmap.CompressFormat.WEBP).forEach { (n, f) -> FilterChip(fmt == f, { fmt = f }, { Text(n) }) }
            }
            if (seeThrough && fmt == Bitmap.CompressFormat.JPEG) Text("JPEG can't keep a see-through background; it turns black.", color = LocalGyd.current.warn, fontSize = 12.sp)
            if (fmt != Bitmap.CompressFormat.PNG) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Quality ${quality.toInt()}", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                Slider(quality, { quality = it }, valueRange = 40f..100f, modifier = Modifier.weight(1f))
            }
            if (fmt == Bitmap.CompressFormat.JPEG) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(strip, { strip = it })
                Text("Leave out where the photo was taken", fontSize = 13.sp)
            }
            Text("The original stays as it is; the edit is saved as a new photo beside it.", color = LocalGyd.current.muted, fontSize = 12.sp)
        }
    }, confirmButton = { TextButton(onClick = { onSave(side, fmt, quality.toInt(), strip) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
