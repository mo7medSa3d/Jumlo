package com.jumlo.app.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.jumlo.app.data.jobs.CapabilityRegistry
import com.jumlo.app.model.AppLanguage
import com.jumlo.app.model.ThemeMode
import com.jumlo.app.ui.theme.JumloTheme
import com.jumlo.app.ui.tools.ToolsCatalogue
import com.jumlo.app.ui.tools.shortToolLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ToolCatalogueInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun specialistToolIsDirectlyAvailableAsAnIconTile() {
        val tool = CapabilityRegistry.tools.single { it.id == "pdf_crop" }
        var selected = ""
        compose.setContent {
            JumloTheme(ThemeMode.LIGHT, AppLanguage.ENGLISH) {
                ToolsCatalogue(listOf(tool), AppLanguage.ENGLISH, emptyList(), emptyList(), emptyList(), "", {},
                    onTool = { selected = it.id })
            }
        }
        compose.onNodeWithTag("tool.icon.pdf_crop", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(shortToolLabel(tool, AppLanguage.ENGLISH)).assertExists()
        compose.onNodeWithTag("tool.pdf_crop").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals("pdf_crop", selected) }
    }

    @Test fun persistedUsagePlacesMostUsedToolFirstWithinASection() {
        val tools = listOf("img_04", "img_02").map { id -> CapabilityRegistry.tools.single { it.id == id } }
        compose.setContent {
            JumloTheme(ThemeMode.DARK, AppLanguage.ARABIC) {
                ToolsCatalogue(tools, AppLanguage.ARABIC, listOf("img_02", "img_04"), emptyList(), emptyList(), "", {}, onTool = {})
            }
        }
        val first = compose.onNodeWithTag("tool.img_02").fetchSemanticsNode().boundsInRoot
        val last = compose.onNodeWithTag("tool.img_04").fetchSemanticsNode().boundsInRoot
        // A multi-column Arabic (RTL) grid puts the first-ranked tool on the
        // right of the same row. Rank is row-major, not strictly top-to-bottom.
        assertTrue("Ranked img_02 must precede img_04 in RTL grid",
            first.top < last.top - 1f ||
                (kotlin.math.abs(first.top - last.top) <= 1f && first.left > last.left))
        tools.forEach { compose.onNodeWithTag("tool.${it.id}").assertExists() }
    }

    @Test fun legacyHiddenToolsStayHiddenWhileSearchAliasOpensCanonicalTool() {
        val ids = listOf("img_04", "file_07", "file_encrypted_zip", "pdf_05", "pdf_06", "pdf_long_image", "pdf_07")
        val tools = ids.map { id -> CapabilityRegistry.tools.single { it.id == id } }
        val query = mutableStateOf("")
        var selected = ""
        compose.setContent {
            JumloTheme(ThemeMode.LIGHT, AppLanguage.ENGLISH) {
                ToolsCatalogue(tools, AppLanguage.ENGLISH, emptyList(),
                    emptyList(), emptyList(), query.value, { query.value = it }, onTool = { selected = it.id })
            }
        }
        // Section headers and the search bar push later tiles below the fold; scroll before asserting.
        for (toolId in listOf("img_04", "file_07", "pdf_05", "pdf_06", "pdf_long_image", "pdf_07")) {
            compose.onNodeWithTag("tools.grid").performScrollToNode(hasTestTag("tool.$toolId"))
            compose.onNodeWithTag("tool.$toolId").assertExists()
        }
        compose.onNodeWithTag("tool.file_encrypted_zip").assertDoesNotExist()

        compose.runOnIdle { query.value = "Encrypted" }
        compose.onNodeWithTag("tools.grid").performScrollToNode(hasTestTag("tool.file_07"))
        compose.onNodeWithTag("tool.file_07").assertHasClickAction().performClick()
        compose.onNodeWithTag("tool.file_encrypted_zip").assertDoesNotExist()
        compose.onNodeWithTag("tool.img_04").assertDoesNotExist()
        compose.runOnIdle { assertEquals("file_07", selected) }

        compose.runOnIdle { query.value = "extract pages" }
        compose.onNodeWithTag("tools.grid").performScrollToNode(hasTestTag("tool.pdf_05"))
        compose.onNodeWithTag("tool.pdf_05").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals("pdf_05", selected) }
    }

    @Test fun anEmptySearchResultProvidesResetAction() {
        val tool = CapabilityRegistry.tools.single { it.id == "pdf_crop" }
        var reset = false
        compose.setContent {
            JumloTheme(ThemeMode.LIGHT, AppLanguage.ARABIC) {
                ToolsCatalogue(listOf(tool), AppLanguage.ARABIC, emptyList(), emptyList(), emptyList(), "no-such-tool", { reset = it.isEmpty() }, onTool = {})
            }
        }
        compose.onNodeWithTag("tool.pdf_crop").assertDoesNotExist()
        compose.onAllNodes(hasClickAction()).onLast().performClick()
        compose.runOnIdle { assertEquals(true, reset) }
    }
}
