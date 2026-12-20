package com.gydlab.gydfile.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.types.Viewer
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Who opens a file: GydFile's own viewer, an app on the phone, or nothing. */
sealed class Opener {
    data object Gyd : Opener()
    data class App(val label: String) : Opener()
    data object None : Opener()
}

class OpenWith(private val context: Context) {
    private val cache = ConcurrentHashMap<String, Opener>()

    fun forName(name: String): Opener {
        val t = FileTypes.of(name)
        if (t.viewer != Viewer.NONE && t.viewer != Viewer.HEX) return Opener.Gyd
        return cache.getOrPut(t.mime + "|" + t.extension) {
            val probe = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://${context.packageName}.files/x.${t.extension}"), t.mime)
            val apps = context.packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
                .filter { it.activityInfo.packageName != context.packageName }
            when {
                apps.isNotEmpty() -> Opener.App(apps.first().loadLabel(context.packageManager).toString())
                t.viewer == Viewer.HEX -> Opener.Gyd
                else -> Opener.None
            }
        }
    }

    fun uri(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    /** Opens [file] in another app, with Android's chooser. */
    fun openOutside(file: File) {
        val t = FileTypes.of(file.name)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri(file), t.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(Intent.createChooser(i, "Open ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "No app on this phone opens ${t.extension.uppercase()} files", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Hands an APK to Android's package installer. If GydFile isn't yet allowed to install apps,
     * Android's own settings page for that opens first.
     */
    fun install(file: File) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(context, "Allow GydFile to install apps, then tap the APK again", Toast.LENGTH_LONG).show()
            context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri(file), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(i) } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "This phone's installer couldn't open ${file.name}", Toast.LENGTH_LONG).show()
        }
    }

    fun share(files: List<File>) {
        val uris = ArrayList(files.map { uri(it) })
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]).setType(FileTypes.of(files[0].name).mime)
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).setType("*/*")
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(i, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Google Play, searching for an app that opens this kind of file. */
    fun findApp(extension: String) {
        val q = Uri.encode("${extension.uppercase()} viewer")
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=$q")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(market) } catch (e: ActivityNotFoundException) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=$q&c=apps")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
