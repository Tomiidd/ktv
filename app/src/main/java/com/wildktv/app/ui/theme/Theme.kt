package com.wildktv.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val KtvBgDeep = Color(0xFF090614)
val KtvSurface = Color(0xFF141026)
val KtvSurfaceElevated = Color(0xFF1E1838)
val KtvNeonPink = Color(0xFFFF2E93)
val KtvNeonCyan = Color(0xFF00E5FF)
val KtvGold = Color(0xFFFFC93C)
val KtvViolet = Color(0xFF8B5CF6)
val KtvGreen = Color(0xFF22C55E)
val KtvTextPrimary = Color(0xFFF8FAFC)
val KtvTextSecondary = Color(0xFF94A3B8)

private val WildKtvDarkScheme = darkColorScheme(
    primary = KtvNeonPink,
    secondary = KtvNeonCyan,
    tertiary = KtvGold,
    background = KtvBgDeep,
    surface = KtvSurface,
    surfaceVariant = KtvSurfaceElevated,
    onPrimary = Color.White,
    onSecondary = Color(0xFF04121D),
    onBackground = KtvTextPrimary,
    onSurface = KtvTextPrimary,
    onSurfaceVariant = KtvTextSecondary
)

@Composable
fun WildKtvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WildKtvDarkScheme,
        content = content
    )
}
