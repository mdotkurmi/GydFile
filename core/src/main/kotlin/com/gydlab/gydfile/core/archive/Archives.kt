package com.gydlab.gydfile.core.archive

import com.github.junrar.Archive
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

data class ArchiveEntry(val name: String, val size: Long, val packedSize: Long, val isDir: Boolean, val encrypted: Boolean = false)

enum class ArchiveKind { ZIP, SEVEN_Z, TAR, TAR_GZ, TAR_BZ2, TAR_XZ, GZ, RAR }

class WrongPassword : IOException("The password is wrong, or the archive needs one")

/** Opens, extracts and makes archives. Extraction never writes outside the chosen folder. */
object Archives {
    fun kindOf(name: String): ArchiveKind? {
        val n = name.lowercase()
        return when {
            n.endsWith(".zip") || n.endsWith(".apk") || n.endsWith(".apks") || n.endsWith(".xapk") || n.endsWith(".aab") || n.endsWith(".jar") -> ArchiveKind.ZIP
            n.endsWith(".7z") -> ArchiveKind.SEVEN_Z
            n.endsWith(".tar") -> ArchiveKind.TAR
            n.endsWith(".tar.gz") || n.endsWith(".tgz") -> ArchiveKind.TAR_GZ
            n.endsWith(".tar.bz2") || n.endsWith(".tbz2") -> ArchiveKind.TAR_BZ2
            n.endsWith(".tar.xz") || n.endsWith(".txz") -> ArchiveKind.TAR_XZ
            n.endsWith(".gz") -> ArchiveKind.GZ
            n.endsWith(".rar") -> ArchiveKind.RAR
            else -> null
        }
    }

    private fun tarStream(file: File, kind: ArchiveKind): TarArchiveInputStream {
        val raw: InputStream = BufferedInputStream(file.inputStream())
        val s = when (kind) {
            ArchiveKind.TAR_GZ -> GzipCompressorInputStream(raw)
            ArchiveKind.TAR_BZ2 -> BZip2CompressorInputStream(raw)
            ArchiveKind.TAR_XZ -> XZCompressorInputStream(raw)
            else -> raw
        }
        return TarArchiveInputStream(s)
    }

    fun list(file: File, password: String? = null): List<ArchiveEntry> = when (val k = kindOf(file.name) ?: throw IOException("Not an archive GydFile knows")) {
        ArchiveKind.ZIP -> ZipFile(file, password?.toCharArray()).use { z ->
            z.fileHeaders.map { ArchiveEntry(it.fileName, it.uncompressedSize, it.compressedSize, it.isDirectory, it.isEncrypted) }
        }
        ArchiveKind.SEVEN_Z -> SevenZFile.builder().setFile(file).apply { password?.let { setPassword(it.toCharArray()) } }.get().use { z ->
            z.entries.map { ArchiveEntry(it.name, it.size, 0, it.isDirectory) }
        }
        ArchiveKind.TAR, ArchiveKind.TAR_GZ, ArchiveKind.TAR_BZ2, ArchiveKind.TAR_XZ -> tarStream(file, k).use { t ->
            generateSequence { t.nextEntry }.map { ArchiveEntry(it.name, it.size, 0, it.isDirectory) }.toList()
        }
        ArchiveKind.GZ -> listOf(ArchiveEntry(file.name.removeSuffix(".gz").removeSuffix(".GZ"), -1, file.length(), false))
        ArchiveKind.RAR -> Archive(file, password).use { a ->
            a.fileHeaders.map { ArchiveEntry(it.fileName.replace('\\', '/'), it.fullUnpackSize, it.fullPackSize, it.isDirectory, it.isEncrypted) }
        }
    }

    /** A target inside [dest], or an error for names like "../../evil" (zip slip). */
    fun safeTarget(dest: File, name: String): File {
        val target = File(dest, name.replace('\\', '/'))
        val destPath = dest.canonicalPath + File.separator
        if (!(target.canonicalPath + if (name.endsWith("/")) File.separator else "").startsWith(destPath) && target.canonicalPath != dest.canonicalPath) {
            throw IOException("Unsafe name in archive: $name")
        }
        return target
    }

