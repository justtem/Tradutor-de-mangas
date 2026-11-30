package com.mangalivetranslator.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val AmoledBlack = Color(0xFF000000)
val SurfaceDark = Color(0xFF0E0E12)
val SurfaceCard = Color(0xFF17171E)
val SurfaceBorder = Color(0xFF282834)
val CoralAccent = Color(0xFFFF6B4A)
val TextPrimary = Color(0xFFF4F4F6)
val TextMuted = Color(0xFFA0A0B0)
val SuccessGreen = Color(0xFF22C55E)
val WarningAmber = Color(0xFFF59E0B)
val ErrorRed = Color(0xFFEF4444)

private val AppDarkColorScheme = darkColorScheme(
    primary = CoralAccent,
    onPrimary = Color(0xFF140805),
    secondary = Color(0xFF4ADE80),
    onSecondary = Color(0xFF052010),
    background = AmoledBlack,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = TextMuted,
    outline = SurfaceBorder,
    error = ErrorRed,
    onError = Color.White,
)

@Composable
fun MangaLiveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppDarkColorScheme,
        content = content,
    )
}
