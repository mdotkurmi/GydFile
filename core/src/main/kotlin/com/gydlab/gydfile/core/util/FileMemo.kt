package com.gydlab.gydfile.core.util

import java.io.File

/**
 * Remembers one line of results per file (a fingerprint, a verdict), keyed by path, size and
 * change time, so a file that hasn't changed is never looked at twice. Kept as a small text file.
 */
class FileMemo(private val file: File) {
    private class Row(val size: Long, val modified: Long, val value: String)
    private val rows = HashMap<String, Row>()
    private var dirty = false

    init {
        runCatching {
            if (file.exists()) file.forEachLine { line ->
                val p = line.split('\t', limit = 4); if (p.size < 4) return@forEachLine
                rows[p[0]] = Row(p[1].toLongOrNull() ?: return@forEachLine, p[2].toLongOrNull() ?: return@forEachLine, p[3])
            }
        }
    }

    val size: Int @Synchronized get() = rows.size

    @Synchronized fun get(path: String, size: Long, modified: Long): String? =
        rows[path]?.takeIf { it.size == size && it.modified == modified }?.value

    @Synchronized fun put(path: String, size: Long, modified: Long, value: String) {
        require('\n' !in value) { "One line only" }
        rows[path] = Row(size, modified, value); dirty = true
    }

    /** Writes the memo; when [keep] is given, files not in it are dropped first. */
    @Synchronized fun save(keep: Collection<String>? = null) {
        if (keep != null) { val live = keep as? Set<String> ?: keep.toHashSet(); if (rows.keys.retainAll(live)) dirty = true }
        if (!dirty) return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.bufferedWriter().use { w -> rows.forEach { (p, r) -> if ('\t' !in p && '\n' !in p) w.write("$p\t${r.size}\t${r.modified}\t${r.value}\n") } }
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            dirty = false
        }
    }
}
