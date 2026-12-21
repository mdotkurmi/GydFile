package com.gydlab.gydfile.gyd

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.MainActivity
import com.gydlab.gydfile.R
import com.gydlab.gydfile.core.gyd.DocMatch
import com.gydlab.gydfile.core.journal.Op
import com.gydlab.gydfile.core.vfs.VPaths
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Phase 3, auto document filing. New receipts, invoices, e-tickets and payment screenshots in
 * Download and Screenshots are matched to what GydCore remembers (by reference number, amount,
 * kind and time). A match is offered as "File it with <item>?"; with "File automatically" on it is
 * filed straight away. Filing moves the file to Documents/Gyd/<kind>/<year>, can be undone from
 * Activity, and links it on the GydCore timeline. Invoices with a warranty get a warranty entry.
 */
object DocFiler {
    private const val TAG = "GydFile"
    private const val DAY = 86_400_000L
    private val EXTS = setOf("pdf", "jpg", "jpeg", "png", "webp")

    enum class State { SUGGESTED, FILED, SKIPPED }

    /** One file GydFile looked at. [path] is where it is now (after filing, the new place). */
    data class Entry(
        val path: String, val from: String, val state: State,
        val itemId: String? = null, val itemTitle: String = "", val category: String = "",
        val itemTs: Long = 0, val folder: String = "", val reasons: List<String> = emptyList(),
        val seenAt: Long = System.currentTimeMillis(),
        val warrantyMonths: Int? = null, val warrantyEnds: Long? = null,
    ) {
        val name: String get() = File(path).name
        fun json() = JSONObject().apply {
            put("path", path); put("from", from); put("state", state.name)
            itemId?.let { put("item", it) }; put("title", itemTitle); put("cat", category); put("its", itemTs)
            put("folder", folder); put("why", JSONArray(reasons)); put("seen", seenAt)
            warrantyMonths?.let { put("wm", it) }; warrantyEnds?.let { put("we", it) }
        }
        companion object {
            fun of(o: JSONObject) = Entry(
                o.getString("path"), o.optString("from"), runCatching { State.valueOf(o.getString("state")) }.getOrDefault(State.SKIPPED),
                o.optString("item").ifEmpty { null }, o.optString("title"), o.optString("cat"), o.optLong("its"),
                o.optString("folder"), o.optJSONArray("why")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
                o.optLong("seen"), if (o.has("wm")) o.getInt("wm") else null, if (o.has("we")) o.getLong("we") else null,
            )
        }
    }

    private val lock = Mutex()
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries
    private var loaded = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("gyd_filing", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        if (loaded) return
        val a = runCatching { JSONArray(prefs(ctx).getString("entries", "[]")) }.getOrDefault(JSONArray())
        _entries.value = List(a.length()) { Entry.of(a.getJSONObject(it)) }
        loaded = true
    }

    private fun save(ctx: Context, list: List<Entry>) {
        // Keep everything filed; forget skipped and stale suggestions after 60 days.
        val now = System.currentTimeMillis()
        val keep = list.filter { it.state == State.FILED || now - it.seenAt < 60 * DAY }
        _entries.value = keep
        prefs(ctx).edit().putString("entries", JSONArray(keep.map { it.json() }).toString()).apply()
    }

    var auto: Boolean
        get() = prefs(GydFileApp.app).getBoolean("auto", false)
        set(v) { prefs(GydFileApp.app).edit().putBoolean("auto", v).apply() }

    var on: Boolean
        get() = prefs(GydFileApp.app).getBoolean("on", true)
        set(v) { prefs(GydFileApp.app).edit().putBoolean("on", v).apply() }

    /** Folders new documents arrive in. */
    fun watched(): List<File> {
        val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val pics = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        val dcim = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
        return listOf(dl, File(dl, "Private"), File(dl, "Work"), File(dl, "Public"), File(pics, "Screenshots"), File(dcim, "Screenshots"))
    }

