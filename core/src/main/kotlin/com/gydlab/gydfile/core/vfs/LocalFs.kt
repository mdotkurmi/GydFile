package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Phone storage, an SD card or a USB drive. Paths are ordinary absolute file paths. */
class LocalFs(
    override val root: String,
    override val id: String = "local",
    override val title: String = "Internal storage",
) : Vfs {
    override val kind = FsKind.LOCAL

    private fun f(path: String) = File(path)
    private fun File.entry() = VEntry(name, absolutePath, isDirectory, if (isDirectory) 0 else length(), lastModified())

    override suspend fun list(dir: String): List<VEntry> = withContext(Dispatchers.IO) {
        (f(dir).listFiles() ?: throw IOException("Can't open $dir")).map { it.entry() }
    }

    override suspend fun stat(path: String): VEntry? = withContext(Dispatchers.IO) {
        f(path).takeIf { it.exists() }?.entry()
    }

    override suspend fun find(dir: String, name: String): VEntry? = stat(VPaths.join(dir, name))

    override suspend fun openRead(path: String): InputStream = withContext(Dispatchers.IO) { FileInputStream(f(path)) }

    override suspend fun create(dir: String, name: String): OutputStream = withContext(Dispatchers.IO) {
        File(dir).mkdirs()
        FileOutputStream(File(dir, name))
    }

    override suspend fun mkdir(dir: String, name: String): VEntry = withContext(Dispatchers.IO) {
        val d = File(dir, name)
        if (!d.isDirectory && !d.mkdirs()) throw IOException("Can't make folder ${d.path}")
        d.entry()
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val file = f(path)
        if (file.exists() && !file.deleteRecursively()) throw IOException("Can't delete $path")
    }

    override suspend fun rename(path: String, newName: String): VEntry = withContext(Dispatchers.IO) {
        val from = f(path)
        val to = File(from.parentFile, newName)
        if (to.exists()) throw IOException("$newName is already there")
        if (!from.renameTo(to)) throw IOException("Can't rename ${from.name}")
        to.entry()
    }

    override suspend fun move(path: String, newParent: String): VEntry = withContext(Dispatchers.IO) {
        val from = f(path)
        val to = File(newParent, from.name)
        if (to.exists()) throw IOException("${from.name} is already in the folder")
        File(newParent).mkdirs()
        if (!from.renameTo(to)) {
            // Different storage (phone to SD card): copy, then delete.
            if (from.isDirectory) from.copyRecursively(to) else from.copyTo(to)
            if (!from.deleteRecursively()) throw IOException("Copied ${from.name} but couldn't remove the original")
        }
        to.entry()
    }

    override suspend fun space(): Space = withContext(Dispatchers.IO) {
        val r = File(root)
        Space(r.totalSpace, r.usableSpace)
    }

    override suspend fun parentOf(path: String): String? =
        if (File(path).absolutePath == File(root).absolutePath) null else File(path).parent
}
