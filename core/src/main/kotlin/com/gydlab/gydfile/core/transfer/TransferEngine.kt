package com.gydlab.gydfile.core.transfer

import com.gydlab.gydfile.core.util.Hash
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.VPaths
import com.gydlab.gydfile.core.vfs.Vfs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest

/** What to do when a file with the same name is already at the destination. */
enum class Conflict { SKIP, REPLACE, KEEP_BOTH, NEWER_WINS }

data class TransferRequest(
    val source: Vfs,
    val items: List<VEntry>,
    val target: Vfs,
    val targetDir: String,
    val move: Boolean = false,
    /** Read the copy back and compare checksums before calling it done (and before removing a moved original). */
    val verify: Boolean = true,
    val conflict: Conflict = Conflict.KEEP_BOTH,
)

data class TransferProgress(
    val bytesDone: Long,
    val bytesTotal: Long,
    val filesDone: Int,
    val filesTotal: Int,
    val current: String,
    val bytesPerSecond: Long,
)

/** Where one item ended up, so the step can be undone. */
@Serializable
data class Placed(val sourcePath: String, val targetPath: String, val targetName: String, val isDir: Boolean, val replacedSomething: Boolean)

data class TransferResult(
    val placed: List<Placed>,
    val skipped: List<String>,
    val failed: List<Pair<String, String>>,
    val bytes: Long,
    val verified: Int,
)

class VerifyFailed(name: String) : IOException("The copy of $name doesn't match the original, so it was removed. Try again.")

/**
 * Copies or moves files between any two locations, cloud to cloud included.
 * Checksums are worked out while reading, so a verified copy costs one extra read of the copy.
 */
class TransferEngine(private val bufferSize: Int = 256 * 1024) {
    /** Set to true to pause between buffers; set back to false to go on. */
    val paused = MutableStateFlow(false)

    suspend fun run(req: TransferRequest, onProgress: (TransferProgress) -> Unit = {}): TransferResult {
        val plan = mutableListOf<VEntry>()
        var total = 0L
        var fileCount = 0
        suspend fun measure(e: VEntry) {
            if (e.isDir) req.source.list(e.path).forEach { measure(it) } else { total += e.size; fileCount++ }
        }
        req.items.forEach { measure(it); plan += it }

        val placed = mutableListOf<Placed>()
        val skipped = mutableListOf<String>()
        val failed = mutableListOf<Pair<String, String>>()
        var done = 0L
        var files = 0
        var verified = 0
        val started = System.nanoTime()

        fun report(name: String) {
            val secs = (System.nanoTime() - started) / 1e9
            onProgress(TransferProgress(done, total, files, fileCount, name, if (secs > 0) (done / secs).toLong() else 0))
        }

        val sameLocation = req.source.id == req.target.id

        suspend fun copyFile(e: VEntry, dir: String): Placed? {
            currentCoroutineContext().ensureActive()
            val existing = req.target.find(dir, e.name)
            var name = e.name
            var replaced = false
            if (existing != null) {
                when (req.conflict) {
                    Conflict.SKIP -> { skipped += e.name; done += e.size; files++; return null }
                    Conflict.NEWER_WINS -> if (existing.modified >= e.modified) { skipped += e.name; done += e.size; files++; return null } else replaced = true
                    Conflict.REPLACE -> replaced = true
                    Conflict.KEEP_BOTH -> {
                        var n = 2
                        while (req.target.find(dir, VPaths.numbered(e.name, n)) != null) n++
                        name = VPaths.numbered(e.name, n)
                    }
                }
            }
            if (req.move && sameLocation && !replaced && name == e.name) {
                val moved = req.target.move(e.path, dir)
                done += e.size; files++; report(e.name)
                return Placed(e.path, moved.path, moved.name, false, false)
            }
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(bufferSize)
            DigestInputStream(req.source.openRead(e.path), md).use { input ->
                req.target.create(dir, name).use { out ->
                    while (true) {
                        if (paused.value) paused.first { !it }
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        report(e.name)
                    }
                }
            }
            val written = req.target.find(dir, name) ?: throw IOException("$name didn't arrive at the destination")
            if (req.verify) {
                val copyHash = Hash.sha256(req.target.openRead(written.path))
                if (copyHash != Hash.hex(md.digest())) {
                    runCatching { req.target.delete(written.path) }
                    throw VerifyFailed(e.name)
                }
                verified++
            }
            if (req.move) req.source.delete(e.path)
            files++
            report(e.name)
            return Placed(e.path, written.path, written.name, false, replaced)
        }

        suspend fun copyDir(e: VEntry, dir: String): Placed {
            val existing = req.target.find(dir, e.name)?.takeIf { it.isDir }
            if (req.move && sameLocation && existing == null) {
                val moved = req.target.move(e.path, dir)
                suspend fun count(x: VEntry) { if (x.isDir) req.target.list(x.path).forEach { count(it) } else { done += x.size; files++ } }
                count(moved); report(e.name)
                return Placed(e.path, moved.path, moved.name, true, false)
            }
            val made = existing ?: req.target.mkdir(dir, e.name)
            for (child in req.source.list(e.path)) {
                try {
                    if (child.isDir) copyDir(child, made.path) else copyFile(child, made.path)
                } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) {
                    failed += child.name to (x.message ?: x.javaClass.simpleName)
                }
            }
            if (req.move && failed.isEmpty()) runCatching { req.source.delete(e.path) }
            return Placed(e.path, made.path, made.name, true, existing != null)
        }

        for (item in plan) {
            try {
                val p = if (item.isDir) copyDir(item, req.targetDir) else copyFile(item, req.targetDir)
                if (p != null) placed += p
            } catch (x: kotlinx.coroutines.CancellationException) {
                throw x
            } catch (x: Exception) {
                failed += item.name to (x.message ?: x.javaClass.simpleName)
            }
        }
        return TransferResult(placed, skipped, failed, done, verified)
    }
}
