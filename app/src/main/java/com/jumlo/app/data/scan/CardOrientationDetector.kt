package com.jumlo.app.data.scan

import android.graphics.Bitmap
import android.graphics.Matrix
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jumlo.app.data.ocr.OcrImageEnhancer
import com.jumlo.app.data.ocr.awaitNativeCompletion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Automatically fixes rotated or upside-down ID card & passport scans before A4 layout.
 * Uses ML Kit Text Recognition line baseline vectors first, falling back to ML Kit Face Detection.
 */
internal object CardOrientationDetector {
    private const val DETECT_MAX_EDGE = 960

    suspend fun autoOrientLandscape(source: Bitmap): Bitmap {
        if (source.isRecycled || source.width < 48 || source.height < 48) return source
        val maxSide = maxOf(source.width, source.height)
        val probe = if (maxSide > DETECT_MAX_EDGE) {
            val scale = DETECT_MAX_EDGE.toFloat() / maxSide
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(48),
                (source.height * scale).toInt().coerceAtLeast(48),
                true
            )
        } else source
        val rotationNeeded = try {
            var rot = detectRotationViaText(probe)
            if (rot == 0 && probe.height > probe.width) {
                rot = detectPortraitCardTurn(probe)
            } else if (rot == 0) {
                rot = detectUpsideDownViaFace(probe)
            }
            rot
        } finally {
            if (probe !== source && !probe.isRecycled) probe.recycle()
        }
        if (rotationNeeded == 0) return source
        val matrix = Matrix().apply { postRotate(rotationNeeded.toFloat()) }
        return runCatching {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        }.getOrDefault(source)
    }

    private suspend fun detectRotationViaText(source: Bitmap): Int = withTimeoutOrNull(1_600L) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val result = recognizer.process(InputImage.fromBitmap(source, 0)).awaitNativeCompletion()
            var sumDx = 0f
            var sumDy = 0f
            var lineCount = 0
            for (block in result.textBlocks) {
                for (line in block.lines) {
                    val pts = line.cornerPoints
                    if (pts != null && pts.size >= 2) {
                        val dx = (pts[1].x - pts[0].x).toFloat()
                        val dy = (pts[1].y - pts[0].y).toFloat()
                        val weight = maxOf(1, line.text.length)
                        sumDx += dx * weight
                        sumDy += dy * weight
                        lineCount++
                    }
                }
            }
            if (lineCount == 0) 0 else OcrImageEnhancer.quarterTurnFromBaselineVector(sumDx, sumDy)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            0
        } finally {
            runCatching { recognizer.close() }
        }
    } ?: 0

    private suspend fun detectPortraitCardTurn(source: Bitmap): Int = withTimeoutOrNull(1_800L) {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.08f)
            .build()
        val detector = FaceDetection.getClient(options)
        try {
            // Probe 90° and 270° rotated frames so sideways landscape cards always land right-side-up.
            for (deg in intArrayOf(90, 270)) {
                val m = Matrix().apply { postRotate(deg.toFloat()) }
                val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
                val found = try {
                    detector.process(InputImage.fromBitmap(rotated, 0)).awaitNativeCompletion().isNotEmpty()
                } finally {
                    if (rotated !== source && !rotated.isRecycled) rotated.recycle()
                }
                if (found) return@withTimeoutOrNull deg
            }
            // If a face is already upright at 0°, preserve upright portrait orientation instead of turning sideways.
            val upright = detector.process(InputImage.fromBitmap(source, 0)).awaitNativeCompletion()
            if (upright.isNotEmpty()) return@withTimeoutOrNull 0
            90
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            90
        } finally {
            runCatching { detector.close() }
        }
    } ?: 90

    private suspend fun detectUpsideDownViaFace(source: Bitmap): Int = withTimeoutOrNull(1_400L) {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.08f)
            .build()
        val detector = FaceDetection.getClient(options)
        try {
            val normal = detector.process(InputImage.fromBitmap(source, 0)).awaitNativeCompletion()
            if (normal.isNotEmpty()) return@withTimeoutOrNull 0
            val m = Matrix().apply { postRotate(180f) }
            val flipped = Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
            try {
                val inverted = detector.process(InputImage.fromBitmap(flipped, 0)).awaitNativeCompletion()
                if (inverted.isNotEmpty()) 180 else 0
            } finally {
                if (flipped !== source && !flipped.isRecycled) flipped.recycle()
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            0
        } finally {
            runCatching { detector.close() }
        }
    } ?: 0
}
