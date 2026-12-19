package com.gydlab.gydfile.core.eng

import java.io.File
import java.util.zip.ZipFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** An aperture: the tool shape a Gerber file draws or flashes with. Sizes in mm. */
data class Aperture(val kind: Kind, val a: Double, val b: Double = a, val sides: Int = 0, val rotation: Double = 0.0) {
    enum class Kind { CIRCLE, RECT, OBROUND, POLYGON }
}

sealed class Prim {
    abstract val clear: Boolean
    /** A drawn track; round ends unless the aperture is a rectangle. */
    data class Track(val x1: Double, val y1: Double, val x2: Double, val y2: Double, val ap: Aperture, override val clear: Boolean) : Prim()
    data class Flash(val x: Double, val y: Double, val ap: Aperture, override val clear: Boolean) : Prim()
    /** A filled outline (copper pour, pad of any shape). */
    data class Region(val points: List<Pt>, override val clear: Boolean) : Prim()
    /** A drilled hole. */
    data class Hole(val x: Double, val y: Double, val dia: Double) : Prim() { override val clear = false }
}

data class Pt(val x: Double, val y: Double)

data class Bounds(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double) {
    val width get() = maxX - minX
    val height get() = maxY - minY
    fun union(o: Bounds?) = if (o == null) this else Bounds(min(minX, o.minX), min(minY, o.minY), max(maxX, o.maxX), max(maxY, o.maxY))
    companion object { val EMPTY = Bounds(0.0, 0.0, 0.0, 0.0) }
}

enum class LayerKind(val label: String, val order: Int) {
    OUTLINE("Board outline", 0), BOTTOM_SILK("Bottom silkscreen", 1), BOTTOM_MASK("Bottom solder mask", 2), BOTTOM_PASTE("Bottom paste", 3),
    BOTTOM_COPPER("Bottom copper", 4), INNER_COPPER("Inner copper", 5), TOP_COPPER("Top copper", 6), TOP_PASTE("Top paste", 7),
    TOP_MASK("Top solder mask", 8), TOP_SILK("Top silkscreen", 9), DRILL("Drill holes", 10), OTHER("Other", 11),
}

data class Layer(val name: String, val kind: LayerKind, val prims: List<Prim>, val bounds: Bounds?, val warnings: List<String> = emptyList()) {
    val holes get() = prims.filterIsInstance<Prim.Hole>()
}

data class Board(val layers: List<Layer>) {
    val outline get() = layers.firstOrNull { it.kind == LayerKind.OUTLINE }
    /** Board size from the outline, or from everything when there is none. */
    val bounds: Bounds? get() = outline?.bounds ?: layers.mapNotNull { it.bounds }.reduceOrNull { a, b -> a.union(b) }
    val copperLayers get() = layers.count { it.kind == LayerKind.TOP_COPPER || it.kind == LayerKind.BOTTOM_COPPER || it.kind == LayerKind.INNER_COPPER }
    val holes get() = layers.filter { it.kind == LayerKind.DRILL }.flatMap { it.holes }
    /** Hole sizes (mm, rounded to 0.01) and how many of each. */
    val drillTable get() = holes.groupingBy { Math.round(it.dia * 100) / 100.0 }.eachCount().toSortedMap()
}

