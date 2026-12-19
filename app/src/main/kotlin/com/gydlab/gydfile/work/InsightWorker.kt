package com.gydlab.gydfile.work

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Process
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.analyze.Analyzer
import com.gydlab.gydfile.core.analyze.Duplicates
import com.gydlab.gydfile.data.PhotoMemos
import com.gydlab.gydfile.ui.screens.ScanStore
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The slow background check: storage scan, duplicate search, similar-photo fingerprints and the
 * screenshot sorter's verdicts. It runs on one low-priority thread with short rests, and it
 * remembers what it has already read, so later runs only look at new or changed files. When the
 * person opens Insights, Duplicates, Similar photos or the sorter, the answers are already there.
 */
class InsightWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = GydFileApp.app
        if (!app.settings.backgroundChecks) return Result.success()
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) return Result.success()
        val pool = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST); r.run() }, "gydfile-quiet") }
        val slow = pool.asCoroutineDispatcher()
        ScanStore.background.value = true
        try {
            withContext(slow) {
                ScanStore.loadSaved()
                runCatching { app.index.refresh() }
                val scan = Analyzer.scan(File(app.locations.internal.root))
                ScanStore.publishScan(scan)
                runCatching { val st = android.os.StatFs(app.locations.internal.root); app.settings.recordUsage(st.totalBytes - st.availableBytes) }
                val dups = Duplicates.find(scan.files, memo = ScanStore.memo, pauseMs = 4)
                ScanStore.publishDups(dups)

                // Similar photos: fingerprint new photos only.
                val photos = app.media.byExtensions(setOf("jpg", "jpeg", "png", "heic", "webp"), 4000)
                photos.forEachIndexed { i, e -> if (isStopped) return@withContext; runCatching { PhotoMemos.print(e) }; if (i % 50 == 49) { PhotoMemos.prints.save(); delay(200) } }
                PhotoMemos.prints.save(keep = photos.map { it.path }.toHashSet())

                // Screenshot sorter: judge new pictures, with the on-phone checks.
                val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.4f).build())
                val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                try {
                    val pics = PhotoMemos.sortable(app, sortFolders)
                    val screens = PhotoMemos.screenSizes(applicationContext)
                    var missing = false
                    for ((i, e) in pics.withIndex()) {
                        if (isStopped || missing) break
                        runCatching { PhotoMemos.judge(app, File(e.path), screens, true, labeler, reader) { missing = true } }
                        if (i % 25 == 24) { PhotoMemos.sorts.save(); delay(300) }
                    }
                    PhotoMemos.sorts.save(keep = pics.map { it.path }.toHashSet())
                } finally { labeler.close(); reader.close() }
            }
        } catch (e: Exception) {
            return Result.retry()
        } finally {
            ScanStore.background.value = false
            slow.close()
        }
        return Result.success()
    }

    companion object {
        /** The sorter's own folders, which it doesn't look through again. */
        val sortFolders = listOf("Pictures/Screenshots", "Pictures/Photos of screens", "Pictures/Documents")

        private val quiet = Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresStorageNotLow(false).build()

        /** Every six hours, when the battery isn't low, plus a first run soon after the app opens. */
        fun schedule(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.enqueueUniquePeriodicWork("insights", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<InsightWorker>(6, TimeUnit.HOURS).setConstraints(quiet).setInitialDelay(30, TimeUnit.MINUTES).build())
            wm.enqueueUniqueWork("insights-first", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<InsightWorker>().setConstraints(quiet).setInitialDelay(20, TimeUnit.SECONDS).build())
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork("insights")
            WorkManager.getInstance(context).cancelUniqueWork("insights-first")
        }
    }
}
