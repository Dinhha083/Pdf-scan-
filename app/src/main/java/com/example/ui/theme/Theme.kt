package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = PrecisionTeal,
    onPrimary = Color.White,
    primaryContainer = PrecisionTealLight,
    onPrimaryContainer = InkNavy,
    secondary = CobaltVector,
    onSecondary = Color.White,
    tertiary = AmberTable,
    onTertiary = Color.White,
    background = PaperCream,
    onBackground = InkCharcoal,
    surface = PaperCard,
    onSurface = InkCharcoal,
    surfaceVariant = PaperSubtle,
    onSurfaceVariant = InkMuted,
    outline = BorderHairline,
    error = ErrorCrimson
)

private val DarkColors = darkColorScheme(
    primary = PrecisionTealDark,
    onPrimary = InkNavy,
    primaryContainer = SlateSurface,
    onPrimaryContainer = PrecisionTealLight,
    secondary = Color(0xFF60A5FA),
    onSecondary = InkNavy,
    tertiary = Color(0xFFFBBF24),
    onTertiary = InkNavy,
    background = Color(0xFF090E1A),
    onBackground = Color(0xFFF1F5F9),
    surface = InkNavy,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = SlateSurface,
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF334155),
    error = Color(0xFFF87171)
)

@Composable
fun RepliGoOcrTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
