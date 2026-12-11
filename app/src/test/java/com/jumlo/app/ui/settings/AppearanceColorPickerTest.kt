package com.jumlo.app.ui.settings

import androidx.activity.ComponentActivity
import com.jumlo.app.model.AppLanguage
import com.jumlo.app.ui.theme.ColorSystems
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric coverage for the four-system Deep Indigo Studio color picker. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-mdpi")
class AppearanceColorPickerTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `picker renders all four color systems`() {
        compose.setContent {
            AppearanceColorPicker(current = "INDIGO", onDismiss = {}, onSelect = {})
        }
        listOf("Deep Indigo", "Refined Teal", "Executive Graphite", "Royal Amber").forEach { name ->
            compose.onAllNodes(hasText(name)).assertCountEquals(1)
        }
    }

    @Test
    fun `selecting a color system emits its stable key`() {
        var selected: String? = null
        compose.setContent {
            AppearanceColorPicker(current = "INDIGO", onDismiss = {}, onSelect = { selected = it })
        }
        compose.onAllNodes(hasText("Executive Graphite"))[0].performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("GRAPHITE", selected)
    }

    @Test
    fun `selecting the default system emits its stable key`() {
        var selected: String? = null
        compose.setContent {
            AppearanceColorPicker(current = "GRAPHITE", onDismiss = {}, onSelect = { selected = it })
        }
        compose.onAllNodes(hasText("Deep Indigo"))[0].performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("INDIGO", selected)
    }

    @Test
    fun `arabic app language displays Arabic system names on an English device`() {
        compose.setContent {
            AppearanceColorPicker(
                current = "INDIGO", onDismiss = {}, onSelect = {},
                language = AppLanguage.ARABIC
            )
        }
        compose.onAllNodes(hasText("نيلي عميق")).assertCountEquals(1)
        compose.onAllNodes(hasText("جرافيت تنفيذي")).assertCountEquals(1)
    }

    @Test
    fun `legacy color system keys migrate cleanly to Deep Indigo Studio equivalents`() {
        assertEquals("INDIGO", ColorSystems.systemFor("COBALT").key)
        assertEquals("TEAL", ColorSystems.systemFor("EMERALD").key)
        assertEquals("GRAPHITE", ColorSystems.systemFor("SAPPHIRE").key)
        assertEquals("AMBER", ColorSystems.systemFor("AMETHYST").key)
        assertEquals("INDIGO", ColorSystems.systemFor("PINE").key)
        assertEquals("INDIGO", ColorSystems.systemFor("UNKNOWN_LEGACY").key)
    }
}
