package com.jumlo.app.data.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.jumlo.app.data.jobs.OperationFailure
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device foreground cutout powered by Google Play Services ML Kit Subject Segmentation.
 * The neural model (~few MB) is provisioned lazily by Play Services via ModuleInstall so the app
 * APK stays small while delivering crisp pixel-level subject alpha masks and edge decontamination.
 */
@Singleton
class SubjectSegmentationEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val portraitSegmenter: LiteRtPortraitSegmenter
) {
    suspend fun removeBackground(
        source: Bitmap,
        backgroundMode: String = MODE_TRANSPARENT,
        trimTransparent: Boolean = false,
        precisionMode: String = PRECISION_BALANCED
    ): Bitmap = withContext(Dispatchers.Default) {
        currentCoroutineContext().ensureActive()
        val working = prepareWorkingBitmap(source)
        var segmenter: SubjectSegmenter? = null
        var mlForeground: Bitmap? = null
        var cutout: Bitmap? = null
        var trimmed: Bitmap? = null
        var resultBitmap: Bitmap? = null
        try {
            val w = working.width
            val h = working.height
            val total = w * h
            val hasPortraitFace = hasDetectedPortraitFace(working)

            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build()
            segmenter = SubjectSegmentation.getClient(options)

            var primaryConfidence: FloatArray? = null
            var primaryError: OperationFailure? = null
            try {
                ensureModuleInstalled(segmenter)
                currentCoroutineContext().ensureActive()
                val result = segmenter.process(InputImage.fromBitmap(working, 0)).awaitCancelable()
                val mask = result.foregroundConfidenceMask
                if (mask != null) {
                    mask.rewind()
                    if (mask.remaining() >= total) {
                        primaryConfidence = FloatArray(total).also { mask.get(it, 0, total) }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: OperationFailure) {
                primaryError = failure
            } catch (_: Exception) {
                primaryError = OperationFailure("BG_REMOVE_MODEL_UNAVAILABLE")
            }

            currentCoroutineContext().ensureActive()

            // Dual-model portrait hair-edge fusion via LiteRT selfie segmenter.
            if (hasPortraitFace) {
                val portraitMask = try {
                    portraitSegmenter.segmentMask(working)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                if (portraitMask != null && portraitMask.size >= total) {
                    primaryConfidence = if (primaryConfidence == null) {
                        portraitMask
                    } else {
                        val merged = primaryConfidence!!
                        for (i in 0 until total) {
                            val m = merged[i]
                            val p = portraitMask[i]
                            if (m in 0.10f..0.88f && kotlin.math.abs(m - p) < 0.45f) {
                                merged[i] = (0.72f * m + 0.28f * p).coerceIn(0f, 1f)
                            } else if (m < 0.10f && p > 0.85f) {
                                // Rescue fine hair wisps missed by general subject segmentation.
                                merged[i] = (p * 0.55f).coerceIn(0f, 1f)
                            }
                        }
                        merged
                    }
                }
            }

            // Rare fallback: if confidence mask was unavailable and portrait fallback didn't cover it, request bitmap mask.
            if (primaryConfidence == null && primaryError == null) {
                try {
                    val bmpClient = SubjectSegmentation.getClient(
                        SubjectSegmenterOptions.Builder().enableForegroundBitmap().build()
                    )
                    try {
                        mlForeground = bmpClient.process(InputImage.fromBitmap(working, 0)).awaitCancelable().foregroundBitmap
                    } finally {
                        runCatching { bmpClient.close() }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Best-effort fallback when confidence mask is unavailable.
                }
            }

            cutout = if (primaryConfidence != null) {
                val pixels = IntArray(total)
                working.getPixels(pixels, 0, w, 0, 0, w, h)
                val stats = applyConfidenceMaskAndDecontaminate(pixels, primaryConfidence!!, w, h, precisionMode)
                if (stats.foregroundPixels == 0) {
                    throw OperationFailure("BG_REMOVE_NO_SUBJECT")
                }
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                    setHasAlpha(true)
                    setPixels(pixels, 0, w, 0, 0, w, h)
                }
            } else if (mlForeground != null) {
                val fg = mlForeground!!
                val pixels = IntArray(fg.width * fg.height)
                fg.getPixels(pixels, 0, fg.width, 0, 0, fg.width, fg.height)
                if (!hasForegroundAlpha(pixels)) {
                    throw OperationFailure("BG_REMOVE_NO_SUBJECT")
                }
                fg.copy(Bitmap.Config.ARGB_8888, false).apply { setHasAlpha(true) }
            } else {
                throw primaryError ?: OperationFailure("BG_REMOVE_NO_SUBJECT")
            }

            val cropped = if (trimTransparent) {
                val cw = cutout!!.width
                val ch = cutout!!.height
                val cropPixels = IntArray(cw * ch)
                cutout!!.getPixels(cropPixels, 0, cw, 0, 0, cw, ch)
                val bounds = computeTrimBounds(cropPixels, cw, ch, paddingPx = max(4, min(cw, ch) / 50))
                if (bounds != null && (bounds.width() < cw || bounds.height() < ch)) {
                    trimmed = Bitmap.createBitmap(
                        cutout!!,
                        bounds.left,
                        bounds.top,
                        bounds.width(),
                        bounds.height()
                    ).apply { setHasAlpha(true) }
                    trimmed!!
                } else {
                    cutout!!
                }
            } else {
                cutout!!
            }

            val bgColor = backdropColorForMode(backgroundMode)
            if (bgColor == null) {
                resultBitmap = if (cropped === source) {
                    cropped.copy(Bitmap.Config.ARGB_8888, false).apply { setHasAlpha(true) }
                } else {
                    cropped
                }
                return@withContext resultBitmap
            }

            val composited = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
            composited.setHasAlpha(false)
            val canvas = Canvas(composited)
            canvas.drawColor(bgColor)
            canvas.drawBitmap(cropped, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            resultBitmap = composited
            composited
        } finally {
            runCatching { segmenter?.close() }
            if (mlForeground != null && mlForeground !== resultBitmap && !mlForeground!!.isRecycled) mlForeground!!.recycle()
            if (trimmed != null && trimmed !== resultBitmap && !trimmed!!.isRecycled) trimmed!!.recycle()
            if (cutout != null && cutout !== resultBitmap && !cutout!!.isRecycled) cutout!!.recycle()
            if (working !== source && working !== resultBitmap && !working.isRecycled) working.recycle()
        }
    }

    private suspend fun hasDetectedPortraitFace(bitmap: Bitmap): Boolean = withTimeoutOrNull(1_100L) {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.10f)
            .build()
        val detector = FaceDetection.getClient(options)
        val maxSide = max(bitmap.width, bitmap.height)
        val probe = if (maxSide > 640) {
            val scale = 640f / maxSide
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).roundToInt().coerceAtLeast(32), (bitmap.height * scale).roundToInt().coerceAtLeast(32), true)
        } else bitmap
        try {
            if (detector.process(InputImage.fromBitmap(probe, 0)).awaitCancelable().isNotEmpty()) {
                return@withTimeoutOrNull true
            }
            for (deg in intArrayOf(90, 270)) {
                val m = Matrix().apply { postRotate(deg.toFloat()) }
                val rotated = Bitmap.createBitmap(probe, 0, 0, probe.width, probe.height, m, true)
                val found = try {
                    detector.process(InputImage.fromBitmap(rotated, 0)).awaitCancelable().isNotEmpty()
                } finally {
                    if (rotated !== probe && !rotated.isRecycled) rotated.recycle()
                }
                if (found) return@withTimeoutOrNull true
            }
            false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        } finally {
            if (probe !== bitmap && !probe.isRecycled) probe.recycle()
            runCatching { detector.close() }
        }
    } ?: false

    private fun prepareWorkingBitmap(source: Bitmap): Bitmap {
        val minDim = min(source.width, source.height)
        val maxDim = max(source.width, source.height)
        if (minDim < MIN_INPUT_DIM) {
            val scale = MIN_INPUT_DIM.toFloat() / minDim.coerceAtLeast(1)
            val w = (source.width * scale).roundToInt().coerceAtLeast(MIN_INPUT_DIM)
            val h = (source.height * scale).roundToInt().coerceAtLeast(MIN_INPUT_DIM)
            return Bitmap.createScaledBitmap(source, w, h, true)
        }
        if (maxDim > MAX_INPUT_DIM) {
            val scale = MAX_INPUT_DIM.toFloat() / maxDim
            val w = (source.width * scale).roundToInt().coerceAtLeast(1)
            val h = (source.height * scale).roundToInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(source, w, h, true)
        }
        return if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
    }

    private suspend fun ensureModuleInstalled(segmenter: SubjectSegmenter) {
        val modules = ModuleInstall.getClient(context)
        val initiallyAvailable = try {
            modules.areModulesAvailable(segmenter).awaitCancelable().areModulesAvailable()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            throw OperationFailure("BG_REMOVE_MODEL_UNAVAILABLE")
        }
        if (initiallyAvailable) return

        val installed = CompletableDeferred<Unit>()
        val listener = InstallStatusListener { update ->
            when (update.installState) {
                InstallState.STATE_COMPLETED -> installed.complete(Unit)
                InstallState.STATE_FAILED,
                InstallState.STATE_CANCELED -> installed.completeExceptionally(OperationFailure("BG_REMOVE_MODEL_UNAVAILABLE"))
            }
        }
        try {
            val response = try {
                modules.installModules(
                    ModuleInstallRequest.newBuilder()
                        .addApi(segmenter)
                        .setListener(listener)
                        .build()
                ).awaitCancelable()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                throw OperationFailure("BG_REMOVE_MODEL_UNAVAILABLE")
            }
            if (!response.areModulesAlreadyInstalled()) {
                try {
                    withTimeout(MODULE_INSTALL_TIMEOUT_MS) { installed.await() }
                } catch (timeout: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    throw OperationFailure("BG_REMOVE_MODEL_UNAVAILABLE")
                }
            }
        } finally {
            runCatching { modules.unregisterListener(listener) }
        }
        val availableAfter = try {
            modules.areModulesAvailable(segmenter).awaitCancelable().areModulesAvailable()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
        if (!availableAfter) {
            throw OperationFailure("BG_REMOVE_MODEL_UNAVAILABLE")
        }
    }

    internal data class CutoutStats(val foregroundPixels: Int, val edgeDecontaminatedPixels: Int)

    internal data class IntBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun width(): Int = right - left + 1
        fun height(): Int = bottom - top + 1
    }

    companion object {
        const val MODE_TRANSPARENT = "TRANSPARENT"
        const val MODE_WHITE = "WHITE"
        const val MODE_DARK = "DARK"
        const val MODE_BLUE = "BLUE"

        const val PRECISION_BALANCED = "BALANCED"
        const val PRECISION_STRICT = "STRICT"
        const val PRECISION_SOFT_HAIR = "SOFT_HAIR"

        private const val MIN_INPUT_DIM = 32
        private const val MAX_INPUT_DIM = 2400
        private const val MODULE_INSTALL_TIMEOUT_MS = 25_000L

        private const val CONF_LOW = 0.26f
        private const val CONF_HIGH = 0.86f
        private const val SOLID_ALPHA = 205

        internal fun normalizeMode(raw: String?): String = when (raw?.trim()?.uppercase()) {
            MODE_WHITE -> MODE_WHITE
            MODE_DARK -> MODE_DARK
            MODE_BLUE -> MODE_BLUE
            else -> MODE_TRANSPARENT
        }

        internal fun backdropColorForMode(mode: String?): Int? = when (normalizeMode(mode)) {
            MODE_WHITE -> Color.WHITE
            MODE_DARK -> 0xFF14181F.toInt()
            MODE_BLUE -> 0xFF1D4ED8.toInt()
            else -> null
        }

        internal fun hasForegroundAlpha(pixels: IntArray): Boolean {
            for (p in pixels) {
                if ((p ushr 24) >= 64) return true
            }
            return false
        }

        /**
         * Converts raw confidence probabilities `[0..1]` into smoothstep anti-aliased alpha values
         * and removes background fringe color bleeding along semi-transparent edges by sampling nearby
         * opaque foreground pixels.
         */
        internal fun applyConfidenceMaskAndDecontaminate(
            pixels: IntArray,
            confidence: FloatArray,
            width: Int,
            height: Int,
            precisionMode: String = PRECISION_BALANCED
        ): CutoutStats {
            val total = width * height
            val normalizedPrecision = precisionMode.trim().uppercase()
            val confLow = when (normalizedPrecision) {
                PRECISION_STRICT -> 0.36f
                PRECISION_SOFT_HAIR -> 0.18f
                else -> CONF_LOW
            }
            val confHigh = when (normalizedPrecision) {
                PRECISION_STRICT -> 0.88f
                PRECISION_SOFT_HAIR -> 0.82f
                else -> CONF_HIGH
            }
            val refined = refineEdgeBandWithColor(pixels, confidence, width, height)
            val alphas = ByteArray(total)
            var foregroundPixels = 0

            for (i in 0 until total) {
                val c = refined[i].coerceIn(0f, 1f)
                val alpha = when {
                    c <= confLow -> 0
                    c >= confHigh -> 255
                    else -> {
                        val t = (c - confLow) / (confHigh - confLow)
                        val smooth = t * t * (3f - 2f * t)
                        (smooth * 255f).roundToInt().coerceIn(0, 255)
                    }
                }
                alphas[i] = alpha.toByte()
                if (alpha >= 96) foregroundPixels++
            }

            if (foregroundPixels == 0) {
                for (i in 0 until total) pixels[i] = 0
                return CutoutStats(0, 0)
            }

            // Iterative BFS connected-component pruning strips isolated background specks while preserving main subjects.
            // Reuses one queue array for both BFS traversal and component element list to avoid duplicate huge allocations.
            val minIslandSize = max(4, minOf(max(48, total / 1000), foregroundPixels / 250))
            if (total >= 64) {
                val visited = BooleanArray(total)
                val queue = IntArray(total)
                for (start in 0 until total) {
                    if ((alphas[start].toInt() and 0xFF) == 0 || visited[start]) continue
                    var head = 0
                    var tail = 0
                    visited[start] = true
                    queue[tail++] = start
                    var sumAlpha = 0L
                    while (head < tail) {
                        val curr = queue[head++]
                        sumAlpha += (alphas[curr].toInt() and 0xFF)
                        val cx = curr % width
                        val cy = curr / width
                        if (cx > 0) {
                            val n = curr - 1
                            if (!visited[n] && (alphas[n].toInt() and 0xFF) > 0) { visited[n] = true; queue[tail++] = n }
                        }
                        if (cx + 1 < width) {
                            val n = curr + 1
                            if (!visited[n] && (alphas[n].toInt() and 0xFF) > 0) { visited[n] = true; queue[tail++] = n }
                        }
                        if (cy > 0) {
                            val n = curr - width
                            if (!visited[n] && (alphas[n].toInt() and 0xFF) > 0) { visited[n] = true; queue[tail++] = n }
                        }
                        if (cy + 1 < height) {
                            val n = curr + width
                            if (!visited[n] && (alphas[n].toInt() and 0xFF) > 0) { visited[n] = true; queue[tail++] = n }
                        }
                    }
                    val meanAlpha = if (tail > 0) (sumAlpha / tail).toInt() else 0
                    val clutterDivisor = if (normalizedPrecision == PRECISION_STRICT) 20 else 40
                    val clutterAlphaCap = if (normalizedPrecision == PRECISION_STRICT) 185 else 165
                    val weakClutter = tail < max(minIslandSize, foregroundPixels / clutterDivisor) && meanAlpha < clutterAlphaCap
                    if (tail < minIslandSize || weakClutter) {
                        for (k in 0 until tail) {
                            val idx = queue[k]
                            if ((alphas[idx].toInt() and 0xFF) >= 96) foregroundPixels--
                            alphas[idx] = 0
                        }
                    }
                }
                if (foregroundPixels <= 0) {
                    for (i in 0 until total) pixels[i] = 0
                    return CutoutStats(0, 0)
                }
            }

            var decontaminated = 0

            // Pixels with alpha >= SOLID_ALPHA retain their exact RGB channels in-place, so neighbors never observe shifted RGB.
            for (y in 0 until height) {
                val rowOffset = y * width
                for (x in 0 until width) {
                    val idx = rowOffset + x
                    val alpha = alphas[idx].toInt() and 0xFF
                    if (alpha == 0) {
                        pixels[idx] = 0
                        continue
                    }
                    val src = pixels[idx]
                    val srcA = (src ushr 24) and 0xFF
                    if (srcA == 0) {
                        pixels[idx] = 0
                        continue
                    }
                    if (alpha >= SOLID_ALPHA) {
                        pixels[idx] = (alpha shl 24) or (src and 0x00FFFFFF)
                        continue
                    }

                    // Semi-transparent border pixel: pull RGB toward nearest solid foreground neighbors to avoid halos.
                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f
                    var weightSum = 0f

                    for (radiusStep in 0..1) {
                        val radius = if (radiusStep == 0) 2 else 5
                        val stride = if (radiusStep == 0) 1 else 2
                        val yMin = max(0, y - radius)
                        val yMax = min(height - 1, y + radius)
                        val xMin = max(0, x - radius)
                        val xMax = min(width - 1, x + radius)
                        var ny = yMin
                        while (ny <= yMax) {
                            val dy = ny - y
                            val nRow = ny * width
                            var nx = xMin
                            while (nx <= xMax) {
                                val nIdx = nRow + nx
                                val nAlpha = alphas[nIdx].toInt() and 0xFF
                                if (nAlpha >= SOLID_ALPHA) {
                                    val dx = nx - x
                                    val distSq = (dx * dx + dy * dy).coerceAtLeast(1)
                                    val w = (nAlpha / 255f) / distSq
                                    val np = pixels[nIdx]
                                    sumR += ((np ushr 16) and 0xFF) * w
                                    sumG += ((np ushr 8) and 0xFF) * w
                                    sumB += (np and 0xFF) * w
                                    weightSum += w
                                }
                                nx += stride
                            }
                            ny += stride
                        }
                        if (weightSum > 0f) break
                    }

                    val r0 = (src ushr 16) and 0xFF
                    val g0 = (src ushr 8) and 0xFF
                    val b0 = src and 0xFF
                    if (weightSum > 0f) {
                        val fgR = sumR / weightSum
                        val fgG = sumG / weightSum
                        val fgB = sumB / weightSum
                        val mix = ((SOLID_ALPHA - alpha).toFloat() / SOLID_ALPHA).coerceIn(0f, 0.85f)
                        val r = (r0 * (1f - mix) + fgR * mix).roundToInt().coerceIn(0, 255)
                        val g = (g0 * (1f - mix) + fgG * mix).roundToInt().coerceIn(0, 255)
                        val b = (b0 * (1f - mix) + fgB * mix).roundToInt().coerceIn(0, 255)
                        pixels[idx] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
                        decontaminated++
                    } else {
                        pixels[idx] = (alpha shl 24) or (r0 shl 16) or (g0 shl 8) or b0
                    }
                }
            }
            return CutoutStats(foregroundPixels, decontaminated)
        }

        /**
         * Joint bilateral refinement restricted to the soft transition band (0.08..0.92).
         * Snaps upscaled ML confidence masks onto actual RGB object boundaries to prevent
         * background bleed and blocky halos on complex scenes.
         */
        private fun refineEdgeBandWithColor(
            pixels: IntArray,
            confidence: FloatArray,
            width: Int,
            height: Int
        ): FloatArray {
            if (width < 8 || height < 8) return confidence
            val out = confidence.copyOf()
            val invColorSigmaSq = 1f / (2f * 28f * 28f)
            for (y in 1 until height - 1) {
                val row = y * width
                for (x in 1 until width - 1) {
                    val idx = row + x
                    val c = confidence[idx]
                    if (c <= 0.08f || c >= 0.92f) continue
                    val p = pixels[idx]
                    val r0 = (p ushr 16) and 0xFF
                    val g0 = (p ushr 8) and 0xFF
                    val b0 = p and 0xFF
                    var sum = 0f
                    var wSum = 0f
                    val yMin = max(0, y - 2)
                    val yMax = min(height - 1, y + 2)
                    val xMin = max(0, x - 2)
                    val xMax = min(width - 1, x + 2)
                    for (ny in yMin..yMax) {
                        val nRow = ny * width
                        val dy = ny - y
                        for (nx in xMin..xMax) {
                            val nIdx = nRow + nx
                            val np = pixels[nIdx]
                            val dr = ((np ushr 16) and 0xFF) - r0
                            val dg = ((np ushr 8) and 0xFF) - g0
                            val db = (np and 0xFF) - b0
                            val colorDistSq = (dr * dr + dg * dg + db * db).toFloat()
                            val spatial = 1f / (1f + 0.25f * ((nx - x) * (nx - x) + dy * dy))
                            val w = spatial * kotlin.math.exp(-colorDistSq * invColorSigmaSq)
                            sum += confidence[nIdx] * w
                            wSum += w
                        }
                    }
                    if (wSum > 0f) out[idx] = (sum / wSum).coerceIn(0f, 1f)
                }
            }
            return out
        }

        internal fun computeTrimBounds(
            pixels: IntArray,
            width: Int,
            height: Int,
            paddingPx: Int = 0,
            alphaThreshold: Int = 8
        ): IntBounds? {
            var left = width
            var top = height
            var right = -1
            var bottom = -1
            for (y in 0 until height) {
                val rowOffset = y * width
                for (x in 0 until width) {
                    val alpha = (pixels[rowOffset + x] ushr 24) and 0xFF
                    if (alpha > alphaThreshold) {
                        if (x < left) left = x
                        if (x > right) right = x
                        if (y < top) top = y
                        if (y > bottom) bottom = y
                    }
                }
            }
            if (right < left || bottom < top) return null
            val pad = paddingPx.coerceAtLeast(0)
            return IntBounds(
                left = (left - pad).coerceAtLeast(0),
                top = (top - pad).coerceAtLeast(0),
                right = (right + pad).coerceAtMost(width - 1),
                bottom = (bottom + pad).coerceAtMost(height - 1)
            )
        }
    }
}

private suspend fun <T> Task<T>.awaitCancelable(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener(segCallbackExecutor) { continuation.resume(it) }
    addOnFailureListener(segCallbackExecutor) { continuation.resumeWithException(it) }
    addOnCanceledListener(segCallbackExecutor) {
        continuation.cancel(CancellationException("BG_REMOVE_CANCELLED"))
    }
}

private val segCallbackExecutor = Executor { it.run() }
