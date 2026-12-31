package com.wildktv.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

data class KtvColorPalette(
    val isLight: Boolean,
    val bgDeep: Color,
    val bgMid: Color,
    val bgEnd: Color,
    val railBg: Color,
    val topBarBg: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val cardFocusedBg: Color,
    val borderSubtle: Color,
    val neonPink: Color,
    val neonCyan: Color,
    val gold: Color,
    val violet: Color,
    val green: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val usbBannerBg: Color,
    val successBannerBg: Color,
    val warnBannerBg: Color,
    val guideBannerBg: Color,
    val toastBg: Color,
    val focusHighlight: Color
)

private val DarkKtvPalette = KtvColorPalette(
    isLight = false,
    bgDeep = Color(0xFF090614),
    bgMid = Color(0xFF130B29),
    bgEnd = Color(0xFF0A1426),
    railBg = Color(0xFF0E091E),
    topBarBg = Color(0xEB110C22),
    surface = Color(0xFF141026),
    surfaceElevated = Color(0xFF1E1838),
    cardFocusedBg = Color(0xFF281F4D),
    borderSubtle = Color(0x18FFFFFF),
    neonPink = Color(0xFFFF2E93),
    neonCyan = Color(0xFF00E5FF),
    gold = Color(0xFFFFC93C),
    violet = Color(0xFF8B5CF6),
    green = Color(0xFF22C55E),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFF94A3B8),
    usbBannerBg = Color(0xFF0E2536),
    successBannerBg = Color(0xFF102A22),
    warnBannerBg = Color(0xFF332210),
    guideBannerBg = Color(0xFF102033),
    toastBg = Color(0xEE181230),
    focusHighlight = Color(0xFFFFEA00)
)

private val LightKtvPalette = KtvColorPalette(
    isLight = true,
    bgDeep = Color(0xFFF3F5FA),
    bgMid = Color(0xFFEEF2F9),
    bgEnd = Color(0xFFE7EEF8),
    railBg = Color(0xFFFFFFFF),
    topBarBg = Color(0xF5FFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFE9EEF6),
    cardFocusedBg = Color(0xFFFFF4E6),
    borderSubtle = Color(0x200F172A),
    neonPink = Color(0xFFE11D74),
    neonCyan = Color(0xFF0284C7),
    gold = Color(0xFFD97706),
    violet = Color(0xFF7C3AED),
    green = Color(0xFF16A34A),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    usbBannerBg = Color(0xFFE0F2FE),
    successBannerBg = Color(0xFFDCFCE7),
    warnBannerBg = Color(0xFFFEF3C7),
    guideBannerBg = Color(0xFFE0F2FE),
    toastBg = Color(0xF20F172A),
    focusHighlight = Color(0xFFEA580C)
)

private var activePalette by mutableStateOf(DarkKtvPalette)

val isKtvLightTheme: Boolean get() = activePalette.isLight
val KtvBgDeep: Color get() = activePalette.bgDeep
val KtvBgMid: Color get() = activePalette.bgMid
val KtvBgEnd: Color get() = activePalette.bgEnd
val KtvRailBg: Color get() = activePalette.railBg
val KtvTopBarBg: Color get() = activePalette.topBarBg
val KtvSurface: Color get() = activePalette.surface
val KtvSurfaceElevated: Color get() = activePalette.surfaceElevated
val KtvCardFocusedBg: Color get() = activePalette.cardFocusedBg
val KtvBorderSubtle: Color get() = activePalette.borderSubtle
val KtvNeonPink: Color get() = activePalette.neonPink
val KtvNeonCyan: Color get() = activePalette.neonCyan
val KtvGold: Color get() = activePalette.gold
val KtvViolet: Color get() = activePalette.violet
val KtvGreen: Color get() = activePalette.green
val KtvTextPrimary: Color get() = activePalette.textPrimary
val KtvTextSecondary: Color get() = activePalette.textSecondary
val KtvUsbBannerBg: Color get() = activePalette.usbBannerBg
val KtvSuccessBannerBg: Color get() = activePalette.successBannerBg
val KtvWarnBannerBg: Color get() = activePalette.warnBannerBg
val KtvGuideBannerBg: Color get() = activePalette.guideBannerBg
val KtvToastBg: Color get() = activePalette.toastBg
val KtvFocusHighlight: Color get() = activePalette.focusHighlight

private val WildKtvDarkScheme = darkColorScheme(
    primary = DarkKtvPalette.neonPink,
    secondary = DarkKtvPalette.neonCyan,
    tertiary = DarkKtvPalette.gold,
    background = DarkKtvPalette.bgDeep,
    surface = DarkKtvPalette.surface,
    surfaceVariant = DarkKtvPalette.surfaceElevated,
    onPrimary = Color.White,
    onSecondary = Color(0xFF04121D),
    onBackground = DarkKtvPalette.textPrimary,
    onSurface = DarkKtvPalette.textPrimary,
    onSurfaceVariant = DarkKtvPalette.textSecondary
)

private val WildKtvLightScheme = lightColorScheme(
    primary = LightKtvPalette.neonPink,
    secondary = LightKtvPalette.neonCyan,
    tertiary = LightKtvPalette.gold,
    background = LightKtvPalette.bgDeep,
    surface = LightKtvPalette.surface,
    surfaceVariant = LightKtvPalette.surfaceElevated,
    onPrimary = Color.White,
    onSecondary = Color.White,
    onBackground = LightKtvPalette.textPrimary,
    onSurface = LightKtvPalette.textPrimary,
    onSurfaceVariant = LightKtvPalette.textSecondary
)

@Composable
fun WildKtvTheme(
    isLightTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val target = if (isLightTheme) LightKtvPalette else DarkKtvPalette
    if (activePalette !== target) {
        activePalette = target
    }
    MaterialTheme(
        colorScheme = if (isLightTheme) WildKtvLightScheme else WildKtvDarkScheme,
        content = content
    )
}
