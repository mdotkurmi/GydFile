package com.gydlab.gydfile.core.eng

/** Colours for source code: keywords, strings, comments, numbers. A light tokenizer, not a full parser. */
object Highlight {
    enum class Kind { KEYWORD, STRING, COMMENT, NUMBER, TYPE, TAG }
    data class Span(val start: Int, val end: Int, val kind: Kind)

    private val c = "auto break case char const continue default do double else enum extern float for goto if inline int long register return short signed sizeof static struct switch typedef union unsigned void volatile while bool true false uint8_t uint16_t uint32_t uint64_t int8_t int16_t int32_t int64_t size_t NULL nullptr class public private protected virtual template typename namespace using new delete this override const_cast static_cast"
    private val langs = mapOf(
        "c" to c, "h" to c, "cpp" to c, "hpp" to c, "cc" to c, "ino" to "$c setup loop pinMode digitalWrite digitalRead analogRead HIGH LOW",
        "kt" to "package import class interface object fun val var if else when for while do return break continue try catch finally throw is as in out by data sealed enum open override private public internal protected companion suspend inline null true false this super typealias lateinit const abstract init",
        "java" to "package import class interface enum extends implements public private protected static final abstract void int long short byte char float double boolean if else switch case default for while do return break continue try catch finally throw throws new this super null true false synchronized volatile instanceof",
        "py" to "and as assert async await break class continue def del elif else except False finally for from global if import in is lambda None nonlocal not or pass raise return True try while with yield self print",
        "js" to "await break case catch class const continue debugger default delete do else export extends false finally for function if import in instanceof let new null return super switch this throw true try typeof undefined var void while with yield async of",
        "ts" to "await break case catch class const continue default delete do else enum export extends false finally for function if implements import in instanceof interface let new null private protected public readonly return static super switch this throw true try type typeof undefined var void while async of string number boolean any",
        "go" to "break case chan const continue default defer else fallthrough for func go goto if import interface map package range return select struct switch type var nil true false",
        "rs" to "as break const continue crate else enum extern false fn for if impl in let loop match mod move mut pub ref return self Self static struct super trait true type unsafe use where while async await dyn",
        "sh" to "if then else elif fi case esac for while until do done in function return exit export local echo",
        "sql" to "select from where and or not insert into values update set delete create table drop alter index join left right inner outer on group by order having limit as null is in like distinct count sum",
        "json" to "true false null", "yaml" to "true false null yes no", "yml" to "true false null yes no", "toml" to "true false",
        "v" to "module endmodule input output inout wire reg logic always assign begin end if else case endcase posedge negedge parameter localparam integer initial",
        "vhd" to "library use entity is port in out inout end architecture of begin signal process if then else elsif case when others std_logic std_logic_vector downto to",
    ).mapValues { it.value.split(' ').toSet() }

    private val aliases = mapOf("kts" to "kt", "jsx" to "js", "mjs" to "js", "tsx" to "ts", "bash" to "sh", "zsh" to "sh", "sv" to "v", "vhdl" to "vhd", "pyw" to "py", "gradle" to "kt", "hh" to "hpp", "cxx" to "cpp")

    fun languageOf(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        val l = aliases[ext] ?: ext
        return when { l in langs -> l; l in setOf("xml", "html", "htm", "svg", "kicad_sch", "kicad_pcb") -> "xml"; else -> null }
    }

    fun spans(text: String, lang: String, limit: Int = 200_000): List<Span> {
        val t = if (text.length > limit) text.substring(0, limit) else text
        if (lang == "xml") return xml(t)
        val keywords = langs[lang] ?: emptySet()
        val hash = lang in setOf("py", "sh", "yaml", "yml", "toml")
        val dashdash = lang in setOf("sql", "vhd")
        val out = ArrayList<Span>()
        var i = 0
        while (i < t.length) {
            val ch = t[i]
            when {
                ch == '/' && t.startsWith("//", i) && !hash -> { val e = t.indexOf('\n', i).let { if (it < 0) t.length else it }; out += Span(i, e, Kind.COMMENT); i = e }
                ch == '/' && t.startsWith("/*", i) && !hash -> { val e = t.indexOf("*/", i + 2).let { if (it < 0) t.length else it + 2 }; out += Span(i, e, Kind.COMMENT); i = e }
                ch == '#' && hash -> { val e = t.indexOf('\n', i).let { if (it < 0) t.length else it }; out += Span(i, e, Kind.COMMENT); i = e }
                ch == '-' && dashdash && t.startsWith("--", i) -> { val e = t.indexOf('\n', i).let { if (it < 0) t.length else it }; out += Span(i, e, Kind.COMMENT); i = e }
                ch == '#' && lang in setOf("c", "h", "cpp", "hpp", "cc", "ino") && (i == 0 || t[i - 1] == '\n') -> {
                    val e = t.indexOf('\n', i).let { if (it < 0) t.length else it }; out += Span(i, e, Kind.TAG); i = e
                }
                ch == '"' || ch == '\'' || (ch == '`' && lang in setOf("js", "ts", "go")) -> {
                    val triple = lang == "py" && t.startsWith("$ch$ch$ch", i)
                    var j = i + if (triple) 3 else 1
                    while (j < t.length) {
                        if (t[j] == '\\') { j += 2; continue }
                        if (triple) { if (t.startsWith("$ch$ch$ch", j)) { j += 3; break } }
                        else if (t[j] == ch) { j++; break }
                        else if (t[j] == '\n' && ch != '`') break
                        j++
                    }
                    out += Span(i, j.coerceAtMost(t.length), Kind.STRING); i = j.coerceAtMost(t.length)
                }
                ch.isDigit() && (i == 0 || !t[i - 1].isLetterOrDigit() && t[i - 1] != '_') -> {
                    var j = i + 1
                    while (j < t.length && (t[j].isLetterOrDigit() || t[j] == '.' || t[j] == '_')) j++
                    out += Span(i, j, Kind.NUMBER); i = j
                }
                ch.isLetter() || ch == '_' -> {
                    var j = i + 1
                    while (j < t.length && (t[j].isLetterOrDigit() || t[j] == '_')) j++
                    val w = t.substring(i, j)
                    if (w in keywords || (lang == "sql" && w.lowercase() in keywords)) out += Span(i, j, Kind.KEYWORD)
                    else if (w[0].isUpperCase() && lang in setOf("kt", "java", "ts", "rs", "go", "cpp", "hpp")) out += Span(i, j, Kind.TYPE)
                    i = j
                }
                else -> i++
            }
        }
        return out
    }

    private fun xml(t: String): List<Span> {
        val out = ArrayList<Span>()
        val inComment = BooleanArray(t.length)
        Regex("<!--[\\s\\S]*?-->").findAll(t).forEach { out += Span(it.range.first, it.range.last + 1, Kind.COMMENT); for (k in it.range) inComment[k] = true }
        Regex("</?[A-Za-z_][\\w:.-]*|/?>").findAll(t).forEach { m -> if (!inComment[m.range.first]) out += Span(m.range.first, m.range.last + 1, Kind.TAG) }
        Regex("\"[^\"]*\"").findAll(t).forEach { m -> if (!inComment[m.range.first]) out += Span(m.range.first, m.range.last + 1, Kind.STRING) }
        return out.sortedBy { it.start }
    }
}
