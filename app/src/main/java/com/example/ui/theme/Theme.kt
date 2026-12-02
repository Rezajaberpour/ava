package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val StandardLightColorScheme = lightColorScheme(
    primary = DeepTeal,
    onPrimary = Color.White,
    primaryContainer = DeepTealContainer,
    onPrimaryContainer = OnDeepTealContainer,
    secondary = WarmAmber,
    onSecondary = Color.White,
    secondaryContainer = WarmAmberContainer,
    onSecondaryContainer = OnWarmAmberContainer,
    tertiary = SoftSage,
    onTertiary = Color.White,
    tertiaryContainer = SoftSageContainer,
    onTertiaryContainer = OnSoftSageContainer,
    background = IvoryBackground,
    onBackground = InkPrimary,
    surface = IvorySurface,
    onSurface = InkPrimary,
    surfaceVariant = IvorySurfaceVariant,
    onSurfaceVariant = InkSecondary,
    outline = SubtleOutline,
)

private val StandardDarkColorScheme = darkColorScheme(
    primary = DarkTeal,
    onPrimary = Color(0xFF002022),
    primaryContainer = DarkTealContainer,
    onPrimaryContainer = Color(0xFFBDF5F2),
    secondary = DarkAmber,
    onSecondary = Color(0xFF331D00),
    secondaryContainer = DarkAmberContainer,
    onSecondaryContainer = Color(0xFFFFE5B4),
    tertiary = Color(0xFF6EE7B7),
    onTertiary = Color(0xFF00291D),
    background = DarkBackground,
    onBackground = DarkInk,
    surface = DarkSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkInkSecondary,
    outline = Color(0xFF3A4C52),
)

private val HighContrastLightScheme = lightColorScheme(
    primary = HcLightPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6EEF2),
    onPrimaryContainer = Color.Black,
    secondary = HcLightSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFEDD5),
    onSecondaryContainer = Color.Black,
    background = HcLightBackground,
    onBackground = HcLightInk,
    surface = HcLightSurface,
    onSurface = HcLightInk,
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color.Black,
    outline = Color(0xFF0F172A),
)

private val HighContrastDarkScheme = darkColorScheme(
    primary = HcDarkPrimary,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF332B00),
    onPrimaryContainer = HcDarkPrimary,
    secondary = HcDarkSecondary,
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF0C2D48),
    onSecondaryContainer = Color.White,
    background = HcDarkBackground,
    onBackground = HcDarkInk,
    surface = HcDarkSurface,
    onSurface = HcDarkInk,
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color.White,
    outline = HcDarkPrimary,
)

val AvaShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val LocalHighContrastMode = staticCompositionLocalOf { false }

@Composable
fun AvaTaskTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    highContrast: Boolean = false,
    largeTextScale: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        highContrast && darkTheme -> HighContrastDarkScheme
        highContrast && !darkTheme -> HighContrastLightScheme
        darkTheme -> StandardDarkColorScheme
        else -> StandardLightColorScheme
    }

    CompositionLocalProvider(LocalHighContrastMode provides highContrast) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = createAvaTypography(largeTextScale),
            shapes = AvaShapes,
            content = content,
        )
    }
}
