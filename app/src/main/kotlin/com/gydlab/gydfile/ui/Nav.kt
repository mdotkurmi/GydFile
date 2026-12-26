package com.gydlab.gydfile.ui

import androidx.compose.runtime.mutableStateListOf
import com.gydlab.gydfile.core.vfs.VEntry

/** Where the app is. Tabs are the bottom bar; the rest open on top of them. */
sealed interface Screen {
    data object Home : Screen
    data object Files : Screen
    data object Photos : Screen
    data object Insights : Screen
    data object Activity : Screen

    data class Category(val title: String, val extensions: Set<String>) : Screen
    data object Search : Screen
    data object Connections : Screen
    data object Downloads : Screen
    data object Duplicates : Screen
    data object Advisor : Screen
    data object Bin : Screen
    /** Phase 3: documents filed with GydCore, suggestions and warranties. */
    data object Filed : Screen
    data object Types : Screen
    data class FileList(val title: String, val files: List<VEntry>, val note: String = "") : Screen
    data class View(val fsId: String, val entry: VEntry, val siblings: List<VEntry> = emptyList()) : Screen
    data class Archive(val fsId: String, val entry: VEntry) : Screen
    data class NoApp(val fsId: String, val entry: VEntry) : Screen

    data object FreeSpace : Screen
    data object Similar : Screen
    data object GooglePhotos : Screen
    data class PlacePhotos(val fsId: String) : Screen
    data object Flows : Screen
    data class FlowEdit(val id: String?) : Screen
    data object Vault : Screen
    data object Apps : Screen
    data class Editor(val fsId: String, val entry: VEntry) : Screen

    data class Pcb(val fsId: String, val entry: VEntry) : Screen
    data class Bom(val fsId: String, val entry: VEntry) : Screen
    data object Share : Screen
    data class ServerTools(val connectionId: String) : Screen
    data object Root : Screen
    data object CrossDups : Screen
    data object ScreenSort : Screen
    data class PdfEdit(val fsId: String, val entry: VEntry) : Screen
    data class OfficeEdit(val fsId: String, val entry: VEntry) : Screen
    data class TextEdit(val fsId: String, val entry: VEntry) : Screen
    data object Certificates : Screen
    data object Recent : Screen
    data class VideoEdit(val fsId: String, val entry: VEntry) : Screen
}

val tabs = listOf(Screen.Home, Screen.Files, Screen.Photos, Screen.Insights, Screen.Activity)

class Nav(start: Screen = Screen.Home) {
    val stack = mutableStateListOf<Screen>(start)
    val current: Screen get() = stack.last()
    val tab: Screen get() = stack.lastOrNull { it in tabs } ?: Screen.Home

    fun go(s: Screen) { stack.add(s) }
    fun tab(s: Screen) { stack.clear(); stack.add(Screen.Home); if (s != Screen.Home) stack.add(s) }
    fun back(): Boolean = if (stack.size > 1) { stack.removeAt(stack.lastIndex); true } else false
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
}
