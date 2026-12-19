package com.gydlab.gydfile.core.analyze

import com.gydlab.gydfile.core.util.Hash
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.Vfs
import java.io.File

/** A phone file with a copy found in another place. */
data class BackedUp(val local: FileInfo, val copy: VEntry, val checked: Boolean)

/**
 * Finds which phone files already have a copy in another place, so they can be removed from the
 * phone with nothing lost. A copy counts when the name and size match; where the place reports a
 * checksum (Google Drive, S3), the phone file's checksum must match it too ([checked]).
 */
object BackupMatcher {
    /** Every file under [dir] in [fs], up to [limit] files. */
    suspend fun index(fs: Vfs, dir: String, limit: Int = 50_000, onCount: (Int) -> Unit = {}): List<VEntry> {
        val out = mutableListOf<VEntry>()
        val queue = ArrayDeque(listOf(dir))
        while (queue.isNotEmpty() && out.size < limit) {
            for (e in fs.list(queue.removeFirst())) {
                if (e.isDir) { if (!e.name.startsWith(".")) queue.add(e.path) } else out += e
            }
            onCount(out.size)
        }
        return out
    }

    fun match(local: List<FileInfo>, remote: List<VEntry>, md5Of: (File) -> String = { Hash.md5(it) }): List<BackedUp> {
        val byKey = remote.groupBy { it.name.lowercase() to it.size }
        val out = mutableListOf<BackedUp>()
        for (f in local) {
            val candidates = byKey[f.name.lowercase() to f.bytes] ?: continue
            val withHash = candidates.filter { it.md5 != null }
            if (withHash.isNotEmpty()) {
                val h = runCatching { md5Of(File(f.path)) }.getOrNull() ?: continue
                withHash.firstOrNull { it.md5.equals(h, ignoreCase = true) }?.let { out += BackedUp(f, it, true) }
            } else out += BackedUp(f, candidates.first(), false)
        }
        return out
    }
}