    val documents: File get() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)

    /** Looks at files from the last [days] days that it has not seen. Returns how many matched. */
    suspend fun scan(ctx: Context, days: Int = 3): Int = lock.withLock {
        load(ctx)
        if (!GydLink.available(ctx)) return 0
        val seen = _entries.value.flatMap { listOf(it.path, it.from) }.toHashSet()
        val since = System.currentTimeMillis() - days * DAY
        val fresh = watched().flatMap { d -> d.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && it.extension.lowercase() in EXTS && it.lastModified() >= since && it.path !in seen && it.length() in 1..40_000_000 }
            .sortedByDescending { it.lastModified() }.take(25)
        if (fresh.isEmpty()) return 0
        val candidates = GydLink.candidates(ctx)
        if (candidates.isEmpty()) return 0
        var matched = 0
        val out = _entries.value.toMutableList()
        val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            for (f in fresh) {
                val text = runCatching { textOf(ctx, f, reader) }.onFailure { Log.w(TAG, "reading ${f.name} failed", it) }.getOrDefault("")
                val doc = DocMatch.Doc(f.name, f.lastModified(), text)
                val m = DocMatch.best(doc, candidates)
                if (m == null) { out += Entry(f.path, f.path, State.SKIPPED); continue }
                val c = candidates.first { it.itemId == m.itemId }
                val wm = if (c.category in WARRANTY_KINDS) DocMatch.warrantyMonths(text) else null
                var e = Entry(f.path, f.path, State.SUGGESTED, c.itemId, c.title, c.category, c.ts, m.folder, m.reasons,
                    warrantyMonths = wm, warrantyEnds = wm?.let { endOf(c.ts, it) })
                matched++
                if (auto) e = fileNow(ctx, e) ?: e else notifySuggest(ctx, e)
                out += e
            }
        } finally { reader.close() }
        save(ctx, out)
        matched
    }

    private val WARRANTY_KINDS = setOf("PURCHASE", "PAYMENT")

    private suspend fun textOf(ctx: Context, f: File, reader: com.google.mlkit.vision.text.TextRecognizer): String = when (f.extension.lowercase()) {
        "pdf" -> withContext(Dispatchers.IO) {
            PDDocument.load(f).use { d ->
                PDFTextStripper().apply { startPage = 1; endPage = minOf(3, d.numberOfPages) }.getText(d).take(20_000)
            }
        }
        else -> reader.process(InputImage.fromFilePath(ctx, Uri.fromFile(f))).await().text.take(20_000)
    }

    fun endOf(purchasedAt: Long, months: Int): Long = Calendar.getInstance().apply { timeInMillis = purchasedAt; add(Calendar.MONTH, months) }.timeInMillis

    /** Files a suggested entry: moves it into Documents/Gyd and links it in GydCore. */
    suspend fun file(ctx: Context, path: String): Entry? = lock.withLock {
        load(ctx)
        val e = _entries.value.firstOrNull { it.path == path && it.state == State.SUGGESTED } ?: return null
        val done = fileNow(ctx, e) ?: return null
        save(ctx, _entries.value.map { if (it.path == path) done else it })
        done
    }

    suspend fun skip(ctx: Context, path: String) = lock.withLock {
        load(ctx)
        save(ctx, _entries.value.map { if (it.path == path && it.state == State.SUGGESTED) it.copy(state = State.SKIPPED) else it })
    }

    private suspend fun fileNow(ctx: Context, e: Entry): Entry? = withContext(Dispatchers.IO) {
        val src = File(e.path)
        if (!src.exists()) return@withContext null
        val dir = File(documents, e.folder).apply { mkdirs() }
        var name = src.name
        var n = 2
        while (File(dir, name).exists()) name = VPaths.numbered(src.name, n++)
        val dest = File(dir, name)
        if (!src.renameTo(dest)) {
            runCatching { src.copyTo(dest); src.delete() }.onFailure { Log.w(TAG, "filing ${src.name} failed", it); return@withContext null }
        }
        val app = GydFileApp.app
        app.journal.add("Filed ${dest.name} with ${e.itemTitle}", "Documents/${e.folder}", Op.Moves(app.locations.internal.id, listOf(dest.path to src.parent!!)))
        GydLink.filed(ctx, dest, e.itemId!!, e.folder, e.reasons)
        if (e.warrantyEnds != null) GydLink.warranty(ctx, dest, product(e.itemTitle), e.warrantyMonths, e.warrantyEnds)
        NotificationManagerCompat.from(ctx).cancel(e.from.hashCode())
        e.copy(path = dest.path, state = State.FILED)
    }

    /** Sets or clears the warranty of a filed document, from the purchase date. */
    suspend fun setWarranty(ctx: Context, path: String, months: Int?) = lock.withLock {
        load(ctx)
        val e = _entries.value.firstOrNull { it.path == path } ?: return@withLock
        val ends = months?.let { endOf(if (e.itemTs > 0) e.itemTs else File(path).lastModified(), it) }
        if (e.state == State.FILED) GydLink.warranty(ctx, File(path), product(e.itemTitle), months, ends)
        save(ctx, _entries.value.map { if (it.path == path) it.copy(warrantyMonths = months, warrantyEnds = ends) else it })
    }

    /** "Order 408-… from Croma" → a short product name for the warranty line. */
    private fun product(title: String) = title.removePrefix("Purchase: ").removePrefix("Paid ").take(80)

    // ----- notifications -----

    private fun notifySuggest(ctx: Context, e: Entry) {
        val id = e.from.hashCode()
        fun action(what: String, code: Int) = PendingIntent.getBroadcast(ctx, id * 2 + code,
            Intent(ctx, FileActionReceiver::class.java).putExtra("path", e.path).putExtra("do", what),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, GydFileApp.CH_FILE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("File ${e.name}?")
            .setContentText("With ${e.itemTitle}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "With ${e.itemTitle}, in Documents/${e.folder}" +
                    (e.warrantyMonths?.let { "\n$it months warranty found" } ?: "") + "\nWhy: ${e.reasons.joinToString(", ")}"))
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java).putExtra("open", "filed"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(0, "File it", action("file", 0))
            .addAction(0, "Skip", action("skip", 1))
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n.build()) }
    }
}

class FileActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val path = intent.getStringExtra("path") ?: return
        NotificationManagerCompat.from(context).cancel(path.hashCode())
        val pending = goAsync()
        GydFileApp.app.scope.launch {
            try {
                if (intent.getStringExtra("do") == "file") DocFiler.file(context, path) else DocFiler.skip(context, path)
            } finally { pending.finish() }
        }
    }
}

/** Looks for new documents to file every hour, and soon after GydFile starts. */
class FilingWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!DocFiler.on) return Result.success()
        val n = DocFiler.scan(applicationContext)
        Log.d("GydFile", "filing scan: $n matched")
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            if (!GydLink.supported()) return
            val wm = WorkManager.getInstance(ctx)
            wm.enqueueUniquePeriodicWork("gyd-filing", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<FilingWorker>(1, TimeUnit.HOURS).build())
            wm.enqueueUniqueWork("gyd-filing-now", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<FilingWorker>().setInitialDelay(20, TimeUnit.SECONDS).build())
        }
    }
}
