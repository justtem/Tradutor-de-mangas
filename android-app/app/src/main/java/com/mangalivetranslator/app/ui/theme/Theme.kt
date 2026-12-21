package com.mangalivetranslator.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

enum class AppSpace(val id: String) {
    MANGA("manga"),
    HQ("hq"),
    ;

    companion object {
        fun fromId(raw: String?): AppSpace =
            entries.firstOrNull { it.id == raw } ?: MANGA
    }
}

// ---------- Manga Live Palette (Laranja + Preto AMOLED + Branco) ----------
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

// ---------- HQ Reader Palette (Verde Escuro + Preto AMOLED + Branco) ----------
val HqSurfaceDark = Color(0xFF090E0B)
val HqSurfaceCard = Color(0xFF101914)
val HqSurfaceElevated = Color(0xFF15221B)
val HqSurfaceBorder = Color(0xFF1E3026)
val HqBorderStrong = Color(0xFF284234)
val HqGreenPrimary = Color(0xFF14532D)
val HqGreenAccent = Color(0xFF1F8A52)
val HqGreenBright = Color(0xFF2EA868)
val HqTextPrimary = Color(0xFFF4F7F5)
val HqTextMuted = Color(0xFF97AAA0)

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

private val HqDarkColorScheme = darkColorScheme(
    primary = HqGreenAccent,
    onPrimary = HqTextPrimary,
    secondary = HqGreenBright,
    onSecondary = Color(0xFF051A0D),
    background = AmoledBlack,
    onBackground = HqTextPrimary,
    surface = HqSurfaceDark,
    onSurface = HqTextPrimary,
    surfaceVariant = HqSurfaceCard,
    onSurfaceVariant = HqTextMuted,
    outline = HqSurfaceBorder,
    error = ErrorRed,
    onError = Color.White,
)

@Composable
fun MangaLiveTheme(
    space: AppSpace = AppSpace.MANGA,
    content: @Composable () -> Unit,
) {
    val scheme = when (space) {
        AppSpace.MANGA -> AppDarkColorScheme
        AppSpace.HQ -> HqDarkColorScheme
    }
    MaterialTheme(
        colorScheme = scheme,
        content = content,
    )
}
