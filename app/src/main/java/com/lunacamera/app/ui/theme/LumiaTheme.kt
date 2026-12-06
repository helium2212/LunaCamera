package com.lunacamera.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object LumiaColors {
    val PureBlack = Color(0xFF000000)
    val MetroSurface = Color(0xFF0B0E14)
    val MetroGlass = Color(0xB8080A0F)
    val MetroGlassHeavy = Color(0xE006080C)
    val LumiaCyan = Color(0xFF00A8E8)
    val LumiaAmber = Color(0xFFFFB300)
    val CanonRed = Color(0xFFE53935)
    val LeicaWhite = Color(0xFFF5F7FA)
    val MutedText = Color(0xFF9EA7B3)
    val SubtleStroke = Color(0x55FFFFFF)
    val BrightStroke = Color(0xDDFFFFFF)
}

private val LunaDarkScheme = darkColorScheme(
    primary = LumiaColors.LumiaCyan,
    secondary = LumiaColors.LumiaAmber,
    tertiary = LumiaColors.CanonRed,
    background = LumiaColors.PureBlack,
    surface = LumiaColors.MetroSurface,
    onPrimary = Color.Black,
    onBackground = LumiaColors.LeicaWhite,
    onSurface = LumiaColors.LeicaWhite
)

@Composable
fun LunaCameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LunaDarkScheme,
        content = content
    )
}
