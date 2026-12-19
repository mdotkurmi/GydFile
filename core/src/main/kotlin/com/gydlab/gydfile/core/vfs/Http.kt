package com.gydlab.gydfile.core.vfs

import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.MINUTES)
            .writeTimeout(5, TimeUnit.MINUTES)
            .build()
    }

    fun check(r: Response, what: String): Response {
        if (!r.isSuccessful) {
            val body = runCatching { r.body?.string()?.take(300) }.getOrNull()
            r.close()
            throw IOException("$what failed (${r.code}) ${body ?: ""}".trim())
        }
        return r
    }
}

/**
 * Collects what is written in a temporary file and uploads it when the stream is closed,
 * for locations whose upload needs the whole file (WebDAV, Google Drive).
 */
internal class UploadOnClose(private val upload: (File) -> Unit) :
    FilterOutputStream(null) {
    private val tmp: File = File.createTempFile("gydfile-up", ".part")
    private var closed = false

    init { out = FileOutputStream(tmp) }

    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

    override fun close() {
        if (closed) return
        closed = true
        try {
            super.close()
            upload(tmp)
        } finally {
            tmp.delete()
        }
    }
}
