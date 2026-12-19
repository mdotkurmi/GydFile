package com.gydlab.gydfile.data

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.gydlab.gydfile.core.journal.Journal
import com.gydlab.gydfile.core.journal.Op
import com.gydlab.gydfile.core.transfer.TransferEngine
import com.gydlab.gydfile.core.transfer.TransferProgress
import com.gydlab.gydfile.core.transfer.TransferRequest
import com.gydlab.gydfile.core.util.Sizes
import com.gydlab.gydfile.service.TransferService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class JobStatus { RUNNING, PAUSED, DONE, FAILED, CANCELLED }

data class JobState(
    val id: String,
    val title: String,
    val status: JobStatus,
    val progress: TransferProgress? = null,
    val message: String = "",
)

/** Runs copies and moves in the background, one engine per job, and records each in the undo timeline. */
class TransferManager(private val context: Context, private val scope: CoroutineScope, private val journal: Journal) {
    private val _jobs = MutableStateFlow<List<JobState>>(emptyList())
    val jobs: StateFlow<List<JobState>> = _jobs
    private val running = mutableMapOf<String, Pair<Job, TransferEngine>>()

    private fun set(id: String, f: (JobState) -> JobState) = _jobs.update { l -> l.map { if (it.id == id) f(it) else it } }

    fun start(req: TransferRequest, title: String, sourceDir: String, onDone: () -> Unit = {}): String {
        val id = UUID.randomUUID().toString()
        val engine = TransferEngine()
        _jobs.update { listOf(JobState(id, title, JobStatus.RUNNING)) + it.take(30) }
        ContextCompat.startForegroundService(context, Intent(context, TransferService::class.java))
        val job = scope.launch {
            try {
                var last = 0L
                val r = engine.run(req) { p ->
                    val now = System.currentTimeMillis()
                    if (now - last > 250 || p.bytesDone == p.bytesTotal) { last = now; set(id) { it.copy(progress = p) } }
                }
                if (r.placed.isNotEmpty()) {
                    journal.add(
                        title = (if (req.move) "Moved " else "Copied ") + count(r.placed.size) + " to " + req.target.title,
                        detail = Sizes.human(r.bytes) + (if (r.verified > 0) " · ${r.verified} checked" else "") +
                            (if (r.skipped.isNotEmpty()) " · ${r.skipped.size} skipped" else ""),
                        op = Op.Transfer(req.source.id, sourceDir, req.target.id, req.move, r.placed),
                        note = if (r.placed.any { it.replacedSomething }) "Files that were replaced can't come back" else null,
                    )
                }
                val msg = buildString {
                    append(Sizes.human(r.bytes))
                    if (r.verified > 0) append(" · checked")
                    if (r.skipped.isNotEmpty()) append(" · ${r.skipped.size} skipped")
                    if (r.failed.isNotEmpty()) append(" · ${r.failed.size} failed: ${r.failed.first().second}")
                }
                set(id) { it.copy(status = if (r.failed.isEmpty()) JobStatus.DONE else JobStatus.FAILED, message = msg) }
            } catch (e: CancellationException) {
                set(id) { it.copy(status = JobStatus.CANCELLED, message = "Stopped") }
            } catch (e: Exception) {
                set(id) { it.copy(status = JobStatus.FAILED, message = e.message ?: "Failed") }
            } finally {
                running.remove(id)
                onDone()
            }
        }
        running[id] = job to engine
        return id
    }

    fun pause(id: String) { running[id]?.second?.paused?.value = true; set(id) { it.copy(status = JobStatus.PAUSED) } }
    fun resume(id: String) { running[id]?.second?.paused?.value = false; set(id) { it.copy(status = JobStatus.RUNNING) } }
    fun cancel(id: String) { running[id]?.first?.cancel() }
    fun clearFinished() = _jobs.update { l -> l.filter { it.status == JobStatus.RUNNING || it.status == JobStatus.PAUSED } }
    val active: Boolean get() = running.isNotEmpty()

    private fun count(n: Int) = if (n == 1) "1 item" else "$n items"
}
