package com.gydlab.gydfile.data

import android.content.pm.PackageManager
import com.gydlab.gydfile.core.vfs.Shell
import kotlinx.coroutines.suspendCancellableCoroutine
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume

/**
 * Shell commands through Shizuku, which runs them with Android's own shell access (the same as a
 * computer with USB debugging). That opens Android/data and Android/obb without root.
 */
object ShizukuShell {
    enum class Status { NOT_RUNNING, NEEDS_PERMISSION, READY, TOO_OLD }

    fun status(): Status = try {
        when {
            !Shizuku.pingBinder() -> Status.NOT_RUNNING
            Shizuku.isPreV11() -> Status.TOO_OLD
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> Status.READY
            else -> Status.NEEDS_PERMISSION
        }
    } catch (e: Throwable) { Status.NOT_RUNNING }

    /** Asks the person (in Shizuku's own dialog) to let GydFile use it. */
    suspend fun ask(): Boolean = suspendCancellableCoroutine { cont ->
        val code = 4711
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != code) return
                Shizuku.removeRequestPermissionResultListener(this)
                if (cont.isActive) cont.resume(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        cont.invokeOnCancellation { Shizuku.removeRequestPermissionResultListener(listener) }
        Shizuku.requestPermission(code)
    }

    // Shizuku 13 keeps newProcess out of its public API; it's still there and is what file managers use.
    private val newProcess by lazy {
        Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java).apply { isAccessible = true }
    }

    val shell = Shell { cmd -> newProcess.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process }
}
