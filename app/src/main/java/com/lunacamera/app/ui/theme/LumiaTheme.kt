package com.lunacamera.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object PixelColors {
    val PureBlack = Color(0xFF000000)
    val DeckBackground = Color(0xFF0E1013)
    val SurfaceContainer = Color(0xFF1C1E23)
    val SurfaceContainerHigh = Color(0xFF282B32)
    val PillGlass = Color(0xB814161A)
    val PillGlassHeavy = Color(0xE816181D)
    val PixelBlue = Color(0xFFA8C7FA)
    val PixelBlueContainer = Color(0xFF0842A0)
    val PixelAmber = Color(0xFFFDD663)
    val CanonRed = Color(0xFFEA4335)
    val OnSurface = Color(0xFFF1F3F4)
    val MutedText = Color(0xFF9AA0A6)
    val OutlineSubtle = Color(0x33FFFFFF)
}

// Keep alias so MainActivity compiles cleanly
object LumiaColors {
    val PureBlack = PixelColors.PureBlack
    val LumiaCyan = PixelColors.PixelBlue
    val MutedText = PixelColors.MutedText
}

private val PixelDarkScheme = darkColorScheme(
    primary = PixelColors.PixelBlue,
    secondary = PixelColors.PixelAmber,
    tertiary = PixelColors.CanonRed,
    background = PixelColors.PureBlack,
    surface = PixelColors.DeckBackground,
    surfaceVariant = PixelColors.SurfaceContainer,
    onPrimary = Color(0xFF062E6F),
    onBackground = PixelColors.OnSurface,
    onSurface = PixelColors.OnSurface
)

@Composable
fun LunaCameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PixelDarkScheme,
        content = content
    )
}
