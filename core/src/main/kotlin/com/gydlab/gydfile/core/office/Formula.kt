package com.gydlab.gydfile.core.office

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Works out spreadsheet formulas, enough for everyday sheets: numbers, text in quotes, cells (B3,
 * $B$3), ranges (A1:C9), + - * / ^ &, comparisons, and SUM, AVERAGE, MIN, MAX, COUNT, COUNTA,
 * ROUND, ROUNDUP, ROUNDDOWN, ABS, IF, AND, OR, NOT, SQRT, POWER, MOD, INT, LEN, UPPER, LOWER,
 * TRIM, CONCAT, CONCATENATE, LEFT, RIGHT, MID, IFERROR, SUMIF, COUNTIF, AVERAGEIF.
 * [cell] gives a cell's value (a number, text, or null when empty). Errors come back as "#NAME?" and
 * the like, as in Excel.
 */
class Formula(private val cell: (String) -> Any?) {
    class Err(val code: String) : Exception(code)

    private lateinit var s: String
    private var i = 0

    fun eval(text: String): Any? = try {
        s = text.trim().removePrefix("="); i = 0
        val v = expr()
        skip()
        if (i < s.length) throw Err("#ERROR!")
        single(v)
    } catch (e: Err) { e.code } catch (e: ArithmeticException) { "#DIV/0!" } catch (e: Exception) { "#ERROR!" }

    private fun skip() { while (i < s.length && s[i] == ' ') i++ }
    private fun peek(t: String): Boolean { skip(); return s.startsWith(t, i) }
    private fun eat(t: String): Boolean { if (peek(t)) { i += t.length; return true }; return false }

    private fun single(v: Any?): Any? = if (v is List<*>) v.firstOrNull() else v

    private fun expr(): Any? = compare()

    private fun compare(): Any? {
        var a = concat()
        while (true) {
            val op = listOf("<=", ">=", "<>", "=", "<", ">").firstOrNull { peek(it) } ?: return a
            i += op.length
            val b = concat()
            val c = cmp(single(a), single(b))
            a = when (op) { "=" -> c == 0; "<>" -> c != 0; "<" -> c < 0; ">" -> c > 0; "<=" -> c <= 0; else -> c >= 0 }
        }
    }

    private fun cmp(a: Any?, b: Any?): Int {
        val x = numOrNull(a); val y = numOrNull(b)
        return if (x != null && y != null) x.compareTo(y) else str(a).compareTo(str(b), ignoreCase = true)
    }

    private fun concat(): Any? {
        var a = add()
        while (eat("&")) a = str(single(a)) + str(single(add()))
        return a
    }

    private fun add(): Any? {
        var a = mul()
        while (true) {
            a = when {
                eat("+") -> num(single(a)) + num(single(mul()))
                peek("-") -> { i++; num(single(a)) - num(single(mul())) }
                else -> return a
            }
        }
    }

    private fun mul(): Any? {
        var a = pow()
        while (true) {
            a = when {
                eat("*") -> num(single(a)) * num(single(pow()))
                eat("/") -> { val d = num(single(pow())); if (d == 0.0) throw Err("#DIV/0!"); num(single(a)) / d }
                else -> return a
            }
        }
    }

    private fun pow(): Any? {
        val a = unary()
        return if (eat("^")) num(single(a)).pow(num(single(pow()))) else a
    }

    private fun unary(): Any? = when {
        eat("-") -> -num(single(unary()))
        eat("+") -> unary()
        else -> postfix()
    }

    private fun postfix(): Any? {
        val a = atom()
        return if (eat("%")) num(single(a)) / 100 else a
    }

    private val ref = Regex("""\$?([A-Za-z]{1,3})\$?([0-9]{1,7})""")

