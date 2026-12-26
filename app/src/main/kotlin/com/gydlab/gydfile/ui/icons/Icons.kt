package com.gydlab.gydfile.ui.icons

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gydlab.gydfile.core.types.Family
import com.gydlab.gydfile.core.types.FileTypes
import com.gydlab.gydfile.core.types.Glyph

/** Line icons drawn on a 24-unit grid, the same set as the design. */
object GI {
    const val home = "M3 11l9-7 9 7v9a1 1 0 0 1-1 1h-5v-6h-6v6H4a1 1 0 0 1-1-1z"
    const val folder = "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
    const val img = "M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4M15 9.5h.01"
    const val vid = "M4 6h12v12H4zM16 10l5-3v10l-5-3"
    const val mus = "M9 18V5l11-2v13M9 18a3 3 0 1 1-3-3 3 3 0 0 1 3 3zM20 16a3 3 0 1 1-3-3 3 3 0 0 1 3 3z"
    const val doc = "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8zM14 3v5h5M9 13h6M9 17h6"
    const val apk = "M7 10h10v8a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2zM7 10a5 5 0 0 1 10 0M9 6L8 4M15 6l1-2"
    const val dl = "M12 4v11M7 10l5 5 5-5M5 20h14"
    const val zip = "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8zM14 3v5h5M11 5h2M11 8h2M11 11h2M11 14h2v3h-2z"
    const val cloud = "M7 18a4 4 0 0 1-.5-8 6 6 0 0 1 11.6 1.5A3.5 3.5 0 0 1 17.5 18z"
    const val server = "M4 4h16v7H4zM4 13h16v7H4zM8 7.5h.01M8 16.5h.01"
    const val search = "M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM21 21l-5-5"
    const val chart = "M4 20V11M10 20V5M16 20v-7M2 20h20"
    const val clock = "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 7v5l3 2"
    const val back = "M15 5l-7 7 7 7"
    const val up = "M5 15l7-7 7 7"
    const val down = "M5 9l7 7 7-7"
    const val more = "M12 5h.01M12 12h.01M12 19h.01"
    const val plus = "M12 5v14M5 12h14"
    const val copy = "M9 9h11v11H9zM5 15V5a2 2 0 0 1 2-2h8"
    const val move = "M5 12h14M13 6l6 6-6 6"
    const val check = "M5 12l5 5 9-10"
    const val trash = "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"
    const val undo = "M9 14L4 9l5-5M4 9h11a5 5 0 0 1 0 10h-3"
    const val pause = "M8 5v14M16 5v14"
    const val play = "M7 5l12 7-12 7z"
    const val close = "M6 6l12 12M18 6L6 18"
    const val shield = "M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z"
    const val share = "M18 3a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM6 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM18 15a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM8.6 13.5l6.8 4M15.4 6.5l-6.8 4"
    const val split = "M4 4h16v7H4zM4 13h16v7H4z"
    const val filter = "M4 5h16l-6 8v6l-4-2v-4z"
    const val bolt = "M13 2L4 14h7l-1 8 9-12h-7z"
    const val lock = "M6 11h12v9H6zM8 11V8a4 4 0 0 1 8 0v3"
    const val brief = "M4 8h16v11H4zM9 8V5h6v3M4 13h16"
    const val globe = "M3 12a9 9 0 1 0 18 0 9 9 0 1 0-18 0M3 12h18M12 3c3 3 3 15 0 18M12 3c-3 3-3 15 0 18"
    const val info = "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v6M12 7.5h.01"
    const val pen = "M4 20l4-1 11-11-3-3L5 16zM14 6l3 3"
    const val flag = "M5 21V4h11l-2 4 2 4H5"
    const val grid = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
    const val sd = "M7 3h8l4 4v14H7zM10 7v3M13 7v3M16 9v1"
    const val wifi = "M2 9a15 15 0 0 1 20 0M5 12.5a10 10 0 0 1 14 0M8.5 16a5 5 0 0 1 7 0M12 19.5h.01"
    const val eye = "M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12zM12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z"
    const val sort = "M4 6h16M7 12h10M10 18h4"
    const val refresh = "M20 11a8 8 0 1 0-2.3 5.7M20 4v7h-7"
}

