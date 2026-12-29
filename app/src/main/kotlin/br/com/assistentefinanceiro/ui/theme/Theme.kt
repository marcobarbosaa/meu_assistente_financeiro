package br.com.assistentefinanceiro.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.assistentefinanceiro.R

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
    outline = Color(0xFF929DA3),
    surfaceVariant = Color(0xFF191F22),
    surfaceContainerLow = Color(0xFF191F22),
    surfaceContainer = Color(0xFF191F22),
    surfaceContainerHigh = Color(0xFF191F22),
    surfaceContainerHighest = Color(0xFF2A3235),
    secondaryContainer = Color(0xFF2A3235),
    onSecondaryContainer = Paper,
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
    outline = Color(0xFF53606A),
    surfaceVariant = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE6EBE9),
    secondaryContainer = Color(0xFFE6EBE9),
    onSecondaryContainer = Ink,
)

// Fonte variável: cada peso é um ajuste do eixo "wght" do mesmo arquivo.
@OptIn(ExperimentalTextApi::class)
private fun manrope(weight: FontWeight) =
    Font(R.font.manrope, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

private val Manrope = FontFamily(manrope(FontWeight.Medium), manrope(FontWeight.SemiBold), manrope(FontWeight.Bold))

// "tnum": algarismos de largura igual, para alinhar valores.
private fun style(size: Int, weight: FontWeight) = TextStyle(
    fontFamily = Manrope,
    fontSize = size.sp,
    lineHeight = (size * 1.35).sp,
    fontWeight = weight,
    fontFeatureSettings = "tnum",
)

private val AppTypography = Typography(
    displayMedium = style(44, FontWeight.Bold),
    headlineSmall = style(22, FontWeight.Bold),
    titleLarge = style(22, FontWeight.Bold),
    titleMedium = style(16, FontWeight.Bold),
    titleSmall = style(15, FontWeight.Bold),
    bodyLarge = style(15, FontWeight.Medium),
    bodyMedium = style(13, FontWeight.Medium),
    bodySmall = style(13, FontWeight.Medium),
    labelLarge = style(13, FontWeight.Bold),
    labelMedium = style(12, FontWeight.Medium),
    labelSmall = style(12, FontWeight.Medium),
)

@Composable
fun AssistantTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AppTypography,
        // Raios do DESIGN.md: 8 dp em controles, 16 dp em folhas e diálogos.
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(8.dp),
            medium = RoundedCornerShape(8.dp),
            large = RoundedCornerShape(16.dp),
            extraLarge = RoundedCornerShape(16.dp),
        ),
        content = content,
    )
}
