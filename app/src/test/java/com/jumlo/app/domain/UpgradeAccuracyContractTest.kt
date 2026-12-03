package com.jumlo.app.domain

import com.jumlo.app.core.ExternalIntakePolicy
import com.jumlo.app.core.SourceMediaType
import com.jumlo.app.model.AppSettingsState
import com.jumlo.app.model.FileFolder
import com.jumlo.app.ui.files.isOutputLockedByVault
import com.jumlo.app.ui.scan.DocumentQuadGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpgradeAccuracyContractTest {
    @Test
    fun detectQuadFindsInsetIdCardAndRejectsSingleEdgeFrame() {
        val w = 160
        val h = 160
        // Inset ~30% area ID card centered inside frame (farther than old 0.28 / 0.42 bounds).
        val cardLum = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 34..125 && y in 42..117) 240 else 30
        }
        val quad = DocumentQuadGeometry.detectQuadFromLuma(cardLum, w, h)
        assertFalse("Inset ID card (~29% area) must be detected", quad.isFullFrame())
        assertTrue(DocumentQuadGeometry.isValid(quad))
        assertTrue(quad.tl.x in 0.16f..0.28f)
        assertTrue(quad.tr.x in 0.72f..0.84f)

        // Single strong horizontal edge only must fall back to FULL rather than producing a 1-edge crop.
        val oneEdgeLum = IntArray(w * h) { idx ->
            val y = idx / w
            if (y > 24) 220 else 25
        }
        assertTrue(
            "Single-edge gradient must fall back to FULL",
            DocumentQuadGeometry.detectQuadFromLuma(oneEdgeLum, w, h).isFullFrame()
        )
    }

    @Test
    fun sourceMediaTypeDistinguishesOoxmlFromZipAndNewContainers() {
        val pkHeader = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 0)
        assertEquals(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            SourceMediaType.resolve("application/octet-stream", "Report.docx", pkHeader)
        )
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            SourceMediaType.resolve("application/octet-stream", "Sheet.xlsx", pkHeader)
        )
        assertEquals(
            "application/zip",
            SourceMediaType.resolve("application/octet-stream", "archive.zip", pkHeader)
        )
        val rarHeader = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00)
        assertEquals("application/vnd.rar", SourceMediaType.resolve(null, "pack.rar", rarHeader))
    }

    @Test
    fun externalIntakeRoutesOoxmlToOfficeToPdf() {
        assertEquals(
            "office_to_pdf",
            ExternalIntakePolicy.toolFor(listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        )
        assertEquals(
            "office_to_pdf",
            ExternalIntakePolicy.toolFor(listOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        )
    }

    @Test
    fun vaultAncestorLockProtectsNestedSubfolderOutputs() {
        val rootVault = FileFolder(id = "f-root", name = "Private", createdAtEpochMs = 1L)
        val childFolder = FileFolder(id = "f-child", name = "IDs", createdAtEpochMs = 2L, parentId = "f-root")
        val settings = AppSettingsState(
            fileFolders = listOf(rootVault, childFolder),
            lockedFolderIds = setOf("f-root"),
            outputFolderIds = mapOf("out-1" to "f-child", "out-2" to "other")
        )
        assertTrue(isOutputLockedByVault("out-1", settings))
        assertFalse(isOutputLockedByVault("out-2", settings))
    }
}
