package com.gydlab.gydfile.core.flows

import com.gydlab.gydfile.core.journal.FsResolver
import com.gydlab.gydfile.core.transfer.Conflict
import com.gydlab.gydfile.core.transfer.TransferEngine
import com.gydlab.gydfile.core.transfer.TransferRequest
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.core.vfs.Vfs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Serializable
data class Place(val fsId: String, val dir: String, val title: String = "")

@Serializable
data class Filter(
    /** Extensions without the dot; empty means any. */
    val extensions: List<String> = emptyList(),
    val nameContains: String = "",
    val olderThanDays: Int = 0,
    val minBytes: Long = 0,
) {
    fun matches(e: VEntry, now: Long): Boolean {
        if (e.isDir) return false
        if (extensions.isNotEmpty() && FileTypes.extensionOf(e.name) !in extensions.map { it.lowercase().trim('.') }) return false
        if (nameContains.isNotBlank() && !e.name.contains(nameContains, ignoreCase = true)) return false
        if (olderThanDays > 0 && e.modified > now - olderThanDays * 86_400_000L) return false
        if (e.size < minBytes) return false
        return true
    }
}

/** One step a flow takes on each matching file, in order. */
@Serializable
sealed class Step {
    /** Pattern words: {name} (without extension), {ext}, {date} (file date, yyyy-MM-dd), {today}. */
    @Serializable @SerialName("rename") data class Rename(val pattern: String) : Step()
    @Serializable @SerialName("copy") data class CopyTo(val to: Place) : Step()
    @Serializable @SerialName("move") data class MoveTo(val to: Place) : Step()
    /** Keeps [to] the same as the source folder, subfolders too, one way. Nothing is deleted. */
    @Serializable @SerialName("sync") data class SyncTo(val to: Place) : Step()
    /** Deletes the original some days after an earlier step copied it (and the copy was checked). */
    @Serializable @SerialName("cleanup") data class DeleteAfter(val days: Int) : Step()
}

@Serializable
data class Flow(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val source: Place,
    val filter: Filter = Filter(),
    val steps: List<Step>,
    val enabled: Boolean = true,
    val wifiOnly: Boolean = true,
    val chargingOnly: Boolean = false,
    /** Files already handled: "path|size|modified". */
    val done: List<String> = emptyList(),
    /** Originals waiting to be deleted: path to the time it is due. */
    val pendingDelete: Map<String, Long> = emptyMap(),
    val lastRun: Long = 0,
    val lastReport: String = "",
)

data class FlowReport(val handled: Int, val bytes: Long, val failed: List<Pair<String, String>>, val deleted: Int) {
    fun text(): String = buildString {
        append(if (handled == 1) "1 file" else "$handled files")
        if (deleted > 0) append(", $deleted cleaned up")
        if (failed.isNotEmpty()) append(", ${failed.size} failed (${failed.first().second})")
    }
}

/** Runs flows: finds new matching files in the source and takes each step for them. */
class FlowRunner(private val resolver: FsResolver, private val engine: TransferEngine = TransferEngine()) {
    private val dateFmt get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun rename(pattern: String, e: VEntry, now: Long = System.currentTimeMillis()): String {
        val base = e.name.substringBeforeLast('.', e.name)
        val ext = FileTypes.extensionOf(e.name)
        val out = pattern.replace("{name}", base).replace("{date}", dateFmt.format(Date(e.modified))).replace("{today}", dateFmt.format(Date(now)))
            .replace("{ext}", ext).trim()
        val withExt = if (ext.isNotEmpty() && !out.lowercase().endsWith(".$ext") && !pattern.contains("{ext}")) "$out.$ext" else out
        return withExt.replace(Regex("[/\\\\:*?\"<>|]"), "_").ifBlank { e.name }
    }

    private fun key(e: VEntry) = "${e.path}|${e.size}|${e.modified}"

