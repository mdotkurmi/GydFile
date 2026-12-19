package com.gydlab.gydfile.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.gydlab.gydfile.GydFileApp
import com.gydlab.gydfile.MainActivity
import com.gydlab.gydfile.R
import com.gydlab.gydfile.core.share.FtpShare
import com.gydlab.gydfile.core.share.HttpShare
import com.gydlab.gydfile.core.share.ShareLog
import com.gydlab.gydfile.core.vfs.Vfs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.NetworkInterface

/** What is being shared on the network right now, and the log of who took what. */
object ShareHub {
    data class State(val http: HttpShare? = null, val ftp: FtpShare? = null, val place: String = "", val ip: String? = null, val log: List<String> = emptyList())
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val log = ShareLog { line -> _state.update { it.copy(log = (listOf(line) + it.log).take(50)) } }

    /** The phone's address on Wi-Fi or its own hotspot. */
    fun localIp(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else if (it.name.startsWith("ap") || it.name.contains("swlan")) 1 else 2 }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().map { it.hostAddress!! }
            .firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(it) }
    }.getOrNull()

    fun start(context: Context, fs: Vfs, dir: String, web: Boolean, ftp: Boolean, allowWrite: Boolean) {
        stop(context)
        val h = if (web) HttpShare(fs, dir, allowWrite, log = log).also { it.start(8080.takeIf { p -> portFree(p) } ?: 0) } else null
        val f = if (ftp) FtpShare(fs, dir, allowWrite, log = log).also { it.start(2121.takeIf { p -> portFree(p) } ?: 0) } else null
        _state.value = State(h, f, fs.title + dir.removePrefix(fs.root).ifBlank { "" }, localIp())
        context.startForegroundService(Intent(context, ShareService::class.java))
    }

    fun stop(context: Context) {
        _state.value.http?.stop(); _state.value.ftp?.stop()
        _state.value = State()
        context.stopService(Intent(context, ShareService::class.java))
    }

    private fun portFree(p: Int) = runCatching { java.net.ServerSocket(p).close() }.isSuccess
}

/** Keeps the phone's share running while GydFile is in the background, with a Stop button. */
class ShareService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { ShareHub.stop(this); stopSelf(); return START_NOT_STICKY }
        val s = ShareHub.state.value
        if (s.http == null && s.ftp == null) { stopSelf(); return START_NOT_STICKY }
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java).putExtra("open", "share"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 4, Intent(this, ShareService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val text = listOfNotNull(s.http?.let { "web on port ${it.port}" }, s.ftp?.let { "FTP on port ${it.port}" }).joinToString(", ")
        val n: Notification = NotificationCompat.Builder(this, GydFileApp.CH_TRANSFERS)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("Sharing ${s.place}").setContentText(text)
            .setOngoing(true).setContentIntent(open).addAction(0, "Stop", stop).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(7, n)
        return START_NOT_STICKY
    }

    companion object { const val STOP = "stop" }
}