    /**
     * Extracts everything, or only [only] (entry names; a folder name takes what is in it).
     * Returns the files and folders made at the top of [dest].
     */
    fun extract(file: File, dest: File, only: Set<String>? = null, password: String? = null): List<File> {
        dest.mkdirs()
        val made = linkedSetOf<File>()
        fun wanted(name: String) = only == null || only.any { name == it || name.startsWith(it.trimEnd('/') + "/") }
        fun note(name: String) { made += File(dest, name.replace('\\', '/').trim('/').substringBefore('/')) }
        fun write(name: String, isDir: Boolean, input: () -> InputStream) {
            if (!wanted(name)) return
            val t = safeTarget(dest, name)
            note(name)
            if (isDir) { t.mkdirs(); return }
            t.parentFile.mkdirs()
            input().use { s -> t.outputStream().use { s.copyTo(it, 256 * 1024) } }
        }
        when (val k = kindOf(file.name) ?: throw IOException("Not an archive GydFile knows")) {
            ArchiveKind.ZIP -> ZipFile(file, password?.toCharArray()).use { z ->
                if (z.isEncrypted && password == null) throw WrongPassword()
                try {
                    z.fileHeaders.forEach { h -> write(h.fileName, h.isDirectory) { z.getInputStream(h) } }
                } catch (e: net.lingala.zip4j.exception.ZipException) {
                    if (e.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD) throw WrongPassword() else throw e
                }
            }
            ArchiveKind.SEVEN_Z -> SevenZFile.builder().setFile(file).apply { password?.let { setPassword(it.toCharArray()) } }.get().use { z ->
                for (e in z.entries) write(e.name, e.isDirectory) { z.getInputStream(e) }
            }
            ArchiveKind.TAR, ArchiveKind.TAR_GZ, ArchiveKind.TAR_BZ2, ArchiveKind.TAR_XZ -> tarStream(file, k).use { t ->
                readArchiveStream(t) { name, isDir, s -> write(name, isDir) { NonClosing(s) } }
            }
            ArchiveKind.GZ -> {
                val name = file.name.removeSuffix(".gz").removeSuffix(".GZ")
                write(name, false) { GzipCompressorInputStream(BufferedInputStream(file.inputStream())) }
            }
            ArchiveKind.RAR -> Archive(file, password).use { a ->
                for (h in a.fileHeaders) {
                    val name = h.fileName.replace('\\', '/')
                    if (!wanted(name)) continue
                    val t = safeTarget(dest, name)
                    note(name)
                    if (h.isDirectory) { t.mkdirs(); continue }
                    t.parentFile.mkdirs()
                    t.outputStream().use { a.extractFile(h, it) }
                }
            }
        }
        return made.toList()
    }

    private fun <E : org.apache.commons.compress.archivers.ArchiveEntry> readArchiveStream(s: ArchiveInputStream<E>, each: (String, Boolean, InputStream) -> Unit) {
        while (true) {
            val e = s.nextEntry ?: break
            each(e.name, e.isDirectory, s)
        }
    }

    private class NonClosing(s: InputStream) : java.io.FilterInputStream(s) { override fun close() {} }

    /** Makes a ZIP of [sources]. With a [password] it uses AES-256. */
    fun zip(sources: List<File>, target: File, password: String? = null, level: CompressionLevel = CompressionLevel.NORMAL, splitBytes: Long? = null): File {
        val params = ZipParameters().apply {
            compressionLevel = level
            if (password != null) { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 }
        }
        ZipFile(target, password?.toCharArray()).use { z ->
            if (splitBytes != null) {
                val tmpDir = sources.firstOrNull { it.isDirectory }
                if (sources.size == 1 && tmpDir != null) z.createSplitZipFileFromFolder(tmpDir, params, true, splitBytes)
                else z.createSplitZipFile(sources.filter { it.isFile }, params, true, splitBytes)
            } else {
                sources.forEach { if (it.isDirectory) z.addFolder(it, params) else z.addFile(it, params) }
            }
        }
        return target
    }

    /** Makes a .tar.gz of [sources]. */
    fun tarGz(sources: List<File>, target: File): File {
        TarArchiveOutputStream(GzipCompressorOutputStream(target.outputStream().buffered())).use { out ->
            out.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            fun add(f: File, base: String) {
                val name = if (base.isEmpty()) f.name else "$base/${f.name}"
                val e = TarArchiveEntry(f, if (f.isDirectory) "$name/" else name)
                out.putArchiveEntry(e)
                if (f.isFile) f.inputStream().use { it.copyTo(out) }
                out.closeArchiveEntry()
                if (f.isDirectory) f.listFiles()?.forEach { add(it, name) }
            }
            sources.forEach { add(it, "") }
        }
        return target
    }
}