    private fun atom(): Any? {
        skip()
        if (i >= s.length) throw Err("#ERROR!")
        val c = s[i]
        if (eat("(")) { val v = expr(); if (!eat(")")) throw Err("#ERROR!"); return v }
        if (c == '"') {
            val sb = StringBuilder(); i++
            while (i < s.length) { if (s[i] == '"') { if (i + 1 < s.length && s[i + 1] == '"') { sb.append('"'); i += 2; continue }; i++; return sb.toString() }; sb.append(s[i++]) }
            throw Err("#ERROR!")
        }
        if (c.isDigit() || c == '.') {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (i < s.length && (s[i] == 'E' || s[i] == 'e')) { i++; if (i < s.length && (s[i] == '+' || s[i] == '-')) i++; while (i < s.length && s[i].isDigit()) i++ }
            return s.substring(st, i).toDouble()
        }
        if (c.isLetter() || c == '$' || c == '_') {
            val st = i
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '$' || s[i] == '_' || s[i] == '.')) i++
            val word = s.substring(st, i)
            if (eat("(")) return call(word.uppercase())
            val m = ref.matchEntire(word)
            if (m != null) {
                val a = m.groupValues[1].uppercase() + m.groupValues[2]
                if (eat(":")) {
                    skip(); val st2 = i
                    while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '$')) i++
                    val m2 = ref.matchEntire(s.substring(st2, i)) ?: throw Err("#REF!")
                    return range(a, m2.groupValues[1].uppercase() + m2.groupValues[2])
                }
                return cell(a)
            }
            return when (word.uppercase()) { "TRUE" -> true; "FALSE" -> false; else -> throw Err("#NAME?") }
        }
        throw Err("#ERROR!")
    }

    private fun range(a: String, b: String): List<Any?> {
        val (ca, ra) = XlsxEditor.split(a); val (cb, rb) = XlsxEditor.split(b)
        val c1 = minOf(XlsxEditor.colIndex(ca), XlsxEditor.colIndex(cb)); val c2 = maxOf(XlsxEditor.colIndex(ca), XlsxEditor.colIndex(cb))
        val r1 = minOf(ra, rb); val r2 = maxOf(ra, rb)
        if ((c2 - c1 + 1).toLong() * (r2 - r1 + 1) > 200_000) throw Err("#REF!")
        val out = ArrayList<Any?>()
        for (r in r1..r2) for (c in c1..c2) out += cell(XlsxEditor.colName(c) + r)
        return out
    }

    private fun args(): List<Any?> {
        val out = mutableListOf<Any?>()
        if (eat(")")) return out
        while (true) {
            out += expr()
            if (eat(")")) return out
            if (!eat(",") && !eat(";")) throw Err("#ERROR!")
        }
    }

    private fun flat(vs: List<Any?>): List<Any?> = vs.flatMap { if (it is List<*>) it else listOf(it) }
    private fun nums(vs: List<Any?>): List<Double> = flat(vs).mapNotNull { v -> when (v) { is Double -> v; is Boolean -> null; is String -> null; else -> null } }

    private fun criteria(c: Any?): (Any?) -> Boolean {
        val t = str(c)
        val op = listOf("<=", ">=", "<>", "=", "<", ">").firstOrNull { t.startsWith(it) } ?: ""
        val rest = t.removePrefix(op)
        return { v ->
            val k = cmp(v, rest.toDoubleOrNull() ?: rest)
            when (op) { "<" -> k < 0; ">" -> k > 0; "<=" -> k <= 0; ">=" -> k >= 0; "<>" -> k != 0; else -> k == 0 }
        }
    }

    private fun call(name: String): Any? {
        if (name == "IF") {
            val a = args()
            return if (truthy(single(a.getOrNull(0)))) a.getOrNull(1) ?: true else a.getOrNull(2) ?: false
        }
        if (name == "IFERROR") {
            val st = i
            return try { val a = args(); val v = single(a[0]); if (v is String && v.startsWith("#")) a.getOrNull(1) else v }
            catch (e: Err) {
                // The first part failed: work out the second part instead.
                i = st
                var depth = 0; var quoted = false
                while (i < s.length) {
                    val ch = s[i]
                    if (ch == '"') quoted = !quoted
                    else if (!quoted) { if (ch == '(') depth++ else if (ch == ')') { if (depth == 0) break; depth-- } else if ((ch == ',' || ch == ';') && depth == 0) break }
                    i++
                }
                if (i < s.length && (s[i] == ',' || s[i] == ';')) { i++; val fb = expr(); eat(")"); fb } else { eat(")"); "" }
            }
        }
        val a = args()
        fun n(k: Int) = num(single(a.getOrNull(k)))
        return when (name) {
            "SUM" -> nums(a).sum()
            "AVERAGE" -> nums(a).let { if (it.isEmpty()) throw Err("#DIV/0!") else it.average() }
            "MIN" -> nums(a).minOrNull() ?: 0.0
            "MAX" -> nums(a).maxOrNull() ?: 0.0
            "COUNT" -> nums(a).size.toDouble()
            "COUNTA" -> flat(a).count { it != null && it != "" }.toDouble()
            "ABS" -> abs(n(0))
            "SQRT" -> n(0).also { if (it < 0) throw Err("#NUM!") }.let { kotlin.math.sqrt(it) }
            "POWER" -> n(0).pow(n(1))
            "MOD" -> { val d = n(1); if (d == 0.0) throw Err("#DIV/0!"); n(0) - d * kotlin.math.floor(n(0) / d) }
            "INT" -> kotlin.math.floor(n(0))
            "ROUND" -> round(n(0), n(1).toInt(), 0)
            "ROUNDUP" -> round(n(0), n(1).toInt(), 1)
            "ROUNDDOWN" -> round(n(0), n(1).toInt(), -1)
            "AND" -> flat(a).all { truthy(it) }
            "OR" -> flat(a).any { truthy(it) }
            "NOT" -> !truthy(single(a.getOrNull(0)))
            "LEN" -> str(single(a.getOrNull(0))).length.toDouble()
            "UPPER" -> str(single(a.getOrNull(0))).uppercase()
            "LOWER" -> str(single(a.getOrNull(0))).lowercase()
            "TRIM" -> str(single(a.getOrNull(0))).trim().replace(Regex(" +"), " ")
            "CONCAT", "CONCATENATE" -> flat(a).joinToString("") { str(it) }
            "LEFT" -> str(single(a.getOrNull(0))).take(if (a.size > 1) n(1).toInt() else 1)
            "RIGHT" -> str(single(a.getOrNull(0))).takeLast(if (a.size > 1) n(1).toInt() else 1)
            "MID" -> str(single(a.getOrNull(0))).drop(n(1).toInt() - 1).take(n(2).toInt())
            "SUMIF", "COUNTIF", "AVERAGEIF" -> {
                val range = a.getOrNull(0) as? List<*> ?: listOf(a.getOrNull(0))
                val test = criteria(single(a.getOrNull(1)))
                val sums = (a.getOrNull(2) as? List<*>) ?: range
                val hits = range.indices.filter { test(range[it]) }
                when (name) {
                    "COUNTIF" -> hits.size.toDouble()
                    "SUMIF" -> hits.sumOf { numOrNull(sums.getOrNull(it)) ?: 0.0 }
                    else -> hits.mapNotNull { numOrNull(sums.getOrNull(it)) }.let { if (it.isEmpty()) throw Err("#DIV/0!") else it.average() }
                }
            }
            "TODAY" -> (System.currentTimeMillis() / 86_400_000.0).toLong() + 25569.0
            else -> throw Err("#NAME?")
        }
    }

    private fun round(v: Double, digits: Int, dir: Int): Double {
        val k = 10.0.pow(digits)
        val x = v * k
        val r = when (dir) { 1 -> if (x >= 0) kotlin.math.ceil(x) else kotlin.math.floor(x); -1 -> if (x >= 0) kotlin.math.floor(x) else kotlin.math.ceil(x); else -> (abs(x) + 1e-9).roundToLong() * kotlin.math.sign(x) }
        return r / k
    }

    companion object {
        fun num(v: Any?): Double = when (v) {
            null -> 0.0
            is Double -> v
            is Boolean -> if (v) 1.0 else 0.0
            is String -> if (v.isEmpty()) 0.0 else v.trim().toDoubleOrNull() ?: throw Err(if (v.startsWith("#")) v else "#VALUE!")
            else -> 0.0
        }
        fun numOrNull(v: Any?): Double? = when (v) { is Double -> v; is Boolean -> if (v) 1.0 else 0.0; is String -> v.trim().toDoubleOrNull(); else -> null }
        fun truthy(v: Any?): Boolean = when (v) { null -> false; is Boolean -> v; is Double -> v != 0.0; is String -> v.equals("TRUE", true) || (v.toDoubleOrNull() ?: 0.0) != 0.0; else -> false }
        fun str(v: Any?): String = when (v) {
            null -> ""
            is Double -> show(v)
            is Boolean -> if (v) "TRUE" else "FALSE"
            else -> v.toString()
        }
        /** A number as a sheet shows it: no ".0", at most 10 digits after the point. */
        fun show(v: Double): String {
            if (v.isNaN() || v.isInfinite()) return "#NUM!"
            if (v == kotlin.math.floor(v) && abs(v) < 1e15) return v.toLong().toString()
            return "%.10f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.')
        }
    }
}
