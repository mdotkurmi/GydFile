package com.gydlab.gydfile.core.util

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

object Hash {
    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    fun sha256(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(256 * 1024)
        input.use { while (true) { val n = it.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return hex(md.digest())
    }

    fun sha256(file: File) = sha256(file.inputStream())

    fun md5(file: File): String {
        val md = MessageDigest.getInstance("MD5")
        val buf = ByteArray(256 * 1024)
        file.inputStream().use { while (true) { val n = it.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return hex(md.digest())
    }

    /** SHA-256 of the first [bytes] of a file: a quick first check when hunting duplicates. */
    fun head(file: File, bytes: Int = 64 * 1024): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(bytes)
        file.inputStream().use { s ->
            var total = 0
            while (total < bytes) { val n = s.read(buf, total, bytes - total); if (n < 0) break; total += n }
            md.update(buf, 0, total)
        }
        return hex(md.digest())
    }
}

object Sizes {
    fun human(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var v = bytes / 1024.0
        var i = 0
        while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
        return if (v >= 100 || i == 0) "%.0f %s".format(v, units[i]) else "%.1f %s".format(v, units[i])
    }
}
