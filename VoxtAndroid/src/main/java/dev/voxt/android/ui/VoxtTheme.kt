package dev.voxt.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class VoxtTokens(
    val bg: Color, val sidebar: Color, val subtle: Color, val hover: Color,
    val pressed: Color, val line: Color, val text: Color, val text2: Color, val text3: Color,
    val ink: Color, val onInk: Color, val accent: Color, val accentInk: Color, val onAccent: Color,
    val record: Color,
    val overlayFace: Color = Color(0xFF16161A),
    val overlayCard: Color = Color(0xFF242429),
    val overlayLine: Color = Color(0x1FFFFFFF),
    val controlRadius: Dp = 8.dp, val cardRadius: Dp = 12.dp, val hairline: Dp = 1.dp,
)

val LightVoxtTokens = VoxtTokens(
    bg = Color(0xFFFFFFFF), sidebar = Color(0xFFF7F7F7), subtle = Color(0xFFF7F7F7),
    hover = Color(0xFFF2F2F2), pressed = Color(0xFFEBEBEB), line = Color(0xFFEBEBEB),
    text = Color(0xFF111111), text2 = Color(0xFF6E6E6E), text3 = Color(0xFFA3A3A3),
    ink = Color(0xFF111111), onInk = Color(0xFFFFFFFF), accent = Color(0xFF0D9384),
    accentInk = Color(0xFF0B786C), onAccent = Color.White, record = Color(0xFFEB5230),
)
val DarkVoxtTokens = VoxtTokens(
    bg = Color(0xFF151515), sidebar = Color(0xFF1C1C1C), subtle = Color(0xFF1C1C1C),
    hover = Color(0xFF232323), pressed = Color(0xFF2B2B2B), line = Color(0xFF353535),
    text = Color(0xFFF2F2F2), text2 = Color(0xFFA3A3A3), text3 = Color(0xFF6B6B6B),
    ink = Color(0xFFF2F2F2), onInk = Color(0xFF151515), accent = Color(0xFF2BB3A3),
    accentInk = Color(0xFF2BB3A3), onAccent = Color(0xFF06201C), record = Color(0xFFFF6B47),
)
val LocalVoxtTokens = staticCompositionLocalOf { LightVoxtTokens }

@Composable
fun VoxtTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val tokens = if (darkTheme) DarkVoxtTokens else LightVoxtTokens
    val colors = (if (darkTheme) darkColorScheme() else lightColorScheme()).copy(
        primary = tokens.accent, onPrimary = tokens.onAccent,
        primaryContainer = tokens.accent.copy(alpha = 0.12f), onPrimaryContainer = tokens.accentInk,
        secondary = tokens.text2, onSecondary = tokens.bg,
        secondaryContainer = tokens.pressed, onSecondaryContainer = tokens.text,
        tertiary = tokens.accent, onTertiary = tokens.onAccent,
        background = tokens.bg, onBackground = tokens.text,
        surface = tokens.bg, onSurface = tokens.text, surfaceVariant = tokens.subtle,
        onSurfaceVariant = tokens.text2, surfaceTint = Color.Transparent,
        surfaceContainerLowest = tokens.bg, surfaceContainerLow = tokens.subtle,
        surfaceContainer = tokens.subtle, surfaceContainerHigh = tokens.hover,
        surfaceContainerHighest = tokens.pressed, surfaceBright = tokens.bg, surfaceDim = tokens.subtle,
        outline = tokens.line, outlineVariant = tokens.line,
        error = tokens.record, onError = Color.White,
        errorContainer = tokens.record.copy(alpha = 0.12f), onErrorContainer = tokens.record,
        inverseSurface = tokens.ink, inverseOnSurface = tokens.onInk,
    )
    val control = RoundedCornerShape(tokens.controlRadius)
    val card = RoundedCornerShape(tokens.cardRadius)
    CompositionLocalProvider(LocalVoxtTokens provides tokens) {
        MaterialTheme(
            colorScheme = colors,
            shapes = Shapes(extraSmall = control, small = control, medium = card, large = card, extraLarge = card),
            typography = Typography(
                headlineSmall = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
                titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
                titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
                bodyLarge = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
                bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
                bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
                labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
                labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
            ),
            content = content,
        )
    }
}
