package com.nightline.ng.core.design.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp
import com.nightline.ng.core.design.R

val VazirmatnFamily = FontFamily(
    Font(R.font.vazirmatn_regular, FontWeight.Normal),
    Font(R.font.vazirmatn_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_bold, FontWeight.Bold),
    Font(R.font.vazirmatn_extrabold, FontWeight.ExtraBold)
)

val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_semibold, FontWeight.SemiBold)
)

val RyeLogoFamily = FontFamily(
    Font(R.font.rye_regular, FontWeight.Normal)
)

val CinzelLogoFamily = FontFamily(
    Font(R.font.cinzel_decorative_bold, FontWeight.Bold)
)

private fun faStyle(size: Int, line: Int, weight: FontWeight) = TextStyle(
    fontFamily = VazirmatnFamily,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = weight,
    letterSpacing = 0.sp
)

val NightLineTypography = Typography(
    displayLarge = faStyle(44, 52, FontWeight.ExtraBold),
    displayMedium = faStyle(36, 44, FontWeight.ExtraBold),
    displaySmall = faStyle(32, 40, FontWeight.Bold),
    headlineLarge = faStyle(28, 36, FontWeight.ExtraBold),
    headlineMedium = faStyle(24, 32, FontWeight.Bold),
    headlineSmall = faStyle(20, 28, FontWeight.Bold),
    titleLarge = faStyle(18, 26, FontWeight.Bold),
    titleMedium = faStyle(16, 24, FontWeight.Bold),
    titleSmall = faStyle(14, 20, FontWeight.Bold),
    bodyLarge = faStyle(16, 26, FontWeight.Normal),
    bodyMedium = faStyle(14, 22, FontWeight.Normal),
    bodySmall = faStyle(12, 18, FontWeight.Normal),
    labelLarge = faStyle(14, 20, FontWeight.Bold),
    labelMedium = faStyle(12, 16, FontWeight.Bold),
    labelSmall = faStyle(11, 16, FontWeight.Medium)
)

val MonoStyle = TextStyle(
    fontFamily = JetBrainsMonoFamily,
    fontSize = 13.sp,
    lineHeight = 19.sp,
    fontWeight = FontWeight.Normal,
    textDirection = TextDirection.Ltr
)

val MonoStatStyle = TextStyle(
    fontFamily = JetBrainsMonoFamily,
    fontSize = 18.sp,
    lineHeight = 24.sp,
    fontWeight = FontWeight.SemiBold,
    textDirection = TextDirection.Ltr
)

val MonoSmallStyle = TextStyle(
    fontFamily = JetBrainsMonoFamily,
    fontSize = 12.sp,
    lineHeight = 18.sp,
    fontWeight = FontWeight.Normal,
    textDirection = TextDirection.Ltr
)

/**
 * English display styles in Rye (SIL OFL-1.1; CI fetches Rye-Regular, the
 * font's only weight, so both styles stay Normal). For the wordmark and
 * short English headings only, always LTR: Persian text keeps Vazirmatn
 * and numbers and technical text keep the mono styles above. Rye is wide
 * and decorative, so sizes sit below the Persian display scale and callers
 * should keep these to one short line. Render on a device is untested.
 */
val EnglishDisplayStyle = TextStyle(
    fontFamily = RyeLogoFamily,
    fontSize = 34.sp,
    lineHeight = 40.sp,
    fontWeight = FontWeight.Normal,
    letterSpacing = 0.sp,
    textDirection = TextDirection.Ltr
)

val EnglishTitleStyle = TextStyle(
    fontFamily = RyeLogoFamily,
    fontSize = 20.sp,
    lineHeight = 26.sp,
    fontWeight = FontWeight.Normal,
    letterSpacing = 0.sp,
    textDirection = TextDirection.Ltr
)
