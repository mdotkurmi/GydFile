@file:OptIn(androidx.media3.common.util.UnstableApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.gydlab.gydfile.ui.screens

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.Crop
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.effect.TextOverlay
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.ui.PlayerView
import com.google.common.collect.ImmutableList
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.Section
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

private enum class VTool(val label: String) { TRIM("Trim"), CUT("Cut out a part"), JOIN("Join clips"), SOUND("Sound"), SPEED("Speed"), TURN("Turn and crop"), LOOK("Look"), TEXT("Text"), EXPORT("Size") }
private enum class SoundMode(val label: String) { KEEP("Keep"), MUTE("Mute"), REPLACE("Replace with music"), ADD("Add music") }
private enum class VLook(val label: String) { NONE("Original"), MONO("Black and white"), WARM("Vivid"), FADED("Faded"), DRAMA("Drama"), INVERT("Negative") }
private enum class Shape(val label: String, val ratio: Float?) { ORIGINAL("Original", null), SQUARE("Square", 1f), STORY("9:16", 9f / 16), WIDE("16:9", 16f / 9), PORTRAIT("4:5", 0.8f) }

private fun ms(t: Long): String { val s = t / 1000; return "%d:%02d.%d".format(s / 60, s % 60, (t % 1000) / 100) }

/**
 * GydFile's video editor. It keeps the original and saves a new copy: trim the ends, cut a part out
 * of the middle, join more clips after it, mute it, replace or mix in music with volumes, keep only
 * the sound, change speed, turn and mirror, crop to a shape, colour looks, a title on top, and a
 * smaller size for sharing. The work is done on the phone by Media3, the library Google's own apps use.
 */
@Composable
fun VideoEditScreen(nav: Nav, s: Screen.VideoEdit) {
    val app = GydFileApp.app
    val context = LocalContext.current
    val g = LocalGyd.current
    var file by remember { mutableStateOf<File?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var duration by remember { mutableStateOf(0L) }
    var size by remember { mutableStateOf(0 to 0) }
    var thumbs by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var tool by remember { mutableStateOf(VTool.TRIM) }

    var keep by remember { mutableStateOf(0f..1f) }
    var cutOn by remember { mutableStateOf(false) }
    var cut by remember { mutableStateOf(0.4f..0.6f) }
    val extra = remember { mutableStateListOf<Uri>() }
    var sound by remember { mutableStateOf(SoundMode.KEEP) }
    var music by remember { mutableStateOf<Uri?>(null) }
    var musicName by remember { mutableStateOf("") }
    var musicVol by remember { mutableFloatStateOf(0.8f) }
    var origVol by remember { mutableFloatStateOf(1f) }
    var audioOnly by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var turns by remember { mutableIntStateOf(0) }
    var mirror by remember { mutableStateOf(false) }
    var shape by remember { mutableStateOf(Shape.ORIGINAL) }
    var look by remember { mutableStateOf(VLook.NONE) }
    var bright by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(0f) }
    var title by remember { mutableStateOf("") }
    var titleAtTop by remember { mutableStateOf(false) }
    var height by remember { mutableIntStateOf(0) }

    var progress by remember { mutableStateOf<Int?>(null) }
    var running by remember { mutableStateOf<Transformer?>(null) }
    var leave by remember { mutableStateOf(false) }
    var editTitle by remember { mutableStateOf(false) }

    LaunchedEffect(s) {
        withContext(Dispatchers.IO) {
            runCatching {
                val fs = app.locations.get(s.fsId) ?: throw IllegalStateException("This place isn't connected")
                val f = app.materializer.local(fs, s.entry)
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(f.path)
                    duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    size = if (rot % 180 == 90) h to w else w to h
                    file = f
                    thumbs = (0 until 8).mapNotNull { i ->
                        val at = duration * 1000 * i / 8
                        if (android.os.Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
                        else r.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { b -> Bitmap.createScaledBitmap(b, 160, 160 * b.height / b.width.coerceAtLeast(1), true) }
                    }
                } finally { r.release() }
                if (duration <= 0) throw IllegalStateException("This video can't be read")
            }.onFailure { failed = it.message ?: "Couldn't open this video" }
        }
    }

    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) {
            music = u
            musicName = runCatching { context.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull() ?: "Music"
            if (sound == SoundMode.KEEP || sound == SoundMode.MUTE) sound = SoundMode.REPLACE
        }
    }
    val pickClips = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { list -> extra.addAll(list) }

    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(Unit) { onDispose { player.release(); running?.cancel() } }
    LaunchedEffect(file) { file?.let { player.setMediaItem(MediaItem.fromUri(Uri.fromFile(it))); player.prepare() } }
    // While playing the chosen part, stop at its end.
    LaunchedEffect(player, keep) {
        while (true) {
            delay(150)
            if (player.isPlaying && duration > 0 && player.currentPosition >= (keep.endInclusive * duration).toLong()) player.pause()
        }
    }

    val changed = keep != 0f..1f || cutOn || extra.isNotEmpty() || sound != SoundMode.KEEP || audioOnly || speed != 1f || turns != 0 || mirror ||
        shape != Shape.ORIGINAL || look != VLook.NONE || bright != 0f || contrast != 0f || title.isNotBlank() || height != 0

    fun volume(v: Float): AudioProcessor = ChannelMixingAudioProcessor().apply {
        for (n in 1..2) putChannelMixingMatrix(ChannelMixingMatrix.create(n, n).scaleBy(v))
    }

    fun videoEffects(): List<Effect> {
        val out = mutableListOf<Effect>()
        if (speed != 1f) out += SpeedChangeEffect(speed)
        if (turns != 0 || mirror) out += ScaleAndRotateTransformation.Builder().setRotationDegrees(-90f * turns).setScale(if (mirror) -1f else 1f, 1f).build()
        shape.ratio?.let { r ->
            val (w0, h0) = size
            val (w, h) = if (turns % 2 == 1) h0 to w0 else w0 to h0
            if (w > 0 && h > 0) {
                val cur = w.toFloat() / h
                if (cur > r) { val k = r / cur; out += Crop(-k, k, -1f, 1f) } else { val k = cur / r; out += Crop(-1f, 1f, -k, k) }
            }
        }
        when (look) {
            VLook.MONO -> out += RgbFilter.createGrayscaleFilter()
            VLook.INVERT -> out += RgbFilter.createInvertedFilter()
            VLook.WARM -> { out += HslAdjustment.Builder().adjustSaturation(35f).build(); out += Contrast(0.12f) }
            VLook.FADED -> { out += HslAdjustment.Builder().adjustSaturation(-35f).build(); out += Contrast(-0.2f); out += Brightness(0.06f) }
            VLook.DRAMA -> { out += Contrast(0.35f); out += HslAdjustment.Builder().adjustSaturation(-15f).build(); out += Brightness(-0.05f) }
            VLook.NONE -> {}
        }
        if (bright != 0f) out += Brightness(bright)
        if (contrast != 0f) out += Contrast(contrast)
        if (title.isNotBlank()) {
            val sp = SpannableString(title.trim())
            sp.setSpan(ForegroundColorSpan(android.graphics.Color.WHITE), 0, sp.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(BackgroundColorSpan(0x99000000.toInt()), 0, sp.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, sp.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val settings = OverlaySettings.Builder().setOverlayFrameAnchor(0f, if (titleAtTop) 1f else -1f)
                .setBackgroundFrameAnchor(0f, if (titleAtTop) 0.85f else -0.85f).build()
            out += OverlayEffect(ImmutableList.of<TextureOverlay>(TextOverlay.createStaticTextOverlay(sp, settings)))
        }
        if (height > 0) out += Presentation.createForHeight(height)
        return out
    }

    fun audioProcessors(): List<AudioProcessor> {
        val out = mutableListOf<AudioProcessor>()
        if (speed != 1f) out += SonicAudioProcessor().apply { setSpeed(speed); setPitch(1f) }
        if (sound == SoundMode.ADD && origVol != 1f) out += volume(origVol)
        return out
    }

    fun export() {
        val f = file ?: return
        val uri = Uri.fromFile(f)
        val startMs = (keep.start * duration).toLong(); val endMs = (keep.endInclusive * duration).toLong()
        fun clip(from: Long, to: Long) = MediaItem.Builder().setUri(uri)
            .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(from).setEndPositionMs(to).build()).build()
        val parts = if (cutOn) {
            val a = (cut.start * duration).toLong().coerceIn(startMs, endMs); val b = (cut.endInclusive * duration).toLong().coerceIn(startMs, endMs)
            listOf(startMs to a, b to endMs).filter { it.second - it.first > 200 }
        } else listOf(startMs to endMs)
        if (parts.isEmpty()) { toast("Nothing would be left of the video"); return }
        val mute = sound == SoundMode.MUTE || sound == SoundMode.REPLACE
        val effects = Effects(audioProcessors(), videoEffects())
        fun edited(item: MediaItem) = EditedMediaItem.Builder(item).setRemoveAudio(mute && !audioOnly).setRemoveVideo(audioOnly).setEffects(effects).build()
        val items = parts.map { (a, b) -> edited(clip(a, b)) } + extra.map { edited(MediaItem.fromUri(it)) }
        val sequences = mutableListOf(EditedMediaItemSequence(items))
        val m = music
        if (m != null && (sound == SoundMode.REPLACE || sound == SoundMode.ADD)) {
            val musicItem = EditedMediaItem.Builder(MediaItem.fromUri(m)).setRemoveVideo(true)
                .setEffects(Effects(listOf(volume(musicVol)), emptyList())).build()
            sequences += EditedMediaItemSequence(listOf(musicItem), /* isLooping= */ true)
        }
        val composition = Composition.Builder(sequences).build()
        val out = editOutput(s.fsId, s.entry, if (audioOnly) "sound" else "edited", if (audioOnly) "m4a" else "mp4")
        val t = Transformer.Builder(context).addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                running = null; progress = null; announce(out)
                toast("Saved ${out.name}")
                nav.replace(Screen.View("local", VEntry(out.name, out.path, false, out.length(), out.lastModified())))
            }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                running = null; progress = null; out.delete()
                toast("Couldn't make the video: ${exportException.message ?: exportException.errorCodeName}")
            }
        }).build()
        running = t; progress = 0
        player.pause()
        t.start(composition, out.path)
    }
    LaunchedEffect(running) {
        val t = running ?: return@LaunchedEffect
        val h = ProgressHolder()
        while (running != null) {
            if (t.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) progress = h.progress
            delay(300)
        }
    }

    BackHandler(enabled = changed || running != null) { if (running != null) { running?.cancel(); running = null; progress = null } else leave = true }

    Column(Modifier.fillMaxSize()) {
        Bar("Edit video", onBack = { if (changed) leave = true else nav.back() }) {
            TextButton(enabled = changed && running == null && file != null, onClick = { export() }) { Text("Save") }
        }
        failed?.let { Empty(it); return@Column }
        val f = file ?: run { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
        progress?.let { p ->
            Column(Modifier.padding(horizontal = 14.dp)) {
                LinearProgressIndicator(progress = { p / 100f }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Making the new video… $p%", Modifier.weight(1f), fontSize = 13.sp)
                    TextButton(onClick = { running?.cancel(); running = null; progress = null }) { Text("Stop") }
                }
            }
        }
        val (w, h) = size
        Box(Modifier.fillMaxWidth().height(260.dp).background(Color.Black), contentAlignment = Alignment.Center) {
            AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = true } },
                modifier = if (w > 0 && h > 0) Modifier.aspectRatio(w.toFloat() / h) else Modifier.fillMaxSize())
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            thumbs.forEach { b -> Image(b.asImageBitmap(), null, Modifier.weight(1f).height(36.dp), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp)) {
            when (tool) {
                VTool.TRIM -> {
                    Text("Keep ${ms((keep.start * duration).toLong())} to ${ms((keep.endInclusive * duration).toLong())} · ${ms(((keep.endInclusive - keep.start) * duration).toLong())} long", fontSize = 13.sp)
                    RangeSlider(keep, { keep = it; player.seekTo((it.start * duration).toLong()) }, valueRange = 0f..1f)
                    Row {
                        OutlinedButton(onClick = { player.seekTo((keep.start * duration).toLong()); player.play() }) { Text("Play this part") }
                        TextButton(onClick = { keep = (player.currentPosition.toFloat() / duration).coerceIn(0f, keep.endInclusive)..keep.endInclusive }) { Text("Start here") }
                        TextButton(onClick = { keep = keep.start..(player.currentPosition.toFloat() / duration).coerceIn(keep.start, 1f) }) { Text("End here") }
                    }
                }
                VTool.CUT -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Switch(cutOn, { cutOn = it })
                        Text("Remove a part from the middle", Modifier.padding(start = 8.dp), fontSize = 14.sp)
                    }
                    if (cutOn) {
                        Text("Remove ${ms((cut.start * duration).toLong())} to ${ms((cut.endInclusive * duration).toLong())}", fontSize = 13.sp)
                        RangeSlider(cut, { cut = it; player.seekTo((it.start * duration).toLong()) }, valueRange = keep.start..keep.endInclusive)
                        OutlinedButton(onClick = { player.seekTo((cut.start * duration).toLong()); player.play() }) { Text("Play the part to remove") }
                    }
                }
                VTool.JOIN -> {
                    Text("Clips added after this one, in order:", fontSize = 13.sp)
                    if (extra.isEmpty()) Text("None yet.", color = g.muted, fontSize = 13.sp)
                    extra.forEachIndexed { i, u ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}. ${u.lastPathSegment ?: "clip"}", Modifier.weight(1f), fontSize = 13.sp, maxLines = 1)
                            TextButton(onClick = { extra.removeAt(i) }) { Text("Remove") }
                        }
                    }
                    OutlinedButton(onClick = { pickClips.launch("video/*") }) { Text("Add clips") }
                    Text("The added clips get the same speed, look, sound and size as this one.", color = g.muted, fontSize = 12.sp)
                }
                VTool.SOUND -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SoundMode.entries.forEach { m -> FilterChip(sound == m, { sound = m; if ((m == SoundMode.REPLACE || m == SoundMode.ADD) && music == null) pickMusic.launch("audio/*") }, { Text(m.label) }) }
                    }
                    if (sound == SoundMode.REPLACE || sound == SoundMode.ADD) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (music == null) "No music chosen" else "Music: $musicName", Modifier.weight(1f), fontSize = 13.sp, maxLines = 1)
                            TextButton(onClick = { pickMusic.launch("audio/*") }) { Text(if (music == null) "Choose" else "Change") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Music ${(musicVol * 100).toInt()}%", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                            Slider(musicVol, { musicVol = it }, valueRange = 0f..1.5f, modifier = Modifier.weight(1f))
                        }
                        if (sound == SoundMode.ADD) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Video's own sound ${(origVol * 100).toInt()}%", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                            Slider(origVol, { origVol = it }, valueRange = 0f..1.5f, modifier = Modifier.weight(1f))
                        }
                        Text("The music repeats if it's shorter than the video.", color = g.muted, fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Switch(audioOnly, { audioOnly = it })
                        Text("Keep only the sound (save as an .m4a audio file)", Modifier.padding(start = 8.dp), fontSize = 14.sp)
                    }
                }
                VTool.SPEED -> {
                    Text("Speed ${"%.2f".format(speed).trimEnd('0').trimEnd('.')}×", fontSize = 13.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f).forEach { v -> FilterChip(speed == v, { speed = v }, { Text("${v}×") }) }
                    }
                    Text("Slow motion or fast forward. Voices keep their normal pitch.", color = g.muted, fontSize = 12.sp)
                }
                VTool.TURN -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { turns = (turns + 3) % 4 }) { Text("⟲") }
                        OutlinedButton(onClick = { turns = (turns + 1) % 4 }) { Text("⟳") }
                        FilterChip(mirror, { mirror = !mirror }, { Text("Mirror") })
                    }
                    Text(if (turns == 0) "Not turned" else "Turned ${turns * 90}°", fontSize = 13.sp)
                    Section("Shape")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Shape.entries.forEach { sh -> FilterChip(shape == sh, { shape = sh }, { Text(sh.label) }) }
                    }
                    Text("The middle of the picture is kept. 9:16 suits WhatsApp status, Reels and Shorts.", color = g.muted, fontSize = 12.sp)
                }
                VTool.LOOK -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VLook.entries.forEach { l -> FilterChip(look == l, { look = l }, { Text(l.label) }) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Brightness", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                        Slider(bright, { bright = it }, valueRange = -0.5f..0.5f, modifier = Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Contrast", fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                        Slider(contrast, { contrast = it }, valueRange = -0.5f..0.5f, modifier = Modifier.weight(1f))
                    }
                    Text("The preview shows the original; the look is added when you save.", color = g.muted, fontSize = 12.sp)
                }
                VTool.TEXT -> {
                    Text(if (title.isBlank()) "No text on the video." else "“$title”", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Row {
                        OutlinedButton(onClick = { editTitle = true }) { Text(if (title.isBlank()) "Add text" else "Change text") }
                        if (title.isNotBlank()) TextButton(onClick = { title = "" }) { Text("Remove") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(titleAtTop, { titleAtTop = true }, { Text("At the top") })
                        FilterChip(!titleAtTop, { titleAtTop = false }, { Text("At the bottom") })
                    }
                }
                VTool.EXPORT -> {
                    Text("A smaller picture makes a much smaller file, good for sending.", fontSize = 13.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "Same as now", 1080 to "1080p", 720 to "720p", 480 to "480p").forEach { (v, n) -> FilterChip(height == v, { height = v }, { Text(n) }) }
                    }
                    if (h > 0) Text("Now ${w}×${h}.", color = g.muted, fontSize = 12.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).horizontalScroll(rememberScrollState()).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VTool.entries.forEach { t -> FilterChip(tool == t, { tool = t }, { Text(t.label) }) }
        }
    }

    if (editTitle) {
        var text by remember { mutableStateOf(title) }
        AlertDialog(onDismissRequest = { editTitle = false }, title = { Text("Text on the video") }, text = {
            OutlinedTextField(text, { text = it }, label = { Text("Text") }, singleLine = false, maxLines = 3)
        }, confirmButton = { TextButton(onClick = { title = text; editTitle = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { editTitle = false }) { Text("Cancel") } })
    }
    if (leave) ConfirmDialog("Leave without saving?", "Your changes to this video haven't been saved.", "Leave", { leave = false }) { leave = false; nav.back() }
}
