package com.opennote.canvas.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AppColors = lightColorScheme(
    primary = Color(0xFF1F5F8B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E8F5),
    onPrimaryContainer = Color(0xFF0B2B40),
    secondary = Color(0xFF4A6572),
    onSecondary = Color.White,
    background = Color(0xFFF7F5F0),
    onBackground = Color(0xFF1F2937),
    surface = Color.White,
    onSurface = Color(0xFF1F2937),
    surfaceVariant = Color(0xFFEDE9E0),
    onSurfaceVariant = Color(0xFF4B5563),
    error = Color(0xFFB91C1C),
)

@Composable
fun CanvasTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AppColors, content = content)
}
