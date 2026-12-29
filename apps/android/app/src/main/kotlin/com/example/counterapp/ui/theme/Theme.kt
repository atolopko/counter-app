package com.example.counterapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    secondary = Color(0xFFCCC2DC),
    tertiary = Color(0xFFEFB8C8)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF6750A4),
    secondary = Color(0xFF625b71),
    tertiary = Color(0xFF7D5260)
)

/**
 * Stable, accessible colors for counter goals used consistently across expanded
 * HomeScreen cards and HistoryScreen chart goal lines on both light and dark themes.
 */
object GoalColors {
    val Daily: Color = Color(0xFF0D9488)
    val Weekly: Color = Color(0xFF1E88E5)
    val Monthly: Color = Color(0xFFD97706)
    val Yearly: Color = Color(0xFFA855F7)
}

@Composable
fun CounterAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
