package com.jumlo.app.data.billing

/**
 * Single source of truth for Jumlo Pro capabilities, smart trial quota, and Royal Gold prestige perks.
 */
object ProFeaturePolicy {
    const val FREE_PRO_TRIAL_USES = 3

    val PRO_TOOL_IDS: Set<String> = setOf(
        "scan_id_card",
        "img_bg_remove",
        "pdf_ocr",
        "pdf_to_docx",
        "pdf_to_pptx",
        "pdf_signature",
        "pdf_privacy_redact"
    )

    fun isProTool(toolId: String): Boolean = toolId in PRO_TOOL_IDS

    fun remainingFreeTrials(usedCount: Int): Int =
        (FREE_PRO_TRIAL_USES - usedCount.coerceAtLeast(0)).coerceAtLeast(0)

    fun canRunTool(toolId: String, isPro: Boolean, usedCount: Int): Boolean =
        isPro || !isProTool(toolId) || remainingFreeTrials(usedCount) > 0

    fun canLockMoreVaultFolders(existingLockedCount: Int, isPro: Boolean): Boolean =
        isPro || existingLockedCount < 1
}