object Gerber {
    /** Guesses a layer's role from its file name and, where present, its X2 file function. */
    fun kindOf(name: String, text: String = ""): LayerKind {
        val ff = Regex("%TF\\.FileFunction,([^*]*)\\*%").find(text)?.groupValues?.get(1)?.lowercase()
        if (ff != null) {
            val top = "top" in ff; val bot = "bot" in ff
            when {
                ff.startsWith("copper") -> return if (top) LayerKind.TOP_COPPER else if (bot) LayerKind.BOTTOM_COPPER else LayerKind.INNER_COPPER
                ff.startsWith("soldermask") -> return if (bot) LayerKind.BOTTOM_MASK else LayerKind.TOP_MASK
                ff.startsWith("legend") -> return if (bot) LayerKind.BOTTOM_SILK else LayerKind.TOP_SILK
                ff.startsWith("paste") -> return if (bot) LayerKind.BOTTOM_PASTE else LayerKind.TOP_PASTE
                ff.startsWith("profile") -> return LayerKind.OUTLINE
                ff.startsWith("plated") || ff.startsWith("nonplated") -> return LayerKind.DRILL
            }
        }
        val n = name.lowercase()
        val ext = n.substringAfterLast('.', "")
        return when {
            ext in setOf("gtl", "cmp", "top") -> LayerKind.TOP_COPPER
            ext in setOf("gbl", "sol", "bot") -> LayerKind.BOTTOM_COPPER
            Regex("g\\d+l?").matches(ext) || Regex("gp\\d").matches(ext) -> LayerKind.INNER_COPPER
            ext in setOf("gts", "stc") -> LayerKind.TOP_MASK
            ext in setOf("gbs", "sts") -> LayerKind.BOTTOM_MASK
            ext in setOf("gto", "plc") -> LayerKind.TOP_SILK
            ext in setOf("gbo", "pls") -> LayerKind.BOTTOM_SILK
            ext in setOf("gtp", "crc") -> LayerKind.TOP_PASTE
            ext in setOf("gbp", "crs") -> LayerKind.BOTTOM_PASTE
            ext in setOf("gko", "gm1", "gml", "gm", "out", "oln") -> LayerKind.OUTLINE
            ext in setOf("drl", "xln", "txt", "exc", "drd", "nc", "tap") -> LayerKind.DRILL
            "edge_cuts" in n || "edge.cuts" in n || "outline" in n || "profile" in n -> LayerKind.OUTLINE
            "f_cu" in n || "f.cu" in n || "top_copper" in n || "toplayer" in n || "copper_top" in n -> LayerKind.TOP_COPPER
            "b_cu" in n || "b.cu" in n || "bottom_copper" in n || "bottomlayer" in n || "copper_bottom" in n -> LayerKind.BOTTOM_COPPER
            Regex("in\\d+[_.]cu").containsMatchIn(n) -> LayerKind.INNER_COPPER
            "f_mask" in n || "f.mask" in n || "soldermask_top" in n || "topsoldermask" in n -> LayerKind.TOP_MASK
            "b_mask" in n || "b.mask" in n || "soldermask_bottom" in n || "bottomsoldermask" in n -> LayerKind.BOTTOM_MASK
            "f_silk" in n || "f.silk" in n || "silkscreen_top" in n || "topsilk" in n || "legend_top" in n -> LayerKind.TOP_SILK
            "b_silk" in n || "b.silk" in n || "silkscreen_bottom" in n || "bottomsilk" in n || "legend_bottom" in n -> LayerKind.BOTTOM_SILK
            "f_paste" in n || "f.paste" in n || "toppaste" in n -> LayerKind.TOP_PASTE
            "b_paste" in n || "b.paste" in n || "bottompaste" in n -> LayerKind.BOTTOM_PASTE
            "drill" in n || "pth" in n -> LayerKind.DRILL
            else -> LayerKind.OTHER
        }
    }

    fun isGerberLike(name: String): Boolean {
        val ext = name.lowercase().substringAfterLast('.', "")
        return ext in setOf("gbr", "ger", "gtl", "gbl", "gts", "gbs", "gto", "gbo", "gtp", "gbp", "gko", "gm1", "gml", "gm", "drl", "xln", "exc", "drd", "pho", "art") ||
            Regex("g\\d+l?").matches(ext) || Regex("gp\\d").matches(ext)
    }

    /** Reads a set of Gerber and drill files (a folder's files or a zip). Unreadable files are skipped. */
    fun board(files: List<Pair<String, String>>): Board = Board(files.mapNotNull { (name, text) ->
        runCatching {
            val kind = kindOf(name, text)
            if (kind == LayerKind.DRILL || looksLikeDrill(text)) Excellon.parse(name, text) else parse(name, text, kind)
        }.getOrNull()?.takeIf { it.prims.isNotEmpty() }
    }.sortedBy { it.kind.order })

    fun boardFromZip(zip: File, maxBytes: Long = 30L * 1024 * 1024): Board = ZipFile(zip).use { z ->
        var total = 0L
        val files = z.entries().toList().filter { !it.isDirectory && !it.name.contains("__MACOSX") }.mapNotNull { e ->
            val name = e.name.substringAfterLast('/')
            if (!isGerberLike(name) && !name.lowercase().endsWith(".txt")) return@mapNotNull null
            total += e.size
            if (total > maxBytes) return@mapNotNull null
            name to z.getInputStream(e).bufferedReader().readText()
        }
        board(files)
    }

