package com.jumlo.app.data.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProFeaturePolicyTest {
    @Test
    fun proToolsRemoveLocalTrialsAndAllowTestingWhenPaywallDisabled() {
        val expectedPro = setOf(
            "img_bg_remove", "pdf_ocr", "scan_id_card",
            "pdf_to_docx", "pdf_to_pptx", "office_to_pdf", "pdf_long_image",
            "pdf_signature", "pdf_protect", "pdf_privacy_redact", "pdf_stamp", "img_watermark",
            "file_batch_rename"
        )
        expectedPro.forEach { assertTrue("Expected Pro: $it", ProFeaturePolicy.isProTool(it)) }
        val expectedFree = setOf(
            "scan_doc", "pdf_01", "pdf_02", "pdf_03", "pdf_04", "pdf_05", "pdf_06", "pdf_07",
            "pdf_compress", "pdf_crop", "pdf_nup",
            "img_01", "img_02", "img_04", "img_join",
            "file_07", "file_08", "dl_media"
        )
        expectedFree.forEach { assertFalse("Expected Free: $it", ProFeaturePolicy.isProTool(it)) }

        assertEquals(0, ProFeaturePolicy.FREE_PRO_TRIAL_USES)
        assertEquals(0, ProFeaturePolicy.remainingFreeTrials(0))
        assertEquals(0, ProFeaturePolicy.remainingFreeTrials(3))
        assertEquals(0, ProFeaturePolicy.remainingFreeTrials(99))

        // Testing mode: ENFORCE_PRO_PAYWALL == false unlocks all Pro tools and Vault folders for QA.
        assertFalse(ProFeaturePolicy.ENFORCE_PRO_PAYWALL)
        expectedPro.forEach { toolId ->
            assertTrue("Expected unlocked during QA: $toolId", ProFeaturePolicy.canRunTool(toolId, isPro = false, usedCount = 0))
        }
        assertTrue(ProFeaturePolicy.canLockMoreVaultFolders(1, isPro = false))

        // Strict Play Store release gating (enforcePaywall = true): zero complimentary runs; subscription required immediately.
        expectedPro.forEach { toolId ->
            assertFalse("Expected Pro paywall on launch: $toolId", ProFeaturePolicy.canRunTool(toolId, isPro = false, usedCount = 0, enforcePaywall = true))
            assertTrue("Expected Pro unlock with subscription: $toolId", ProFeaturePolicy.canRunTool(toolId, isPro = true, usedCount = 0, enforcePaywall = true))
        }
        expectedFree.forEach { toolId ->
            assertTrue("Expected Free on launch: $toolId", ProFeaturePolicy.canRunTool(toolId, isPro = false, usedCount = 50, enforcePaywall = true))
        }
    }

    @Test
    fun vaultAllowsFirstFolderFreeAndUnlocksUnlimitedWithProWhenEnforced() {
        assertTrue(ProFeaturePolicy.canLockMoreVaultFolders(0, isPro = false, enforcePaywall = true))
        assertFalse(ProFeaturePolicy.canLockMoreVaultFolders(1, isPro = false, enforcePaywall = true))
        assertTrue(ProFeaturePolicy.canLockMoreVaultFolders(1, isPro = true, enforcePaywall = true))
        assertTrue(ProFeaturePolicy.canLockMoreVaultFolders(12, isPro = true, enforcePaywall = true))
    }

    @Test
    fun manageSubscriptionUrlTargetsPlayStoreAnnualSku() {
        assertEquals(
            "https://play.google.com/store/account/subscriptions?sku=jumlo_pro_annual&package=com.jumlo.app",
            JumloBillingManager.manageSubscriptionUrl("com.jumlo.app")
        )
    }

    @Test
    fun parseIsoPeriodDaysConvertsDaysWeeksAndMonths() {
        assertEquals(3, JumloBillingManager.parseIsoPeriodDays("P3D"))
        assertEquals(7, JumloBillingManager.parseIsoPeriodDays("p1w"))
        assertEquals(30, JumloBillingManager.parseIsoPeriodDays("P1M"))
        assertEquals(null, JumloBillingManager.parseIsoPeriodDays("invalid"))
        assertEquals(null, JumloBillingManager.parseIsoPeriodDays("P0D"))
    }
}
