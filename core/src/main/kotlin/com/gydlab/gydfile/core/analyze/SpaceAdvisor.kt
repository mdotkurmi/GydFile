package com.gydlab.gydfile.core.analyze

import com.gydlab.gydfile.core.types.Family
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.vfs.FsKind

/** A place files could be moved to, with its free space. */
data class Destination(val fsId: String, val title: String, val kind: FsKind, val freeBytes: Long, val unmetered: Boolean = kind == FsKind.SMB || kind == FsKind.LOCAL)

sealed class Suggestion {
    abstract val title: String
    abstract val bytes: Long
    abstract val files: List<FileInfo>

    data class Move(override val title: String, override val files: List<FileInfo>, val to: Destination, val why: String) : Suggestion() {
        override val bytes = files.sumOf { it.bytes }
    }
    data class Delete(override val title: String, override val files: List<FileInfo>, val why: String) : Suggestion() {
        override val bytes = files.sumOf { it.bytes }
    }
}

data class Advice(val suggestions: List<Suggestion>, val usedNow: Long, val usedAfter: Long)

/**
 * Suggests what to move where, and what to delete, to make room on the phone.
 * Big videos go to a NAS or SD card first (no mobile data); chat media and photos to the cloud
 * with the most room; duplicates and junk get deleted. Each suggestion is only a proposal.
 */
object SpaceAdvisor {
    fun advise(
        scan: ScanResult,
        destinations: List<Destination>,
        duplicates: List<DuplicateGroup> = emptyList(),
        backedUp: List<FileInfo> = emptyList(),
        usedNow: Long = scan.totalBytes,
        now: Long = System.currentTimeMillis(),
        minBytes: Long = 50L * 1024 * 1024,
    ): Advice {
        val out = mutableListOf<Suggestion>()
        val free = destinations.associate { it.fsId to it.freeBytes }.toMutableMap()
        val taken = mutableSetOf<String>()

        fun pick(bytes: Long, preferUnmetered: Boolean): Destination? {
            val fits = destinations.filter { (free[it.fsId] ?: 0) > bytes * 1.1 }
            val pool = if (preferUnmetered) fits.filter { it.unmetered }.ifEmpty { fits } else fits
            return pool.maxByOrNull { free[it.fsId] ?: 0 }?.also { free[it.fsId] = (free[it.fsId] ?: 0) - bytes }
        }

        fun group(title: String, files: List<FileInfo>, preferUnmetered: Boolean, why: (Destination) -> String) {
            val list = files.filter { it.path !in taken }
            val bytes = list.sumOf { it.bytes }
            if (bytes < minBytes) return
            val d = pick(bytes, preferUnmetered) ?: return
            taken += list.map { it.path }
            out += Suggestion.Move(title, list, d, why(d))
        }

        val day = 86_400_000L
        val p = scan.files.map { it to it.path.lowercase() }
        group("Videos older than 6 months", p.filter { (f, _) -> FileTypes.of(f.name).family == Family.VIDEO && f.modified < now - 182 * day }.map { it.first }, true) {
            "${it.title} has room and copying there uses no mobile data"
        }
        group("WhatsApp and Telegram media over 3 months old", p.filter { (f, l) -> (l.contains("/whatsapp/") || l.contains("/telegram/")) && f.modified < now - 90 * day }.map { it.first }, false) {
            "${it.title} has the most room"
        }
        group("Music and podcasts", p.filter { (f, _) -> FileTypes.of(f.name).family == Family.AUDIO && f.bytes > 1024 * 1024 }.map { it.first }, true) {
            "it plays the same from ${it.title}"
        }
        group("Photos older than a year", p.filter { (f, _) -> FileTypes.of(f.name).family == Family.IMAGE && f.modified < now - 365 * day }.map { it.first }, false) {
            "${it.title} has room for them"
        }

        val dupFiles = duplicates.flatMap { g -> g.files.filter { it.path != g.keep.path } }.filter { it.path !in taken }
        if (dupFiles.sumOf { it.bytes } > 0) { out += Suggestion.Delete("Duplicates", dupFiles, "one copy of each stays"); taken += dupFiles.map { it.path } }
        val safe = backedUp.filter { it.path !in taken }
        if (safe.isNotEmpty()) { out += Suggestion.Delete("Already backed up", safe, "a checked copy is in the cloud"); taken += safe.map { it.path } }
        val junk = (scan.junk + scan.apks).filter { it.path !in taken }
        if (junk.isNotEmpty()) out += Suggestion.Delete("Junk and old APKs", junk, "temporary files, logs and app installers")

        val sorted = out.sortedByDescending { it.bytes }
        return Advice(sorted, usedNow, usedNow - sorted.sumOf { it.bytes })
    }
}