    suspend fun run(flow: Flow, now: Long = System.currentTimeMillis()): Pair<Flow, FlowReport> {
        val src = resolver.get(flow.source.fsId) ?: throw java.io.IOException("The flow's source isn't connected")
        flow.steps.filterIsInstance<Step.SyncTo>().firstOrNull()?.let { sync ->
            val target = resolver.get(sync.to.fsId) ?: throw java.io.IOException("${sync.to.title.ifBlank { "The destination" }} isn't connected")
            val r = FolderSync(engine).run(src, flow.source.dir, target, sync.to.dir)
            return flow.copy(lastRun = now, lastReport = r.text()) to r
        }
        val done = flow.done.toMutableSet()
        val pending = flow.pendingDelete.toMutableMap()
        val failed = mutableListOf<Pair<String, String>>()
        var handled = 0
        var bytes = 0L
        var deleted = 0

        // Originals whose waiting time is over.
        for ((path, due) in pending.toMap()) if (due <= now) {
            runCatching { src.delete(path); deleted++ }.onFailure { failed += VPaths.name(path) to (it.message ?: "delete failed") }
            pending.remove(path)
        }

        val fresh = src.list(flow.source.dir).filter { flow.filter.matches(it, now) && key(it) !in done }
        for (original in fresh) {
            var e = original
            var copied = false
            try {
                for (step in flow.steps) when (step) {
                    is Step.Rename -> {
                        val n = rename(step.pattern, e, now)
                        if (n != e.name) e = src.rename(e.path, uniqueName(src, flow.source.dir, n))
                    }
                    is Step.CopyTo, is Step.MoveTo -> {
                        val to = if (step is Step.CopyTo) step.to else (step as Step.MoveTo).to
                        val target = resolver.get(to.fsId) ?: throw java.io.IOException("${to.title.ifBlank { "The destination" }} isn't connected")
                        val move = step is Step.MoveTo
                        val r = engine.run(TransferRequest(src, listOf(e), target, to.dir, move = move, verify = true, conflict = Conflict.KEEP_BOTH))
                        if (r.failed.isNotEmpty()) throw java.io.IOException(r.failed.first().second)
                        bytes += r.bytes
                        copied = true
                    }
                    is Step.DeleteAfter -> if (copied) pending[e.path] = now + step.days * 86_400_000L
                    is Step.SyncTo -> Unit
                }
                handled++
                done += key(e)
                done += key(original)
            } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) {
                failed += original.name to (x.message ?: x.javaClass.simpleName)
            }
        }
        val report = FlowReport(handled, bytes, failed, deleted)
        return flow.copy(done = done.toList().takeLast(5000), pendingDelete = pending, lastRun = now, lastReport = report.text()) to report
    }

    private suspend fun uniqueName(fs: Vfs, dir: String, name: String): String {
        var n = name; var i = 2
        while (fs.find(dir, n) != null) n = VPaths.numbered(name, i++)
        return n
    }
}

/** One-way folder sync: files that are new or changed in [from] are copied to [to]. Nothing is deleted on either side. */
class FolderSync(private val engine: TransferEngine = TransferEngine()) {
    suspend fun run(from: Vfs, fromDir: String, to: Vfs, toDir: String, onProgress: (String) -> Unit = {}): FlowReport {
        var handled = 0; var bytes = 0L
        val failed = mutableListOf<Pair<String, String>>()
        suspend fun walk(a: String, b: String) {
            val there = to.list(b).associateBy { it.name }
            for (e in from.list(a)) {
                if (e.name.startsWith(".")) continue
                val t = there[e.name]
                if (e.isDir) { val d = t?.takeIf { it.isDir } ?: to.mkdir(b, e.name); walk(e.path, d.path); continue }
                if (t != null && t.size == e.size && t.modified >= e.modified - 2000) continue
                onProgress(e.name)
                val r = engine.run(TransferRequest(from, listOf(e), to, b, verify = true, conflict = Conflict.REPLACE))
                if (r.failed.isEmpty()) { handled++; bytes += r.bytes } else failed += r.failed
            }
        }
        walk(fromDir, toDir)
        return FlowReport(handled, bytes, failed, 0)
    }
}

class FlowStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "type"; encodeDefaults = true }
    private val ser = ListSerializer(Flow.serializer())
    @Synchronized fun all(): List<Flow> = if (file.exists()) runCatching { json.decodeFromString(ser, file.readText()) }.getOrDefault(emptyList()) else emptyList()
    @Synchronized fun save(list: List<Flow>) { file.parentFile?.mkdirs(); file.writeText(json.encodeToString(ser, list)) }
    fun upsert(f: Flow) = save(all().filterNot { it.id == f.id } + f)
    fun remove(id: String) = save(all().filterNot { it.id == id })
}
