package com.gydlab.gydfile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.screens.ArchiveScreen
import com.gydlab.gydfile.ui.screens.CertificatesScreen
import com.gydlab.gydfile.ui.screens.EditorScreen
import com.gydlab.gydfile.ui.screens.NoAppScreen
import com.gydlab.gydfile.ui.screens.OfficeEditScreen
import com.gydlab.gydfile.ui.screens.PdfEditScreen
import com.gydlab.gydfile.ui.screens.VideoEditScreen
import com.gydlab.gydfile.ui.theme.GydTheme
import com.gydlab.gydfile.ui.viewers.ViewerScreen
import java.io.File

/**
 * Opens a file another app hands over (WhatsApp, Gmail, Chrome's downloads and so on) in GydFile's
 * own viewers and editors: PDFs, Word, Excel, PowerPoint, CSV, photos, videos, music, text and
 * archives. A file that's on the phone is opened where it is, so edits are saved beside it; one
 * only another app can read is copied in first, and edited copies go to Documents/GydFile.
 */
class OpenActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val start = runCatching { screenFor(intent) }.getOrNull()
        setContent {
            GydTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().systemBarsPadding()) {
                        if (start == null) Empty("GydFile couldn't read this file")
                        else OpenedHost(start) { finish() }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    private fun screenFor(i: Intent): Screen? {
        val uri = i.data ?: (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)) ?: return null
        val app = GydFileApp.app
        if (uri.scheme == "gydfile" && onPhone(uri) == null) return null
        val (fsId, file) = onPhone(uri)?.let { "local" to it } ?: ("opened" to copyIn(uri))
        val e = VEntry(file.name, file.path, false, file.length(), file.lastModified())
        val edit = i.action == Intent.ACTION_EDIT
        return when {
            edit -> com.gydlab.gydfile.ui.screens.editorFor(app.locations.get(fsId)!!, e) ?: Screen.View(fsId, e)
            FileTypes.of(e.name).viewer == com.gydlab.gydfile.core.types.Viewer.ARCHIVE -> Screen.Archive(fsId, e)
            com.gydlab.gydfile.ui.screens.opensInGyd(e.name) -> Screen.View(fsId, e)
            else -> Screen.NoApp(fsId, e)
        }
    }

    /** The file's own place on the phone, when Android says where it is and GydFile can read it. */
    @Suppress("DEPRECATION")
    private fun onPhone(uri: Uri): File? {
        if (uri.scheme == "file") return uri.path?.let { File(it) }?.takeIf { it.canRead() }
        // Phase 3: GydCore's link to a document GydFile filed (gydfile://open?path=...).
        if (uri.scheme == "gydfile") return uri.getQueryParameter("path")?.let { File(it) }?.takeIf { it.isFile && it.canRead() }
        return runCatching {
            contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }?.let { File(it) }?.takeIf { it.isFile && it.canRead() }
        }.getOrNull()
    }

    private fun copyIn(uri: Uri): File {
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.replace('/', '_') ?: ("file." + (contentResolver.getType(uri)?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "bin"))
        val dir = File(GydFileApp.app.locations.opened.root).apply { mkdirs() }
        // Keep the folder small: only the last few opened files stay.
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(8)?.forEach { it.delete() }
        val f = File(dir, name)
        contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        return f
    }
}

@Composable
private fun OpenedHost(start: Screen, onClose: () -> Unit) {
    val nav = remember { Nav(start) }
    BackHandler { if (!nav.back()) onClose() }
    when (val s = nav.current) {
        is Screen.View -> ViewerScreen(nav, s)
        is Screen.Archive -> ArchiveScreen(nav, s)
        is Screen.NoApp -> NoAppScreen(nav, s)
        is Screen.PdfEdit -> PdfEditScreen(nav, s)
        is Screen.OfficeEdit -> OfficeEditScreen(nav, s)
        is Screen.Editor -> EditorScreen(nav, s)
        is Screen.VideoEdit -> VideoEditScreen(nav, s)
        is Screen.TextEdit -> com.gydlab.gydfile.ui.screens.TextEditScreen(nav, s)
        is Screen.Pcb -> com.gydlab.gydfile.ui.screens.PcbScreen(nav, s)
        Screen.Certificates -> CertificatesScreen(nav)
        else -> { onClose() }
    }
}
