package com.jumlo.app.data.processing

import android.graphics.Bitmap
import android.graphics.Color
import com.jumlo.app.data.jobs.OperationFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Quantitative validation suite for Background Removal matting, edge decontamination,
 * and transparent PNG output integrity. Computes IoU, F1, Boundary F1, Alpha SAD, and Alpha MSE
 * against synthetic ground-truth alpha mattes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundRemovalAccuracyTest {

    private data class MatteMetrics(
        val iou: Double,
        val f1: Double,
        val boundaryF1: Double,
        val meanSad: Double,
        val mse: Double
    )

    private fun evaluateMatte(
        predAlpha: IntArray,
        gtAlpha: IntArray,
        w: Int,
        h: Int,
        binThreshold: Int = 128
    ): MatteMetrics {
        var tp = 0L; var fp = 0L; var fn = 0L
        var bTp = 0L; var bFp = 0L; var bFn = 0L
        var sadSum = 0.0
        var mseSum = 0.0

        fun isBoundary(arr: IntArray, x: Int, y: Int): Boolean {
            val fg = arr[y * w + x] >= binThreshold
            for (dy in -1..1) {
                val ny = y + dy
                if (ny !in 0 until h) continue
                for (dx in -1..1) {
                    val nx = x + dx
                    if (nx !in 0 until w) continue
                    if ((arr[ny * w + nx] >= binThreshold) != fg) return true
                }
            }
            return false
        }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val p = predAlpha[i] / 255.0
                val g = gtAlpha[i] / 255.0
                val diff = abs(p - g)
                sadSum += diff
                mseSum += diff * diff

                val pFg = predAlpha[i] >= binThreshold
                val gFg = gtAlpha[i] >= binThreshold
                when {
                    pFg && gFg -> tp++
                    pFg && !gFg -> fp++
                    !pFg && gFg -> fn++
                }

                if (isBoundary(gtAlpha, x, y)) {
                    when {
                        pFg && gFg -> bTp++
                        pFg && !gFg -> bFp++
                        !pFg && gFg -> bFn++
                    }
                }
            }
        }
        val n = (w * h).toDouble()
        val iou = if (tp + fp + fn == 0L) 1.0 else tp.toDouble() / (tp + fp + fn).toDouble()
        val f1 = if (2 * tp + fp + fn == 0L) 1.0 else (2.0 * tp) / (2.0 * tp + fp + fn).toDouble()
        val boundaryF1 = if (2 * bTp + bFp + bFn == 0L) 1.0 else (2.0 * bTp) / (2.0 * bTp + bFp + bFn).toDouble()
        return MatteMetrics(iou, f1, boundaryF1, sadSum / n, mseSum / n)
    }

    @Test
    fun portraitSoftHairOverBrightBackgroundMeetsAccuracyTargets() {
        val w = 64
        val h = 64
        val cx = 32.0
        val cy = 32.0
        val solidR = 16.0
        val softR = 19.0
        val pixels = IntArray(w * h)
        val gtAlpha = IntArray(w * h)
        val conf = FloatArray(w * h)

        val fgR = 44; val fgG = 32; val fgB = 26 // dark hair
        val bgR = 248; val bgG = 250; val bgB = 252 // bright studio background

        for (y in 0 until h) {
            for (x in 0 until w) {
                val d = hypot(x - cx, y - cy)
                val a = when {
                    d <= solidR -> 1.0f
                    d >= softR -> 0.0f
                    else -> ((softR - d) / (softR - solidR)).toFloat()
                }
                val i = y * w + x
                gtAlpha[i] = (a * 255f).roundToInt().coerceIn(0, 255)
                conf[i] = a.coerceIn(0.01f, 0.99f)
                val r = (fgR * a + bgR * (1f - a)).roundToInt().coerceIn(0, 255)
                val g = (fgG * a + bgG * (1f - a)).roundToInt().coerceIn(0, 255)
                val b = (fgB * a + bgB * (1f - a)).roundToInt().coerceIn(0, 255)
                pixels[i] = Color.argb(255, r, g, b)
            }
        }

        SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(
            pixels, conf, w, h, SubjectSegmentationEngine.PRECISION_BALANCED
        )
        val predAlpha = IntArray(w * h) { (pixels[it] ushr 24) and 0xFF }
        val metrics = evaluateMatte(predAlpha, gtAlpha, w, h)

        assertTrue("Portrait IoU (${metrics.iou}) should be >= 0.90", metrics.iou >= 0.90)
        assertTrue("Portrait F1 (${metrics.f1}) should be >= 0.94", metrics.f1 >= 0.94)
        assertTrue("Portrait Boundary F1 (${metrics.boundaryF1}) should be >= 0.80", metrics.boundaryF1 >= 0.80)
        assertTrue("Portrait Alpha SAD (${metrics.meanSad}) should be <= 0.05", metrics.meanSad <= 0.05)
        assertTrue("Portrait Alpha MSE (${metrics.mse}) should be <= 0.02", metrics.mse <= 0.02)

        // Verify background color halo decontamination on surviving soft edge pixels.
        var softChecked = 0
        var decontaminated = 0
        for (i in pixels.indices) {
            val a = predAlpha[i]
            if (a in 30..200) {
                softChecked++
                val r = (pixels[i] ushr 16) and 0xFF
                if (r < 160) decontaminated++
            }
        }
        assertTrue("Expected soft edge pixels to be checked", softChecked > 0)
        assertTrue("Expected majority of soft edge pixels decontaminated toward dark hair", decontaminated * 2 >= softChecked)
    }

    @Test
    fun sharpProductOverComplexBackgroundAndClutterPrunesNoiseAndMeetsAccuracyTargets() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h)
        val gtAlpha = IntArray(w * h)
        val conf = FloatArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val inProduct = x in 16..47 && y in 12..51
                if (inProduct) {
                    gtAlpha[i] = 255
                    conf[i] = 0.97f
                    pixels[i] = Color.argb(255, 22, 118, 122)
                } else {
                    gtAlpha[i] = 0
                    conf[i] = 0.02f
                    // Complex checkerboard textured background
                    val checker = ((x / 4) + (y / 4)) % 2 == 0
                    pixels[i] = if (checker) Color.argb(255, 210, 190, 170) else Color.argb(255, 90, 110, 130)
                }
            }
        }
        // Inject 2px detached background false-positive speck in top-left corner
        conf[2 * w + 2] = 0.92f
        conf[2 * w + 3] = 0.92f

        SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(
            pixels, conf, w, h, SubjectSegmentationEngine.PRECISION_BALANCED
        )
        val predAlpha = IntArray(w * h) { (pixels[it] ushr 24) and 0xFF }
        val metrics = evaluateMatte(predAlpha, gtAlpha, w, h)

        assertTrue("Product IoU (${metrics.iou}) should be >= 0.96", metrics.iou >= 0.96)
        assertTrue("Product F1 (${metrics.f1}) should be >= 0.98", metrics.f1 >= 0.98)
        assertTrue("Product Alpha SAD (${metrics.meanSad}) should be <= 0.02", metrics.meanSad <= 0.02)
        assertEquals("Detached corner clutter must be pruned", 0, predAlpha[2 * w + 2])
    }

    @Test
    fun transparentPngOutputVerificationAcceptsValidAndRejectsInvalidOutputs() {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "jumlo-bg-verify-${System.nanoTime()}").apply { mkdirs() }
        try {
            // 1. Valid transparent PNG (subject core + transparent border)
            val validPng = File(tmpDir, "valid.png")
            val bmp = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply {
                setHasAlpha(true)
                eraseColor(Color.TRANSPARENT)
                for (y in 6..17) for (x in 6..17) setPixel(x, y, Color.argb(255, 18, 88, 72))
            }
            FileOutputStream(validPng).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            ImageOperationHandler.verifyTransparentPngOutput(validPng, 24, 24)

            // 2. Fully opaque PNG must be rejected
            val opaquePng = File(tmpDir, "opaque.png")
            val opaqueBmp = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            FileOutputStream(opaquePng).use { opaqueBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            opaqueBmp.recycle()
            assertThrows(OperationFailure::class.java) {
                ImageOperationHandler.verifyTransparentPngOutput(opaquePng, 24, 24)
            }

            // 3. Corrupted/non-PNG file must be rejected
            val badFile = File(tmpDir, "corrupt.png").apply { writeText("NOT A PNG") }
            assertThrows(OperationFailure::class.java) {
                ImageOperationHandler.verifyTransparentPngOutput(badFile, 24, 24)
            }

            // 4. Empty file must be rejected
            val emptyFile = File(tmpDir, "empty.png").apply { createNewFile() }
            assertThrows(OperationFailure::class.java) {
                ImageOperationHandler.verifyTransparentPngOutput(emptyFile, 24, 24)
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
