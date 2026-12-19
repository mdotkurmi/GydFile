package com.gydlab.gydfile.core.journal

import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.core.vfs.Vfs
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

/** Finds an open location by its id, for undoing steps later. */
fun interface FsResolver { suspend fun get(id: String): Vfs? }

@Serializable
data class TrashItem(
    val id: String,
    val fsId: String,
    val originalDir: String,
    val originalName: String,
    val trashPath: String,
    val isDir: Boolean,
    val size: Long,
    val deletedAt: Long,
)

/**
 * Deleting moves things into a hidden ".GydFileTrash" folder in the same location, so nothing is
 * copied and space is given back only when the bin is emptied (by hand or after [keepDays]).
 */
class RecycleBin(private val indexFile: File, private val resolver: FsResolver, val keepDays: Int = 30) {
    private val json = Json { ignoreUnknownKeys = true }
    private val ser = ListSerializer(TrashItem.serializer())

    @Synchronized fun items(): List<TrashItem> =
        if (indexFile.exists()) runCatching { json.decodeFromString(ser, indexFile.readText()) }.getOrDefault(emptyList()) else emptyList()

    @Synchronized private fun save(list: List<TrashItem>) {
        indexFile.parentFile?.mkdirs()
        val tmp = File(indexFile.path + ".tmp")
        tmp.writeText(json.encodeToString(ser, list))
        if (!tmp.renameTo(indexFile)) { indexFile.writeText(tmp.readText()); tmp.delete() }
    }

    private suspend fun trashDir(fs: Vfs): VEntry {
        val dir = fs.mkdir(fs.root, TRASH)
        if (fs.kind == FsKind.LOCAL) runCatching { File(dir.path, ".nomedia").createNewFile() }
        return dir
    }

    suspend fun trash(fs: Vfs, entries: List<VEntry>): List<TrashItem> {
        val dir = trashDir(fs)
        val added = entries.map { e ->
            val id = UUID.randomUUID().toString().take(8)
            val parent = fs.parentOf(e.path) ?: throw IOException("Can't delete the top folder")
            val renamed = fs.rename(e.path, "${id}__${e.name}")
            val moved = fs.move(renamed.path, dir.path)
            TrashItem(id, fs.id, parent, e.name, moved.path, e.isDir, e.size, System.currentTimeMillis())
        }
        save(items() + added)
        return added
    }

    suspend fun restore(item: TrashItem): VEntry {
        val fs = resolver.get(item.fsId) ?: throw IOException("The location of ${item.originalName} isn't connected")
        var name = item.originalName
        var n = 2
        while (fs.find(item.originalDir, name) != null) name = VPaths.numbered(item.originalName, n++)
        val back = fs.move(item.trashPath, item.originalDir)
        val result = fs.rename(back.path, name)
        save(items().filterNot { it.id == item.id })
        return result
    }

    suspend fun purge(item: TrashItem) {
        resolver.get(item.fsId)?.delete(item.trashPath)
        save(items().filterNot { it.id == item.id })
    }

    /** Empties what has been in the bin longer than [keepDays]. Returns the bytes freed. */
    suspend fun purgeOld(now: Long = System.currentTimeMillis()): Long {
        val cutoff = now - keepDays * 86_400_000L
        val old = items().filter { it.deletedAt < cutoff }
        var freed = 0L
        for (it in old) runCatching { purge(it); freed += it.size }
        return freed
    }

    companion object { const val TRASH = ".GydFileTrash" }
}
