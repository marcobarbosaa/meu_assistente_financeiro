package br.com.assistentefinanceiro.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Tokens do DESIGN.md.
private val Ink = Color(0xFF101416)
private val Paper = Color(0xFFF4F6F5)
private val Fill = Color(0xFF176B63)

private val DarkColors = darkColorScheme(
    background = Ink,
    onBackground = Paper,
    surface = Color(0xFF191F22),
    onSurface = Paper,
    onSurfaceVariant = Color(0xFF929DA3),
    primary = Color(0xFF73E2AE),
    onPrimary = Ink,
    primaryContainer = Fill,
    onPrimaryContainer = Paper,
    error = Color(0xFFF07178),
    onError = Ink,
    tertiary = Color(0xFFF2C46D),
    onTertiary = Ink,
    outlineVariant = Color(0xFF2A3235),
)

private val LightColors = lightColorScheme(
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    onSurfaceVariant = Color(0xFF53606A),
    primary = Fill,
    onPrimary = Color.White,
    primaryContainer = Fill,
    onPrimaryContainer = Paper,
    error = Color(0xFFB3261E),
    onError = Color.White,
    tertiary = Color(0xFF855400),
    onTertiary = Color.White,
    outlineVariant = Color(0xFFD5DCDA),
)

// "tnum": algarismos de largura igual, para alinhar valores.
private fun style(size: Int, weight: FontWeight) = TextStyle(
    fontSize = size.sp,
    lineHeight = (size * 1.35).sp,
    fontWeight = weight,
    fontFeatureSettings = "tnum",
)

private val AppTypography = Typography(
    displayMedium = style(44, FontWeight.Bold),
    titleLarge = style(22, FontWeight.Bold),
    titleMedium = style(16, FontWeight.Bold),
    bodyLarge = style(15, FontWeight.Medium),
    bodyMedium = style(13, FontWeight.Medium),
    labelMedium = style(12, FontWeight.Medium),
)

@Composable
fun AssistantTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