    fun looksLikeDrill(text: String) = text.trimStart().startsWith("M48") || (text.contains("M48") && Regex("^T\\d+C", RegexOption.MULTILINE).containsMatchIn(text))

    /** Parses one RS-274X file into shapes in mm. Aperture macros are drawn as their bounding circle. */
    fun parse(name: String, text: String, kind: LayerKind = kindOf(name, text)): Layer {
        var intDigits = 2; var decDigits = 4; var trailingZeros = false; var incremental = false
        var scale = 25.4 // inch until told otherwise
        val aps = HashMap<Int, Aperture>()
        val macros = HashMap<String, Double>()
        val prims = ArrayList<Prim>()
        val warnings = LinkedHashSet<String>()
        var cur: Aperture? = null
        var x = 0.0; var y = 0.0
        var mode = 1 // 1 linear, 2 cw, 3 ccw
        var multiQuadrant = true
        var region = false
        var regionPts = ArrayList<Pt>()
        var clear = false
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        fun grow(px: Double, py: Double, r: Double) { minX = min(minX, px - r); minY = min(minY, py - r); maxX = max(maxX, px + r); maxY = max(maxY, py + r) }

        fun coord(s: String): Double {
            if (s.contains('.')) return s.toDouble() * scale
            val neg = s.startsWith('-'); val digits = s.trimStart('+', '-')
            val padded = if (trailingZeros) digits.padEnd(intDigits + decDigits, '0') else digits.padStart(intDigits + decDigits, '0')
            val v = padded.toLong() / Math.pow(10.0, decDigits.toDouble())
            return (if (neg) -v else v) * scale
        }
        fun closeRegion() {
            if (regionPts.size >= 3) { prims += Prim.Region(regionPts, clear); regionPts.forEach { grow(it.x, it.y, 0.0) } }
            regionPts = ArrayList()
        }

        // Split into extended commands %...% and plain words ending in *.
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (c.isWhitespace()) { i++; continue }
            if (c == '%') {
                val end = text.indexOf('%', i + 1).let { if (it < 0) n else it }
                val block = text.substring(i + 1, end)
                i = end + 1
                for (raw in block.split('*')) {
                    val cmd = raw.trim()
                    when {
                        cmd.startsWith("FS") -> {
                            trailingZeros = cmd.getOrNull(2) == 'T'
                            incremental = cmd.getOrNull(3) == 'I'
                            Regex("X(\\d)(\\d)").find(cmd)?.let { intDigits = it.groupValues[1].toInt(); decDigits = it.groupValues[2].toInt() }
                        }
                        cmd.startsWith("MOMM") -> scale = 1.0
                        cmd.startsWith("MOIN") -> scale = 25.4
                        cmd.startsWith("LPD") -> clear = false
                        cmd.startsWith("LPC") -> clear = true
                        cmd.startsWith("AM") -> {
                            // Rough size of a macro: the largest number among its first primitive's values.
                            val mName = cmd.substring(2)
                            val body = block.substringAfter(cmd).split('*').firstOrNull { it.isNotBlank() } ?: ""
                            val nums = Regex("-?\\d*\\.?\\d+").findAll(body).mapNotNull { it.value.toDoubleOrNull() }.drop(2).toList()
                            macros[mName] = nums.maxOrNull()?.takeIf { it > 0 } ?: 0.5
                        }
                        cmd.startsWith("AD") -> {
                            val m = Regex("ADD(\\d+)([A-Za-z_.$0-9]+?)(?:,(.*))?$").find(cmd) ?: continue
                            val code = m.groupValues[1].toInt()
                            val t = m.groupValues[2]
                            val p = m.groupValues[3].split('X').mapNotNull { it.trim().toDoubleOrNull() }
                            aps[code] = when (t) {
                                "C" -> Aperture(Aperture.Kind.CIRCLE, (p.getOrNull(0) ?: 0.0) * scale)
                                "R" -> Aperture(Aperture.Kind.RECT, (p.getOrNull(0) ?: 0.0) * scale, (p.getOrNull(1) ?: p.getOrNull(0) ?: 0.0) * scale)
                                "O" -> Aperture(Aperture.Kind.OBROUND, (p.getOrNull(0) ?: 0.0) * scale, (p.getOrNull(1) ?: p.getOrNull(0) ?: 0.0) * scale)
                                "P" -> Aperture(Aperture.Kind.POLYGON, (p.getOrNull(0) ?: 0.0) * scale, sides = p.getOrNull(1)?.toInt() ?: 4, rotation = p.getOrNull(2) ?: 0.0)
                                else -> { warnings += "Some pad shapes are drawn as circles"; Aperture(Aperture.Kind.CIRCLE, (macros[t] ?: 0.5) * scale) }
                            }
                        }
                    }
                }
                continue
            }
            val end = text.indexOf('*', i).let { if (it < 0) n else it }
            var word = text.substring(i, end).filterNot { it.isWhitespace() }
            i = end + 1
            if (word.isEmpty()) continue
            if (word.startsWith("G04")) continue
            // G codes that may lead a word.
            while (word.startsWith("G")) {
                val g = Regex("^G0*(\\d+)").find(word) ?: break
                when (g.groupValues[1].toInt()) {
                    1 -> mode = 1; 2 -> mode = 2; 3 -> mode = 3
                    36 -> { region = true; regionPts = ArrayList() }
                    37 -> { closeRegion(); region = false }
                    74 -> multiQuadrant = false; 75 -> multiQuadrant = true
                    70 -> scale = 25.4; 71 -> scale = 1.0
                    90 -> incremental = false; 91 -> incremental = true
                }
                word = word.substring(g.value.length)
            }
            if (word.startsWith("M02") || word.startsWith("M00")) break
            if (word.isEmpty()) continue
            val tools = Regex("^D0*(\\d+)$").find(word)
            if (tools != null && tools.groupValues[1].toInt() >= 10) { cur = aps[tools.groupValues[1].toInt()]; continue }
            if (word.startsWith("G54D")) { cur = aps[word.substring(4).toIntOrNull() ?: -1]; continue }

            val xs = Regex("X([+-]?[\\d.]+)").find(word)?.groupValues?.get(1)
            val ys = Regex("Y([+-]?[\\d.]+)").find(word)?.groupValues?.get(1)
            val iOff = Regex("I([+-]?[\\d.]+)").find(word)?.groupValues?.get(1)?.let { coord(it) } ?: 0.0
            val jOff = Regex("J([+-]?[\\d.]+)").find(word)?.groupValues?.get(1)?.let { coord(it) } ?: 0.0
            val d = Regex("D0*([123])$").find(word)?.groupValues?.get(1)?.toInt() ?: if (xs != null || ys != null) 1 else continue
            val nx = xs?.let { coord(it) + if (incremental) x else 0.0 } ?: x
            val ny = ys?.let { coord(it) + if (incremental) y else 0.0 } ?: y
            when (d) {
                1 -> {
                    val pts = if (mode == 1) listOf(Pt(nx, ny)) else arc(x, y, nx, ny, iOff, jOff, mode == 2, multiQuadrant)
                    if (region) {
                        if (regionPts.isEmpty()) regionPts.add(Pt(x, y))
                        regionPts.addAll(pts)
                    } else {
                        val ap = cur ?: Aperture(Aperture.Kind.CIRCLE, 0.1)
                        var px = x; var py = y
                        for (p in pts) { prims += Prim.Track(px, py, p.x, p.y, ap, clear); grow(px, py, ap.a / 2); grow(p.x, p.y, ap.a / 2); px = p.x; py = p.y }
                    }
                }
                2 -> if (region) { closeRegion() }
                3 -> cur?.let { ap -> prims += Prim.Flash(nx, ny, ap, clear); grow(nx, ny, max(ap.a, ap.b) / 2) }
            }
            x = nx; y = ny
        }
        if (region) closeRegion()
        val bounds = if (minX == Double.MAX_VALUE) null else Bounds(minX, minY, maxX, maxY)
        return Layer(name, kind, prims, bounds, warnings.toList())
    }

    /** Points along an arc from (x1,y1) to (x2,y2), centre given by the offsets, as short segments. */
    fun arc(x1: Double, y1: Double, x2: Double, y2: Double, i: Double, j: Double, clockwise: Boolean, multi: Boolean): List<Pt> {
        var cx = x1 + i; var cy = y1 + j
        if (!multi) {
            // Single-quadrant: offsets are unsigned; pick the centre whose radius fits both ends.
            var best = Double.MAX_VALUE
            for (sx in listOf(1, -1)) for (sy in listOf(1, -1)) {
                val tx = x1 + sx * abs(i); val ty = y1 + sy * abs(j)
                val err = abs(hypot(x1 - tx, y1 - ty) - hypot(x2 - tx, y2 - ty))
                if (err < best) { best = err; cx = tx; cy = ty }
            }
        }
        val r = hypot(x1 - cx, y1 - cy)
        if (r < 1e-9) return listOf(Pt(x2, y2))
        val a1 = atan2(y1 - cy, x1 - cx)
        var a2 = atan2(y2 - cy, x2 - cx)
        var sweep = a2 - a1
        if (clockwise) { if (sweep >= -1e-9) sweep -= 2 * PI } else { if (sweep <= 1e-9) sweep += 2 * PI }
        if (!multi && abs(sweep) > PI / 2 + 1e-6) sweep = if (sweep > 0) sweep - 2 * PI else sweep + 2 * PI
        val steps = max(4, ceil(abs(sweep) / (PI / 36)).toInt())
        return (1..steps).map { k -> val a = a1 + sweep * k / steps; if (k == steps) Pt(x2, y2) else Pt(cx + r * cos(a), cy + r * sin(a)) }
    }
}

