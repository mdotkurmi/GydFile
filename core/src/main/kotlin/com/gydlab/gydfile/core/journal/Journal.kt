package com.gydlab.gydfile.core.journal

import com.gydlab.gydfile.core.transfer.Conflict
import com.gydlab.gydfile.core.transfer.Placed
import com.gydlab.gydfile.core.transfer.TransferEngine
import com.gydlab.gydfile.core.transfer.TransferRequest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

/** One thing GydFile did, with what is needed to undo it. */
@Serializable
sealed class Op {
    @Serializable @SerialName("transfer")
    data class Transfer(val sourceFs: String, val sourceDir: String, val targetFs: String, val move: Boolean, val placed: List<Placed>) : Op()

    @Serializable @SerialName("rename")
    data class Rename(val fs: String, val path: String, val oldName: String, val newName: String) : Op()

    @Serializable @SerialName("trash")
    data class Trash(val items: List<TrashItem>) : Op()

    @Serializable @SerialName("mkdir")
    data class Mkdir(val fs: String, val path: String) : Op()

    /** Files made by extracting an archive or making one. */
    @Serializable @SerialName("created")
    data class Created(val fs: String, val paths: List<String>) : Op()

    /** Moves inside one location, such as the Download sorter: each pair is where it is now and the folder it came from. */
    @Serializable @SerialName("moves")
    data class Moves(val fs: String, val moves: List<Pair<String, String>>) : Op()

    /** A record only, for work GydFile can't take back (photos added to Google Photos, a flow's run). */
    @Serializable @SerialName("note")
    data class Note(val what: String = "") : Op()
}

@Serializable
data class JournalEntry(
    val id: String,
    val time: Long,
    val title: String,
    val detail: String,
    val op: Op,
    val undone: Boolean = false,
    /** Steps that can't be fully undone say why here (for example, a copy that replaced a file). */
    val note: String? = null,
)

/** The undo timeline: every step is kept for [keepDays] and most can be undone. */
class Journal(private val file: File, val keepDays: Int = 30) {
    private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "type" }

    @Synchronized fun entries(now: Long = System.currentTimeMillis()): List<JournalEntry> {
        if (!file.exists()) return emptyList()
        val cutoff = now - keepDays * 86_400_000L
        return file.readLines().mapNotNull { line -> runCatching { json.decodeFromString(JournalEntry.serializer(), line) }.getOrNull() }
            .filter { it.time >= cutoff }
            .sortedByDescending { it.time }
    }

    @Synchronized fun add(title: String, detail: String, op: Op, note: String? = null): JournalEntry {
        val e = JournalEntry(UUID.randomUUID().toString(), System.currentTimeMillis(), title, detail, op, note = note)
        file.parentFile?.mkdirs()
        file.appendText(json.encodeToString(JournalEntry.serializer(), e) + "\n")
        return e
    }

    @Synchronized fun markUndone(id: String) {
        val all = entries(0).map { if (it.id == id) it.copy(undone = true) else it }
        rewrite(all)
    }

    /** Drops entries older than [keepDays] from the file. */
    @Synchronized fun prune() = rewrite(entries())

    private fun rewrite(list: List<JournalEntry>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(list.sortedBy { it.time }.joinToString("") { json.encodeToString(JournalEntry.serializer(), it) + "\n" })
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }
}

/** Undoes journal entries. */
class Undoer(private val resolver: FsResolver, private val bin: RecycleBin, private val engine: TransferEngine = TransferEngine()) {

    private suspend fun fs(id: String) = resolver.get(id) ?: throw IOException("That location isn't connected right now")

    suspend fun undo(journal: Journal, entry: JournalEntry) {
        if (entry.undone) return
        when (val op = entry.op) {
            is Op.Transfer -> undoTransfer(op)
            is Op.Rename -> fs(op.fs).rename(op.path, op.oldName)
            is Op.Trash -> op.items.forEach { item -> if (bin.items().any { it.id == item.id }) bin.restore(item) }
            is Op.Mkdir -> fs(op.fs).let { f -> if (f.list(op.path).isEmpty()) f.delete(op.path) else throw IOException("The folder isn't empty any more") }
            is Op.Created -> fs(op.fs).let { f -> bin.trash(f, op.paths.mapNotNull { f.stat(it) }) }
            is Op.Moves -> fs(op.fs).let { f -> op.moves.forEach { (now, from) -> f.move(now, from) } }
            is Op.Note -> throw IOException("This can't be undone from GydFile")
        }
        journal.markUndone(entry.id)
    }

    private suspend fun undoTransfer(op: Op.Transfer) {
        val target = fs(op.targetFs)
        if (!op.move) {
            // A copy: put the copies in the bin (a replaced file can't come back).
            bin.trash(target, op.placed.filter { !it.replacedSomething }.mapNotNull { target.stat(it.targetPath) })
            return
        }
        val source = fs(op.sourceFs)
        if (op.sourceFs == op.targetFs) {
            op.placed.forEach { target.move(it.targetPath, op.sourceDir) }
        } else {
            val items = op.placed.mapNotNull { target.stat(it.targetPath) }
            val r = engine.run(TransferRequest(target, items, source, op.sourceDir, move = true, verify = true, conflict = Conflict.KEEP_BOTH))
            if (r.failed.isNotEmpty()) throw IOException("Couldn't move back: ${r.failed.joinToString { it.first }}")
        }
    }
}
