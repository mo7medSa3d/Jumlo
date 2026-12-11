package com.jumlo.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import com.jumlo.app.model.AppLanguage
import com.jumlo.app.model.ThemeMode

/** A Material 3 ColorScheme mapped deterministically from a studio SystemScheme. */
private fun colorSchemeFor(s: SystemScheme, dark: Boolean): ColorScheme =
    if (dark) darkColorScheme(
        primary = s.primary,
        onPrimary = s.onPrimary,
        primaryContainer = s.primaryContainer,
        onPrimaryContainer = s.onPrimaryContainer,
        secondary = s.secondary,
        onSecondary = s.onSecondary,
        secondaryContainer = s.secondaryContainer,
        onSecondaryContainer = s.onSecondaryContainer,
        tertiary = s.tertiary,
        onTertiary = s.onTertiary,
        tertiaryContainer = s.tertiaryContainer,
        onTertiaryContainer = s.onTertiaryContainer,
        error = s.error,
        onError = s.onError,
        errorContainer = s.errorContainer,
        onErrorContainer = s.onErrorContainer,
        background = s.background,
        onBackground = s.onSurface,
        surface = s.surface,
        onSurface = s.onSurface,
        surfaceVariant = s.surfaceHigh,
        onSurfaceVariant = s.onSurfaceVariant,
        outline = s.outline,
        outlineVariant = s.outlineVariant,
        surfaceContainerLowest = s.surfaceLowest,
        surfaceContainerLow = s.surfaceLow,
        surfaceContainer = s.surfaceContainer,
        surfaceContainerHigh = s.surfaceHigh,
        surfaceContainerHighest = s.surfaceHighest,
        surfaceDim = s.surfaceDim,
        surfaceBright = s.surfaceBright,
        surfaceTint = Color.Transparent
    ) else lightColorScheme(
        primary = s.primary,
        onPrimary = s.onPrimary,
        primaryContainer = s.primaryContainer,
        onPrimaryContainer = s.onPrimaryContainer,
        secondary = s.secondary,
        onSecondary = s.onSecondary,
        secondaryContainer = s.secondaryContainer,
        onSecondaryContainer = s.onSecondaryContainer,
        tertiary = s.tertiary,
        onTertiary = s.onTertiary,
        tertiaryContainer = s.tertiaryContainer,
        onTertiaryContainer = s.onTertiaryContainer,
        error = s.error,
        onError = s.onError,
        errorContainer = s.errorContainer,
        onErrorContainer = s.onErrorContainer,
        background = s.background,
        onBackground = s.onSurface,
        surface = s.surface,
        onSurface = s.onSurface,
        surfaceVariant = s.surfaceHigh,
        onSurfaceVariant = s.onSurfaceVariant,
        outline = s.outline,
        outlineVariant = s.outlineVariant,
        surfaceContainerLowest = s.surfaceLowest,
        surfaceContainerLow = s.surfaceLow,
        surfaceContainer = s.surfaceContainer,
        surfaceContainerHigh = s.surfaceHigh,
        surfaceContainerHighest = s.surfaceHighest,
        surfaceDim = s.surfaceDim,
        surfaceBright = s.surfaceBright,
        surfaceTint = Color.Transparent
    )

