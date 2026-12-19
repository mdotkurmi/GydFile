package com.gydlab.gydfile.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.MainActivity
import com.gydlab.gydfile.R
import com.gydlab.gydfile.data.JobStatus
import com.gydlab.gydfile.core.util.Sizes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps copies running while GydFile is in the background, with a progress notification. */
class TransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun note(text: String, percent: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra("open", "activity"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, GydFileApp.CH_TRANSFERS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("GydFile is copying")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .setProgress(100, percent, percent < 0)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = note("Starting", -1)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        if (watcher == null) watcher = scope.launch {
            val tm = GydFileApp.app.transfers
            delay(500)
            while (true) {
                val active = tm.jobs.value.filter { it.status == JobStatus.RUNNING || it.status == JobStatus.PAUSED }
                if (active.isEmpty() && !tm.active) break
                val p = active.firstOrNull()?.progress
                val pct = if (p != null && p.bytesTotal > 0) (p.bytesDone * 100 / p.bytesTotal).toInt() else -1
                val text = p?.let { "${it.current} · ${Sizes.human(it.bytesDone)} of ${Sizes.human(it.bytesTotal)}" } ?: active.firstOrNull()?.title ?: "Working"
                runCatching { NotificationManagerCompat.from(this@TransferService).notify(ID, note(text, pct)) }
                delay(1000)
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object { const val ID = 41 }
}
