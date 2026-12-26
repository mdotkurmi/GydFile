package com.gydlab.gydfile.core.text

/** Finding words in a document's text, the same way in every viewer. */
object TextFind {
    /** Enough to step through; more would only slow the page down. */
    const val MAX = 5000

    /**
     * Where [query] is in [text], ignoring capitals. A space in the query matches any run of
     * spaces and line ends, so words split over two lines are found. Matches don't overlap.
     */
    fun matches(text: String, query: String, max: Int = MAX): List<IntRange> {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || max <= 0) return emptyList()
        val re = Regex(words.joinToString("\\s+") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
        return re.findAll(text).take(max).map { it.range }.toList()
    }

    /** The match to show first: the one at or after [from], else the first. */
    fun firstFrom(matches: List<IntRange>, from: Int): Int =
        if (matches.isEmpty()) -1 else matches.indexOfFirst { it.first >= from }.coerceAtLeast(0)

    /** The next or previous match, going round at the ends. */
    fun step(index: Int, count: Int, forward: Boolean): Int = when {
        count <= 0 -> -1
        index < 0 -> if (forward) 0 else count - 1
        else -> Math.floorMod(index + if (forward) 1 else -1, count)
    }
}

/** Reads a text file for editing, only when saving it again can't lose anything. */
object PlainText {
    const val MAX_EDIT = 512 * 1024

    /** The file's text, or null when it isn't plain UTF-8 (saving would damage it). */
    fun decode(bytes: ByteArray): String? = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()?.takeIf { '\u0000' !in it }
}