/** Excellon NC drill files. */
object Excellon {
    fun parse(name: String, text: String): Layer {
        var metric = text.contains("METRIC") || text.contains("M71")
        var leadingZeros = text.contains(",LZ") // "LZ" means leading zeros are kept, trailing omitted
        var intDigits = if (metric) 3 else 2; var decDigits = if (metric) 3 else 4
        Regex("(METRIC|INCH),?(?:LZ|TZ)?,?(0+)\\.(0+)").find(text)?.let { intDigits = it.groupValues[2].length; decDigits = it.groupValues[3].length }
        Regex(";FILE_FORMAT=(\\d):(\\d)").find(text)?.let { intDigits = it.groupValues[1].toInt(); decDigits = it.groupValues[2].toInt() }
        val tools = HashMap<Int, Double>()
        val prims = ArrayList<Prim>()
        var tool = 0.0
        var x = 0.0; var y = 0.0
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        fun unit() = if (metric) 1.0 else 25.4
        fun coord(s: String): Double {
            if (s.contains('.')) return s.toDouble() * unit()
            val neg = s.startsWith('-'); val d = s.trimStart('+', '-')
            val padded = if (leadingZeros) d.padEnd(intDigits + decDigits, '0') else d.padStart(intDigits + decDigits, '0')
            val v = padded.toLong() / Math.pow(10.0, decDigits.toDouble())
            return (if (neg) -v else v) * unit()
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith(";")) continue
            if (line.startsWith("METRIC")) { metric = true; leadingZeros = line.contains("LZ") }
            if (line.startsWith("INCH")) { metric = false; leadingZeros = line.contains("LZ") }
            if (line == "M71") metric = true
            if (line == "M72") metric = false
            Regex("^T0*(\\d+)(?:F\\d+)?(?:S\\d+)?C([\\d.]+)").find(line)?.let { tools[it.groupValues[1].toInt()] = it.groupValues[2].toDouble() * unit(); return@let }
            if (Regex("^T0*(\\d+)$").matches(line)) { tool = tools[line.trimStart('T').toInt()] ?: 0.0; continue }
            if (line.startsWith("X") || line.startsWith("Y")) {
                Regex("X([+-]?[\\d.]+)").find(line)?.let { x = coord(it.groupValues[1]) }
                Regex("Y([+-]?[\\d.]+)").find(line)?.let { y = coord(it.groupValues[1]) }
                if (line.contains("G85")) continue // slots: skipped
                prims += Prim.Hole(x, y, tool)
                minX = min(minX, x - tool / 2); minY = min(minY, y - tool / 2); maxX = max(maxX, x + tool / 2); maxY = max(maxY, y + tool / 2)
            }
        }
        return Layer(name, LayerKind.DRILL, prims, if (minX == Double.MAX_VALUE) null else Bounds(minX, minY, maxX, maxY))
    }
}
