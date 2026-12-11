package com.jumlo.app.ui.settings

import com.jumlo.app.model.AppLanguage
import com.jumlo.app.model.AppSettingsState
import com.jumlo.app.ui.theme.ColorSystems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ColorSystemLocalizationTest {
    @Test fun arabicPreferenceUsesArabicSystemName() {
        val system = ColorSystems.ALL.first { it.key == "AMBER" }
        assertEquals(system.nameAr, colorSystemLabel(system.key, AppLanguage.ARABIC))
        assertEquals(system.nameEn, colorSystemLabel(system.key, AppLanguage.ENGLISH))
    }

    @Test fun allSystemNamesHaveBilingualSettingsLabels() {
        ColorSystems.ALL.forEach { system ->
            assertEquals(system.nameAr, colorSystemLabel(system.key, AppLanguage.ARABIC))
            assertEquals(system.nameEn, colorSystemLabel(system.key, AppLanguage.ENGLISH))
        }
    }

    @Test fun invalidStoredSystemFallsBackToLocalizedIndigo() {
        val indigo = ColorSystems.ALL.first { it.key == "INDIGO" }
        assertEquals(indigo.nameAr, colorSystemLabel("unrecognised", AppLanguage.ARABIC))
        assertEquals(indigo.nameEn, colorSystemLabel("unrecognised", AppLanguage.ENGLISH))
    }

    @Test fun legacyKeysMigrateCleanlyToDeepIndigoStudioSystems() {
        assertEquals(ColorSystems.INDIGO.nameEn, colorSystemLabel("COBALT", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.INDIGO.nameEn, colorSystemLabel("SUNSET", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.INDIGO.nameEn, colorSystemLabel("PINE", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.TEAL.nameEn, colorSystemLabel("EMERALD", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.TEAL.nameEn, colorSystemLabel("LUIGI", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.GRAPHITE.nameEn, colorSystemLabel("SAPPHIRE", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.GRAPHITE.nameEn, colorSystemLabel("AURORA", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.GRAPHITE.nameEn, colorSystemLabel("INK", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.AMBER.nameEn, colorSystemLabel("AMETHYST", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.AMBER.nameEn, colorSystemLabel("VIOLA", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.AMBER.nameEn, colorSystemLabel("VERMILION", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.AMBER.nameEn, colorSystemLabel("OCHRE", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.DEFAULT.nameEn, colorSystemLabel("CLAY", AppLanguage.ENGLISH))
        assertEquals(ColorSystems.DEFAULT.nameEn, colorSystemLabel("#3478CC", AppLanguage.ENGLISH))
    }

    @Test fun settingsDefaultToSystemLanguageAndIndigoWithoutDynamicColor() {
        val defaults = AppSettingsState()
        assertEquals(AppLanguage.SYSTEM, defaults.language)
        assertEquals("INDIGO", defaults.colorSystem)
        assertFalse(defaults.dynamicColorEnabled)
        assertEquals("", AppLanguage.SYSTEM.code)
        assertTrue(AppLanguage.ARABIC.isRtl)
        assertFalse(AppLanguage.ENGLISH.isRtl)
    }

    @Test fun systemLanguageFollowsDeviceLocaleRtlAndLabels() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar"))
            assertTrue(AppLanguage.SYSTEM.isRtl)
            assertEquals(ColorSystems.INDIGO.nameAr, colorSystemLabel("INDIGO", AppLanguage.SYSTEM))

            Locale.setDefault(Locale.US)
            assertFalse(AppLanguage.SYSTEM.isRtl)
            assertEquals(ColorSystems.INDIGO.nameEn, colorSystemLabel("INDIGO", AppLanguage.SYSTEM))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
