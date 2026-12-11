package com.jumlo.app.ui

import com.jumlo.app.ui.files.reconcileSelection
import com.jumlo.app.ui.settings.formatDisplayVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiPolishRegressionTest {

    @Test
    fun formatDisplayVersion_stripsBuildFlavorSuffix() {
        assertEquals("1.6.0", formatDisplayVersion("1.6.0-compact"))
        assertEquals("1.6.0", formatDisplayVersion("1.6.0-debug"))
        assertEquals("1.6.0", formatDisplayVersion("1.6.0"))
        assertEquals("2.0.1", formatDisplayVersion(" 2.0.1-play "))
    }

    @Test
    fun reconcileSelection_exitsSelectionModeWhenVisibleIsEmpty() {
        val (selected, selecting) = reconcileSelection(
            selectedIds = setOf("1", "2", "3", "4"),
            visibleIds = emptySet(),
            selecting = true
        )
        assertTrue(selected.isEmpty())
        assertFalse(selecting)
    }

    @Test
    fun reconcileSelection_intersectsWithVisibleItems() {
        val (selected, selecting) = reconcileSelection(
            selectedIds = setOf("a", "b", "c"),
            visibleIds = setOf("b", "d"),
            selecting = true
        )
        assertEquals(setOf("b"), selected)
        assertTrue(selecting)
    }
}
