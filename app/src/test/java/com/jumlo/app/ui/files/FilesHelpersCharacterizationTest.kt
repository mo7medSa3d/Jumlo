package com.jumlo.app.ui.files

import org.junit.Assert.assertEquals
import org.junit.Test

/** Characterization tests locking FilesScreen selection, sort, and grouping helper invariants. */
class FilesHelpersCharacterizationTest {
    @Test
    fun `symmetric toggles membership cleanly without mutating original set`() {
        val initial = setOf("a", "b")
        assertEquals(setOf("a", "b", "c"), initial.symmetric("c"))
        assertEquals(setOf("a"), initial.symmetric("b"))
        assertEquals(setOf("a", "b"), initial)
    }

    @Test
    fun `sort and group option keys preserve exact order`() {
        assertEquals(listOf("date", "size", "name", "type"), FileSortOptions.map { it.first })
        assertEquals(listOf("none", "date", "type"), FileGroupOptions.map { it.first })
    }
}
