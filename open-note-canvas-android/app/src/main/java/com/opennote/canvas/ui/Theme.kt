package com.opennote.canvas.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AppColors = lightColorScheme(
    primary = Color(0xFF1F6A58),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6EDE4),
    onPrimaryContainer = Color(0xFF0D3A2F),
    inversePrimary = Color(0xFF8FD3C2),
    secondary = Color(0xFF5D6F63),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE8DF),
    onSecondaryContainer = Color(0xFF1B2A21),
    tertiary = Color(0xFF8A6636),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF4E3C4),
    onTertiaryContainer = Color(0xFF3B2A12),
    background = Color(0xFFFEF7E2),
    onBackground = Color(0xFF352E25),
    surface = Color(0xFFFFFCF3),
    onSurface = Color(0xFF352E25),
    surfaceVariant = Color(0xFFEFE8D4),
    onSurfaceVariant = Color(0xFF6B6052),
    surfaceTint = Color(0xFF1F6A58),
    inverseSurface = Color(0xFF3A332A),
    inverseOnSurface = Color(0xFFF8F1E0),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFF8A7F6F),
    outlineVariant = Color(0xFFD8CFBD),
    scrim = Color.Black,
    surfaceBright = Color(0xFFFFFCF3),
    surfaceDim = Color(0xFFEDE4CE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFCF8EC),
    surfaceContainer = Color(0xFFF8F2E3),
    surfaceContainerHigh = Color(0xFFF2EBD9),
    surfaceContainerHighest = Color(0xFFECE4D0),
)

@Composable
fun CanvasTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AppColors, content = content)
}
