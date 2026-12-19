package com.gydlab.gydfile.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Starts shell commands: with su for root, or plain sh in tests. */
fun interface Shell { fun start(command: String): Process }

object Shells {
    val root = Shell { cmd -> ProcessBuilder("su", "-c", cmd).redirectErrorStream(false).start() }
    val plain = Shell { cmd -> ProcessBuilder("sh", "-c", cmd).redirectErrorStream(false).start() }

    /** True when su exists and grants root. */
    fun rootWorks(): Boolean = runCatching {
        val p = root.start("id -u"); val out = p.inputStream.bufferedReader().readText().trim(); p.waitFor() == 0 && out == "0"
    }.getOrDefault(false)
}

/**
 * Files through shell commands, for folders Android keeps from apps (Android/data, Android/obb,
 * /data) when the phone is rooted. Every name is quoted, so odd names stay safe.
 */
class ShellFs(override val id: String, override val title: String, override val root: String, private val shell: Shell) : Vfs {
    override val kind = FsKind.ROOT

    private fun q(s: String) = "'" + s.replace("'", "'\"'\"'") + "'"

    private fun run(cmd: String): String {
        val p = shell.start(cmd)
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText()
        if (p.waitFor() != 0) throw IOException(err.lines().firstOrNull { it.isNotBlank() } ?: "The command failed")
        return out
    }

    private fun parse(line: String, dir: String): VEntry? {
        val parts = line.split('|', limit = 4)
        if (parts.size < 4) return null
        val name = parts[3].substringAfterLast('/')
        if (name == "." || name == "..") return null
        val isDir = parts[0].contains("directory")
        return VEntry(name, VPaths.join(dir, name), isDir, if (isDir) 0 else parts[1].toLongOrNull() ?: 0, (parts[2].toLongOrNull() ?: 0) * 1000)
    }

    override suspend fun list(dir: String): List<VEntry> = withContext(Dispatchers.IO) {
        val out = run("cd ${q(dir)} && for f in * .[!.]* ..?*; do [ -e \"\$f\" ] || [ -L \"\$f\" ] || continue; stat -c '%F|%s|%Y|%n' -- \"\$f\"; done")
        out.lines().mapNotNull { parse(it, dir) }
    }

    override suspend fun stat(path: String): VEntry? = withContext(Dispatchers.IO) {
        runCatching { run("stat -c '%F|%s|%Y|%n' -- ${q(path)}") }.getOrNull()?.lines()?.firstOrNull()?.let { l ->
            parse(l, VPaths.parent(path) ?: "/")?.copy(path = path, name = VPaths.name(path))
        }
    }

    override suspend fun openRead(path: String): InputStream = withContext(Dispatchers.IO) {
        val p = shell.start("cat -- ${q(path)}")
        p.outputStream.close()
        p.inputStream
    }

    override suspend fun create(dir: String, name: String): OutputStream = withContext(Dispatchers.IO) {
        val p = shell.start("cat > ${q(VPaths.join(dir, name))}")
        object : FilterOutputStream(p.outputStream) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                super.close()
                val err = p.errorStream.bufferedReader().readText()
                if (p.waitFor() != 0) throw IOException(err.ifBlank { "Couldn't write $name" })
            }
        }
    }

    override suspend fun mkdir(dir: String, name: String): VEntry = withContext(Dispatchers.IO) {
        val path = VPaths.join(dir, name); run("mkdir -p -- ${q(path)}"); VEntry(name, path, true, 0, System.currentTimeMillis())
    }

    override suspend fun delete(path: String) { withContext(Dispatchers.IO) { run("rm -rf -- ${q(path)}") } }

    override suspend fun rename(path: String, newName: String): VEntry = withContext(Dispatchers.IO) {
        val to = VPaths.join(VPaths.parent(path) ?: "/", newName); run("mv -n -- ${q(path)} ${q(to)}"); stat(to) ?: throw IOException("Rename failed")
    }

    override suspend fun move(path: String, newParent: String): VEntry = withContext(Dispatchers.IO) {
        val to = VPaths.join(newParent, VPaths.name(path)); run("mv -n -- ${q(path)} ${q(to)}"); stat(to) ?: throw IOException("Move failed")
    }

    override suspend fun parentOf(path: String): String? = VPaths.parent(path)
}
