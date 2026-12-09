package com.paperknifeplus.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.paperknifeplus.app.R

val PlusJakartaSans = FontFamily(
    Font(R.font.plus_jakarta_sans_regular, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_bold, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans_extra_bold, FontWeight.ExtraBold),
    Font(R.font.plus_jakarta_sans_extra_bold, FontWeight.Black) // Fallback to ExtraBold for Black
)

private fun paperKnifeTypography(
    fontFamily: FontFamily,
    latinTracking: Boolean
): Typography {
    val tight = if (latinTracking) (-1).sp else 0.sp
    val mediumTight = if (latinTracking) (-0.5).sp else 0.sp
    val loose = if (latinTracking) 0.5.sp else 0.sp
    return Typography(
        headlineLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 32.sp,
            lineHeight = 40.sp,
            letterSpacing = tight
        ),
        headlineMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 24.sp,
            lineHeight = 32.sp,
            letterSpacing = mediumTight
        ),
        titleLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            lineHeight = 28.sp
        ),
        bodyLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = loose
        ),
        labelSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            letterSpacing = loose
        )
    )
}

val Typography = paperKnifeTypography(PlusJakartaSans, latinTracking = true)

// CJK text: use the system font and neutral tracking so glyphs stay legible.
val SystemFontTypography = paperKnifeTypography(FontFamily.Default, latinTracking = false)
