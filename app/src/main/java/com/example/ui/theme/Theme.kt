package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

@Immutable
data class LabSemanticColors(
    val cyan: Color,
    val indigo: Color,
    val amber: Color,
    val emerald: Color,
    val coral: Color,
    val codeBg: Color,
    val codeText: Color,
    val mutedText: Color
)

val LocalLabColors = staticCompositionLocalOf {
    LabSemanticColors(
        cyan = CyanBright,
        indigo = IndigoBright,
        amber = AmberBright,
        emerald = EmeraldBright,
        coral = CoralBright,
        codeBg = Color(0xFF070C17),
        codeText = Color(0xFFE2E8F0),
        mutedText = SlateTextMuted
    )
}

private val DarkColorScheme = darkColorScheme(
    primary = CyanBright,
    onPrimary = ObsidianBg,
    primaryContainer = Color(0xFF0E3A4A),
    onPrimaryContainer = CyanBright,
    secondary = IndigoBright,
    onSecondary = ObsidianBg,
    secondaryContainer = Color(0xFF1F2752),
    onSecondaryContainer = IndigoBright,
    tertiary = AmberBright,
    onTertiary = ObsidianBg,
    background = ObsidianBg,
    onBackground = SlateTextLight,
    surface = ObsidianSurface,
    onSurface = SlateTextLight,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = SlateTextMuted,
    outline = ObsidianOutline,
    error = CoralBright,
    onError = ObsidianBg
)

private val LightColorScheme = lightColorScheme(
    primary = CyanDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFFAFE),
    onPrimaryContainer = Color(0xFF0E7490),
    secondary = IndigoDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0E7FF),
    onSecondaryContainer = Color(0xFF3730A3),
    tertiary = AmberDeep,
    onTertiary = Color.White,
    background = AlabasterBg,
    onBackground = SlateTextDark,
    surface = AlabasterSurface,
    onSurface = SlateTextDark,
    surfaceVariant = AlabasterSurfaceVariant,
    onSurfaceVariant = SlateTextDarkMuted,
    outline = AlabasterOutline,
    error = CoralDeep,
    onError = Color.White
)

private val LabShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun AiLabTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val semanticColors = if (darkTheme) {
        LabSemanticColors(
            cyan = CyanBright,
            indigo = IndigoBright,
            amber = AmberBright,
            emerald = EmeraldBright,
            coral = CoralBright,
            codeBg = Color(0xFF060A14),
            codeText = Color(0xFFE2E8F0),
            mutedText = SlateTextMuted
        )
    } else {
        LabSemanticColors(
            cyan = CyanDeep,
            indigo = IndigoDeep,
            amber = AmberDeep,
            emerald = EmeraldDeep,
            coral = CoralDeep,
            codeBg = Color(0xFF0F172A),
            codeText = Color(0xFFF1F5F9),
            mutedText = SlateTextDarkMuted
        )
    }

    CompositionLocalProvider(LocalLabColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = LabTypography,
            shapes = LabShapes,
            content = content
        )
    }
}
