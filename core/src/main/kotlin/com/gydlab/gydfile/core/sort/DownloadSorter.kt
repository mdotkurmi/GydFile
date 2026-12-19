package com.gydlab.gydfile.core.sort

import com.gydlab.gydfile.core.types.FileTypes
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** The three groups Download is split into, each with its own folder. */
enum class DownloadTag(val folder: String) { PRIVATE("Private"), WORK("Work"), PUBLIC("Public") }

/** What is known about a new download: its name and, when Android says, the app that saved it. */
data class DownloadInfo(val name: String, val sourceApp: String? = null)

@Serializable
data class SortRule(val key: String, val tag: DownloadTag)

@Serializable
data class SortMemory(
    /** Counts of past answers: feature key -> tag -> times. */
    val votes: MutableMap<String, MutableMap<DownloadTag, Int>> = mutableMapOf(),
    /** "Always" rules the person ticked. */
    val rules: MutableList<SortRule> = mutableListOf(),
)

data class SortSuggestion(val tag: DownloadTag, val confidence: Double, val reason: String, val automatic: Boolean)

/**
 * Learns where downloads go. Each answer adds votes for the app that saved the file, its type
 * and words in its name. A ticked "always" rule sorts without asking.
 */
class DownloadSorter(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private var memory: SortMemory = load()

    private fun load(): SortMemory = if (file.exists()) runCatching { json.decodeFromString(SortMemory.serializer(), file.readText()) }.getOrDefault(SortMemory()) else SortMemory()
    private fun save() { file.parentFile?.mkdirs(); file.writeText(json.encodeToString(SortMemory.serializer(), memory)) }

    private val stop = setOf("the", "and", "for", "img", "file", "copy", "new", "final", "doc", "download", "pdf")

    fun features(d: DownloadInfo): List<String> {
        val words = d.name.substringBeforeLast('.').lowercase().split(Regex("[^a-z]+"))
            .filter { it.length >= 3 && it !in stop }.distinct().take(6)
        return listOfNotNull(d.sourceApp?.let { "app:$it" }, "ext:${FileTypes.extensionOf(d.name)}") + words.map { "word:$it" }
    }

    fun suggest(d: DownloadInfo): SortSuggestion? {
        val feats = features(d)
        memory.rules.firstOrNull { it.key in feats }?.let { r ->
            return SortSuggestion(r.tag, 1.0, "you chose to always sort ${describe(r.key)} into ${r.tag.folder}", true)
        }
        val score = DownloadTag.entries.associateWith { 0.0 }.toMutableMap()
        var best: Pair<String, Int>? = null
        for (f in feats) {
            val v = memory.votes[f] ?: continue
            val sum = v.values.sum().toDouble()
            val weight = when { f.startsWith("app:") -> 3.0; f.startsWith("word:") -> 2.0; else -> 1.0 }
            v.forEach { (t, n) -> score[t] = score.getValue(t) + weight * n / sum }
            val top = v.maxBy { it.value }
            if (best == null || top.value > best.second) best = f to top.value
        }
        val total = score.values.sum()
        if (total == 0.0) return null
        val (tag, s) = score.maxBy { it.value }
        val conf = s / total
        val reason = best?.let { (f, n) -> "the last $n ${describe(f)} went to ${tag.folder}" } ?: "earlier answers"
        return SortSuggestion(tag, conf, reason, false)
    }

    fun learn(d: DownloadInfo, tag: DownloadTag, always: Boolean = false) {
        val feats = features(d)
        for (f in feats) memory.votes.getOrPut(f) { mutableMapOf() }.merge(tag, 1, Int::plus)
        if (always) {
            val key = feats.firstOrNull { it.startsWith("app:") } ?: feats.first { it.startsWith("ext:") }
            memory.rules.removeAll { it.key == key }
            memory.rules += SortRule(key, tag)
        }
        save()
    }

    fun rules(): List<SortRule> = memory.rules.toList()
    fun removeRule(key: String) { memory.rules.removeAll { it.key == key }; save() }

    fun describe(key: String): String = when {
        key.startsWith("app:") -> "files from ${key.removePrefix("app:")}"
        key.startsWith("ext:") -> "${key.removePrefix("ext:").uppercase()} files"
        key.startsWith("word:") -> "files named \"${key.removePrefix("word:")}\""
        else -> key
    }

    companion object {
        /** True for files sitting straight in Download, not yet in one of the three folders. */
        fun isUnsorted(downloadDir: File, f: File): Boolean =
            f.isFile && f.parentFile?.absolutePath == downloadDir.absolutePath && !f.name.startsWith(".") &&
                FileTypes.extensionOf(f.name) !in setOf("crdownload", "part", "tmp")

        fun folderFor(downloadDir: File, tag: DownloadTag) = File(downloadDir, tag.folder)
    }
}
