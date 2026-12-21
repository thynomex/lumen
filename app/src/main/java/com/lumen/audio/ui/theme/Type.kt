@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.lumen.audio.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.lumen.audio.R

/** Shared font families keep the variable font's native typeface cache small. */
private val rounded = FontFamily(
    Font(
        R.font.google_sans_flex,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(400),
            FontVariation.width(100f),
            FontVariation.Setting("ROND", 100f),
            FontVariation.Setting("opsz", 18f),
            FontVariation.Setting("GRAD", 0f),
        ),
    ),
)

private val regular = FontFamily(
    Font(
        R.font.google_sans_flex,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(400),
            FontVariation.width(100f),
            FontVariation.Setting("ROND", 0f),
            FontVariation.Setting("opsz", 18f),
            FontVariation.Setting("GRAD", 0f),
        ),
    ),
)

private val expressive = FontFamily(
    Font(
        R.font.google_sans_flex,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(760),
            FontVariation.width(118f),
            FontVariation.Setting("ROND", 38f),
            FontVariation.Setting("opsz", 32f),
            FontVariation.Setting("GRAD", 0f),
        ),
    ),
)

private val displayWide = FontFamily(
    Font(
        R.font.google_sans_flex,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(780),
            FontVariation.width(130f),
            FontVariation.Setting("ROND", 35f),
            FontVariation.Setting("opsz", 57f),
            FontVariation.Setting("GRAD", 0f),
        ),
    ),
)

val GoogleSansFlex = rounded
val GoogleSansFlexNonRounded = regular
val GoogleSansFlexLyrics = regular
val GoogleSansFlexDisplay = expressive
val GoogleSansFlexTitle = expressive
val GoogleSansFlexBody = regular
val GoogleSansFlexLabel = rounded
val GoogleSansFlexUI = rounded
val GoogleSansFlexExpressive = expressive
val GoogleSansFlexRecapWide = displayWide
val GoogleSansFlexRecapTitle = expressive
val GoogleSansFlexLyricsActive = regular
val GoogleSansFlexLyricsInactive = regular
val GoogleSansFlexLyricsSub = regular
val GoogleSansFlexLyricsBackground = regular
val GoogleSansFlexLyricsPlain = regular

val Typography = Typography(
    displayLarge = TextStyle(fontFamily = displayWide, fontWeight = FontWeight.Bold, fontSize = 57.sp, lineHeight = 64.sp),
    displayMedium = TextStyle(fontFamily = displayWide, fontWeight = FontWeight.Bold, fontSize = 45.sp, lineHeight = 52.sp),
    displaySmall = TextStyle(fontFamily = expressive, fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 44.sp),
    headlineLarge = TextStyle(fontFamily = expressive, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 40.sp),
    headlineMedium = TextStyle(fontFamily = expressive, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 36.sp),
    headlineSmall = TextStyle(fontFamily = expressive, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontFamily = expressive, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontFamily = rounded, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 24.sp),
    titleSmall = TextStyle(fontFamily = rounded, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = regular, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = regular, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontFamily = regular, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = rounded, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = rounded, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = rounded, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 16.sp),
)
