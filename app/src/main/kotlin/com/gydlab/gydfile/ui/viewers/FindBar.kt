package com.gydlab.gydfile.ui.viewers

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.core.text.TextFind
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.ui.theme.LocalGyd

/** What's being looked for in the open file, shared by the find bar and the viewer that shows it. */
@Stable
class FindState {
    var open by mutableStateOf(false)
    var query by mutableStateOf("")
    var count by mutableIntStateOf(0)
    /** The match shown now, from 0, or -1. */
    var index by mutableIntStateOf(-1)
    var busy by mutableStateOf(false)
    /** Said instead of "Not found" when there's a better reason, such as a scanned page. */
    var note by mutableStateOf<String?>(null)
    /** Set by viewers that step through matches themselves (the web pages for Word and sheets). */
    var stepper: ((Boolean) -> Unit)? = null

    /** What the viewer should look for now: nothing while the bar is closed. */
    val active: String get() = if (open) query.trim() else ""

    fun step(forward: Boolean) { stepper?.invoke(forward) ?: run { index = TextFind.step(index, count, forward) } }
    fun clear() { count = 0; index = -1; busy = false; note = null }
    fun close() { open = false; query = ""; clear() }
}

@Composable
fun FindBar(find: FindState) {
    val focus = remember { FocusRequester() }
    val keys = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            find.query, { find.query = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
            placeholder = { Text("Find in this file") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keys?.hide(); find.step(true) }),
        )
        if (find.query.isNotBlank()) Text(
            when {
                find.count > 0 -> "${find.index + 1} of ${find.count}${if (find.busy) "…" else ""}"
                find.busy -> "Looking…"
                else -> find.note ?: "Not found"
            },
            Modifier.padding(start = 8.dp), fontSize = 12.sp, color = LocalGyd.current.muted,
        )
        val some = find.count > 0
        IconButton(enabled = some, onClick = { keys?.hide(); find.step(false) }, modifier = Modifier.semantics { contentDescription = "Previous match" }) { GIcon(GI.up) }
        IconButton(enabled = some, onClick = { keys?.hide(); find.step(true) }, modifier = Modifier.semantics { contentDescription = "Next match" }) { GIcon(GI.down) }
        IconButton(onClick = { keys?.hide(); find.close() }, modifier = Modifier.semantics { contentDescription = "Close find" }) { GIcon(GI.close) }
    }
}
