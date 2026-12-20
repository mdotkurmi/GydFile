package com.gydlab.gydfile.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.os.Environment
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.ui.theme.LocalGyd
import kotlinx.coroutines.launch
import java.io.File

/**
 * Where an edited copy goes: beside the original when that's a phone folder GydFile can write to,
 * otherwise in Documents/GydFile (or Pictures/GydFile edits for photos). Never over the original.
 */
fun editOutput(fsId: String, entry: VEntry, tag: String, ext: String, picture: Boolean = false): File {
    val app = GydFileApp.app
    val fs = app.locations.get(fsId)
    val beside = if (fs?.kind == FsKind.LOCAL && fsId != "opened") File(entry.path).parentFile?.takeIf { it.canWrite() } else null
    val dir = beside ?: (if (picture) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "GydFile edits")
        else File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "GydFile")).apply { mkdirs() }
    val base = entry.name.substringBeforeLast('.').removeSuffix(" ($tag)") + " ($tag).$ext"
    var t = File(dir, base); var n = 2
    while (t.exists()) t = File(dir, VPaths.numbered(base, n++))
    return t
}

/** Tells Android and GydFile's own list that a new file is there. */
fun announce(f: File) {
    val app = GydFileApp.app
    MediaScannerConnection.scanFile(app, arrayOf(f.path), null, null)
    app.scope.launch { runCatching { app.index.refresh() } }
}

private val signatureFile get() = File(GydFileApp.app.filesDir, "gydfile/my-signature.png")
fun loadSignature(): Bitmap? = signatureFile.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

/** A pad to sign with a finger. The signature is kept for next time (on the phone only). */
@Composable
fun SignaturePad(onDismiss: () -> Unit, onDone: (Bitmap) -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var ink by remember { mutableStateOf(Color(0xFF111522)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Draw your signature") },
        text = {
            Column {
                Canvas(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)).background(Color.White)
                    .onSizeChanged { size = it }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { current = listOf(it) },
                            onDrag = { ch, _ -> current = current + ch.position },
                            onDragEnd = { if (current.size > 1) strokes.add(current); current = emptyList() },
                        )
                    }) {
                    (strokes + listOf(current)).forEach { pts ->
                        if (pts.size < 2) return@forEach
                        val p = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
                        drawPath(p, ink, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                    FilterChip(ink == Color(0xFF111522), { ink = Color(0xFF111522) }, { Text("Black") })
                    FilterChip(ink == Color(0xFF1E3FAE), { ink = Color(0xFF1E3FAE) }, { Text("Blue") })
                    TextButton(onClick = { strokes.clear() }) { Text("Clear") }
                }
                Text("Kept on this phone for your next signature.", color = LocalGyd.current.muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = strokes.isNotEmpty(), onClick = {
                val all = strokes.flatten()
                val pad = 12f
                val minX = all.minOf { it.x } - pad; val minY = all.minOf { it.y } - pad
                val maxX = all.maxOf { it.x } + pad; val maxY = all.maxOf { it.y } + pad
                val w = (maxX - minX).toInt().coerceAtLeast(2); val h = (maxY - minY).toInt().coerceAtLeast(2)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(bmp)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style = android.graphics.Paint.Style.STROKE; strokeWidth = size.width / 110f + 3f
                    strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
                    color = android.graphics.Color.rgb((ink.red * 255).toInt(), (ink.green * 255).toInt(), (ink.blue * 255).toInt())
                }
                strokes.forEach { pts ->
                    val p = android.graphics.Path().apply { moveTo(pts[0].x - minX, pts[0].y - minY); pts.drop(1).forEach { lineTo(it.x - minX, it.y - minY) } }
                    c.drawPath(p, paint)
                }
                runCatching { signatureFile.parentFile?.mkdirs(); signatureFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                onDone(bmp)
            }) { Text("Use this") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, label: String = "Password") {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
}
