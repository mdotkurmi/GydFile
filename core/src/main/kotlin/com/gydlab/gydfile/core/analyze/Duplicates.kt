package com.gydlab.gydfile.core.analyze

import com.gydlab.gydfile.core.util.Hash
import kotlinx.coroutines.currentCoroutineContext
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

    suspend fun find(files: List<FileInfo>, minSize: Long = 1024, rule: KeepRule = KeepRule.ORIGINAL_FOLDER,
                     onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): List<DuplicateGroup> {
        val bySize = files.filter { it.bytes >= minSize }.groupBy { it.bytes }.filterValues { it.size > 1 }
        val candidates = bySize.values.flatten()
        var done = 0
        val groups = mutableListOf<DuplicateGroup>()
        for ((size, same) in bySize) {
            val byHead = same.groupBy { currentCoroutineContext().ensureActive(); runCatching { Hash.head(File(it.path)) }.getOrNull() }
                .filterKeys { it != null }.filterValues { it.size > 1 }
            for (headGroup in byHead.values) {
                val byFull = headGroup.groupBy {
                    currentCoroutineContext().ensureActive()
                    runCatching { Hash.sha256(File(it.path)) }.getOrNull().also { done++; onProgress(done, candidates.size) }
                }.filterKeys { it != null }.filterValues { it.size > 1 }
                byFull.forEach { (hash, list) -> groups += DuplicateGroup(hash!!, size, list, pickKeep(list, rule)) }
            }
        }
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
