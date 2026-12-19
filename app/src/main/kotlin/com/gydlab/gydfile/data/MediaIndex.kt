package com.gydlab.gydfile.data

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.vfs.VEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A remembered list of every file Android's index knows on this phone. It's saved between visits,
 * shown straight away, and brought up to date by asking Android only for what changed since the
 * last look (Android 11 and later); older Android reads the whole index again in the background.
 */
class MediaIndex(private val context: Context) {
    private data class Row(val id: Long, val entry: VEntry)

    private val file = File(context.filesDir, "gydfile/media-index.tsv")
    private val meta = context.getSharedPreferences("media-index", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var rows = LinkedHashMap<Long, Row>()
    private var loaded = false

    private val _files = MutableStateFlow<List<VEntry>?>(null)
    /** Every file, newest first; null until the first load. */
    val files: StateFlow<List<VEntry>?> = _files
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    private val uri = MediaStore.Files.getContentUri("external")

    private fun publish() { _files.value = rows.values.map { it.entry }.sortedByDescending { it.modified } }

    private fun loadSaved() {
        if (loaded) return
        loaded = true
        runCatching {
            file.forEachLine { line ->
                val p = line.split('\t', limit = 5)
                if (p.size == 5) {
                    val id = p[0].toLongOrNull() ?: return@forEachLine
                    rows[id] = Row(id, VEntry(p[4].substringAfterLast('/'), p[4], false, p[1].toLongOrNull() ?: 0, p[2].toLongOrNull() ?: 0, p[3].ifEmpty { null }))
                }
            }
        }
        if (rows.isNotEmpty()) publish()
    }

    private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".part")
        tmp.bufferedWriter().use { w ->
            for (r in rows.values) w.append("${r.id}\t${r.entry.size}\t${r.entry.modified}\t${r.entry.mime ?: ""}\t${r.entry.path}\n")
        }
        tmp.renameTo(file)
    }

    @Suppress("DEPRECATION")
    private fun query(selection: String?, args: Array<String>?): List<Row> {
        val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE)
        val out = ArrayList<Row>()
        context.contentResolver.query(uri, cols, selection, args, null)?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(1) ?: continue
                val size = c.getLong(2)
                if (size <= 0 || path.contains("/.GydFileTrash/")) continue
                out += Row(c.getLong(0), VEntry(path.substringAfterLast('/'), path, false, size, c.getLong(3) * 1000, c.getString(4)))
            }
        }
        return out
    }

    private fun allIds(): Set<Long> {
        val ids = HashSet<Long>()
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.SIZE} > 0", null, null)?.use { c -> while (c.moveToNext()) ids += c.getLong(0) }
        return ids
    }

    /** Shows what's saved, then brings it up to date with only the changes. Safe to call often. */
    suspend fun refresh(full: Boolean = false) = withContext(Dispatchers.IO) {
        lock.withLock {
            loadSaved()
            _refreshing.value = true
            try {
                val version = MediaStore.getVersion(context)
                val sameIndex = meta.getString("version", null) == version && rows.isNotEmpty() && !full
                if (Build.VERSION.SDK_INT >= 30 && sameIndex) {
                    val gen = MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    val last = meta.getLong("generation", -1)
                    if (gen != last) {
                        query("${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?", arrayOf(last.toString())).forEach { rows[it.id] = it }
                        val live = allIds()
                        rows.keys.retainAll(live)
                        meta.edit().putLong("generation", gen).apply()
                        publish(); save()
                    }
                } else {
                    val fresh = query(null, null)
                    rows = LinkedHashMap(fresh.associateBy { it.id })
                    val e = meta.edit().putString("version", version)
                    if (Build.VERSION.SDK_INT >= 30) e.putLong("generation", MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL_PRIMARY))
                    e.apply()
                    publish(); save()
                }
            } catch (e: Exception) {
                if (_files.value == null) _files.value = emptyList()
            } finally { _refreshing.value = false }
        }
    }

    /** After GydFile itself moves, deletes or renames files, so lists don't wait for Android. */
    fun forget(paths: Collection<String>) {
        val gone = paths.toSet()
        if (rows.values.removeAll { it.entry.path in gone }) publish()
    }

    companion object {
        fun byExtensions(all: List<VEntry>, exts: Collection<String>, limit: Int = 20_000): List<VEntry> {
            val set = exts.map { it.lowercase() }.toSet()
            return all.asSequence().filter { FileTypes.extensionOf(it.name) in set }.take(limit).toList()
        }
        fun recent(all: List<VEntry>, n: Int) = all.asSequence().filter { !it.path.contains("/.") }.take(n).toList()
        fun search(all: List<VEntry>, text: String, limit: Int = 300) = all.asSequence().filter { it.name.contains(text, ignoreCase = true) }.take(limit).toList()
    }
}
