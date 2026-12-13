package com.auravox.live.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Stage palette: always dark, readable under stage lights. */
object LiveColors {
    val Accent = Color(0xFF7C5CFF)
    val Live = Color(0xFFFF4D6D)
    val Ok = Color(0xFF3DDC97)
    val Warn = Color(0xFFFFB020)
    val Background = Color(0xFF0E0D14)
    val Surface = Color(0xFF1A1825)
    val SurfaceHigh = Color(0xFF252233)
    val OnSurface = Color(0xFFECEAF4)
    val Muted = Color(0xFF9A96AD)
}

private val scheme = darkColorScheme(
    primary = LiveColors.Accent,
    onPrimary = Color.White,
    secondary = LiveColors.Ok,
    error = LiveColors.Live,
    background = LiveColors.Background,
    surface = LiveColors.Surface,
    surfaceVariant = LiveColors.SurfaceHigh,
    surfaceContainer = LiveColors.Surface,
    surfaceContainerHigh = LiveColors.SurfaceHigh,
    onBackground = LiveColors.OnSurface,
    onSurface = LiveColors.OnSurface,
    onSurfaceVariant = LiveColors.Muted
)

@Composable
fun AuravoxLiveTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)
