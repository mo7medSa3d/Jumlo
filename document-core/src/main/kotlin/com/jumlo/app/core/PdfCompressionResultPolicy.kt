package com.jumlo.app.core

import kotlin.math.roundToInt

/**
 * Interpret measured PDF output bytes, not the number of images the codec attempted.
 *
 * Skipped images are a useful warning only when the result actually became smaller.
 * An unchanged export must not announce even a partial size reduction.
 * This stays Android-free and accepts only validated nonempty, non-growing output.
 */
data class PdfCompressionVerdict(
    val smaller: Boolean,
    val savedBytes: Long,
    val notice: String?,
    val reachedTarget: Boolean = true,
    val usedRasterFallback: Boolean = false,
    val achievedPercent: Int = 0,
    val maxNonRasterPercent: Int? = null
)

object PdfCompressionResultPolicy {
    fun classify(originalBytes: Long, outputBytes: Long, skippedImages: Int): PdfCompressionVerdict {
        return classifyDetailed(
            originalBytes = originalBytes,
            outputBytes = outputBytes,
            skippedImages = skippedImages,
            targetBytes = 0L,
            usedRasterFallback = false
        )
    }

    fun classifyDetailed(
        originalBytes: Long,
        outputBytes: Long,
        skippedImages: Int,
        targetBytes: Long = 0L,
        usedRasterFallback: Boolean = false,
        maxNonRasterBytes: Long? = null
    ): PdfCompressionVerdict {
        require(originalBytes > 0L && outputBytes in 1..originalBytes) { "PDF_VERIFY_FAILED" }
        require(skippedImages >= 0) { "INVALID_COMPRESS_SETTINGS" }
        val saved = originalBytes - outputBytes
        val achievedPct = ((saved.toDouble() * 100.0) / originalBytes.toDouble()).roundToInt().coerceIn(0, 99)
        val reached = targetBytes <= 0L || outputBytes <= targetBytes || achievedPct >=
            (((originalBytes - targetBytes).toDouble() * 100.0 / originalBytes.toDouble()).roundToInt() - 5)
        val maxNonRasterPct = maxNonRasterBytes?.takeIf { it in 1..originalBytes }?.let {
            (((originalBytes - it).toDouble() * 100.0) / originalBytes.toDouble()).roundToInt().coerceIn(0, 99)
        }
        val note = when {
            saved == 0L -> "PDF_NOT_COMPRESSIBLE"
            targetBytes > 0L && !reached && !usedRasterFallback -> "PDF_TARGET_UNREACHABLE_WITHOUT_RASTER"
            skippedImages > 0 -> "PDF_IMAGE_COMPRESSION_PARTIAL"
            else -> null
        }
        return PdfCompressionVerdict(
            smaller = saved > 0L,
            savedBytes = saved,
            notice = note,
            reachedTarget = reached,
            usedRasterFallback = usedRasterFallback,
            achievedPercent = achievedPct,
            maxNonRasterPercent = maxNonRasterPct
        )
    }
}
