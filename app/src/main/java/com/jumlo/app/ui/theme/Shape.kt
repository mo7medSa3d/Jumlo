package com.jumlo.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Shared physical sizes. Document coordinates deliberately do not use these UI tokens.
 *  2026-11-01 refresh: softer, larger radii across every screen — cards, fields and
 *  thumbnails all read from here, so this single change restyles Home, Tools, Files,
 *  Settings, workspaces, viewer and print together. */
object JumloRadii {
    val hairline = 4.dp
    val extraSmall = 8.dp
    val badge = 8.dp
    val thumbnail = 12.dp
    val indicator = 12.dp
    val iconTile = 12.dp
    val field = 16.dp
    val surface = 16.dp
    val card = 16.dp
    val hero = 24.dp
    val dock = 999.dp
    val sheet = 24.dp
    val splashIcon = 32.dp
}

@Immutable
data class QuietPrecisionElevation(
    val flat: Dp = 0.dp,
    val raised: Dp = 2.dp,
    val floating: Dp = 4.dp,
    val overlay: Dp = 12.dp
)

@Immutable
data class QuietPrecisionShapes(
    val bar: RoundedCornerShape = RoundedCornerShape(JumloRadii.hairline),
    val badge: RoundedCornerShape = RoundedCornerShape(JumloRadii.badge),
    val thumbnail: RoundedCornerShape = RoundedCornerShape(JumloRadii.thumbnail),
    val activeIndicatorPill: RoundedCornerShape = RoundedCornerShape(JumloRadii.indicator),
    val iconTile: RoundedCornerShape = RoundedCornerShape(JumloRadii.iconTile),
    val inputField: RoundedCornerShape = RoundedCornerShape(JumloRadii.field),
    val button: RoundedCornerShape = RoundedCornerShape(JumloRadii.field),
    val innerPanel: RoundedCornerShape = RoundedCornerShape(JumloRadii.surface),
    val card: RoundedCornerShape = RoundedCornerShape(JumloRadii.card),
    val heroCard: RoundedCornerShape = RoundedCornerShape(JumloRadii.hero),
    val dockPill: RoundedCornerShape = RoundedCornerShape(percent = 50),
    val modalSheetTop: RoundedCornerShape = RoundedCornerShape(topStart = JumloRadii.sheet, topEnd = JumloRadii.sheet),
    val pill: RoundedCornerShape = RoundedCornerShape(percent = 50),
    val sheet: RoundedCornerShape = RoundedCornerShape(JumloRadii.sheet),
    val chip: RoundedCornerShape = RoundedCornerShape(JumloRadii.badge),
    val splashIcon: RoundedCornerShape = RoundedCornerShape(JumloRadii.splashIcon)
)

@Immutable
data class QuietPrecisionSpacing(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 16.dp,
    val lg: Dp = 24.dp,
    val xl: Dp = 32.dp,
    val canvasGutterCompact: Dp = 16.dp,
    val canvasGutterMedium: Dp = 24.dp,
    val cardInteriorPadding: Dp = 16.dp,
    val interCardGap: Dp = 12.dp,
    val sectionGap: Dp = 20.dp,
    val dockWidth: Dp = 380.dp,
    val dockHeight: Dp = 64.dp,
    val dockBottomOffset: Dp = 8.dp,
    val listBottomBuffer: Dp = 104.dp,
    val primaryButtonHeight: Dp = 52.dp,
    val tonalButtonHeight: Dp = 48.dp,
    val fileRowStandardHeight: Dp = 72.dp,
    val fileRowCompactHeight: Dp = 56.dp,
    val touchTarget: Dp = 48.dp
)

/** Icon tiles and avatars use crisp squircles / circles from here. */
val IconTileShape = RoundedCornerShape(JumloRadii.iconTile)

val Material3Shapes = Shapes(
    extraSmall = RoundedCornerShape(JumloRadii.extraSmall),
    small = RoundedCornerShape(JumloRadii.thumbnail),
    medium = RoundedCornerShape(JumloRadii.field),
    large = RoundedCornerShape(JumloRadii.card),
    extraLarge = RoundedCornerShape(JumloRadii.sheet)
)

val LocalQuietShapes = staticCompositionLocalOf { QuietPrecisionShapes() }
val LocalQuietSpacing = staticCompositionLocalOf { QuietPrecisionSpacing() }
val LocalQuietElevation = staticCompositionLocalOf { QuietPrecisionElevation() }
