package com.jumlo.app.data.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProFeaturePolicyTest {
    @Test
    fun proToolsAllowThreeComplimentaryRunsThenRequirePro() {
        assertTrue(ProFeaturePolicy.isProTool("img_bg_remove"))
        assertTrue(ProFeaturePolicy.isProTool("pdf_ocr"))
        assertTrue(ProFeaturePolicy.isProTool("scan_id_card"))
        assertFalse(ProFeaturePolicy.isProTool("pdf_compress"))
        assertFalse(ProFeaturePolicy.isProTool("pdf_03"))

        assertEquals(3, ProFeaturePolicy.remainingFreeTrials(0))
        assertEquals(1, ProFeaturePolicy.remainingFreeTrials(2))
        assertEquals(0, ProFeaturePolicy.remainingFreeTrials(3))
        assertEquals(0, ProFeaturePolicy.remainingFreeTrials(99))

        assertTrue(ProFeaturePolicy.canRunTool("img_bg_remove", isPro = false, usedCount = 0))
        assertTrue(ProFeaturePolicy.canRunTool("img_bg_remove", isPro = false, usedCount = 2))
        assertFalse(ProFeaturePolicy.canRunTool("img_bg_remove", isPro = false, usedCount = 3))
        assertTrue(ProFeaturePolicy.canRunTool("img_bg_remove", isPro = true, usedCount = 50))
        assertTrue(ProFeaturePolicy.canRunTool("pdf_compress", isPro = false, usedCount = 50))
    }

    @Test
    fun vaultAllowsFirstFolderFreeAndUnlocksUnlimitedWithPro() {
        assertTrue(ProFeaturePolicy.canLockMoreVaultFolders(0, isPro = false))
        assertFalse(ProFeaturePolicy.canLockMoreVaultFolders(1, isPro = false))
        assertTrue(ProFeaturePolicy.canLockMoreVaultFolders(1, isPro = true))
        assertTrue(ProFeaturePolicy.canLockMoreVaultFolders(12, isPro = true))
    }
}