private val glyphPaths = mapOf(
    Glyph.IMAGE to "M4 6h16v12H4zM4 15l4-4 4 4 3-3 5 5M15.5 9.5h.01",
    Glyph.VIDEO to "M8 6l10 6-10 6z",
    Glyph.AUDIO to GI.mus,
    Glyph.LINES to "M6 6h12M6 10h12M6 14h12M6 18h8",
    Glyph.PDF to "M6 5h12M6 9h12M6 13h7M15 13h3v6h-3zM6 17h7",
    Glyph.SHEET to "M4 5h16v14H4zM4 10h16M4 15h16M10 5v14",
    Glyph.SLIDE to "M3 5h18v11H3zM12 16v4M8 20h8M7 13l3-3 2 2 4-4",
    Glyph.MARKDOWN to "M3 7h18v10H3zM6 14v-4l2 2 2-2v4M16 10v4M14 12l2 2 2-2",
    Glyph.CODE to "M8 7l-5 5 5 5M16 7l5 5-5 5M14 5l-4 14",
    Glyph.ARCHIVE to "M10 3h2v2h-2zM12 5h2v2h-2zM10 7h2v2h-2zM12 9h2v2h-2zM10 13h4v5h-4z",
    Glyph.APK to "M4 8l8-4 8 4v8l-8 4-8-4zM4 8l8 4 8-4M12 12v8",
    Glyph.CHIP to "M7 7h10v10H7zM10 3v4M14 3v4M10 17v4M14 17v4M3 10h4M3 14h4M17 10h4M17 14h4",
    Glyph.LAYERS to "M3 8l9-4 9 4-9 4zM3 12l9 4 9-4M3 16l9 4 9-4",
    Glyph.DRILL to "M5 7a2 2 0 1 0 4 0 2 2 0 1 0-4 0M15 7a2 2 0 1 0 4 0 2 2 0 1 0-4 0M5 17a2 2 0 1 0 4 0 2 2 0 1 0-4 0M15 17a2 2 0 1 0 4 0 2 2 0 1 0-4 0",
    Glyph.CUBE to "M12 3l8 4.5v9L12 21l-8-4.5v-9zM12 12l8-4.5M12 12v9M12 12L4 7.5",
    Glyph.CAD to "M4 20V4l16 16zM8 16v-5l5 5z",
    Glyph.DESIGN to "M12 3l9 5-9 5-9-5zM3 13l9 5 9-5",
    Glyph.FONT to "M3 19l5-14 5 14M5 14h6M15 19v-5a3 3 0 0 1 6 0v5M15 16h6",
    Glyph.BOOK to "M5 4h11a2 2 0 0 1 2 2v14H7a2 2 0 0 1-2-2zM5 18a2 2 0 0 1 2-2h11M9 8h5",
    Glyph.PERSON to "M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4 21a8 6 0 0 1 16 0",
    Glyph.CALENDAR to "M4 6h16v14H4zM4 10h16M8 3v4M16 3v4",
    Glyph.DATABASE to "M4 6c0-2.7 16-2.7 16 0v12c0 2.7-16 2.7-16 0zM4 6c0 2.7 16 2.7 16 0M4 12c0 2.7 16 2.7 16 0",
    Glyph.KEY to "M4 12a4 4 0 1 0 8 0 4 4 0 1 0-8 0M12 12h8M17 12v3M20 12v2",
    Glyph.DISC to "M3 12a9 9 0 1 0 18 0 9 9 0 1 0-18 0M10 12a2 2 0 1 0 4 0 2 2 0 1 0-4 0",
    Glyph.WEB to GI.globe,
    Glyph.MAIL to "M3 6h18v12H3zM3 7l9 6 9-6",
    Glyph.SUBTITLE to "M3 6h18v12H3zM6 14h5M13 14h5",
    Glyph.DOWNLOAD to "M12 3v12M7 10l5 5 5-5M5 20h14",
    Glyph.WINDOWS to "M4 6l7-1v6H4zM13 5l7-1v7h-7zM4 13h7v6l-7-1zM13 13h7v7l-7-1z",
    Glyph.FIRMWARE to "M7 7h10v10H7zM10 3v4M14 3v4M10 17v4M14 17v4M10 10v4M14 10v4",
    Glyph.UNKNOWN to "M9 9a3 3 0 1 1 4 2.8c-.7.3-1 .8-1 1.5V14M12 18h.01",
)

