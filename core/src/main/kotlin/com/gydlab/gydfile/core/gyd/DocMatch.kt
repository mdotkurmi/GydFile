package com.gydlab.gydfile.core.gyd

import java.util.Locale

/**
 * Phase 3, auto document filing: decides which GydCore item a new file belongs to (an invoice to
 * its purchase, an e-ticket to its booking) and where it is filed. Pure Kotlin, so it is tested
 * off the phone; the app side reads the file's text and asks GydCore for recent items.
 */
object DocMatch {

    /** A new file: its name, when it was saved, and the text read from it (PDF text or OCR). */
    data class Doc(val name: String, val modified: Long, val text: String)

    /** A GydCore item and the values that can tie a file to it (PNR, order no., UPI ref, amount). */
    data class Candidate(
        val itemId: String,
        val category: String,
        val title: String,
        val ts: Long,
        val refs: List<String>,
        val amounts: List<String>,
    )

    data class Match(val itemId: String, val score: Double, val reasons: List<String>, val folder: String)

    private const val HOUR = 3_600_000L
    const val ACCEPT = 0.6

    /** Kinds of document by the words in their name or text. */
    private val KIND_WORDS = listOf(
        Regex("(?i)\\b(tax )?invoice|\\breceipt|\\bbill\\b|order summary|payment (confirmation|successful|receipt)") to
            setOf("PURCHASE", "PAYMENT", "SUBSCRIPTION"),
        Regex("(?i)e-?ticket|boarding pass|\\bpnr\\b|itinerary|booking (confirmation|id)|\\bflight\\b|\\btrain\\b") to
            setOf("TRAVEL", "BOOKING"),
        Regex("(?i)acknowledg|application (no|number|id)|registration|\\barn\\b") to setOf("APPLICATION", "COMPLAINT"),
        Regex("(?i)\\bpolicy\\b|premium|insurance|\\bcover\\b") to setOf("POLICY"),
        Regex("(?i)refund|credit note") to setOf("REFUND"),
    )

    /** True when the file's name or text reads like a receipt, ticket, invoice or acknowledgement. */
    fun looksLikeDocument(doc: Doc): Boolean = KIND_WORDS.any { (rx, _) -> rx.containsMatchIn(doc.name) || rx.containsMatchIn(doc.text.take(4000)) }

    /** The best item for [doc], or null when nothing is sure enough. */
    fun best(doc: Doc, candidates: List<Candidate>): Match? =
        candidates.map { score(doc, it) }.filter { it.score >= ACCEPT }.maxByOrNull { it.score }

    fun score(doc: Doc, c: Candidate): Match {
        val hay = norm(doc.name + " " + doc.text)
        val reasons = mutableListOf<String>()
        var s = 0.0
        val refHits = c.refs.filter { norm(it).length >= 5 && hay.contains(norm(it)) }.distinct()
        if (refHits.isNotEmpty()) { s += 0.7; reasons += "same reference (${refHits.first().trim().uppercase(Locale.ROOT)})" }
        if (c.amounts.any { amountIn(it, doc.text) }) { s += 0.25; reasons += "same amount" }
        val kinds = KIND_WORDS.filter { (rx, _) -> rx.containsMatchIn(doc.name) || rx.containsMatchIn(doc.text.take(4000)) }.flatMap { it.second }
        if (c.category in kinds) { s += 0.15; reasons += "reads like a ${c.category.lowercase(Locale.ROOT)} document" }
        val gap = kotlin.math.abs(doc.modified - c.ts)
        when {
            gap <= 2 * HOUR -> { s += 0.2; reasons += "saved within 2 hours" }
            gap <= 24 * HOUR -> { s += 0.1; reasons += "saved the same day" }
        }
        val words = c.title.lowercase(Locale.ROOT).split(Regex("[^a-z]+")).filter { it.length >= 4 && it !in GENERIC }
        if (words.any { hay.contains(it) }) { s += 0.1; reasons += "names ${words.first { hay.contains(it) }}" }
        return Match(c.itemId, s, reasons, folderFor(c.category, c.ts))
    }

    /** Where a filed document goes, under the phone's Documents folder: Gyd/Travel/2026. */
    fun folderFor(category: String, ts: Long): String {
        val year = java.util.Calendar.getInstance().apply { timeInMillis = ts }.get(java.util.Calendar.YEAR)
        val label = when (category) {
            "PURCHASE", "SUBSCRIPTION" -> "Purchases"
            "PAYMENT", "REFUND" -> "Payments"
            "TRAVEL", "BOOKING" -> "Travel"
            "APPLICATION", "COMPLAINT" -> "Applications"
            "POLICY" -> "Policies"
            "WARRANTY" -> "Warranties"
            else -> "Other"
        }
        return "Gyd/$label/$year"
    }

    // ----- warranty tracker -----

    private val WARRANTY = listOf(
        Regex("(?i)(\\d{1,2})\\s*(years?|yrs?|months?|mths?)\\s+(?:of\\s+)?(?:manufacturer'?s?\\s+|brand\\s+|standard\\s+|limited\\s+|extended\\s+)?warranty"),
        Regex("(?i)warranty\\s*(?:period|of|for|:|-)?\\s*(\\d{1,2})\\s*(years?|yrs?|months?|mths?)"),
    )

    /** Months of warranty written in an invoice ("1 year warranty", "Warranty: 24 months"), or null. */
    fun warrantyMonths(text: String): Int? {
        for (rx in WARRANTY) {
            val m = rx.find(text) ?: continue
            val n = m.groupValues[1].toIntOrNull() ?: continue
            val months = if (m.groupValues[2].lowercase(Locale.ROOT).startsWith("y")) n * 12 else n
            if (months in 1..120) return months
        }
        return null
    }

    // ----- helpers -----

    private val GENERIC = setOf("order", "paid", "payment", "booking", "travel", "purchase", "from", "with", "your", "confirmed", "ticket")

    private fun norm(s: String) = s.lowercase(Locale.ROOT).replace(Regex("[\\s_-]+"), "")

    /** "1499.00" is in the text as 1,499 / 1499 / 1,499.00 / ₹1499. */
    fun amountIn(amount: String, text: String): Boolean {
        val v = amount.replace(",", "").toDoubleOrNull() ?: return false
        if (v < 1) return false
        val whole = v.toLong()
        val plain = text.replace(",", "")
        val rx = Regex("(?<![0-9.])$whole(?:\\.(\\d{1,2}))?(?![0-9])")
        return rx.findAll(plain).any { m ->
            val frac = m.groupValues[1]
            frac.isEmpty() || kotlin.math.abs((frac.padEnd(2, '0').toInt() / 100.0) - (v - whole)) < 0.005
        }
    }
}
