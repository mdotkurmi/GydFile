package com.gydlab.gydfile.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.ui.icons.GI
import com.gydlab.gydfile.ui.icons.GIcon
import com.gydlab.gydfile.ui.icons.IconTile
import com.gydlab.gydfile.ui.screens.*
import com.gydlab.gydfile.ui.screens.ActivityScreen
import com.gydlab.gydfile.ui.screens.AdvisorScreen
import com.gydlab.gydfile.ui.screens.ArchiveScreen
import com.gydlab.gydfile.ui.screens.BinScreen
import com.gydlab.gydfile.ui.screens.CategoryScreen
import com.gydlab.gydfile.ui.screens.ConnectionsScreen
import com.gydlab.gydfile.ui.screens.DownloadsScreen
import com.gydlab.gydfile.ui.screens.DuplicatesScreen
import com.gydlab.gydfile.ui.screens.FileListScreen
import com.gydlab.gydfile.ui.screens.FilesScreen
import com.gydlab.gydfile.ui.screens.FilesState
import com.gydlab.gydfile.ui.screens.HomeScreen
import com.gydlab.gydfile.ui.screens.InsightsScreen
import com.gydlab.gydfile.ui.screens.NoAppScreen
import com.gydlab.gydfile.ui.screens.PhotosScreen
import com.gydlab.gydfile.ui.screens.SearchScreen
import com.gydlab.gydfile.ui.screens.TypesScreen
import com.gydlab.gydfile.ui.viewers.ViewerScreen

fun hasAllFiles(context: android.content.Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

@Composable
fun MainScreen(open: String?) {
    val context = LocalContext.current
    val app = GydFileApp.app
    var granted by remember { mutableStateOf(hasAllFiles(context)) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { granted = hasAllFiles(context) } }

    // Google sign-in screens asked for by any Google Drive location.
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }
    LaunchedEffect(Unit) { app.drive.consent.collect { pi -> consent.launch(IntentSenderRequest.Builder(pi.intentSender).build()) } }

    if (!granted) { PermissionScreen { granted = hasAllFiles(context) }; return }

    val nav = remember { Nav() }
    val files = remember { FilesState(app) }
    LaunchedEffect(open) {
        when (open) {
            "activity" -> nav.tab(Screen.Activity)
            "downloads" -> nav.go(Screen.Downloads)
            "filed" -> nav.go(Screen.Filed)
            "share" -> nav.go(Screen.Share)
            "connections" -> if (nav.current != Screen.Connections) nav.go(Screen.Connections)
        }
    }
    LaunchedEffect(Unit) {
        GydFileApp.app.clouds.results.collect { r ->
            r.onSuccess { toast("Connected ${it.title}") }.onFailure { toast("Sign-in didn't finish: ${it.message}") }
        }
    }
    BackHandler(enabled = nav.stack.size > 1 || files.canGoUp()) {
        if (nav.current == Screen.Files && files.goUp()) return@BackHandler
        nav.back()
    }

    val current = nav.current
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (current in tabs) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                listOf(Triple(Screen.Home, GI.home, "Home"), Triple(Screen.Files, GI.folder, "Files"), Triple(Screen.Photos, GI.img, "Photos"),
                    Triple(Screen.Insights, GI.chart, "Insights"), Triple(Screen.Activity, GI.clock, "Activity")).forEach { (s, icon, label) ->
                    NavigationBarItem(selected = nav.tab == s, onClick = { nav.tab(s) }, icon = { GIcon(icon) }, label = { Text(label) })
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
          androidx.compose.runtime.CompositionLocalProvider(LocalFiles provides files) {
            when (val s = current) {
                Screen.Home -> HomeScreen(nav, files)
                Screen.Files -> FilesScreen(nav, files)
                Screen.Photos -> PhotosScreen(nav)
                Screen.Insights -> InsightsScreen(nav)
                Screen.Activity -> ActivityScreen(nav)
                is Screen.Category -> CategoryScreen(nav, s)
                Screen.Search -> SearchScreen(nav)
                Screen.Connections -> ConnectionsScreen(nav, files)
                Screen.Downloads -> DownloadsScreen(nav)
                Screen.Filed -> com.gydlab.gydfile.ui.screens.FiledScreen(nav)
                Screen.Duplicates -> DuplicatesScreen(nav)
                Screen.Advisor -> AdvisorScreen(nav)
                Screen.Bin -> BinScreen(nav)
                Screen.Types -> TypesScreen(nav)
                is Screen.FileList -> FileListScreen(nav, s)
                is Screen.View -> ViewerScreen(nav, s)
                is Screen.Archive -> ArchiveScreen(nav, s)
                is Screen.NoApp -> NoAppScreen(nav, s)
                Screen.FreeSpace -> FreeSpaceScreen(nav)
                Screen.Similar -> SimilarScreen(nav)
                Screen.GooglePhotos -> GooglePhotosScreen(nav)
                is Screen.PlacePhotos -> PlacePhotosScreen(nav, s)
                Screen.Flows -> FlowsScreen(nav)
                is Screen.FlowEdit -> FlowEditScreen(nav, s)
                Screen.Vault -> VaultScreen(nav)
                Screen.Apps -> AppsScreen(nav)
                is Screen.Editor -> EditorScreen(nav, s)
                is Screen.Pcb -> PcbScreen(nav, s)
                is Screen.Bom -> BomScreen(nav, s)
                Screen.Share -> ShareScreen(nav)
                is Screen.ServerTools -> ServerToolsScreen(nav, s)
                Screen.Root -> RootScreen(nav, files)
                Screen.CrossDups -> CrossDupScreen(nav)
                Screen.ScreenSort -> ScreenSortScreen(nav)
                is Screen.PdfEdit -> PdfEditScreen(nav, s)
                is Screen.OfficeEdit -> OfficeEditScreen(nav, s)
                is Screen.TextEdit -> com.gydlab.gydfile.ui.screens.TextEditScreen(nav, s)
                Screen.Certificates -> CertificatesScreen(nav)
                Screen.Recent -> RecentScreen(nav)
                is Screen.VideoEdit -> VideoEditScreen(nav, s)
            }
          }
        }
    }
}

@Composable
private fun PermissionScreen(onChecked: () -> Unit) {
    val context = LocalContext.current
    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onChecked() }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().padding(28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconTile(GI.folder, MaterialTheme.colorScheme.primary, size = 72.dp)
        Spacer(Modifier.height(20.dp))
        Text("Let GydFile see your files", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(
            "A file manager needs Android's All files access to show, copy and tidy everything on your phone. Your files stay on your phone and in the places you connect.",
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = {
            if (Build.VERSION.SDK_INT >= 30) {
                val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                runCatching { context.startActivity(i) }.onFailure { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            } else {
                legacy.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Allow access") }
        if (Build.VERSION.SDK_INT >= 33) {
            val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
            LaunchedEffect(Unit) { notif.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
}
