package com.tosho.gofilebot

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Brand yellow-lime, sampled from the reference screenshot. */
val Lime = Color(0xFFC7F36C)
val OnLime = Color(0xFF0E1500)
val LimeContainer = Color(0xFF2C3D00)
val OnLimeContainer = Color(0xFFDDFF9A)

enum class ThemeMode(val key: String, val label: String) {
    AMOLED("amoled", "AMOLED Black"),
    MATERIAL3("m3", "Material 3 Dark");

    companion object {
        fun fromKey(key: String?): ThemeMode = values().firstOrNull { it.key == key } ?: AMOLED
    }
}

private val AmoledScheme = darkColorScheme(
    primary = Lime,
    onPrimary = OnLime,
    primaryContainer = LimeContainer,
    onPrimaryContainer = OnLimeContainer,
    secondary = Color(0xFFB8D58A),
    background = Color(0xFF000000),
    onBackground = Color(0xFFECECEE),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFECECEE),
    surfaceVariant = Color(0xFF14171C),
    onSurfaceVariant = Color(0xFFA3A9B3),
    surfaceContainer = Color(0xFF0A0C0F),
    surfaceContainerHigh = Color(0xFF1A1D22),
    outline = Color(0xFF2A2E36),
    error = Color(0xFFFF6B6B)
)

private val Material3DarkScheme = darkColorScheme(
    primary = Lime,
    onPrimary = OnLime,
    primaryContainer = LimeContainer,
    onPrimaryContainer = OnLimeContainer,
    secondary = Color(0xFFB8D58A),
    background = Color(0xFF12140F),
    onBackground = Color(0xFFE4E6DB),
    surface = Color(0xFF12140F),
    onSurface = Color(0xFFE4E6DB),
    surfaceVariant = Color(0xFF212419),
    onSurfaceVariant = Color(0xFFC5C9B5),
    surfaceContainer = Color(0xFF1C1F16),
    surfaceContainerHigh = Color(0xFF272A20),
    outline = Color(0xFF45493A),
    error = Color(0xFFFF6B6B)
)

@Composable
fun ToshoDropsTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (mode == ThemeMode.AMOLED) AmoledScheme else Material3DarkScheme,
        content = content
    )
}
