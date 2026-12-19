@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package com.gydlab.gydfile.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.data.Opener
import com.gydlab.gydfile.ui.icons.FileIcon
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.ui.icons.IconTile
import com.gydlab.gydfile.ui.theme.LocalGyd
import java.text.DateFormat
import java.util.Date

fun date(ms: Long): String = if (ms <= 0) "" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))
fun dateTime(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

@Composable
fun Bar(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { GIcon(GI.back) } },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        // The screen already leaves room for the status bar, so the bar adds none of its own.
        windowInsets = WindowInsets(0, 0, 0, 0),
    )
}

@Composable
fun Act(d: String, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { GIcon(d) }
}

@Composable
fun Card(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, padding: PaddingValues = PaddingValues(14.dp), content: @Composable () -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = color) { Box(Modifier.padding(padding)) { content() } }
}

@Composable
fun Section(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp, start = 2.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
fun Badge(text: String, fg: Color, bg: Color, icon: String? = null) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { GIcon(icon, size = 11.dp, tint = fg, strokeWidth = 2.6f); Spacer(Modifier.width(3.dp)) }
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** What opens this file: GydFile, an app on the phone, or the orange No app flag. */
@Composable
fun OpenerBadge(name: String) {
    val app = GydFileApp.app
    val g = LocalGyd.current
    val ext = FileTypes.extensionOf(name)
    when (val o = remember(name) { app.openWith.forName(name) }) {
        Opener.Gyd -> Badge("GydFile", MaterialTheme.colorScheme.primary, g.priSoft)
        is Opener.App -> Badge(o.label.take(14), MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.background)
        Opener.None -> if (ext !in app.settings.quietTypes) Badge("No app", g.warn, g.warnSoft, GI.flag)
    }
}

/** One file or folder in a list. */
@Composable
fun EntryRow(
    e: VEntry,
    selected: Boolean = false,
    selecting: Boolean = false,
    subtitle: String? = null,
    showOpener: Boolean = true,
    onLongClick: () -> Unit = {},
    onClick: () -> Unit,
) {
    val bg = if (selected) LocalGyd.current.priSoft else MaterialTheme.colorScheme.surfaceContainer
    Row(
        Modifier.fillMaxWidth().background(bg).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent), contentAlignment = Alignment.Center) {
                if (selected) GIcon(GI.check, size = 14.dp, tint = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.6f)
                else Box(Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)).background(LocalGyd.current.line))
            }
            Spacer(Modifier.width(10.dp))
        }
        if (e.isDir) IconTile(GI.folder, MaterialTheme.colorScheme.primary, size = 38.dp)
        else if (hasPreview(e)) Box(Modifier.size(40.dp).clip(RoundedCornerShape(9.dp)).background(LocalGyd.current.line), contentAlignment = Alignment.Center) {
            coil.compose.SubcomposeAsyncImage(
                model = coil.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(java.io.File(e.path)).size(160).crossfade(true).build(),
                contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                error = { FileIcon(e.name, size = 34.dp) },
            )
            if (FileTypes.isVideo(e.name)) Box(Modifier.size(16.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                GIcon(GI.play, size = 10.dp, tint = Color.White)
            }
        }
        else FileIcon(e.name, size = 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.name, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = subtitle ?: if (e.isDir) listOf("Folder", date(e.modified)).filter { it.isNotEmpty() }.joinToString(" · ")
            else listOf(FileTypes.of(e.name).belongsTo, Sizes.human(e.size), date(e.modified)).filter { it.isNotEmpty() }.joinToString(" · ")
            Text(sub, color = LocalGyd.current.muted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!e.isDir && showOpener && !selecting) { Spacer(Modifier.width(6.dp)); OpenerBadge(e.name) }
    }
}

/** Rows joined in one rounded block, like the design. */
@Composable
fun Block(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(bottom = 12.dp), shape = RoundedCornerShape(18.dp), color = LocalGyd.current.line) {
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) { content() }
    }
}

@Composable
fun PlaceRow(icon: String, color: Color, title: String, subtitle: String, trailing: @Composable () -> Unit = {}, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).combinedClickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, color, size = 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, color = LocalGyd.current.muted, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
fun TextDialog(title: String, initial: String = "", label: String = "Name", confirm: String = "OK", onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onOk(text.trim()) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onOk) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun Empty(text: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = LocalGyd.current.muted)
    }
}

@Composable
fun Gap(h: Int = 8) = Spacer(Modifier.height(h.dp))

/** Phone photos and videos get a picture of themselves; files in clouds keep their icon, so lists don't download them. */
fun hasPreview(e: VEntry): Boolean =
    !e.isDir && (e.path.startsWith("/storage/") || e.path.startsWith("/sdcard/") || e.path.startsWith("/mnt/") || e.path.startsWith("/data/")) &&
        (FileTypes.isImage(e.name) || FileTypes.isVideo(e.name))
