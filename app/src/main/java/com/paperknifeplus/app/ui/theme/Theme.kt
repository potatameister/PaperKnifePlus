package com.paperknifeplus.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration

private val DarkColorScheme = darkColorScheme(
    primary = PaperPink,
    secondary = PaperBlue,
    tertiary = PaperAccent,
    background = Color.Black,
    surface = PaperSurfaceDark,
    onBackground = PaperTextDark,
    onSurface = PaperTextDark
)

private val LightColorScheme = lightColorScheme(
    primary = PaperPink,
    secondary = PaperBlue,
    tertiary = PaperAccent,
    background = PaperSurfaceLight,
    surface = Color.White,
    onBackground = PaperTextLight,
    onSurface = PaperTextLight
)

@Composable
fun PaperKnifePlusTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val configuration = LocalConfiguration.current
    val language = configuration.locales.get(0)?.language
    val typography =
        if (language == "zh" || language == "ja") SystemFontTypography else Typography
    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        content = content
    )
}
