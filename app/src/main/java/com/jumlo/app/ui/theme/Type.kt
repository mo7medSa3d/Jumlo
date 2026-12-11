package com.jumlo.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.jumlo.app.R

/**
 * Jumlo Modern Paper Atelier typography:
 * - Latin Display: Plus Jakarta Sans (OFL variable font with explicit FontVariation weight axes).
 * - Latin Body: IBM Plex Sans (OFL variable font with explicit FontVariation weight axes).
 * - Arabic: IBM Plex Sans Arabic with REAL 400/500/600/700 static TTF weights (zero synthetic bold)
 *   and zero letter-spacing so cursive shaping stays intact.
 * - Tabular numerals ("tnum") on sizes, page counts, percentages, and numeric metadata.
 */
@OptIn(ExperimentalTextApi::class)
val PlusJakartaSansDisplayFont = FontFamily(
    Font(
        R.font.plus_jakarta_sans_variable,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        R.font.plus_jakarta_sans_variable,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        R.font.plus_jakarta_sans_variable,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    ),
    Font(
        R.font.plus_jakarta_sans_variable,
        weight = FontWeight.ExtraBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(800))
    )
)

@OptIn(ExperimentalTextApi::class)
val IbmPlexSansFont = FontFamily(
    Font(
        R.font.ibm_plex_sans_variable,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        R.font.ibm_plex_sans_variable,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        R.font.ibm_plex_sans_variable,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        R.font.ibm_plex_sans_variable,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    )
)

val IbmPlexSansArabicFont = FontFamily(
    Font(R.font.ibm_plex_sans_arabic_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_arabic_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_arabic_semibold, FontWeight.SemiBold),
    Font(R.font.ibm_plex_sans_arabic_bold, FontWeight.Bold)
)

@Immutable
data class QuietPrecisionTypography(
    val display: TextStyle = TextStyle(
        fontFamily = PlusJakartaSansDisplayFont,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.9).sp
    ),
    val screenTitle: TextStyle = TextStyle(
        fontFamily = PlusJakartaSansDisplayFont,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.5).sp
    ),
    val sectionTitle: TextStyle = TextStyle(
        fontFamily = PlusJakartaSansDisplayFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.2).sp
    ),
    val body: TextStyle = TextStyle(
        fontFamily = IbmPlexSansFont,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 23.sp
    ),
    val bodyMedium: TextStyle = TextStyle(
        fontFamily = IbmPlexSansFont,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontFeatureSettings = "tnum"
    ),
    val button: TextStyle = TextStyle(
        fontFamily = PlusJakartaSansDisplayFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.sp
    ),
    val metadata: TextStyle = TextStyle(
        fontFamily = IbmPlexSansFont,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum"
    ),
    val metadataStrong: TextStyle = TextStyle(
        fontFamily = IbmPlexSansFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum"
    ),
    val numeric: TextStyle = TextStyle(
        fontFamily = IbmPlexSansFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = "tnum"
    ),
    val navigation: TextStyle = TextStyle(
        fontFamily = IbmPlexSansFont,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    val badge: TextStyle = TextStyle(
        fontFamily = IbmPlexSansFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp,
        fontFeatureSettings = "tnum"
    )
)

val DefaultQuietTypography = QuietPrecisionTypography()

val Material3Typography = Typography(
    displaySmall = DefaultQuietTypography.display,
    headlineLarge = DefaultQuietTypography.screenTitle.copy(fontSize = 28.sp, lineHeight = 34.sp),
    headlineSmall = DefaultQuietTypography.screenTitle.copy(fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = DefaultQuietTypography.sectionTitle,
    titleMedium = DefaultQuietTypography.bodyMedium.copy(
        fontFamily = PlusJakartaSansDisplayFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp
    ),
    titleSmall = DefaultQuietTypography.metadataStrong,
    bodyLarge = DefaultQuietTypography.body,
    bodyMedium = DefaultQuietTypography.bodyMedium,
    bodySmall = DefaultQuietTypography.metadata,
    labelLarge = DefaultQuietTypography.button,
    labelMedium = DefaultQuietTypography.navigation,
    labelSmall = DefaultQuietTypography.badge
)

val LocalQuietTypography = staticCompositionLocalOf { DefaultQuietTypography }

private fun TextStyle.adaptForLocale(family: FontFamily, isArabic: Boolean): TextStyle =
    if (isArabic) copy(
        fontFamily = family,
        letterSpacing = 0.sp,
        lineHeight = (fontSize.value * 1.48f).sp
    ) else copy(fontFamily = family)

fun QuietPrecisionTypography.withFont(
    bodyFamily: FontFamily,
    isArabic: Boolean = bodyFamily == IbmPlexSansArabicFont,
    displayFamily: FontFamily = if (isArabic) bodyFamily else PlusJakartaSansDisplayFont
) = copy(
    display = display.adaptForLocale(displayFamily, isArabic),
    screenTitle = screenTitle.adaptForLocale(displayFamily, isArabic),
    sectionTitle = sectionTitle.adaptForLocale(displayFamily, isArabic),
    body = body.adaptForLocale(bodyFamily, isArabic),
    bodyMedium = bodyMedium.adaptForLocale(bodyFamily, isArabic),
    button = button.adaptForLocale(displayFamily, isArabic),
    metadata = metadata.adaptForLocale(bodyFamily, isArabic),
    metadataStrong = metadataStrong.adaptForLocale(bodyFamily, isArabic),
    numeric = numeric.adaptForLocale(bodyFamily, isArabic),
    navigation = navigation.adaptForLocale(bodyFamily, isArabic),
    badge = badge.adaptForLocale(bodyFamily, isArabic)
)

fun Typography.withFont(
    bodyFamily: FontFamily,
    isArabic: Boolean = bodyFamily == IbmPlexSansArabicFont,
    displayFamily: FontFamily = if (isArabic) bodyFamily else PlusJakartaSansDisplayFont
) = copy(
    displayLarge = displayLarge.adaptForLocale(displayFamily, isArabic),
    displayMedium = displayMedium.adaptForLocale(displayFamily, isArabic),
    displaySmall = displaySmall.adaptForLocale(displayFamily, isArabic),
    headlineLarge = headlineLarge.adaptForLocale(displayFamily, isArabic),
    headlineMedium = headlineMedium.adaptForLocale(displayFamily, isArabic),
    headlineSmall = headlineSmall.adaptForLocale(displayFamily, isArabic),
    titleLarge = titleLarge.adaptForLocale(displayFamily, isArabic),
    titleMedium = titleMedium.adaptForLocale(displayFamily, isArabic),
    titleSmall = titleSmall.adaptForLocale(bodyFamily, isArabic),
    bodyLarge = bodyLarge.adaptForLocale(bodyFamily, isArabic),
    bodyMedium = bodyMedium.adaptForLocale(bodyFamily, isArabic),
    bodySmall = bodySmall.adaptForLocale(bodyFamily, isArabic),
    labelLarge = labelLarge.adaptForLocale(displayFamily, isArabic),
    labelMedium = labelMedium.adaptForLocale(bodyFamily, isArabic),
    labelSmall = labelSmall.adaptForLocale(bodyFamily, isArabic)
)
