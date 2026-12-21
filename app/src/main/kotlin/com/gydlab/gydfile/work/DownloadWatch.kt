package com.gydlab.gydfile.work

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.MainActivity
import com.gydlab.gydfile.R
import com.gydlab.gydfile.core.journal.Op
import com.gydlab.gydfile.core.sort.DownloadInfo
import com.gydlab.gydfile.core.sort.DownloadSorter
import com.gydlab.gydfile.core.sort.DownloadTag
import com.gydlab.gydfile.core.vfs.VPaths
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

/** Download sorting: moves a file into Download/Private, Work or Public and remembers the answer. */
object DownloadSort {
    val downloadDir: File get() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    fun unsorted(): List<File> = (downloadDir.listFiles() ?: emptyArray()).filter { DownloadSorter.isUnsorted(downloadDir, it) }
        .sortedByDescending { it.lastModified() }

    fun info(f: File): DownloadInfo {
        val app = GydFileApp.app
        return DownloadInfo(f.name, app.media.ownerApp(f.path)?.let { app.media.appLabel(it) })
    }

    suspend fun move(files: List<File>, tag: DownloadTag, always: Boolean = false, learn: Boolean = true) {
        val app = GydFileApp.app
        val fs = app.locations.internal
        val target = DownloadSorter.folderFor(downloadDir, tag).apply { mkdirs() }
        val moves = mutableListOf<Pair<String, String>>()
        for (f in files) {
            if (!f.exists()) continue
            if (learn) app.sorter.learn(info(f), tag, always && f == files.first())
            var name = f.name
            var n = 2
            while (File(target, name).exists()) name = VPaths.numbered(f.name, n++)
            val dest = File(target, name)
            if (f.renameTo(dest)) moves += dest.path to downloadDir.path
        }
        if (moves.isNotEmpty()) {
            app.journal.add(
                "Sorted ${if (moves.size == 1) "1 download" else "${moves.size} downloads"} into ${tag.folder}",
                moves.joinToString { VPaths.name(it.first) },
                Op.Moves(fs.id, moves),
            )
        }
    }
}

/** Looks at Download every 15 minutes. Files with an "always" rule are sorted; others get a notification asking where they go. */
class DownloadWatch(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = GydFileApp.app
        if (!app.settings.sorterOn) return Result.success()
        // Phase 3: documents that belong with something in GydCore are offered for filing first;
        // those are not asked about again here.
        if (com.gydlab.gydfile.gyd.DocFiler.on) runCatching { com.gydlab.gydfile.gyd.DocFiler.scan(applicationContext) }
        val filing = com.gydlab.gydfile.gyd.DocFiler.entries.value
            .filter { it.state != com.gydlab.gydfile.gyd.DocFiler.State.SKIPPED }.map { it.from }.toHashSet()
        val asked = app.settings.askedDownloads
        val fresh = DownloadSort.unsorted().filter { it.path !in filing && it.path !in asked && System.currentTimeMillis() - it.lastModified() < 3 * 86_400_000L }
        for (f in fresh.take(5)) {
            val info = DownloadSort.info(f)
            val s = app.sorter.suggest(info)
            if (s != null && s.automatic) { DownloadSort.move(listOf(f), s.tag, learn = false); continue }
            notifyAsk(applicationContext, f, s?.tag)
        }
        app.settings.askedDownloads = asked + fresh.map { it.path }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "download-watch", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<DownloadWatch>(15, TimeUnit.MINUTES).build(),
            )
        }

        fun notifyAsk(context: Context, f: File, suggested: DownloadTag?) {
            val id = f.path.hashCode()
            val b = NotificationCompat.Builder(context, GydFileApp.CH_SORT)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Where should ${f.name} go?")
                .setContentText(if (suggested != null) "Suggested: ${suggested.folder}" else "Private, Work or Public")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java).putExtra("open", "downloads"),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            DownloadTag.entries.forEachIndexed { i, tag ->
                val pi = PendingIntent.getBroadcast(context, id * 4 + i,
                    Intent(context, SortActionReceiver::class.java).putExtra("path", f.path).putExtra("tag", tag.name).putExtra("nid", id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                b.addAction(0, tag.folder, pi)
            }
            runCatching { NotificationManagerCompat.from(context).notify(id, b.build()) }
        }
    }
}

class SortActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val path = intent.getStringExtra("path") ?: return
        val tag = runCatching { DownloadTag.valueOf(intent.getStringExtra("tag")!!) }.getOrNull() ?: return
        NotificationManagerCompat.from(context).cancel(intent.getIntExtra("nid", 0))
        val pending = goAsync()
        GydFileApp.app.scope.launch {
            try { DownloadSort.move(listOf(File(path)), tag) } finally { pending.finish() }
        }
    }
}
