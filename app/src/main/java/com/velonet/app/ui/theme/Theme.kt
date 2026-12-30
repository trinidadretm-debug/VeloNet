package com.velonet.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.velonet.app.domain.model.ThemeMode

/** Paleta tomada de la maqueta de diseño (fondo azul-negro #0B0F1A, acentos cian/violeta y verde/amarillo). */
@Immutable
data class VeloColors(
    val background: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val border: Color,
    val text: Color,
    val textSoft: Color,
    val textMuted: Color,
    val textDisabled: Color,
    val navBackground: Color,
    val cyan: Color,
    val cyanLight: Color,
    val violet: Color,
    val green: Color,
    val greenLight: Color,
    val yellow: Color,
    val red: Color,
    val downloadBg: Color,
    val downloadBorder: Color,
    val uploadBg: Color,
    val uploadBorder: Color,
    val dangerBg: Color,
    val dangerBorder: Color,
    val warnBg: Color,
    val gaugeTrack: Color,
    val onAccent: Color,
) {
    val downloadBrush: Brush get() = Brush.linearGradient(listOf(cyan, violet))
    val uploadBrush: Brush get() = Brush.linearGradient(listOf(green, yellow))
    val downloadColors: List<Color> get() = listOf(cyan, violet)
    val uploadColors: List<Color> get() = listOf(green, yellow)
}

val DarkVelo = VeloColors(
    background = Color(0xFF0B0F1A),
    surface = Color(0xFF111727),
    surfaceAlt = Color(0xFF141A2A),
    border = Color(0xFF1E263A),
    text = Color(0xFFE6EAF2),
    textSoft = Color(0xFFC9D1E3),
    textMuted = Color(0xFF8B93A7),
    textDisabled = Color(0xFF4A5370),
    navBackground = Color(0xFF0E1322),
    cyan = Color(0xFF22D3EE),
    cyanLight = Color(0xFF67E8F9),
    violet = Color(0xFF8B5CF6),
    green = Color(0xFF34D399),
    greenLight = Color(0xFF6EE7B7),
    yellow = Color(0xFFFACC15),
    red = Color(0xFFFB7185),
    downloadBg = Color(0xFF102A33),
    downloadBorder = Color(0xFF1B4A57),
    uploadBg = Color(0xFF13281C),
    uploadBorder = Color(0xFF22513A),
    dangerBg = Color(0xFF1E1219),
    dangerBorder = Color(0xFF3A2430),
    warnBg = Color(0xFF2A2410),
    gaugeTrack = Color(0xFF1A2133),
    onAccent = Color(0xFF06222A),
)

val LightVelo = VeloColors(
    background = Color(0xFFF4F6FB),
    surface = Color(0xFFFFFFFF),
    surfaceAlt = Color(0xFFEDF1F8),
    border = Color(0xFFDCE2EE),
    text = Color(0xFF0B0F1A),
    textSoft = Color(0xFF2B3347),
    textMuted = Color(0xFF5B647A),
    textDisabled = Color(0xFFA3AABB),
    navBackground = Color(0xFFFFFFFF),
    cyan = Color(0xFF0891B2),
    cyanLight = Color(0xFF0E7490),
    violet = Color(0xFF7C3AED),
    green = Color(0xFF059669),
    greenLight = Color(0xFF047857),
    yellow = Color(0xFFCA8A04),
    red = Color(0xFFE11D48),
    downloadBg = Color(0xFFE6F7FB),
    downloadBorder = Color(0xFFB5E3EE),
    uploadBg = Color(0xFFE7F7EF),
    uploadBorder = Color(0xFFB4E2CA),
    dangerBg = Color(0xFFFDECEF),
    dangerBorder = Color(0xFFF6C4CF),
    warnBg = Color(0xFFFEF6DA),
    gaugeTrack = Color(0xFFE3E8F2),
    onAccent = Color(0xFFFFFFFF),
)

val LocalVeloColors = staticCompositionLocalOf { DarkVelo }

/** Fuente monoespaciada para cifras: los números no "bailan" al cambiar. */
val MonoFamily = FontFamily.Monospace

object VeloType {
    val bigNumber = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 44.sp)
    val number = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp)
    val smallNumber = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    val title = TextStyle(fontWeight = FontWeight.Bold, fontSize = 24.sp, letterSpacing = (-0.5).sp)
    val label = TextStyle(fontSize = 12.sp)
    val caption = TextStyle(fontSize = 11.sp)
}

/** true si con este ajuste la app se dibuja en oscuro. */
@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun VeloNetTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = mode.isDark()
    val velo = if (dark) DarkVelo else LightVelo
    val scheme = if (dark) {
        darkColorScheme(
            primary = velo.cyan, onPrimary = velo.onAccent, secondary = velo.green,
            background = velo.background, onBackground = velo.text,
            surface = velo.surface, onSurface = velo.text, surfaceVariant = velo.surfaceAlt,
            onSurfaceVariant = velo.textMuted, outline = velo.border, error = velo.red,
            surfaceContainer = velo.surface, surfaceContainerHigh = velo.surfaceAlt,
            surfaceContainerHighest = velo.surfaceAlt, surfaceContainerLow = velo.surface,
        )
    } else {
        lightColorScheme(
            primary = velo.cyan, onPrimary = velo.onAccent, secondary = velo.green,
            background = velo.background, onBackground = velo.text,
            surface = velo.surface, onSurface = velo.text, surfaceVariant = velo.surfaceAlt,
            onSurfaceVariant = velo.textMuted, outline = velo.border, error = velo.red,
            surfaceContainer = velo.surface, surfaceContainerHigh = velo.surfaceAlt,
            surfaceContainerHighest = velo.surfaceAlt, surfaceContainerLow = velo.surface,
        )
    }
    CompositionLocalProvider(LocalVeloColors provides velo) {
        MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
    }
}

object Velo {
    val colors: VeloColors
        @Composable get() = LocalVeloColors.current
}
