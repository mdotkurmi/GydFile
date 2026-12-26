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

/**
 * Gyd Thread, the family look (Version 2): near-black background, raised cards with a thin border,
 * soft white text and GydFile's blue as the accent. The same palette is in every Gyd app.
 */
object GydThread {
    val Background = Color(0xFF0F1012)
    val Card = Color(0xFF1A1C20)
    val CardHigh = Color(0xFF22252A)
    val Border = Color(0xFF2C2F35)
    val Text = Color(0xFFF1F2F4)
    val Muted = Color(0xFFA3A9B3)
    val File = Color(0xFF6E9BFF)
}

private val Dark = darkColorScheme(
    primary = GydThread.File, onPrimary = GydThread.Background,
    primaryContainer = Color(0xFF1E2A45), onPrimaryContainer = GydThread.Text,
    secondary = Color(0xFF4FD1AE), onSecondary = Color(0xFF00382B),
    background = GydThread.Background, onBackground = GydThread.Text,
    surface = GydThread.Background, onSurface = GydThread.Text,
    surfaceVariant = GydThread.Card, onSurfaceVariant = GydThread.Muted,
    surfaceContainer = GydThread.Card, surfaceContainerHigh = GydThread.CardHigh, surfaceContainerLow = Color(0xFF15171A),
    surfaceContainerLowest = GydThread.Background, surfaceContainerHighest = Color(0xFF2A2D33),
    outline = GydThread.Border, outlineVariant = Color(0xFF24272C),
    error = Color(0xFFFF9A6B),
)

@Composable
fun GydTheme(content: @Composable () -> Unit) {
    // Version 2: GydFile is always in the family's dark Gyd Thread look.
    val dark = true
    val g = if (dark) GydColors(Color(0xFF4FD1AE), Color(0xFF103A30), Color(0xFFFF9A6B), Color(0xFF40210F), Color(0xFF1E2A45), GydThread.Muted, GydThread.Border)
    else GydColors(Color(0xFF0B7D62), Color(0xFFDFF5EE), Color(0xFFC4501D), Color(0xFFFDE9DF), Color(0xFFE6EDFF), Color(0xFF545C70), Color(0xFFDFE3EC))
    val base = Typography()
    val type = base.copy(
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 22.sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 30.sp),
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalGyd provides g) {
        val view = androidx.compose.ui.platform.LocalView.current
        if (!view.isInEditMode) androidx.compose.runtime.SideEffect {
            (view.context as? android.app.Activity)?.window?.let { w ->
                androidx.core.view.WindowCompat.getInsetsController(w, view).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = type, content = content)
    }
}
