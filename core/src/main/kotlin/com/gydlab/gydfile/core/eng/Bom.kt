package com.gydlab.gydfile.core.eng

/** One line of a bill of materials, with its designators grouped. */
data class BomLine(val designators: List<String>, val qty: Int, val value: String, val footprint: String, val mpn: String, val description: String)

data class Bom(val lines: List<BomLine>, val headerRow: Int, val columns: Map<String, Int>) {
    val totalParts get() = lines.sumOf { it.qty }
    val uniqueParts get() = lines.size
    /** Lines whose quantity doesn't match the number of designators. */
    val mismatched get() = lines.filter { it.designators.isNotEmpty() && it.designators.size != it.qty }
    val missingMpn get() = lines.filter { it.mpn.isBlank() }
}

object BomReader {
    private val names = mapOf(
        "designator" to listOf("designator", "designators", "reference", "references", "refdes", "ref des", "ref", "part reference", "parts", "position"),
        "qty" to listOf("qty", "quantity", "qnty", "count", "qty per board", "amount"),
        "value" to listOf("value", "comment", "val", "rating"),
        "footprint" to listOf("footprint", "package", "pcb footprint", "case", "case/package", "pattern"),
        "mpn" to listOf("mpn", "manufacturer part number", "mfr part number", "mfr. part #", "part number", "manufacturer_part_number", "mfr pn", "mfg part number", "lcsc part", "lcsc"),
        "description" to listOf("description", "desc", "part description"),
    )

    private fun norm(s: String) = s.trim().lowercase().replace(Regex("[\\s_]+"), " ").trim('"', ' ')

    /** Finds the header row (the first that names at least two known columns) and groups the rest. */
    fun read(rows: List<List<String>>): Bom? {
        for ((r, row) in rows.withIndex().take(30)) {
            val cols = HashMap<String, Int>()
            row.forEachIndexed { c, cell ->
                val h = norm(cell)
                for ((key, options) in names) if (key !in cols && options.any { h == it }) cols[key] = c
            }
            if (cols.size >= 2 && ("designator" in cols || "qty" in cols)) return Bom(group(rows.drop(r + 1), cols), r, cols)
        }
        return null
    }

    fun splitDesignators(s: String): List<String> = s.split(Regex("[,;\\s]+")).flatMap { part ->
        // R1-R4 or R1-4 ranges
        val m = Regex("^([A-Za-z]+)(\\d+)-(?:[A-Za-z]+)?(\\d+)$").find(part)
        if (m != null) {
            val a = m.groupValues[2].toInt(); val b = m.groupValues[3].toInt()
            if (b >= a && b - a < 1000) (a..b).map { "${m.groupValues[1]}$it" } else listOf(part)
        } else listOf(part)
    }.filter { it.isNotBlank() }

    private fun group(rows: List<List<String>>, cols: Map<String, Int>): List<BomLine> {
        fun cell(row: List<String>, key: String) = cols[key]?.let { row.getOrNull(it) }?.trim()?.trim('"').orEmpty()
        val out = LinkedHashMap<String, BomLine>()
        for (row in rows) {
            if (row.all { it.isBlank() }) continue
            val des = splitDesignators(cell(row, "designator"))
            val qty = cell(row, "qty").toDoubleOrNull()?.toInt() ?: des.size
            if (des.isEmpty() && qty == 0) continue
            val value = cell(row, "value"); val fp = cell(row, "footprint"); val mpn = cell(row, "mpn")
            val key = listOf(value, fp, mpn).joinToString("|").lowercase()
            val line = BomLine(des, qty, value, fp, mpn, cell(row, "description"))
            out[key] = out[key]?.let { it.copy(designators = it.designators + des, qty = it.qty + qty) } ?: line
        }
        return out.values.sortedWith(compareBy({ it.designators.firstOrNull()?.takeWhile { c -> c.isLetter() } ?: "~" }, { -it.qty }))
    }
}
