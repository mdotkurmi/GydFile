package com.gydlab.gydfile.core.analyze

import com.gydlab.gydfile.core.vfs.VEntry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A file in one of several places. [place] is the place's id, in the order the person ranked them. */
data class PlacedFile(val place: String, val entry: VEntry)

/** Copies of one file across places. [checked] means every copy's checksum matched, not just its name and size. */
data class CrossGroup(val size: Long, val files: List<PlacedFile>, val keep: PlacedFile, val checked: Boolean) {
    val reclaimable get() = size * (files.size - 1)
}

/**
 * Finds the same file kept in more than one place (phone, clouds, servers, or twice in one cloud).
 * Files of the same size are compared by MD5 where it's known or can be worked out, otherwise by
 * name, which is marked as unchecked.
 */
object CrossDuplicates {
    suspend fun find(
        places: List<Pair<String, List<VEntry>>>,
        minSize: Long = 100 * 1024,
        md5Of: suspend (PlacedFile) -> String? = { it.entry.md5 },
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<CrossGroup> {
        val rank = places.mapIndexed { i, p -> p.first to i }.toMap()
        val all = places.flatMap { (id, list) -> list.filter { !it.isDir && it.size >= minSize }.map { PlacedFile(id, it) } }
        val bySize = all.groupBy { it.entry.size }.filterValues { it.size > 1 }
        val total = bySize.values.sumOf { it.size }
        var done = 0
        val out = mutableListOf<CrossGroup>()
        for ((size, same) in bySize) {
            val hashes = HashMap<PlacedFile, String?>()
            for (f in same) { currentCoroutineContext().ensureActive(); hashes[f] = runCatching { md5Of(f) }.getOrNull()?.lowercase(); onProgress(++done, total) }
            val byHash = same.filter { hashes[it] != null }.groupBy { hashes[it]!! }
            val loose = same.filter { hashes[it] == null }.toMutableList()
            for ((_, list) in byHash) {
                val names = list.map { it.entry.name.lowercase() }.toSet()
                val joiners = loose.filter { it.entry.name.lowercase() in names }
                loose.removeAll(joiners.toSet())
                val members = list + joiners
                if (members.size > 1) out += CrossGroup(size, members, keepOf(members, rank), joiners.isEmpty())
            }
            loose.groupBy { it.entry.name.lowercase() }.values.filter { it.size > 1 }.forEach { out += CrossGroup(size, it, keepOf(it, rank), false) }
        }
        return out.sortedByDescending { it.reclaimable }
    }

    private fun keepOf(list: List<PlacedFile>, rank: Map<String, Int>) =
        list.minWith(compareBy<PlacedFile>({ rank[it.place] ?: Int.MAX_VALUE }, { it.entry.modified.takeIf { m -> m > 0 } ?: Long.MAX_VALUE }))
}
