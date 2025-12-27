package com.chatbd.client.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Brand colors
val Primary = Color(0xFF6366F1)  // Indigo
val PrimaryVariant = Color(0xFF4F46E5)
val Secondary = Color(0xFF10B981)  // Emerald
val SecondaryVariant = Color(0xFF059669)
val Error = Color(0xFFEF4444)
val Background = Color(0xFFF8FAFC)
val Surface = Color(0xFFFFFFFF)
val OnPrimary = Color.White
val OnSecondary = Color.White
val OnBackground = Color(0xFF1E293B)
val OnSurface = Color(0xFF334155)
val OnError = Color.White

// Status colors
val Online = Color(0xFF22C55E)
val Away = Color(0xFFF59E0B)
val Offline = Color(0xFF94A3B8)

// Dark theme colors
val DarkBackground = Color(0xFF0F172A)
val DarkSurface = Color(0xFF1E293B)
val DarkOnBackground = Color(0xFFF1F5F9)
val DarkOnSurface = Color(0xFFE2E8F0)

val LightColorScheme = lightColorScheme(
    primary = Primary,
    onPrimary = OnPrimary,
    secondary = Secondary,
    onSecondary = OnSecondary,
    error = Error,
    onError = OnError,
    background = Background,
    onBackground = OnBackground,
    surface = Surface,
    onSurface = OnSurface
)

val DarkColorScheme = darkColorScheme(
    primary = Primary,
    onPrimary = OnPrimary,
    secondary = Secondary,
    onSecondary = OnSecondary,
    error = Error,
    onError = OnError,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface
)