@Composable
fun JumloTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    language: AppLanguage = AppLanguage.ENGLISH,
    colorSystem: String = "INDIGO",
    fontScale: String = "NORMAL",
    isProGold: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.AMOLED -> true
    }
    val isAmoled = themeMode == ThemeMode.AMOLED
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    val effectiveSystem = remember(colorSystem, isProGold) {
        if (isProGold) ColorSystems.PRO_GOLD else ColorSystems.systemFor(colorSystem)
    }

    val colorScheme: ColorScheme = remember(effectiveSystem, darkTheme, isAmoled, isProGold, dynamicColor, configuration) {
        val baseScheme = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !isProGold) {
            if (darkTheme) dynamicDarkColorScheme(context).copy(surfaceTint = Color.Transparent)
            else dynamicLightColorScheme(context).copy(surfaceTint = Color.Transparent)
        } else {
            colorSchemeFor(effectiveSystem.scheme(darkTheme), darkTheme)
        }
        if (isAmoled) {
            baseScheme.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceDim = Color.Black,
                surfaceBright = baseScheme.surfaceBright,
                surfaceVariant = Color(0xFF161A20),
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color.Black,
                surfaceContainer = Color(0xFF0E1014),
                surfaceContainerHigh = Color(0xFF161A20),
                surfaceContainerHighest = Color(0xFF1F242D),
                outlineVariant = Color(0xFF222832)
            )
        } else {
            baseScheme
        }
    }

    val pillarColors: PillarColors = remember(effectiveSystem, darkTheme, isAmoled, colorScheme, isProGold) {
        val basePillars = pillarColors(effectiveSystem, darkTheme)
        val goldScheme = ColorSystems.PRO_GOLD.scheme(darkTheme)
        val proPrimary = goldScheme.primary
        val proOnPrimary = goldScheme.onPrimary
        val proContainer = goldScheme.primaryContainer
        val proOnContainer = goldScheme.onPrimaryContainer
        val proBorder = goldScheme.outline
        basePillars.copy(
            cardSurface = if (isAmoled) colorScheme.surfaceContainer else colorScheme.surfaceContainerLow,
            cardBorder = colorScheme.outlineVariant,
            primaryActionBackground = colorScheme.primary,
            primaryActionText = colorScheme.onPrimary,
            dockSurface = if (isAmoled) colorScheme.surfaceContainerHigh
            else if (darkTheme) colorScheme.surfaceContainer
            else colorScheme.surfaceContainerLowest,
            dockBorder = if (isProGold) proBorder.copy(alpha = 0.6f) else colorScheme.outlineVariant,
            activePillContainer = colorScheme.primaryContainer,
            activePillContent = colorScheme.onPrimaryContainer,
            disabledContainer = colorScheme.surfaceContainer,
            onDisabled = colorScheme.onSurfaceVariant.copy(alpha = 0.52f),
            proPrimary = proPrimary,
            proOnPrimary = proOnPrimary,
            proContainer = proContainer,
            proOnContainer = proOnContainer,
            proBorder = proBorder
        )
    }
    val documentSurfaces = remember(darkTheme) {
        if (darkTheme) DarkDocumentSurfaceTokens else LightDocumentSurfaceTokens
    }
    val layoutDirection = if (language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr

    val bodyFont = if (language.isRtl) IbmPlexSansArabicFont else IbmPlexSansFont
    val displayFont = if (language.isRtl) IbmPlexSansArabicFont else PlusJakartaSansDisplayFont
    val quietTypography = remember(bodyFont, displayFont, language.isRtl) {
        DefaultQuietTypography.withFont(bodyFont, isArabic = language.isRtl, displayFamily = displayFont)
    }
    val materialTypography = remember(bodyFont, displayFont, language.isRtl) {
        Material3Typography.withFont(bodyFont, isArabic = language.isRtl, displayFamily = displayFont)
    }
    val quietShapes = remember { QuietPrecisionShapes() }
    val quietSpacing = remember { QuietPrecisionSpacing() }
    val quietElevation = remember { QuietPrecisionElevation() }
    val originalDensity = LocalDensity.current
    val multiplier = when (fontScale) { "SMALL" -> 0.91f; "LARGE" -> 1.15f; else -> 1f }
    val adaptedDensity = remember(originalDensity, multiplier) {
        Density(originalDensity.density, originalDensity.fontScale * multiplier)
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalColorSystem provides effectiveSystem,
        LocalPillarColors provides pillarColors,
        LocalDocumentSurfaceTokens provides documentSurfaces,
        LocalQuietTypography provides quietTypography,
        LocalQuietShapes provides quietShapes,
        LocalQuietSpacing provides quietSpacing,
        LocalQuietElevation provides quietElevation,
        LocalLayoutDirection provides layoutDirection,
        LocalDensity provides adaptedDensity
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = materialTypography,
            shapes = Material3Shapes,
            content = content
        )
    }
}

object QuietTheme {
    val elevation: QuietPrecisionElevation
        @Composable
        @ReadOnlyComposable
        get() = LocalQuietElevation.current

    val pillars: PillarColors
        @Composable
        @ReadOnlyComposable
        get() = LocalPillarColors.current

    val documents: DocumentSurfaceTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalDocumentSurfaceTokens.current

    val typography: QuietPrecisionTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalQuietTypography.current

    val shapes: QuietPrecisionShapes
        @Composable
        @ReadOnlyComposable
        get() = LocalQuietShapes.current

    val spacing: QuietPrecisionSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalQuietSpacing.current
}

/** Alias pointing to the unified studio theme tokens. */
typealias JumloTokens = QuietTheme

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.findActivity()
    else -> null
}

/** All motion-related components use this local rather than assuming motion is enabled. */
val LocalReducedMotion = staticCompositionLocalOf { false }
