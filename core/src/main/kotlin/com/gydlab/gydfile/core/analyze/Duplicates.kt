package com.gydlab.gydfile.core.analyze

import com.gydlab.gydfile.core.util.Hash
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File

@kotlinx.serialization.Serializable
data class DuplicateGroup(
    val hash: String,
    val size: Long,
    val files: List<FileInfo>,
    /** The copy GydFile suggests keeping. */
    val keep: FileInfo,
) {
    val reclaimable: Long get() = size * (files.size - 1)
}

/** Which copy to keep in a group of identical files. */
enum class KeepRule { ORIGINAL_FOLDER, OLDEST, NEWEST, SHORTEST_PATH }

/**
 * Finds identical files: first by size, then by a checksum of the first 64 KB, then by a full
 * checksum, so only real candidates are read in full.
 */
object Duplicates {
    /** Folders that usually hold second copies (chat apps, downloads), so the copy elsewhere is kept. */
    private val copyFolders = listOf("/whatsapp/", "/telegram/", "/download/", "/downloads/", "/.gydfiletrash/", "/bluetooth/", "/sent/")

    /**
     * [memo] remembers checksums between runs, so only new or changed files are read again.
     * [pauseMs] rests between files, for the slow background run that leaves the phone free.
     */
    suspend fun find(files: List<FileInfo>, minSize: Long = 1024, rule: KeepRule = KeepRule.ORIGINAL_FOLDER,
                     memo: HashMemo? = null, pauseMs: Long = 0,
                     onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): List<DuplicateGroup> {
        suspend fun hash(f: FileInfo, head: Boolean): String? {
            currentCoroutineContext().ensureActive()
            memo?.get(f, head)?.let { return it }
            if (pauseMs > 0) delay(pauseMs)
            val h = runCatching { if (head) Hash.head(File(f.path)) else Hash.sha256(File(f.path)) }.getOrNull()
            if (h != null) memo?.put(f, head, h)
            return h
        }
        val bySize = files.filter { it.bytes >= minSize }.groupBy { it.bytes }.filterValues { it.size > 1 }
        val candidates = bySize.values.flatten()
        var done = 0
        val groups = mutableListOf<DuplicateGroup>()
        for ((size, same) in bySize) {
            val byHead = same.groupBy { hash(it, head = true) }
                .filterKeys { it != null }.filterValues { it.size > 1 }
            for (headGroup in byHead.values) {
                val byFull = headGroup.groupBy { hash(it, head = false).also { done++; onProgress(done, candidates.size) } }.filterKeys { it != null }.filterValues { it.size > 1 }
                byFull.forEach { (h, list) -> groups += DuplicateGroup(h!!, size, list, pickKeep(list, rule)) }
            }
        }
        memo?.save(keep = files)
        return groups.sortedByDescending { it.reclaimable }
    }

    fun pickKeep(list: List<FileInfo>, rule: KeepRule): FileInfo = when (rule) {
        KeepRule.OLDEST -> list.minBy { it.modified }
        KeepRule.NEWEST -> list.maxBy { it.modified }
        KeepRule.SHORTEST_PATH -> list.minBy { it.path.length }
        KeepRule.ORIGINAL_FOLDER -> list.sortedWith(compareBy<FileInfo> { f ->
            if (copyFolders.any { f.path.lowercase().contains(it) }) 1 else 0
        }.thenBy { it.modified }).first()
    }
}

/**
 * Checksums remembered between duplicate searches, keyed by path, size and change time, so a
 * file that hasn't changed is never read twice. Kept as a small text file.
 */
class HashMemo(private val file: File) {
    private data class Row(val size: Long, val modified: Long, var head: String?, var full: String?)
    private val rows = HashMap<String, Row>()
    private var dirty = false

    init {
        runCatching {
            file.forEachLine { line ->
                val p = line.split('\t'); if (p.size < 5) return@forEachLine
                rows[p[0]] = Row(p[1].toLongOrNull() ?: return@forEachLine, p[2].toLongOrNull() ?: return@forEachLine, p[3].ifEmpty { null }, p[4].ifEmpty { null })
            }
        }
    }

    val size get() = rows.size

    @Synchronized fun get(f: FileInfo, head: Boolean): String? {
        val r = rows[f.path] ?: return null
        if (r.size != f.bytes || r.modified != f.modified) return null
        return if (head) r.head else r.full
    }

    @Synchronized fun put(f: FileInfo, head: Boolean, hash: String) {
        val r = rows[f.path]?.takeIf { it.size == f.bytes && it.modified == f.modified } ?: Row(f.bytes, f.modified, null, null).also { rows[f.path] = it }
        if (head) r.head = hash else r.full = hash
        dirty = true
    }

    /** Writes the memo, dropping files that are gone (when the full list of files is given). */
    @Synchronized fun save(keep: List<FileInfo>? = null) {
        if (keep != null) { val live = keep.mapTo(HashSet()) { it.path }; if (rows.keys.retainAll(live)) dirty = true }
        if (!dirty) return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.bufferedWriter().use { w -> rows.forEach { (p, r) -> if ('\t' !in p && '\n' !in p) w.write("$p\t${r.size}\t${r.modified}\t${r.head ?: ""}\t${r.full ?: ""}\n") } }
            tmp.renameTo(file)
            dirty = false
        }
    }
}
