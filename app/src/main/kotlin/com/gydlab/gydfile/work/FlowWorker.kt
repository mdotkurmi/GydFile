package com.gydlab.gydfile.work

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.core.flows.FlowRunner
import com.gydlab.gydfile.core.journal.Op
import java.util.concurrent.TimeUnit

/** Runs the person's flows about once an hour, when the phone allows it. */
class FlowWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = GydFileApp.app
        val only = inputData.getString("only")
        val forced = only != null
        val runner = FlowRunner(app.locations.resolver)
        for (flow in app.flows.all()) {
            if (only != null && flow.id != only) continue
            if (!forced && !flow.enabled) continue
            if (!forced && flow.wifiOnly && !unmetered()) continue
            if (!forced && flow.chargingOnly && !charging()) continue
            val after = try {
                val (f, report) = runner.run(flow)
                if (report.handled > 0 || report.deleted > 0 || report.failed.isNotEmpty())
                    app.journal.add("Flow \"${flow.name}\" ran", report.text(), Op.Note("flow"))
                f
            } catch (e: Exception) {
                flow.copy(lastRun = System.currentTimeMillis(), lastReport = "Didn't run: ${e.message}")
            }
            // Keep any edits made while it ran; take only what the run changed.
            app.flows.all().firstOrNull { it.id == flow.id }?.let {
                app.flows.upsert(it.copy(done = after.done, pendingDelete = after.pendingDelete, lastRun = after.lastRun, lastReport = after.lastReport))
            }
        }
        return Result.success()
    }

    private fun unmetered(): Boolean {
        val cm = applicationContext.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun charging(): Boolean = applicationContext.getSystemService(BatteryManager::class.java).isCharging

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<FlowWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("flows", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun runNow(context: Context, flowId: String) {
            val req = OneTimeWorkRequestBuilder<FlowWorker>().setInputData(workDataOf("only" to flowId)).build()
            WorkManager.getInstance(context).enqueueUniqueWork("flow-$flowId", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