val familyColor = mapOf(
    Family.IMAGE to Color(0xFFD6336C), Family.VIDEO to Color(0xFF9C36B5), Family.AUDIO to Color(0xFF6741D9),
    Family.PDF to Color(0xFFC92A2A), Family.WORD to Color(0xFF1C5FD6), Family.SHEET to Color(0xFF2B8A3E),
    Family.SLIDE to Color(0xFFD9480F), Family.TEXT to Color(0xFF495057), Family.CODE to Color(0xFF0C8599),
    Family.ARCHIVE to Color(0xFF9C6B00), Family.APP to Color(0xFF2F9E44), Family.ELECTRONICS to Color(0xFF3B5BDB),
    Family.CAD to Color(0xFF1971C2), Family.DESIGN to Color(0xFFAE3EC9), Family.FONT to Color(0xFF343A40),
    Family.BOOK to Color(0xFFA0522D), Family.DATA to Color(0xFF5F3DC4), Family.WEB to Color(0xFF1864AB), Family.SYSTEM to Color(0xFF6C757D),
)

private val pathCache = HashMap<String, Path>()
private fun path(d: String): Path = pathCache.getOrPut(d) { PathParser().parsePathString(d).toPath() }

/** A line icon from [GI]. */
@Composable
fun GIcon(d: String, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = LocalContentColor.current, strokeWidth: Float = 1.8f) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension / 24f
        scale(s, s, pivot = Offset.Zero) {
            drawPath(path(d), tint, style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** A round-cornered square with a line icon in it, for folders, places and actions. */
@Composable
fun IconTile(d: String, color: Color, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(modifier.size(size).background(color.copy(alpha = 0.14f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        GIcon(d, size = size * 0.55f, tint = color)
    }
}

/**
 * The icon for a file: a page in its family's colour, a picture of its kind and its extension
 * on a label, so every type looks different.
 */
@Composable
fun FileIcon(name: String, modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val t = remember(name) { FileTypes.of(name) }
    val c = familyColor[t.family] ?: Color.Gray
    val measurer = rememberTextMeasurer()
    val glyph = glyphPaths[t.glyph] ?: glyphPaths.getValue(Glyph.UNKNOWN)
    Canvas(modifier.size(size, size * 1.1f)) {
        val k = this.size.width / 40f
        scale(k, k, pivot = Offset.Zero) {
            val page = path("M7 2h19l10 10v28a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z")
            drawPath(page, c.copy(alpha = 0.14f))
            drawPath(page, c, style = Stroke(1.6f))
            drawPath(path("M26 2v8a2 2 0 0 0 2 2h8"), c, style = Stroke(1.6f))
            translate(11f, 7.5f) {
                scale(0.75f, 0.75f, pivot = Offset.Zero) {
                    drawPath(path(glyph), c, style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            drawRoundRect(c, topLeft = Offset(5f, 30f), size = Size(31f, 11f), cornerRadius = CornerRadius(2.5f))
        }
        val label = t.label
        val style = TextStyle(color = Color.White, fontSize = (if (label.length > 4) 6.5f else 7.5f).sp * (k / (density * fontScale)), fontWeight = FontWeight.Bold)
        val m = measurer.measure(label, style)
        drawText(m, topLeft = Offset(20.5f * k - m.size.width / 2f, 35.5f * k - m.size.height / 2f))
    }
}
