package com.gydlab.gydfile.data

import android.content.Context
import com.gydlab.gydfile.core.vfs.FsKind
import com.gydlab.gydfile.core.vfs.VEntry
import com.gydlab.gydfile.core.vfs.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Gives a phone file for any entry: phone files as they are, others downloaded to the cache first. */
class Materializer(private val context: Context) {
    suspend fun local(fs: Vfs, e: VEntry): File {
        if (fs.kind == FsKind.LOCAL) return File(e.path)
        val dir = File(context.cacheDir, "remote/${fs.id}/${e.path.hashCode().toUInt()}").apply { mkdirs() }
        val f = File(dir, e.name)
        if (f.exists() && f.length() == e.size && e.size > 0) return f
        withContext(Dispatchers.IO) { fs.openRead(e.path).use { i -> f.outputStream().use { o -> i.copyTo(o, 256 * 1024) } } }
        return f
    }

    fun clearCache() = File(context.cacheDir, "remote").deleteRecursively()
}
