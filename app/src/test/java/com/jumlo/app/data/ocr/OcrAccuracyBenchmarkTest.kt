package com.jumlo.app.data.ocr

import com.jumlo.app.core.OcrTextPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Quantitative OCR pipeline validation:
 * - Character Error Rate (CER) & Word Error Rate (WER) on EN, AR, and mixed AR+EN normalization
 * - Adaptive contrast gain selection (clean scans stay neutral 1.0f; faint scans boost)
 * - Deskew projection angle accuracy on level and tilted synthetic text pages
 */
class OcrAccuracyBenchmarkTest {

    private fun levenshtein(a: List<String>, b: List<String>): Int {
        val m = a.size
        val n = b.size
        if (m == 0) return n
        if (n == 0) return m
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[n]
    }

    private fun cer(reference: String, hypothesis: String): Double {
        if (reference.isEmpty()) return if (hypothesis.isEmpty()) 0.0 else 1.0
        val refChars = reference.map { it.toString() }
        val hypChars = hypothesis.map { it.toString() }
        return levenshtein(refChars, hypChars).toDouble() / refChars.size.toDouble()
    }

    private fun wer(reference: String, hypothesis: String): Double {
        val refWords = reference.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val hypWords = hypothesis.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (refWords.isEmpty()) return if (hypWords.isEmpty()) 0.0 else 1.0
        return levenshtein(refWords, hypWords).toDouble() / refWords.size.toDouble()
    }

    @Test
    fun utf8NormalizationAchievesZeroCerAndWerAcrossEnglishArabicAndMixedText() {
        val cases = listOf(
            // English + numbers/dates with stray BOM/CR/isolate marks
            Pair(
                "Invoice #2026-0412\nTotal: $1,240.50\nDue: 15 Dec 2026",
                "\uFEFFInvoice #2026-0412\r\n  Total:\t$1,240.50  \r\n\u2066Due: 15 Dec 2026\u2069\r\n"
            ),
            // Arabic with Presentation Forms (0xFE70..0xFEFF) + bidi overrides
            Pair(
                "فاتورة رقم ٢٠٢٦\nالإجمالي: ١٢٥٠ جنيه مصري",
                "\u200F\u202Bفاتورة رقم ٢٠٢٦\u202C\r\n\u00ADالإجمالي: ١٢٥٠ جنيه مصري\u200E"
            ),
            // Mixed Arabic + English paragraphs (multiple blank lines collapse to one paragraph break)
            Pair(
                "تقرير Jumlo PDF الإصدار 2.4\n\nالتاريخ: 2026-12-10",
                "  \u2066تقرير Jumlo PDF الإصدار 2.4\u2069  \r\n\r\n\r\nالتاريخ: 2026-12-10  "
            )
        )

        for ((groundTruth, rawOcr) in cases) {
            val normalized = OcrTextPolicy.normalizeUtf8(rawOcr)
            val cErr = cer(groundTruth, normalized)
            val wErr = wer(groundTruth, normalized)
            assertEquals("Expected 0.0 CER for: $groundTruth", 0.0, cErr, 1e-6)
            assertEquals("Expected 0.0 WER for: $groundTruth", 0.0, wErr, 1e-6)
        }
    }

    @Test
    fun adaptiveContrastPreservesCleanScansAndBoostsFaintScans() {
        // 1. Clean digital / crisp white-paper scan (black text luma=15 on white paper luma=250)
        val cleanLuma = IntArray(1000) { i -> if (i % 6 == 0) 15 else 250 }
        assertEquals(
            "Clean high-contrast scan must stay neutral (1.0f) to avoid clipping thin diacritics",
            1.0f,
            OcrImageEnhancer.chooseAdaptiveContrastGain(cleanLuma),
            1e-4f
        )

        // 2. Moderate contrast scan (dark gray 70 on off-white 190, spread=120)
        val moderateLuma = IntArray(1000) { i -> if (i % 6 == 0) 70 else 190 }
        assertEquals(1.22f, OcrImageEnhancer.chooseAdaptiveContrastGain(moderateLuma), 1e-4f)

        // 3. Faint / low-contrast photocopy (luma 110 on dim paper 165, spread=55)
        val faintLuma = IntArray(1000) { i -> if (i % 6 == 0) 110 else 165 }
        assertEquals(1.40f, OcrImageEnhancer.chooseAdaptiveContrastGain(faintLuma), 1e-4f)
    }

    @Test
    fun skewEstimatorDetectsLevelAndTiltedSyntheticTextLinesAccurately() {
        val w = 160
        val h = 160

        fun synthesizeTextLuma(tiltDeg: Double): IntArray {
            val luma = IntArray(w * h) { 245 }
            val rad = Math.toRadians(tiltDeg)
            val c = cos(rad)
            val s = sin(rad)
            val cx = w * 0.5
            val cy = h * 0.5
            // Draw 7 horizontal text lines rotated by tiltDeg
            for (lineIdx in 0 until 7) {
                val baseY = 24.0 + lineIdx * 18.0
                for (px in 20 until 140) {
                    for (thickness in -1..1) {
                        val dx = px - cx
                        val dy = (baseY + thickness) - cy
                        val rx = (dx * c - dy * s + cx).roundToInt()
                        val ry = (dx * s + dy * c + cy).roundToInt()
                        if (rx in 0 until w && ry in 0 until h) {
                            luma[ry * w + rx] = 20
                        }
                    }
                }
            }
            return luma
        }

        val levelEstimate = OcrImageEnhancer.estimateSkewDegrees(synthesizeTextLuma(0.0), w, h)
        assertEquals("Level page should report 0 skew", 0f, levelEstimate, 0.01f)

        val tiltedPlus5 = OcrImageEnhancer.estimateSkewDegrees(synthesizeTextLuma(5.0), w, h)
        assertTrue("Expected deskew correction near -5 deg, got $tiltedPlus5", abs(tiltedPlus5 - (-5f)) <= 1.5f)

        val tiltedMinus4 = OcrImageEnhancer.estimateSkewDegrees(synthesizeTextLuma(-4.0), w, h)
        assertTrue("Expected deskew correction near +4 deg, got $tiltedMinus4", abs(tiltedMinus4 - 4f) <= 1.5f)
    }
}
