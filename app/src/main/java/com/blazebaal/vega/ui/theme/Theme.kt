@file:OptIn(ExperimentalTextApi::class)

package com.blazebaal.vega.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.blazebaal.vega.R

object VegaColors {
    val Bg = Color(0xFF05060A)
    val Surface = Color(0xFF0D0F17)
    val SurfaceHigh = Color(0xFF151827)
    val Cyan = Color(0xFF46E8FF)
    val Blue = Color(0xFF5B7CFF)
    val Violet = Color(0xFF9B6BFF)
    val Magenta = Color(0xFFFF4FA3)
    val Amber = Color(0xFFFFB65C)
    val Text = Color(0xFFEEF1FA)
    val TextDim = Color(0xFFA6ADC2)
    val Muted = Color(0xFF6B7389)
    val Glass = Color(0x0DFFFFFF)
    val GlassStrong = Color(0x17FFFFFF)
    val Line = Color(0x14FFFFFF)
    val Ok = Color(0xFF4BFFB0)
    val Danger = Color(0xFFFF6B6B)
}

private fun variable(res: Int, weight: Int) = Font(
    resId = res,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

/** Space Grotesk: titoli e numeri, carattere "tech". */
val DisplayFont = FontFamily(
    variable(R.font.space_grotesk, 300),
    variable(R.font.space_grotesk, 400),
    variable(R.font.space_grotesk, 500),
    variable(R.font.space_grotesk, 600),
    variable(R.font.space_grotesk, 700),
)

/** Inter: testo, leggibilissimo a ogni dimensione. */
val BodyFont = FontFamily(
    variable(R.font.inter, 300),
    variable(R.font.inter, 400),
    variable(R.font.inter, 500),
    variable(R.font.inter, 600),
)

object VegaType {
    val Hero = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Light, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.5).sp, color = VegaColors.Text)
    val Title = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp, color = VegaColors.Text)
    val Section = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 2.sp, color = VegaColors.Muted)
    val Label = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 2.4.sp)
    val Answer = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Normal, fontSize = 18.sp, lineHeight = 27.sp, color = VegaColors.Text)
    val Body = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp, color = VegaColors.Text)
    val BodyDim = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, color = VegaColors.TextDim)
    val Caption = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Light, fontSize = 22.sp, lineHeight = 30.sp, color = VegaColors.Text)
}

@Composable
fun VegaTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = VegaColors.Cyan,
            onPrimary = Color.Black,
            secondary = VegaColors.Violet,
            background = VegaColors.Bg,
            onBackground = VegaColors.Text,
            surface = VegaColors.Surface,
            onSurface = VegaColors.Text,
            surfaceVariant = VegaColors.SurfaceHigh,
            onSurfaceVariant = VegaColors.TextDim,
            surfaceContainerLow = VegaColors.Surface,
            surfaceContainerHigh = VegaColors.SurfaceHigh,
            outline = VegaColors.Line,
            error = VegaColors.Danger,
        ),
        typography = Typography(
            bodyLarge = base.bodyLarge.copy(fontFamily = BodyFont),
            bodyMedium = base.bodyMedium.copy(fontFamily = BodyFont),
            bodySmall = base.bodySmall.copy(fontFamily = BodyFont),
            labelLarge = base.labelLarge.copy(fontFamily = BodyFont),
            labelMedium = base.labelMedium.copy(fontFamily = BodyFont),
            labelSmall = base.labelSmall.copy(fontFamily = BodyFont),
            titleLarge = base.titleLarge.copy(fontFamily = DisplayFont),
            titleMedium = base.titleMedium.copy(fontFamily = DisplayFont),
            titleSmall = base.titleSmall.copy(fontFamily = BodyFont),
            headlineSmall = base.headlineSmall.copy(fontFamily = DisplayFont),
        ),
        content = content,
    )
}
