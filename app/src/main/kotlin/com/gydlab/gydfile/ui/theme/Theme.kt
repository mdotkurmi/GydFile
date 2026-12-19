package com.gydlab.gydfile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class GydColors(val ok: Color, val okSoft: Color, val warn: Color, val warnSoft: Color, val priSoft: Color, val muted: Color, val line: Color)

val LocalGyd = staticCompositionLocalOf { GydColors(Color.Green, Color.Green, Color.Red, Color.Red, Color.Blue, Color.Gray, Color.LightGray) }

private val Light = lightColorScheme(
    primary = Color(0xFF1E5EFF), onPrimary = Color.White,
    primaryContainer = Color(0xFFE6EDFF), onPrimaryContainer = Color(0xFF0B1F66),
    secondary = Color(0xFF0B7D62), onSecondary = Color.White,
    background = Color(0xFFF3F5FA), onBackground = Color(0xFF111522),
    surface = Color(0xFFF3F5FA), onSurface = Color(0xFF111522),
    surfaceVariant = Color(0xFFFFFFFF), onSurfaceVariant = Color(0xFF545C70),
    surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFFFFFF),
    outline = Color(0xFFDFE3EC), outlineVariant = Color(0xFFDFE3EC),
    error = Color(0xFFC4501D),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8FB0FF), onPrimary = Color(0xFF0B1533),
    primaryContainer = Color(0xFF1C2A52), onPrimaryContainer = Color(0xFFDCE5FF),
    secondary = Color(0xFF4FD1AE), onSecondary = Color(0xFF00382B),
    background = Color(0xFF0E1322), onBackground = Color(0xFFE9EDF7),
    surface = Color(0xFF0E1322), onSurface = Color(0xFFE9EDF7),
    surfaceVariant = Color(0xFF181F33), onSurfaceVariant = Color(0xFFA3ABC0),
    surfaceContainer = Color(0xFF181F33), surfaceContainerHigh = Color(0xFF1E2640), surfaceContainerLow = Color(0xFF151B2D),
    outline = Color(0xFF283149), outlineVariant = Color(0xFF283149),
    error = Color(0xFFFF9A6B),
)

@Composable
fun GydTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val g = if (dark) GydColors(Color(0xFF4FD1AE), Color(0xFF103A30), Color(0xFFFF9A6B), Color(0xFF40210F), Color(0xFF1C2A52), Color(0xFFA3ABC0), Color(0xFF283149))
    else GydColors(Color(0xFF0B7D62), Color(0xFFDFF5EE), Color(0xFFC4501D), Color(0xFFFDE9DF), Color(0xFFE6EDFF), Color(0xFF545C70), Color(0xFFDFE3EC))
    val base = Typography()
    val type = base.copy(
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 22.sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 30.sp),
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalGyd provides g) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = type, content = content)
    }
}
