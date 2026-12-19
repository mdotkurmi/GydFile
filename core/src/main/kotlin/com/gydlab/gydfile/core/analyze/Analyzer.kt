package com.gydlab.gydfile.core.analyze

import com.gydlab.gydfile.core.types.Family
import com.gydlab.gydfile.core.types.FileTypes
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

@kotlinx.serialization.Serializable
data class FolderSize(val path: String, val name: String, val bytes: Long, val files: Int)
@kotlinx.serialization.Serializable
data class FileInfo(val path: String, val name: String, val bytes: Long, val modified: Long)

@kotlinx.serialization.Serializable
data class ScanResult(
    val root: String,
    val totalBytes: Long,
    val fileCount: Int,
    val byFamily: Map<Family, Long>,
    /** The folders directly inside the root, biggest first. */
    val topFolders: List<FolderSize>,
    val largeFiles: List<FileInfo>,
    val oldFiles: List<FileInfo>,
    val emptyFolders: List<String>,
    val junk: List<FileInfo>,
    val apks: List<FileInfo>,
    /** Every file, for the advisor and duplicate finder. */
    val files: List<FileInfo>,
    val scannedAt: Long = System.currentTimeMillis(),
)

/** Looks through a storage area and sums up what fills it. */
object Analyzer {
    private val junkDirs = setOf(".thumbnails", ".cache", "cache", ".tmp", "tmp", "lost+found")
    private val junkExt = setOf("tmp", "temp", "part", "crdownload", "bak", "log", "dmp")

    suspend fun scan(
        root: File,
        largeOver: Long = 100L * 1024 * 1024,
        oldBefore: Long = System.currentTimeMillis() - 365L * 86_400_000,
        skip: (File) -> Boolean = { it.name == ".GydFileTrash" || it.path.contains("/Android/data") || it.path.contains("/Android/obb") },
    ): ScanResult {
        val byFamily = mutableMapOf<Family, Long>()
        val top = mutableMapOf<String, LongArray>() // bytes, files
        val files = mutableListOf<FileInfo>()
        val empty = mutableListOf<String>()
        val junk = mutableListOf<FileInfo>()
        var total = 0L

        suspend fun walk(dir: File, topName: String?, inJunk: Boolean): Boolean {
            currentCoroutineContext().ensureActive()
            val children = dir.listFiles() ?: return false
            var hasContent = false
            for (c in children) {
                if (skip(c)) continue
                if (c.isDirectory) {
                    val t = topName ?: c.name
                    val childHas = walk(c, t, inJunk || c.name.lowercase() in junkDirs)
                    if (!childHas && c.listFiles()?.isEmpty() == true) empty += c.path
                    hasContent = hasContent || childHas
                } else {
                    hasContent = true
                    val size = c.length()
                    total += size
                    val info = FileInfo(c.path, c.name, size, c.lastModified())
                    files += info
                    val fam = FileTypes.of(c.name).family
                    byFamily[fam] = (byFamily[fam] ?: 0) + size
                    val key = topName ?: "(files here)"
                    val acc = top.getOrPut(key) { LongArray(2) }
                    acc[0] += size; acc[1]++
                    if (inJunk || FileTypes.extensionOf(c.name) in junkExt) junk += info
                }
            }
            return hasContent
        }
        walk(root, null, false)

        return ScanResult(
            root = root.path,
            totalBytes = total,
            fileCount = files.size,
            byFamily = byFamily,
            topFolders = top.map { (k, v) -> FolderSize(if (k == "(files here)") root.path else File(root, k).path, k, v[0], v[1].toInt()) }
                .sortedByDescending { it.bytes },
            largeFiles = files.filter { it.bytes >= largeOver }.sortedByDescending { it.bytes },
            oldFiles = files.filter { it.modified in 1 until oldBefore }.sortedByDescending { it.bytes }.take(200),
            emptyFolders = empty,
            junk = junk.sortedByDescending { it.bytes },
            apks = files.filter { FileTypes.extensionOf(it.name) == "apk" },
            files = files,
        )
    }
}

/** A saved measurement of used space, for the forecast. */
data class UsagePoint(val time: Long, val usedBytes: Long)

object Forecast {
    /**
     * Days until [capacity] is full, from a straight line fitted through [points]
     * (at least two, a day or more apart). Null when usage isn't growing.
     */
    fun daysUntilFull(points: List<UsagePoint>, capacity: Long): Double? {
        if (points.size < 2) return null
        val span = points.maxOf { it.time } - points.minOf { it.time }
        if (span < 86_400_000L) return null
        val xs = points.map { it.time / 86_400_000.0 }
        val ys = points.map { it.usedBytes.toDouble() }
        val mx = xs.average(); val my = ys.average()
        var num = 0.0; var den = 0.0
        for (i in xs.indices) { num += (xs[i] - mx) * (ys[i] - my); den += (xs[i] - mx) * (xs[i] - mx) }
        if (den == 0.0) return null
        val perDay = num / den
        if (perDay <= 0) return null
        val latest = points.maxBy { it.time }
        return (capacity - latest.usedBytes) / perDay
    }

    /** Growth per top folder between two scans, biggest first. */
    fun growth(before: List<FolderSize>, after: List<FolderSize>): List<Pair<String, Long>> {
        val old = before.associate { it.name to it.bytes }
        return after.map { it.name to (it.bytes - (old[it.name] ?: 0)) }.filter { it.second > 0 }.sortedByDescending { it.second }
    }
}
