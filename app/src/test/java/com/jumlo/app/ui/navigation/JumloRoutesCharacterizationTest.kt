package com.jumlo.app.ui.navigation

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Characterization tests locking Jumlo's navigation route schema and root tab sets. */
class JumloRoutesCharacterizationTest {
    private val json = Json { encodeDefaults = true }

    @Test
    fun `root routes remain the four primary tabs`() {
        assertEquals(setOf("home", "tools", "files", "settings"), ROOT_ROUTES)
        assertEquals(setOf("files", "workspace"), DROP_TARGET_ROUTES)
        assertTrue("dl_media" in MEDIA_WORKSPACE_TOOLS)
    }

    @Test
    fun `serializable route arguments round-trip losslessly`() {
        val scan = ScanRoute(transitionOrigin = "home", initialMode = "id_card")
        assertEquals(scan, json.decodeFromString<ScanRoute>(json.encodeToString(scan)))

        val tool = ToolRoute(toolId = "pdf_merge", transitionOrigin = "tools")
        assertEquals(tool, json.decodeFromString<ToolRoute>(json.encodeToString(tool)))

        val viewer = ViewerRoute(
            uri = "content://com.jumlo.app/doc/1",
            title = "Invoice.pdf",
            returnTab = "files",
            mimeType = "application/pdf"
        )
        assertEquals(viewer, json.decodeFromString<ViewerRoute>(json.encodeToString(viewer)))

        val job = JobRoute(jobId = "job-42", returnTab = "home")
        assertEquals(job, json.decodeFromString<JobRoute>(json.encodeToString(job)))
    }
}
