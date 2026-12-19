package com.gydlab.gydfile.ui.screens

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.ui.Badge
import com.gydlab.gydfile.ui.Bar
import com.gydlab.gydfile.ui.Card
import com.gydlab.gydfile.ui.Empty
import com.gydlab.gydfile.ui.Nav
import com.gydlab.gydfile.ui.task
import com.gydlab.gydfile.ui.theme.LocalGyd
import com.gydlab.gydfile.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class AppRow(
    val pkg: String, val label: String, val icon: Drawable?, val version: String, val system: Boolean,
    val appBytes: Long, val dataBytes: Long, val cacheBytes: Long, val lastUsed: Long, val installed: Long, val info: ApplicationInfo,
) { val total get() = appBytes + dataBytes + cacheBytes }

private fun hasUsageAccess(c: Context): Boolean {
    val ops = c.getSystemService(AppOpsManager::class.java)
    return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
}

private fun loadApps(c: Context, withSizes: Boolean): List<AppRow> {
    val pm = c.packageManager
    val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val pkgs = pm.queryIntentActivities(launch, 0).map { it.activityInfo.packageName }.distinct().filter { it != c.packageName }
    val stats = c.getSystemService(StorageStatsManager::class.java)
    val used = if (withSizes) runCatching {
        val now = System.currentTimeMillis()
        c.getSystemService(UsageStatsManager::class.java).queryAndAggregateUsageStats(now - 180L * 86_400_000, now).mapValues { it.value.lastTimeUsed }
    }.getOrDefault(emptyMap()) else emptyMap()
    return pkgs.mapNotNull { p ->
        runCatching {
            val pi = pm.getPackageInfo(p, 0)
            val ai = pi.applicationInfo ?: return@runCatching null
            val s = if (withSizes) runCatching { stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, p, Process.myUserHandle()) }.getOrNull() else null
            AppRow(p, pm.getApplicationLabel(ai).toString(), runCatching { pm.getApplicationIcon(ai) }.getOrNull(), pi.versionName ?: "",
                ai.flags and ApplicationInfo.FLAG_SYSTEM != 0, s?.appBytes ?: File(ai.sourceDir).length(), s?.dataBytes ?: 0, s?.cacheBytes ?: 0,
                used[p] ?: 0, pi.firstInstallTime, ai)
        }.getOrNull()
    }
}

/** Saves an app's installer to Download/GydFile APKs; apps split into parts are saved as one .apks file. */
private fun backUp(a: AppRow): File {
    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GydFile APKs").apply { mkdirs() }
    val base = "${a.label.replace(Regex("[^A-Za-z0-9 ._-]"), "")} ${a.version}".trim()
    val splits = a.info.splitSourceDirs.orEmpty()
    return if (splits.isEmpty()) {
        File(dir, "$base.apk").also { File(a.info.sourceDir).copyTo(it, overwrite = true) }
    } else {
        File(dir, "$base.apks").also { out ->
            ZipOutputStream(out.outputStream().buffered()).use { z ->
                (listOf(a.info.sourceDir) + splits).forEach { path ->
                    val f = File(path)
                    z.putNextEntry(ZipEntry(if (path == a.info.sourceDir) "base.apk" else f.name))
                    f.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
        }
    }
}

@Composable
fun AppsScreen(nav: Nav) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val g = LocalGyd.current
    var access by remember { mutableStateOf(hasUsageAccess(context)) }
    var tick by remember { mutableIntStateOf(0) }
    var apps by remember { mutableStateOf<List<AppRow>?>(null) }
    var sort by remember { mutableIntStateOf(0) }
    var showSystem by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<AppRow?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { val a = hasUsageAccess(context); if (a != access) { access = a; tick++ } }
    LaunchedEffect(access, tick) { apps = null; apps = withContext(Dispatchers.IO) { loadApps(context, access) } }

    val unusedCut = System.currentTimeMillis() - 90L * 86_400_000
    Column(Modifier.fillMaxSize()) {
        Bar("Apps", onBack = { nav.back() })
        if (!access) Card(Modifier.padding(horizontal = 14.dp)) {
            Column {
                Text("See how much space each app takes", fontWeight = FontWeight.SemiBold)
                Text("Android shows app sizes and when each app was last used only to apps you allow. Turn on GydFile in the list that opens.", color = g.muted, fontSize = 12.5.sp)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("Allow usage access") }
            }
        }
        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Biggest", "Not used", "Name").forEachIndexed { i, t -> FilterChip(selected = sort == i, onClick = { sort = i }, label = { Text(t) }) }
            FilterChip(selected = showSystem, onClick = { showSystem = !showSystem }, label = { Text("System") })
        }
        val l = apps
        when {
            l == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            l.isEmpty() -> Empty("No apps found")
            else -> {
                val shown = l.filter { showSystem || !it.system }.let { list ->
                    when (sort) {
                        0 -> list.sortedByDescending { it.total }
                        1 -> list.sortedBy { if (it.lastUsed > 0) it.lastUsed else it.installed }
                        else -> list.sortedBy { it.label.lowercase() }
                    }
                }
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                    item {
                        Text("${shown.size} apps" + if (access) " · ${Sizes.human(shown.sumOf { it.total })} in all, ${Sizes.human(shown.sumOf { it.cacheBytes })} of it cache" else "",
                            color = g.muted, fontSize = 12.5.sp, modifier = Modifier.padding(vertical = 6.dp))
                    }
                    items(shown, key = { it.pkg }) { a ->
                        Row(Modifier.fillMaxWidth().clickable { open = a }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            a.icon?.let { d -> Image(remember(a.pkg) { d.toBitmap(96, 96).asImageBitmap() }, null, Modifier.size(40.dp)) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(a.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (access) "${Sizes.human(a.total)} · app ${Sizes.human(a.appBytes)}, data ${Sizes.human(a.dataBytes)}, cache ${Sizes.human(a.cacheBytes)}"
                                    else "Installer ${Sizes.human(a.appBytes)}", color = g.muted, fontSize = 12.sp)
                            }
                            if (access && a.lastUsed in 1 until unusedCut) Badge("Not used 90 days", g.warn, g.warnSoft)
                            else if (access && a.lastUsed == 0L && a.installed < unusedCut) Badge("Not used", g.warn, g.warnSoft)
                        }
                    }
                    item { Spacer(Modifier.height(20.dp)) }
                }
            }
        }
    }

    open?.let { a ->
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(a.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${a.pkg} · version ${a.version}", color = g.muted, fontSize = 12.sp)
                    if (access) Text("App ${Sizes.human(a.appBytes)} · data ${Sizes.human(a.dataBytes)} · cache ${Sizes.human(a.cacheBytes)}")
                    TextButton(onClick = {
                        open = null
                        scope.task("Couldn't save the installer") { val f = backUp(a); withContext(Dispatchers.Main) { toast("Saved ${f.name} in Download/GydFile APKs") } }
                    }) { Text("Save its installer (APK)") }
                    TextButton(onClick = {
                        open = null
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("Clear cache or data (opens Android's page)") }
                    if (!a.system) TextButton(onClick = {
                        open = null
                        @Suppress("DEPRECATION")
                        context.startActivity(Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:${a.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("Uninstall (Android asks first)") }
                }
            },
            confirmButton = { TextButton(onClick = { open = null }) { Text("Close") } },
        )
    }
}
