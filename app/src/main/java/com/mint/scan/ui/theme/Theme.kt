package com.mint.scan.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object MintColors {
    val PaperBg = Color(0xFFF5F3EE)
    val CardSurface = Color(0xFFFFFFFF)
    val SurfaceMuted = Color(0xFFECE8DF)
    val Ink = Color(0xFF1D2320)
    val InkSoft = Color(0xFF4B5550)
    val Muted = Color(0xFF77807B)
    val Border = Color(0xFFDDD8CE)

    val MintPrimary = Color(0xFF2B7A57)
    val MintDark = Color(0xFF1E5C40)
    val MintSoft = Color(0xFFE0F1E8)
    val MintBright = Color(0xFF52D194)

    val WarmAccent = Color(0xFFD97757)
    val WarmSoft = Color(0xFFF6E3DB)
    val Danger = Color(0xFFB94A3E)
    val DangerSoft = Color(0xFFF9E5E3)
    val CameraBg = Color(0xFF101312)
}

private val MintLightScheme = lightColorScheme(
    primary = MintColors.MintPrimary,
    onPrimary = Color.White,
    primaryContainer = MintColors.MintSoft,
    onPrimaryContainer = MintColors.MintDark,
    secondary = MintColors.WarmAccent,
    onSecondary = Color.White,
    secondaryContainer = MintColors.WarmSoft,
    onSecondaryContainer = MintColors.Ink,
    background = MintColors.PaperBg,
    onBackground = MintColors.Ink,
    surface = MintColors.CardSurface,
    onSurface = MintColors.Ink,
    surfaceVariant = MintColors.SurfaceMuted,
    onSurfaceVariant = MintColors.InkSoft,
    outline = MintColors.Border,
    error = MintColors.Danger,
    onError = Color.White
)

@Composable
fun MintScanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MintLightScheme,
        content = content
    )
}
