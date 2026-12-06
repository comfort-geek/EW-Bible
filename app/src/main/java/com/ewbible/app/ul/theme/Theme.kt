package com.ewbible.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.ewbible.app.data.preferences.AppPreferences

// Your app palette - NOT the default purple template
private val Gold = Color(0xFFC9A227)
private val GoldDark = Color(0xFF8A6D1A)

private val LightColorScheme = lightColorScheme(
    primary = Gold,
    secondary = GoldDark,
    tertiary = GoldDark,
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF5F5F5),
    onBackground = Color(0xFF1C1B1F),
    onSurface = Color(0xFF1C1B1F),
    onSurfaceVariant = Color(0xFF444444)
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

private val DarkColorScheme = darkColorScheme(
    primary = Gold,
    secondary = Color(0xFFD9B84A),
    tertiary = Color(0xFFD9B84A),
    background = Color(0xFF121212),
    surface = Color(0xFF1E1E1E),
    surfaceVariant = Color(0xFF2A2A2A),
    onBackground = Color(0xFFE6E1E5),
    onSurface = Color(0xFFE6E1E5),
    onSurfaceVariant = Color(0xFFB0B0B0)
)

/**
 * Reads the persisted app theme so Light, Sepia, and Dark selections update immediately.
 * Stored theme is the ONLY source - no isSystemInDarkTheme() fighting with it.
 */
@Composable
fun EWBibleTheme(
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val preferences = remember(context) {
        AppPreferences(context.applicationContext)
    }
    val storedTheme by preferences.appTheme.collectAsState(initial = "light")

    val colorScheme = when (storedTheme.lowercase()) {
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