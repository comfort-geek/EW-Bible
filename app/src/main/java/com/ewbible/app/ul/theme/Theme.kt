package com.ewbible.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.ewbible.app.data.preferences.AppPreferences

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

/**
 * Reads the persisted app theme so existing EWBibleTheme call sites continue
 * to work while Light, Sepia, and Dark selections update immediately.
 */
@Composable
fun EWBibleTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    @Suppress("UNUSED_VARIABLE")
    val keepApiCompatible = dynamicColor
    val context = LocalContext.current
    val preferences = androidx.compose.runtime.remember(context) {
        AppPreferences(context.applicationContext)
    }
    val storedTheme by preferences.appTheme.collectAsState(
        initial = if (darkTheme) "dark" else "light"
    )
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
