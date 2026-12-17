package app.clearsms.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.clearsms.R

/**
 * Allo, everywhere. One family carries the whole app - wordmark, headlines,
 * rows, labels, buttons, money and codes - so Sift reads as one voice rather
 * than a stack of styles. Allo is variable by design (weight, roundness,
 * optical size); the four static cuts below are the weights the interface
 * actually uses, so Android 23+ gets them without a variable-font lookup.
 *
 * Allo is licensed under the SIL Open Font License 1.1; the licence ships in
 * assets/allo-OFL.txt. Scripts Allo does not cover (Devanagari, for example)
 * fall back per glyph to the platform's own face - the only exception, and
 * one no font choice can avoid.
 */
val AlloFontFamily =
    FontFamily(
        Font(R.font.allo_regular, FontWeight.Normal),
        Font(R.font.allo_medium, FontWeight.Medium),
        Font(R.font.allo_semibold, FontWeight.SemiBold),
        Font(R.font.allo_bold, FontWeight.Bold),
    )

/**
 * Allo's tabular figures plus its slashed zero, for anything that is read
 * digit by digit (money, OTPs, references, regexes). Still Allo; the
 * features only change the figures.
 */
const val ALLO_CODE_FEATURES = "tnum, zero"

val ClearSmsTypography =
    Typography(
        displayLarge =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 57.sp,
                lineHeight = 64.sp,
                letterSpacing = 0.sp,
                fontFeatureSettings = "tnum",
            ),
        displayMedium =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 45.sp,
                lineHeight = 52.sp,
                letterSpacing = 0.sp,
                fontFeatureSettings = "tnum",
            ),
        displaySmall =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 36.sp,
                lineHeight = 44.sp,
                letterSpacing = 0.sp,
                fontFeatureSettings = "tnum",
            ),
        headlineLarge =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 32.sp,
                lineHeight = 40.sp,
                letterSpacing = 0.sp,
            ),
        headlineMedium =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 28.sp,
                lineHeight = 36.sp,
                letterSpacing = 0.sp,
            ),
        headlineSmall =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 24.sp,
                lineHeight = 32.sp,
                letterSpacing = 0.sp,
                fontFeatureSettings = "tnum",
            ),
        titleLarge =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 22.sp,
                lineHeight = 28.sp,
                letterSpacing = 0.sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.1.sp,
            ),
        titleSmall =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.1.sp,
            ),
        bodyLarge =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.25.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.15.sp,
            ),
        bodySmall =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.2.sp,
            ),
        labelLarge =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.1.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.2.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = AlloFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.3.sp,
            ),
    )
