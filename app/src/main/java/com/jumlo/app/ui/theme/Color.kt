package com.jumlo.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

// Jumlo semantic pillar, disabled, overlay, Pro Gold, and fixed settings icon styles.
// Every UI surface reads semantic tokens provided by ColorSystems.kt + Theme.kt.

@Immutable
data class PillarColors(
    val pdfPrimary: Color,
    val pdfContainer: Color,
    val pdfOnContainer: Color,
    val pdfSubtitle: Color,
    val imagesPrimary: Color,
    val imagesContainer: Color,
    val imagesOnContainer: Color,
    val imagesSubtitle: Color,
    val downloadsPrimary: Color,
    val downloadsContainer: Color,
    val downloadsOnContainer: Color,
    val downloadsSubtitle: Color,
    val filesPrimary: Color,
    val filesContainer: Color,
    val filesOnContainer: Color,
    val filesSubtitle: Color,
    val vaultPrimary: Color,
    val vaultContainer: Color,
    val successPrimary: Color,
    val successContainer: Color,
    val warningPrimary: Color,
    val warningContainer: Color,
    val cardSurface: Color,
    val cardBorder: Color,
    val primaryActionBackground: Color,
    val primaryActionText: Color,
    val dockSurface: Color,
    val dockBorder: Color,
    val activePillContainer: Color,
    val activePillContent: Color,
    val disabledContainer: Color = Color(0xFFEDF1F7),
    val onDisabled: Color = Color(0xFF6C7A93),
    val overlayScrim: Color = Color(0x7A060B14),
    val proPrimary: Color = Color(0xFF8C5308),
    val proOnPrimary: Color = Color(0xFFFFFFFF),
    val proContainer: Color = Color(0xFFFCEBC7),
    val proOnContainer: Color = Color(0xFF4A2B02),
    val proBorder: Color = Color(0xFFC4861C)
)

val LocalPillarColors = compositionLocalOf { pillarColors(ColorSystems.DEFAULT, false) }

/**
 * Settings and account rows use distinct, WCAG-verified category icon tiles
 * balanced to fit both Deep Indigo light surfaces and deep slate dark surfaces.
 */
@Immutable
data class SettingsIconStyle(val tint: Color, val container: Color)

val LightSettingsIconStyles = mapOf(
    "theme" to SettingsIconStyle(Color(0xFF3449D8), Color(0xFFE5E9FC)),
    "app-color" to SettingsIconStyle(Color(0xFF4F46E5), Color(0xFFEDE9FE)),
    "language" to SettingsIconStyle(Color(0xFF0B7D6E), Color(0xFFD9F4EE)),
    "haptics" to SettingsIconStyle(Color(0xFFBE185D), Color(0xFFFCE7F3)),
    "sounds" to SettingsIconStyle(Color(0xFFBE185D), Color(0xFFFCE7F3)),
    "text-size" to SettingsIconStyle(Color(0xFF945F10), Color(0xFFFCEBC7)),
    "notifications" to SettingsIconStyle(Color(0xFFC93636), Color(0xFFFDE8E8)),
    "video-quality" to SettingsIconStyle(Color(0xFF1C5F9E), Color(0xFFDCEBF8)),
    "audio-quality" to SettingsIconStyle(Color(0xFF0E7490), Color(0xFFCFFAFE)),
    "storage" to SettingsIconStyle(Color(0xFF0E7C57), Color(0xFFD8F3E8)),
    "cache" to SettingsIconStyle(Color(0xFF475569), Color(0xFFE7ECF3)),
    "about" to SettingsIconStyle(Color(0xFF1D4ED8), Color(0xFFDBEAFE)),
    "my-files" to SettingsIconStyle(Color(0xFF3449D8), Color(0xFFE5E9FC)),
    "settings" to SettingsIconStyle(Color(0xFF4F46E5), Color(0xFFEDE9FE)),
    "privacy" to SettingsIconStyle(Color(0xFF0B7D6E), Color(0xFFD9F4EE)),
    "default" to SettingsIconStyle(Color(0xFF334155), Color(0xFFE7ECF3))
)

val DarkSettingsIconStyles = mapOf(
    "theme" to SettingsIconStyle(Color(0xFF8BA0FF), Color(0xFF202F7A)),
    "app-color" to SettingsIconStyle(Color(0xFFA5B4FC), Color(0xFF2E276E)),
    "language" to SettingsIconStyle(Color(0xFF38D4BE), Color(0xFF0C453E)),
    "haptics" to SettingsIconStyle(Color(0xFFF9A8D4), Color(0xFF500724)),
    "sounds" to SettingsIconStyle(Color(0xFFF9A8D4), Color(0xFF500724)),
    "text-size" to SettingsIconStyle(Color(0xFFF4B951), Color(0xFF4A2B04)),
    "notifications" to SettingsIconStyle(Color(0xFFFF7A7A), Color(0xFF5E1717)),
    "video-quality" to SettingsIconStyle(Color(0xFF6BB6FF), Color(0xFF103454)),
    "audio-quality" to SettingsIconStyle(Color(0xFF67E8F9), Color(0xFF164E63)),
    "storage" to SettingsIconStyle(Color(0xFF34D399), Color(0xFF093A2B)),
    "cache" to SettingsIconStyle(Color(0xFFCBD5E1), Color(0xFF1E293B)),
    "about" to SettingsIconStyle(Color(0xFF93C5FD), Color(0xFF172554)),
    "my-files" to SettingsIconStyle(Color(0xFF8BA0FF), Color(0xFF202F7A)),
    "settings" to SettingsIconStyle(Color(0xFFA5B4FC), Color(0xFF2E276E)),
    "privacy" to SettingsIconStyle(Color(0xFF38D4BE), Color(0xFF0C453E)),
    "default" to SettingsIconStyle(Color(0xFFCBD5E1), Color(0xFF1E293B))
)

/** Fixed icon style for a settings/account row; unknown rows get the neutral default. */
fun settingsIconStyleFor(row: String, dark: Boolean): SettingsIconStyle =
    (if (dark) DarkSettingsIconStyles else LightSettingsIconStyles)[row]
        ?: (if (dark) DarkSettingsIconStyles else LightSettingsIconStyles).getValue("default")
