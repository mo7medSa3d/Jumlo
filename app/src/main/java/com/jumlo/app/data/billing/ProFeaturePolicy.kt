package com.jumlo.app.data.billing

/**
 * Single source of truth for Jumlo Pro capabilities, paywall enforcement toggle, and Royal Gold prestige perks.
 */
object ProFeaturePolicy {
    // Set to true before Play Store launch to strictly require an active Pro subscription for Pro tools and extra Vault folders.
    const val ENFORCE_PRO_PAYWALL = false
    const val FREE_PRO_TRIAL_USES = 0

    /**
     * Strategic Play-Store freemium split:
     * - Free tier (17 tools): daily essentials (Smart Scan, PDF Reader, Merge, Split, Organize, Extract,
     *   Compress, Crop, Images→PDF, PDF→Images, 2/4-per-sheet, Image Convert/Resize/Edit/Collage, ZIP, 1 Vault folder).
     * - Pro tier (13 tools + Unlimited Vault + Royal Gold prestige perks):
     *   AI Studio, Full Office↔PDF Suite, Security/Legal Signing & Redaction, Branding & Batch Automation.
     */
    val PRO_TOOL_IDS: Set<String> = setOf(
        // AI & Studio Capture
        "img_bg_remove",
        "pdf_ocr",
        "scan_id_card",
        // Full Office <-> PDF & Long-Share Conversion Suite
        "pdf_to_docx",
        "pdf_to_pptx",
        "office_to_pdf",
        "pdf_long_image",
        // Security, Legal & Branding
        "pdf_signature",
        "pdf_protect",
        "pdf_privacy_redact",
        "pdf_stamp",
        "img_watermark",
        // Power Automation
        "file_batch_rename"
    )

    fun isProTool(toolId: String): Boolean = toolId in PRO_TOOL_IDS

    fun remainingFreeTrials(usedCount: Int): Int =
        (FREE_PRO_TRIAL_USES - usedCount.coerceAtLeast(0)).coerceAtLeast(0)

    fun canRunTool(
        toolId: String,
        isPro: Boolean,
        usedCount: Int = 0,
        enforcePaywall: Boolean = ENFORCE_PRO_PAYWALL
    ): Boolean = !enforcePaywall || isPro || !isProTool(toolId) || remainingFreeTrials(usedCount) > 0

    fun canLockMoreVaultFolders(
        existingLockedCount: Int,
        isPro: Boolean,
        enforcePaywall: Boolean = ENFORCE_PRO_PAYWALL
    ): Boolean = !enforcePaywall || isPro || existingLockedCount < 1
}
