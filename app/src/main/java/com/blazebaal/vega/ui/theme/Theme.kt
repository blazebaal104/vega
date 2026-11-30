package com.blazebaal.vega.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object VegaColors {
    val Bg = Color(0xFF05060A)
    val Surface = Color(0xFF0D0F17)
    val Cyan = Color(0xFF3DF2FF)
    val Blue = Color(0xFF4D7CFF)
    val Violet = Color(0xFF8B5CFF)
    val Magenta = Color(0xFFFF3D9A)
    val Amber = Color(0xFFFFB547)
    val Text = Color(0xFFE8ECF8)
    val Muted = Color(0xFF7C8499)
    val Glass = Color(0x0FFFFFFF)
    val GlassBorder = Color(0x1AFFFFFF)
    val Ok = Color(0xFF3DFFA8)
}

@Composable
fun VegaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = VegaColors.Cyan,
            onPrimary = Color.Black,
            secondary = VegaColors.Violet,
            background = VegaColors.Bg,
            onBackground = VegaColors.Text,
            surface = VegaColors.Surface,
            onSurface = VegaColors.Text,
            surfaceContainerLow = VegaColors.Surface,
        ),
        content = content,
    )
}
