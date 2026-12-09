package com.cwmoriarty.silvercast.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// milkweed.app green ecosystem palette
val MilkweedDarkAccent = Color(0xFF74C69D)
val MilkweedDarkAccentHover = Color(0xFF8FD4B2)
val MilkweedDarkTint = Color(0x2474C69D)
val MilkweedDarkOnAccent = Color(0xFF0C1F17)

val MilkweedLightAccent = Color(0xFF2D6A4F)
val MilkweedLightOnAccent = Color(0xFFFFFFFF)

private val SilvercastDarkColors = darkColorScheme(
    primary = MilkweedDarkAccent,
    onPrimary = MilkweedDarkOnAccent,
    primaryContainer = MilkweedDarkTint,
    onPrimaryContainer = MilkweedDarkAccentHover,
    secondary = MilkweedDarkAccentHover,
    onSecondary = MilkweedDarkOnAccent,
    background = Color(0xFF0B0F0E),
    onBackground = Color(0xFFF1F5F3),
    surface = Color(0xFF121816),
    onSurface = Color(0xFFF1F5F3),
    surfaceVariant = Color(0xFF1B2421),
    onSurfaceVariant = Color(0xFFA9B7B1),
    outline = Color(0xFF2C3A35)
)

private val SilvercastLightColors = lightColorScheme(
    primary = MilkweedLightAccent,
    onPrimary = MilkweedLightOnAccent,
    background = Color(0xFFF7FAF8),
    onBackground = Color(0xFF111815),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111815)
)

@Composable
fun SilvercastTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) SilvercastDarkColors else SilvercastLightColors,
        content = content
    )
}
