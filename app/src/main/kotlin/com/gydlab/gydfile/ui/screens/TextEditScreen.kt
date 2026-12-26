package com.gydlab.gydfile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.text.PlainText
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.ConfirmDialog
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.Screen
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.toast
import com.gydlab.gydfile.ui.viewers.leave
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Changes a plain text file. Like GydFile's other editors, it saves a new copy beside the original. */
@Composable
fun TextEditScreen(nav: Nav, s: Screen.TextEdit) {
    val app = GydFileApp.app
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var text by remember(s) { mutableStateOf<String?>(null) }
    var saved by remember(s) { mutableStateOf("") }
    var failed by remember(s) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    val changed = text != null && text != saved

    LaunchedEffect(s) {
        runCatching {
            withContext(Dispatchers.IO) {
                val fs = app.locations.get(s.fsId) ?: throw IllegalStateException("This place isn't connected")
                val f = app.materializer.local(fs, s.entry)
                if (f.length() > PlainText.MAX_EDIT) throw IllegalStateException("This file is too big to edit here. GydFile edits text files up to 512 KB.")
                PlainText.decode(f.readBytes()) ?: throw IllegalStateException("This file isn't plain UTF-8 text, so saving it could damage it.")
            }
        }.onSuccess { saved = it; text = it }.onFailure { failed = it.message ?: "Couldn't open this file" }
    }

    fun save() {
        val t = text ?: return
        saving = true
        scope.task("Couldn't save") {
            try {
                val out = editOutput(s.fsId, s.entry, "edited", FileTypes.extensionOf(s.entry.name).ifEmpty { "txt" })
                out.writeText(t)
                announce(out)
                withContext(Dispatchers.Main) { saved = t; toast("Saved as ${out.name}") }
            } finally { saving = false }
        }
    }

    BackHandler(enabled = changed) { ask = true }
    Column(Modifier.fillMaxSize().imePadding()) {
        Bar("Edit ${s.entry.name}", onBack = { if (changed) ask = true else leave(nav, ctx) }) {
            TextButton(enabled = changed && !saving, onClick = { save() }) { Text("Save copy") }
        }
        failed?.let { Empty(it); return@Column }
        val t = text
        if (t == null || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (t != null) BasicTextField(
            t, { text = it }, Modifier.weight(1f).fillMaxWidth().padding(12.dp),
            textStyle = TextStyle(color = MaterialTheme.colorScheme.onBackground, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        )
    }
    if (ask) ConfirmDialog("Leave without saving?", "Your changes haven't been saved.", "Leave", { ask = false }) { ask = false; saved = text.orEmpty(); leave(nav, ctx) }
}
