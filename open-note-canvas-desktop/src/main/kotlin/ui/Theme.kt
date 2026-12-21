package ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val InkBlue = Color(0xFF2563EB)
val InkSlate = Color(0xFF0F172A)
val PanelBg = Color(0xFFF8FAFC)
val PanelBorder = Color(0xFFE2E8F0)
val CanvasBg = Color(0xFFEEF1F5)
val AccentTeal = Color(0xFF0D9488)
val DangerRed = Color(0xFFDC2626)
val MutedText = Color(0xFF64748B)
val SoftBlueBg = Color(0xFFEFF6FF)
val SoftGreenBg = Color(0xFFECFDF5)
val SoftRedBg = Color(0xFFFEF2F2)
val SoftAmberBg = Color(0xFFFFFBEB)
val GreenText = Color(0xFF166534)
val AmberText = Color(0xFF92400E)
val RedText = Color(0xFF991B1B)

@Composable
fun OpenNoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = InkBlue,
            onPrimary = Color.White,
            secondary = AccentTeal,
            onSecondary = Color.White,
            background = PanelBg,
            onBackground = InkSlate,
            surface = Color.White,
            onSurface = InkSlate,
            surfaceVariant = Color(0xFFF1F5F9),
            onSurfaceVariant = Color(0xFF475569),
            outline = PanelBorder,
            error = DangerRed,
        ),
        content = content,
    )
}

object UiPalette {
    val penColors = listOf("#FF1F2937", "#FFDC2626", "#FF2563EB", "#FF16A34A", "#FFEA580C", "#FF7C3AED")
    val stickyColors = listOf("#FFFFF3A8", "#FFFBCFE8", "#FFBBF7D0", "#FFBFDBFE", "#FFFED7AA")
    val shapeColors = listOf("#FF2563EB", "#FFDC2626", "#FF16A34A", "#FF1F2937", "#FFEA580C")
    val highlightColors = listOf("#FFFFF59D", "#FFC8E6C9", "#FFBBDEFB", "#FFF8BBD0")
}
