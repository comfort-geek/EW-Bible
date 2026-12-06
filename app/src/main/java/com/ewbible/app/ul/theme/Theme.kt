package com.ewbible.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = Purple80,
    secondary = PurpleGrey80,
    tertiary = Pink80,
    background = Color(0xFF121212),
    surface = Color(0xFF1E1E1E),
    onBackground = Color(0xFFE6E1E5),
    onSurface = Color(0xFFE6E1E5)
)

private val LightColorScheme = lightColorScheme(
    primary = Purple40,
    secondary = PurpleGrey40,
    tertiary = Pink40,
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1C1B1F),
    onSurface = Color(0xFF1C1B1F)
)

private val SepiaColorScheme = lightColorScheme(
    primary = Color(0xFF72552D),
    secondary = Color(0xFF80663F),
    tertiary = Color(0xFF8A6442),
    background = Color(0xFFF5E6C8),
    surface = Color(0xFFFFF8E8),
    surfaceVariant = Color(0xFFEAD9B8),
    onBackground = Color(0xFF332719),
    onSurface = Color(0xFF332719),
    onSurfaceVariant = Color(0xFF4F3D28)
)

@Composable
fun EWBibleTheme(
    theme: String = "light",
    content: @Composable () -> Unit
) {
    val colorScheme = when (theme.lowercase()) {
        "dark" -> DarkColorScheme
        "sepia" -> SepiaColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
