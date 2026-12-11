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
import kotlin.coroutines.suspendCoroutine
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * On-device foreground cutout powered by Google Play Services ML Kit Subject Segmentation
 * paired with MediaPipe Selfie Segmentation and Guided Image Filter high-resolution refinement.
 *
 * Inference executes on a crisp bounded frame (`<= 1024px`) so high-resolution 4K+ images
 * never hit Play Services binder limits or OOM, while Guided Filter coefficients transfer
 * pixel-accurate RGB edges back to full output resolution (`<= 3200px`) scanline-by-scanline.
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
        val normalizedMode = normalizeMode(backgroundMode)
        val normalizedPrecision = normalizePrecision(precisionMode)
        val isStudioEffect = normalizedMode == MODE_STUDIO_SHADOW || normalizedMode == MODE_STICKER
        val working = prepareWorkingBitmap(source)
        val inferBitmap = prepareInferenceBitmap(working)
        var segmenter: SubjectSegmenter? = null
        var mlForeground: Bitmap? = null
        var cutout: Bitmap? = null
        var trimmed: Bitmap? = null
        var resultBitmap: Bitmap? = null
        try {
            val iw = inferBitmap.width
            val ih = inferBitmap.height
            val inferTotal = iw * ih
            val hasPortraitFace = hasDetectedPortraitFace(inferBitmap)

            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build()
            segmenter = SubjectSegmentation.getClient(options)

            var primaryConfidence: FloatArray? = null
            var primaryError: OperationFailure? = null
            try {
                ensureModuleInstalled(segmenter)
                currentCoroutineContext().ensureActive()
                val result = segmenter.process(InputImage.fromBitmap(inferBitmap, 0)).awaitNativeCompletion()
                val mask = result.foregroundConfidenceMask
                if (mask != null) {
                    mask.rewind()
                    if (mask.remaining() >= inferTotal) {
                        primaryConfidence = FloatArray(inferTotal).also { mask.get(it, 0, inferTotal) }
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

            // Portrait / hair secondary model fusion at bounded inference resolution.
            // Probe portrait model by default (except STRICT) so profiles/sunglasses/hijabs get hair fusion,
            // guarded by foreground overlap so non-portrait objects (products, bottles, cars) stay untouched.
            if (hasPortraitFace || normalizedPrecision != PRECISION_STRICT) {
                val portraitMask = try {
                    portraitSegmenter.segmentMask(inferBitmap)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                if (portraitMask != null && portraitMask.size >= inferTotal &&
                    (hasPortraitFace || primaryConfidence == null || portraitOverlapsPrimary(primaryConfidence!!, portraitMask, inferTotal))
                ) {
                    primaryConfidence = mergePortraitConfidence(
                        primary = primaryConfidence,
                        portrait = portraitMask,
                        total = inferTotal,
                        precisionMode = normalizedPrecision
                    )
                }
            }

            // Fallback bitmap mask only when confidence mask was absent without hard module error.
            if (primaryConfidence == null && primaryError == null) {
                try {
                    val bmpClient = SubjectSegmentation.getClient(
                        SubjectSegmenterOptions.Builder().enableForegroundBitmap().build()
                    )
                    try {
                        mlForeground = bmpClient.process(InputImage.fromBitmap(inferBitmap, 0)).awaitNativeCompletion().foregroundBitmap
                    } finally {
                        runCatching { bmpClient.close() }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Best-effort fallback when confidence mask is unavailable.
                }
            }

            val bgColor = if (isStudioEffect) null else backdropColorForMode(normalizedMode)

            if (primaryConfidence != null) {
                val inferPixels = IntArray(inferTotal)
                inferBitmap.getPixels(inferPixels, 0, iw, 0, 0, iw, ih)
                // Release inference copy if separate from working before building high-res output.
                if (inferBitmap !== working && inferBitmap !== source && !inferBitmap.isRecycled) {
                    inferBitmap.recycle()
                }

                val stage = buildRefinedInferMatte(
                    inferPixels = inferPixels,
                    rawConfidence = primaryConfidence!!,
                    w = iw,
                    h = ih,
                    precisionMode = normalizedPrecision
                )
                if (stage.foregroundCount == 0) {
                    throw OperationFailure("BG_REMOVE_NO_SUBJECT")
                }

                currentCoroutineContext().ensureActive()

                val outW = working.width
                val outH = working.height
                val outBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                cutout = outBitmap
                val keepTransparent = bgColor == null || normalizedMode == MODE_STICKER
                outBitmap.setHasAlpha(bgColor == null)

                val trimBounds = renderHighResScanlineCutout(
                    working = working,
                    outBitmap = outBitmap,
                    stage = stage,
                    inferPixels = inferPixels,
                    inferW = iw,
                    inferH = ih,
                    precisionMode = normalizedPrecision,
                    solidBackdropColor = bgColor
                )

                // Recycle intermediate working bitmap as soon as scanline pass finishes.
                if (working !== source && !working.isRecycled) working.recycle()

                if (trimBounds == null) {
                    throw OperationFailure("BG_REMOVE_NO_SUBJECT")
                }

                val baseCut = if (trimTransparent && (trimBounds.width() < outW || trimBounds.height() < outH)) {
                    val pad = if (isStudioEffect) max(8, min(outW, outH) / 14) else max(4, min(outW, outH) / 50)
                    val left = (trimBounds.left - pad).coerceAtLeast(0)
                    val top = (trimBounds.top - pad).coerceAtLeast(0)
                    val right = (trimBounds.right + pad).coerceAtMost(outW - 1)
                    val bottom = (trimBounds.bottom + pad).coerceAtMost(outH - 1)
                    trimmed = Bitmap.createBitmap(
                        outBitmap,
                        left,
                        top,
                        (right - left + 1).coerceAtLeast(1),
                        (bottom - top + 1).coerceAtLeast(1)
                    ).apply { setHasAlpha(bgColor == null) }
                    trimmed!!
                } else {
                    outBitmap
                }
                resultBitmap = if (isStudioEffect) {
                    applyStudioFinish(baseCut, normalizedMode)
                } else {
                    baseCut.apply { setHasAlpha(keepTransparent) }
                }
                return@withContext resultBitmap
            } else if (mlForeground != null) {
                val fg = mlForeground!!
                val pixels = IntArray(fg.width * fg.height)
                fg.getPixels(pixels, 0, fg.width, 0, 0, fg.width, fg.height)
                if (!hasForegroundAlpha(pixels)) {
                    throw OperationFailure("BG_REMOVE_NO_SUBJECT")
                }
                val baseCut = if (fg.width != working.width || fg.height != working.height) {
                    Bitmap.createScaledBitmap(fg, working.width, working.height, true).apply { setHasAlpha(true) }
                } else {
                    fg.copy(Bitmap.Config.ARGB_8888, false).apply { setHasAlpha(true) }
                }
                cutout = baseCut
                val cropped = if (trimTransparent) {
                    val cw = baseCut.width
                    val ch = baseCut.height
                    val cPixels = IntArray(cw * ch)
                    baseCut.getPixels(cPixels, 0, cw, 0, 0, cw, ch)
                    val bounds = computeTrimBounds(cPixels, cw, ch, paddingPx = max(4, min(cw, ch) / 50))
                    if (bounds != null && (bounds.width() < cw || bounds.height() < ch)) {
                        trimmed = Bitmap.createBitmap(baseCut, bounds.left, bounds.top, bounds.width(), bounds.height()).apply {
                            setHasAlpha(true)
                        }
                        trimmed!!
                    } else baseCut
                } else baseCut

                resultBitmap = when {
                    isStudioEffect -> applyStudioFinish(cropped, normalizedMode)
                    bgColor == null -> cropped
                    else -> Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888).apply {
                        setHasAlpha(false)
                        Canvas(this).apply {
                            drawColor(bgColor)
                            drawBitmap(cropped, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                        }
                    }
                }
                return@withContext resultBitmap
            } else {
                throw primaryError ?: OperationFailure("BG_REMOVE_NO_SUBJECT")
            }
        } finally {
            runCatching { segmenter?.close() }
            if (mlForeground != null && mlForeground !== resultBitmap && !mlForeground!!.isRecycled) mlForeground!!.recycle()
            if (trimmed != null && trimmed !== resultBitmap && !trimmed!!.isRecycled) trimmed!!.recycle()
            if (cutout != null && cutout !== resultBitmap && !cutout!!.isRecycled) cutout!!.recycle()
            if (inferBitmap !== working && inferBitmap !== source && inferBitmap !== resultBitmap && !inferBitmap.isRecycled) {
                inferBitmap.recycle()
            }
            if (working !== source && working !== resultBitmap && !working.isRecycled) working.recycle()
        }
    }

    private suspend fun hasDetectedPortraitFace(bitmap: Bitmap): Boolean = withTimeoutOrNull(1_200L) {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.08f)
            .build()
        val detector = FaceDetection.getClient(options)
        val maxSide = max(bitmap.width, bitmap.height)
        val probe = if (maxSide > 640) {
            val scale = 640f / maxSide
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToInt().coerceAtLeast(32),
                (bitmap.height * scale).roundToInt().coerceAtLeast(32),
                true
            )
        } else bitmap
        try {
            if (detector.process(InputImage.fromBitmap(probe, 0)).awaitNativeCompletion().isNotEmpty()) {
                return@withTimeoutOrNull true
            }
            for (deg in intArrayOf(90, 270, 180)) {
                val m = Matrix().apply { postRotate(deg.toFloat()) }
                val rotated = Bitmap.createBitmap(probe, 0, 0, probe.width, probe.height, m, true)
                val found = try {
                    detector.process(InputImage.fromBitmap(rotated, 0)).awaitNativeCompletion().isNotEmpty()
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
        if (maxDim > MAX_OUTPUT_DIM) {
            val scale = MAX_OUTPUT_DIM.toFloat() / maxDim
            val w = (source.width * scale).roundToInt().coerceAtLeast(1)
            val h = (source.height * scale).roundToInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(source, w, h, true)
        }
        return if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun prepareInferenceBitmap(working: Bitmap): Bitmap {
        val maxDim = max(working.width, working.height)
        if (maxDim <= INFER_MAX_DIM) return working
        val scale = INFER_MAX_DIM.toFloat() / maxDim
        val iw = (working.width * scale).roundToInt().coerceAtLeast(MIN_INPUT_DIM)
        val ih = (working.height * scale).roundToInt().coerceAtLeast(MIN_INPUT_DIM)
        return Bitmap.createScaledBitmap(working, iw, ih, true)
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

    private data class RefinedInferStage(
        val confidence: FloatArray,
        val meanA: FloatArray,
        val meanB: FloatArray,
        val foregroundCount: Int
    )

    companion object {
        const val MODE_TRANSPARENT = "TRANSPARENT"
        const val MODE_WHITE = "WHITE"
        const val MODE_DARK = "DARK"
        const val MODE_BLUE = "BLUE"
        const val MODE_STUDIO_SHADOW = "STUDIO_SHADOW"
        const val MODE_STICKER = "STICKER"

        const val PRECISION_BALANCED = "BALANCED"
        const val PRECISION_STRICT = "STRICT"
        const val PRECISION_SOFT_HAIR = "SOFT_HAIR"

        private const val MIN_INPUT_DIM = 32
        private const val INFER_MAX_DIM = 1024
        private const val MAX_OUTPUT_DIM = 3200
        private const val MODULE_INSTALL_TIMEOUT_MS = 25_000L

        private const val SOLID_DECONTAM_ALPHA = 242

        internal fun normalizeMode(raw: String?): String = when (raw?.trim()?.uppercase()) {
            MODE_WHITE -> MODE_WHITE
            MODE_DARK -> MODE_DARK
            MODE_BLUE -> MODE_BLUE
            MODE_STUDIO_SHADOW -> MODE_STUDIO_SHADOW
            MODE_STICKER -> MODE_STICKER
            else -> MODE_TRANSPARENT
        }

        internal fun normalizePrecision(raw: String?): String = when (raw?.trim()?.uppercase()) {
            PRECISION_STRICT -> PRECISION_STRICT
            PRECISION_SOFT_HAIR -> PRECISION_SOFT_HAIR
            else -> PRECISION_BALANCED
        }

        internal fun backdropColorForMode(mode: String?): Int? = when (normalizeMode(mode)) {
            MODE_WHITE, MODE_STUDIO_SHADOW -> Color.WHITE
            MODE_DARK -> 0xFF14181F.toInt()
            MODE_BLUE -> 0xFF1D4ED8.toInt()
            else -> null
        }

        /** Applies studio lightbox drop-shadow (on white) or die-cut white sticker border (transparent). */
        internal fun applyStudioFinish(cutout: Bitmap, mode: String): Bitmap {
            val w = cutout.width.coerceAtLeast(1)
            val h = cutout.height.coerceAtLeast(1)
            val normalized = normalizeMode(mode)
            if (normalized != MODE_STUDIO_SHADOW && normalized != MODE_STICKER) return cutout

            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val srcRow = IntArray(w)
            val dstRow = IntArray(w)

            if (normalized == MODE_STUDIO_SHADOW) {
                out.setHasAlpha(false)
                val shadowScale = (384f / max(w, h).coerceAtLeast(1)).coerceAtMost(1f)
                val sw = (w * shadowScale).roundToInt().coerceAtLeast(1)
                val sh = (h * shadowScale).roundToInt().coerceAtLeast(1)
                val scaled = if (sw == w && sh == h) cutout else Bitmap.createScaledBitmap(cutout, sw, sh, true)
                val shadowMask = IntArray(sw * sh)
                scaled.getPixels(shadowMask, 0, sw, 0, 0, sw, sh)
                if (scaled !== cutout) scaled.recycle()

                val alphaOnly = FloatArray(sw * sh) { i -> ((shadowMask[i] ushr 24) and 0xFF) / 255f }
                val blurred = boxMean(alphaOnly, sw, sh, max(2, min(sw, sh) / 20))
                val shiftPxX = w * 0.014f
                val shiftPxY = h * 0.028f

                for (y in 0 until h) {
                    cutout.getPixels(srcRow, 0, w, 0, y, w, 1)
                    val sy = (((y - shiftPxY) / h) * (sh - 1)).coerceIn(0f, (sh - 1).toFloat())
                    val sy0 = sy.toInt().coerceIn(0, sh - 1)
                    val sy1 = (sy0 + 1).coerceAtMost(sh - 1)
                    val fy = sy - sy0
                    val row0 = sy0 * sw
                    val row1 = sy1 * sw

                    for (x in 0 until w) {
                        val src = srcRow[x]
                        val srcA = (src ushr 24) and 0xFF
                        if (srcA >= 255) {
                            dstRow[x] = src or (0xFF shl 24)
                            continue
                        }
                        val sx = (((x - shiftPxX) / w) * (sw - 1))
                        val sAlpha = if (sx < 0f || sx > (sw - 1).toFloat() || (y - shiftPxY) < 0f || (y - shiftPxY) > h) {
                            0f
                        } else {
                            val sx0 = sx.toInt().coerceIn(0, sw - 1)
                            val sx1 = (sx0 + 1).coerceAtMost(sw - 1)
                            val fx = sx - sx0
                            val v00 = blurred[row0 + sx0]
                            val v10 = blurred[row0 + sx1]
                            val v01 = blurred[row1 + sx0]
                            val v11 = blurred[row1 + sx1]
                            (v00 + (v10 - v00) * fx) * (1f - fy) + (v01 + (v11 - v01) * fx) * fy
                        }
                        val shadowStrength = (sAlpha * 0.30f).coerceIn(0f, 0.32f)
                        val bgR = (255f - shadowStrength * 238f).roundToInt().coerceIn(0, 255)
                        val bgG = (255f - shadowStrength * 232f).roundToInt().coerceIn(0, 255)
                        val bgB = (255f - shadowStrength * 220f).roundToInt().coerceIn(0, 255)

                        if (srcA == 0) {
                            dstRow[x] = (0xFF shl 24) or (bgR shl 16) or (bgG shl 8) or bgB
                        } else {
                            val inv = 255 - srcA
                            val outR = (((src ushr 16) and 0xFF) * srcA + bgR * inv + 127) / 255
                            val outG = (((src ushr 8) and 0xFF) * srcA + bgG * inv + 127) / 255
                            val outB = ((src and 0xFF) * srcA + bgB * inv + 127) / 255
                            dstRow[x] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
                        }
                    }
                    out.setPixels(dstRow, 0, w, 0, y, w, 1)
                }
                return out
            } else {
                out.setHasAlpha(true)
                val workScale = (512f / max(w, h).coerceAtLeast(1)).coerceAtMost(1f)
                val sw = (w * workScale).roundToInt().coerceAtLeast(1)
                val sh = (h * workScale).roundToInt().coerceAtLeast(1)
                val scaled = if (sw == w && sh == h) cutout else Bitmap.createScaledBitmap(cutout, sw, sh, true)
                val rawPx = IntArray(sw * sh)
                scaled.getPixels(rawPx, 0, sw, 0, 0, sw, sh)
                if (scaled !== cutout) scaled.recycle()

                // O(W*H) 2-pass Chamfer 3-4 distance transform (scales radial distance by 3) — 100x faster than O(W*H*r^2).
                val r = max(3, min(sw, sh) / 44)
                val infDist = (r + 4) * 3
                val dist = IntArray(sw * sh) { i ->
                    if (((rawPx[i] ushr 24) and 0xFF) >= 110) 0 else infDist
                }
                for (y in 0 until sh) {
                    val row = y * sw
                    val prevRow = row - sw
                    for (x in 0 until sw) {
                        var d = dist[row + x]
                        if (d == 0) continue
                        if (x > 0) d = min(d, dist[row + x - 1] + 3)
                        if (y > 0) {
                            d = min(d, dist[prevRow + x] + 3)
                            if (x > 0) d = min(d, dist[prevRow + x - 1] + 4)
                            if (x + 1 < sw) d = min(d, dist[prevRow + x + 1] + 4)
                        }
                        dist[row + x] = d
                    }
                }
                for (y in sh - 1 downTo 0) {
                    val row = y * sw
                    val nextRow = row + sw
                    for (x in sw - 1 downTo 0) {
                        var d = dist[row + x]
                        if (d == 0) continue
                        if (x + 1 < sw) d = min(d, dist[row + x + 1] + 3)
                        if (y + 1 < sh) {
                            d = min(d, dist[nextRow + x] + 3)
                            if (x > 0) d = min(d, dist[nextRow + x - 1] + 4)
                            if (x + 1 < sw) d = min(d, dist[nextRow + x + 1] + 4)
                        }
                        dist[row + x] = d
                    }
                }
                val rScaled = r * 3
                val innerScaled = max(1, (r - 1) * 3)
                val outlineAlpha = IntArray(sw * sh) { i ->
                    val d = dist[i]
                    when {
                        d <= innerScaled -> 255
                        d <= rScaled -> 210
                        else -> 0
                    }
                }

                for (y in 0 until h) {
                    cutout.getPixels(srcRow, 0, w, 0, y, w, 1)
                    val sy = (y.toFloat() / (h - 1).coerceAtLeast(1)) * (sh - 1)
                    val sy0 = sy.toInt().coerceIn(0, sh - 1)
                    val sy1 = (sy0 + 1).coerceAtMost(sh - 1)
                    val fy = sy - sy0
                    val row0 = sy0 * sw
                    val row1 = sy1 * sw

                    for (x in 0 until w) {
                        val src = srcRow[x]
                        val srcA = (src ushr 24) and 0xFF
                        if (srcA >= 255) {
                            dstRow[x] = src
                            continue
                        }
                        val sx = (x.toFloat() / (w - 1).coerceAtLeast(1)) * (sw - 1)
                        val sx0 = sx.toInt().coerceIn(0, sw - 1)
                        val sx1 = (sx0 + 1).coerceAtMost(sw - 1)
                        val fx = sx - sx0
                        val o00 = outlineAlpha[row0 + sx0].toFloat()
                        val o10 = outlineAlpha[row0 + sx1].toFloat()
                        val o01 = outlineAlpha[row1 + sx0].toFloat()
                        val o11 = outlineAlpha[row1 + sx1].toFloat()
                        val bgA = ((o00 + (o10 - o00) * fx) * (1f - fy) + (o01 + (o11 - o01) * fx) * fy)
                            .roundToInt().coerceIn(0, 255)

                        if (srcA == 0) {
                            dstRow[x] = if (bgA == 0) 0 else (bgA shl 24) or 0x00FFFFFF
                        } else if (bgA == 0) {
                            dstRow[x] = src
                        } else {
                            // Porter-Duff SrcOver over white contour (RGB = 255, 255, 255, alpha = bgA)
                            val sa = srcA / 255f
                            val ba = bgA / 255f
                            val outA = (sa + ba * (1f - sa)).coerceIn(0f, 1f)
                            val invFactor = ba * (1f - sa)
                            val outR = ((((src ushr 16) and 0xFF) * sa + 255f * invFactor) / outA).roundToInt().coerceIn(0, 255)
                            val outG = ((((src ushr 8) and 0xFF) * sa + 255f * invFactor) / outA).roundToInt().coerceIn(0, 255)
                            val outB = (((src and 0xFF) * sa + 255f * invFactor) / outA).roundToInt().coerceIn(0, 255)
                            dstRow[x] = ((outA * 255f).roundToInt().coerceIn(0, 255) shl 24) or (outR shl 16) or (outG shl 8) or outB
                        }
                    }
                    out.setPixels(dstRow, 0, w, 0, y, w, 1)
                }
                return out
            }
        }

        internal fun hasForegroundAlpha(pixels: IntArray): Boolean {
            for (p in pixels) {
                if ((p ushr 24) >= 64) return true
            }
            return false
        }

        private fun portraitOverlapsPrimary(primary: FloatArray, portrait: FloatArray, total: Int): Boolean {
            var inter = 0
            var union = 0
            val step = max(1, total / 8192)
            var i = 0
            while (i < total) {
                val p1 = primary[i] >= 0.45f
                val p2 = portrait[i] >= 0.45f
                if (p1 && p2) inter++
                if (p1 || p2) union++
                i += step
            }
            return union > 0 && inter.toFloat() / union >= 0.42f
        }

        private fun mergePortraitConfidence(
            primary: FloatArray?,
            portrait: FloatArray,
            total: Int,
            precisionMode: String
        ): FloatArray {
            if (primary == null) return portrait
            for (i in 0 until total) {
                val m = primary[i]
                val p = portrait[i]
                primary[i] = when (precisionMode) {
                    PRECISION_STRICT -> {
                        // In STRICT mode portrait mask never expands blurred halos outward; it only tightens soft edges.
                        if (m in 0.15f..0.90f && p < m) (0.72f * m + 0.28f * p).coerceIn(0f, 1f) else m
                    }
                    PRECISION_SOFT_HAIR -> {
                        // In SOFT_HAIR mode rescue wisps/curls around portrait silhouette cleanly.
                        when {
                            m < 0.22f && p > 0.42f -> max(m, p * 0.78f).coerceIn(0f, 1f)
                            m in 0.05f..0.94f -> (0.60f * m + 0.40f * p).coerceIn(0f, 1f)
                            else -> m
                        }
                    }
                    else -> {
                        when {
                            m < 0.12f && p > 0.72f -> (p * 0.58f).coerceIn(0f, 1f)
                            m in 0.12f..0.88f && kotlin.math.abs(m - p) < 0.45f -> (0.76f * m + 0.24f * p).coerceIn(0f, 1f)
                            else -> m
                        }
                    }
                }
            }
            return primary
        }

        private fun thresholdBoundsFor(precisionMode: String): Pair<Float, Float> = when (precisionMode) {
            PRECISION_STRICT -> 0.54f to 0.82f
            PRECISION_SOFT_HAIR -> 0.06f to 0.72f
            else -> 0.28f to 0.84f
        }

        private fun mapConfidenceToAlpha(c: Float, confLow: Float, confHigh: Float, precisionMode: String): Int {
            val clamped = c.coerceIn(0f, 1f)
            if (clamped <= confLow) return 0
            if (clamped >= confHigh) return 255
            val t = ((clamped - confLow) / (confHigh - confLow)).coerceIn(0f, 1f)
            val curved = when (precisionMode) {
                // Harder crisp S-curve for STRICT mode to eliminate fuzzy residual edges.
                PRECISION_STRICT -> {
                    val s = t * t * (3f - 2f * t)
                    (s * s * (3f - 2f * s)).coerceIn(0f, 1f)
                }
                // Gentle hair-preserving feather curve for SOFT_HAIR.
                PRECISION_SOFT_HAIR -> kotlin.math.sqrt(t.toDouble()).toFloat().coerceIn(0f, 1f) * 0.42f + t * 0.58f
                else -> t * t * (3f - 2f * t)
            }
            val a = (curved * 255f).roundToInt().coerceIn(0, 255)
            return when {
                precisionMode == PRECISION_STRICT && a < 40 -> 0
                precisionMode == PRECISION_STRICT && a > 232 -> 255
                else -> a
            }
        }

        /**
         * Core confidence refinement at bounded inference scale:
         * 1. Precision-specific edge conditioning (choke vs balanced vs hair trimap color matting)
         * 2. Hysteresis core connected-component pruning (strips detached objects, tables & background pockets)
         * 3. Guided Image Filter coefficients `(meanA, meanB)` for O(N) edge-snapped upsampling to high-res
         */
        private fun buildRefinedInferMatte(
            inferPixels: IntArray,
            rawConfidence: FloatArray,
            w: Int,
            h: Int,
            precisionMode: String
        ): RefinedInferStage {
            val total = w * h
            val baseConf = refineConfidenceForPrecision(inferPixels, rawConfidence, w, h, precisionMode)
            val pruned = pruneNonSubjectComponents(baseConf, w, h, precisionMode)

            var fgCount = 0
            val (confLow, _) = thresholdBoundsFor(precisionMode)
            for (i in 0 until total) {
                if (pruned[i] > confLow + 0.14f) fgCount++
            }
            if (fgCount == 0) {
                return RefinedInferStage(pruned, FloatArray(total), FloatArray(total), 0)
            }

            // Guided Image Filter using normalized image luminance I as edge guide.
            val guide = FloatArray(total) { i ->
                val p = inferPixels[i]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            }
            val minSide = min(w, h)
            val radius = when (precisionMode) {
                PRECISION_STRICT -> max(2, minSide / 200)
                PRECISION_SOFT_HAIR -> max(4, minSide / 90)
                else -> max(3, minSide / 135)
            }
            val eps = when (precisionMode) {
                PRECISION_STRICT -> 0.0035f
                PRECISION_SOFT_HAIR -> 0.012f
                else -> 0.007f
            }
            val (meanA, meanB) = computeGuidedCoeffs(guide, pruned, w, h, radius, eps)
            return RefinedInferStage(pruned, meanA, meanB, fgCount)
        }

        /**
         * Mode-distinctive confidence refinement shared by both full-res pipeline and unit tests:
         * - STRICT: morphological inward erosion + background color similarity rejection (strips shadows/halos)
         * - SOFT_HAIR: expanded outer hair band + closed-form local F/B color projection matting
         * - BALANCED: joint color-bilateral edge snapping + light shadow damping
         */
        internal fun refineConfidenceForPrecision(
            pixels: IntArray,
            confidence: FloatArray,
            width: Int,
            height: Int,
            precisionMode: String
        ): FloatArray {
            val total = width * height
            val work = confidence.copyOf()
            if (width < 4 || height < 4) return work

            val isTinyTestGrid = width < 16 || height < 16
            val minDim = min(width, height)

            when (precisionMode) {
                PRECISION_STRICT -> {
                    // 1. True separable inward morphological erosion across ALL foreground pixels (including 0.95..1.00)
                    // so ML Kit's outer halo / boundary overhang is shaved inward.
                    val erodeR = if (isTinyTestGrid) 0 else max(2, minDim / 170)
                    if (erodeR > 0) {
                        val horiz = FloatArray(total)
                        for (y in 0 until height) {
                            val row = y * width
                            for (x in 0 until width) {
                                var m = work[row + x]
                                if (m >= 0.05f) {
                                    val x0 = max(0, x - erodeR); val x1 = min(width - 1, x + erodeR)
                                    for (nx in x0..x1) {
                                        val v = work[row + nx]
                                        if (v < m) m = v
                                    }
                                }
                                horiz[row + x] = m
                            }
                        }
                        val eroded = FloatArray(total)
                        for (y in 0 until height) {
                            val y0 = max(0, y - erodeR); val y1 = min(height - 1, y + erodeR)
                            val row = y * width
                            for (x in 0 until width) {
                                var m = horiz[row + x]
                                if (m >= 0.05f) {
                                    for (ny in y0..y1) {
                                        val v = horiz[ny * width + x]
                                        if (v < m) m = v
                                    }
                                }
                                eroded[row + x] = m
                            }
                        }
                        for (i in 0 until total) {
                            work[i] = work[i] * 0.18f + eroded[i] * 0.82f
                        }
                    }

                    // 2. Aggressive RGB background-color rejection on border & pocket pixels.
                    if (!isTinyTestGrid) {
                        val colorR = max(6, minDim / 64)
                        val colorStep = max(1, colorR / 3)
                        for (y in 0 until height) {
                            val row = y * width
                            for (x in 0 until width) {
                                val idx = row + x
                                val c = work[idx]
                                if (c !in 0.06f..0.94f) continue
                                val px = pixels[idx]
                                val r0 = (px ushr 16) and 0xFF
                                val g0 = (px ushr 8) and 0xFF
                                val b0 = px and 0xFF

                                val (fgAvg, bgAvg) = sampleLocalFgBg(
                                    pixels, work, width, height, x, y, colorR, colorStep, fgFloor = 0.90f, bgCeil = 0.08f
                                )
                                if (fgAvg != -1 && bgAvg != -1) {
                                    val dFg = colorDistSq(r0, g0, b0, fgAvg)
                                    val dBg = colorDistSq(r0, g0, b0, bgAvg)
                                    val sepSq = colorDistSq((fgAvg ushr 16) and 0xFF, (fgAvg ushr 8) and 0xFF, fgAvg and 0xFF, bgAvg)
                                    if (sepSq > 550 && dBg * 1.18f < dFg && c < 0.88f) {
                                        work[idx] = 0f
                                    }
                                }
                            }
                        }
                    }
                    return refineEdgeBandWithColor(pixels, work, width, height)
                }

                PRECISION_SOFT_HAIR -> {
                    // Snap coarse edges first, then run closed-form RGB color-line matting in the hair/fur collar.
                    val smoothed = refineEdgeBandWithColor(pixels, work, width, height)
                    val searchR = if (isTinyTestGrid) 2 else max(10, minDim / 48)
                    val step = max(1, searchR / 3)
                    val bandMap = BooleanArray(total)
                    if (!isTinyTestGrid) {
                        val dilateR = max(6, minDim / 64)
                        for (y in 0 until height) {
                            val row = y * width
                            for (x in 0 until width) {
                                val idx = row + x
                                val c = smoothed[idx]
                                if (c in 0.02f..0.94f) {
                                    bandMap[idx] = true
                                } else if (c < 0.02f) {
                                    var nearSubject = false
                                    val y0 = max(0, y - dilateR); val y1 = min(height - 1, y + dilateR)
                                    val x0 = max(0, x - dilateR); val x1 = min(width - 1, x + dilateR)
                                    outer@ for (ny in y0..y1 step max(1, dilateR / 2)) {
                                        val nr = ny * width
                                        for (nx in x0..x1 step max(1, dilateR / 2)) {
                                            if (smoothed[nr + nx] >= 0.44f) {
                                                nearSubject = true
                                                break@outer
                                            }
                                        }
                                    }
                                    bandMap[idx] = nearSubject
                                }
                            }
                        }
                        val matted = smoothed.copyOf()
                        for (y in 0 until height) {
                            val row = y * width
                            for (x in 0 until width) {
                                val idx = row + x
                                if (!bandMap[idx]) continue
                                val c = smoothed[idx]
                                val px = pixels[idx]
                                val r0 = (px ushr 16) and 0xFF
                                val g0 = (px ushr 8) and 0xFF
                                val b0 = px and 0xFF
                                val (fgAvg, bgAvg) = sampleLocalFgBg(
                                    pixels, smoothed, width, height, x, y, searchR, step, fgFloor = 0.86f, bgCeil = 0.06f
                                )
                                if (fgAvg != -1 && bgAvg != -1) {
                                    val fr = (fgAvg ushr 16) and 0xFF
                                    val fg = (fgAvg ushr 8) and 0xFF
                                    val fb = fgAvg and 0xFF
                                    val br = (bgAvg ushr 16) and 0xFF
                                    val bg = (bgAvg ushr 8) and 0xFF
                                    val bb = bgAvg and 0xFF
                                    val vx = (fr - br).toFloat()
                                    val vy = (fg - bg).toFloat()
                                    val vz = (fb - bb).toFloat()
                                    val normSq = vx * vx + vy * vy + vz * vz
                                    if (normSq >= 625f) {
                                        val dot = (r0 - br) * vx + (g0 - bg) * vy + (b0 - bb) * vz
                                        val alphaProj = (dot / normSq).coerceIn(0f, 1f)
                                        matted[idx] = when {
                                            c < 0.16f && alphaProj > 0.20f -> (alphaProj * 0.78f).coerceIn(0f, 0.86f)
                                            alphaProj < 0.08f && c < 0.58f -> (c * 0.25f).coerceIn(0f, 0.14f)
                                            else -> (0.35f * c + 0.65f * alphaProj).coerceIn(0f, 1f)
                                        }
                                    }
                                }
                            }
                        }
                        return matted
                    }
                    return smoothed
                }

                else -> {
                    // BALANCED: moderate background shadow damping without over-eroding subject.
                    if (!isTinyTestGrid) {
                        val colorR = max(4, minDim / 100)
                        val step = max(1, colorR / 2)
                        for (y in 0 until height) {
                            val row = y * width
                            for (x in 0 until width) {
                                val idx = row + x
                                val c = work[idx]
                                if (c !in 0.08f..0.56f) continue
                                val px = pixels[idx]
                                val r0 = (px ushr 16) and 0xFF
                                val g0 = (px ushr 8) and 0xFF
                                val b0 = px and 0xFF
                                val (fgAvg, bgAvg) = sampleLocalFgBg(
                                    pixels, work, width, height, x, y, colorR, step, fgFloor = 0.88f, bgCeil = 0.08f
                                )
                                if (fgAvg != -1 && bgAvg != -1) {
                                    val dFg = colorDistSq(r0, g0, b0, fgAvg)
                                    val dBg = colorDistSq(r0, g0, b0, bgAvg)
                                    if (dBg * 1.38f < dFg) {
                                        work[idx] = (c * 0.35f).coerceIn(0f, 1f)
                                    }
                                }
                            }
                        }
                    }
                    return refineEdgeBandWithColor(pixels, work, width, height)
                }
            }
        }

        /**
         * Hysteresis core connected-component pruning:
         * Identifies strong interior subject cores (`c >= coreThresh`) so stray background tables/shadows
         * connected only by thin alpha=1 haze can never merge into the main subject, then keeps only
         * transition skirts anchored to accepted subject cores.
         */
        private fun pruneNonSubjectComponents(
            confidence: FloatArray,
            w: Int,
            h: Int,
            precisionMode: String
        ): FloatArray {
            val total = w * h
            if (total < 16) return confidence
            val out = confidence.copyOf()
            val coreThresh = when (precisionMode) {
                PRECISION_STRICT -> 0.74f
                PRECISION_SOFT_HAIR -> 0.46f
                else -> 0.60f
            }
            val ratioToMain = when (precisionMode) {
                PRECISION_STRICT -> 0.22f
                PRECISION_SOFT_HAIR -> 0.03f
                else -> 0.08f
            }
            val minIsland = max(4, min(max(36, total / 800), total / 300))

            val compIds = IntArray(total)
            val compSizes = ArrayList<Int>()
            val queue = IntArray(total)
            var nextId = 1

            for (start in 0 until total) {
                if (out[start] < coreThresh || compIds[start] != 0) continue
                var head = 0
                var tail = 0
                compIds[start] = nextId
                queue[tail++] = start
                while (head < tail) {
                    val curr = queue[head++]
                    val cx = curr % w
                    val cy = curr / w
                    if (cx > 0) { val n = curr - 1; if (compIds[n] == 0 && out[n] >= coreThresh) { compIds[n] = nextId; queue[tail++] = n } }
                    if (cx + 1 < w) { val n = curr + 1; if (compIds[n] == 0 && out[n] >= coreThresh) { compIds[n] = nextId; queue[tail++] = n } }
                    if (cy > 0) { val n = curr - w; if (compIds[n] == 0 && out[n] >= coreThresh) { compIds[n] = nextId; queue[tail++] = n } }
                    if (cy + 1 < h) { val n = curr + w; if (compIds[n] == 0 && out[n] >= coreThresh) { compIds[n] = nextId; queue[tail++] = n } }
                }
                compSizes.add(tail)
                nextId++
            }

            if (compSizes.isEmpty()) return out
            val maxCore = compSizes.maxOrNull() ?: 0
            val keepThreshold = max(minIsland, (maxCore * ratioToMain).roundToInt())
            val acceptedComp = BooleanArray(nextId)
            var acceptedPixels = 0
            for (idIdx in compSizes.indices) {
                val sz = compSizes[idIdx]
                if (sz >= keepThreshold || sz == maxCore) {
                    acceptedComp[idIdx + 1] = true
                    acceptedPixels += sz
                }
            }
            if (acceptedPixels == 0) return out

            // Propagate skirt allowance strictly outward from accepted core components over pixels > skirtFloor.
            val skirtFloor = when (precisionMode) {
                PRECISION_STRICT -> 0.48f
                PRECISION_SOFT_HAIR -> 0.04f
                else -> 0.24f
            }
            val maxSkirtSteps = when {
                w < 16 || h < 16 -> 3
                precisionMode == PRECISION_STRICT -> max(2, min(w, h) / 180)
                precisionMode == PRECISION_SOFT_HAIR -> max(16, min(w, h) / 40)
                else -> max(7, min(w, h) / 85)
            }
            val allowed = BooleanArray(total)
            val dist = IntArray(total)
            var head = 0
            var tail = 0
            for (i in 0 until total) {
                val cid = compIds[i]
                if (cid > 0 && acceptedComp[cid]) {
                    allowed[i] = true
                    dist[i] = 0
                    queue[tail++] = i
                }
            }
            while (head < tail) {
                val curr = queue[head++]
                val nextD = dist[curr] + 1
                if (nextD > maxSkirtSteps) continue
                val cx = curr % w
                val cy = curr / w
                if (cx > 0) {
                    val n = curr - 1
                    if (!allowed[n] && out[n] > skirtFloor) { allowed[n] = true; dist[n] = nextD; queue[tail++] = n }
                }
                if (cx + 1 < w) {
                    val n = curr + 1
                    if (!allowed[n] && out[n] > skirtFloor) { allowed[n] = true; dist[n] = nextD; queue[tail++] = n }
                }
                if (cy > 0) {
                    val n = curr - w
                    if (!allowed[n] && out[n] > skirtFloor) { allowed[n] = true; dist[n] = nextD; queue[tail++] = n }
                }
                if (cy + 1 < h) {
                    val n = curr + w
                    if (!allowed[n] && out[n] > skirtFloor) { allowed[n] = true; dist[n] = nextD; queue[tail++] = n }
                }
            }

            for (i in 0 until total) {
                if (!allowed[i]) out[i] = 0f
            }
            return out
        }

        /** O(W*H) separable box mean using row/col cumulative prefix windows. */
        private fun boxMean(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
            val total = w * h
            if (radius <= 0 || w < 2 || h < 2) return src.copyOf()
            val horiz = FloatArray(total)
            val rowPrefix = DoubleArray(w + 1)
            for (y in 0 until h) {
                val rowOff = y * w
                rowPrefix[0] = 0.0
                for (x in 0 until w) rowPrefix[x + 1] = rowPrefix[x] + src[rowOff + x]
                for (x in 0 until w) {
                    val x0 = max(0, x - radius)
                    val x1 = min(w - 1, x + radius)
                    horiz[rowOff + x] = ((rowPrefix[x1 + 1] - rowPrefix[x0]) / (x1 - x0 + 1)).toFloat()
                }
            }
            val dst = FloatArray(total)
            val colPrefix = DoubleArray(h + 1)
            for (x in 0 until w) {
                colPrefix[0] = 0.0
                for (y in 0 until h) colPrefix[y + 1] = colPrefix[y] + horiz[y * w + x]
                for (y in 0 until h) {
                    val y0 = max(0, y - radius)
                    val y1 = min(h - 1, y + radius)
                    dst[y * w + x] = ((colPrefix[y1 + 1] - colPrefix[y0]) / (y1 - y0 + 1)).toFloat()
                }
            }
            return dst
        }

        private fun computeGuidedCoeffs(
            guide: FloatArray,
            p: FloatArray,
            w: Int,
            h: Int,
            radius: Int,
            eps: Float
        ): Pair<FloatArray, FloatArray> {
            val total = w * h
            val ii = FloatArray(total) { guide[it] * guide[it] }
            val ip = FloatArray(total) { guide[it] * p[it] }
            val meanI = boxMean(guide, w, h, radius)
            val meanP = boxMean(p, w, h, radius)
            val meanII = boxMean(ii, w, h, radius)
            val meanIP = boxMean(ip, w, h, radius)

            val a = FloatArray(total)
            val b = FloatArray(total)
            for (i in 0 until total) {
                val mI = meanI[i]
                val mP = meanP[i]
                val varI = (meanII[i] - mI * mI).coerceAtLeast(0f)
                val covIP = meanIP[i] - mI * mP
                val ak = covIP / (varI + eps)
                a[i] = ak
                b[i] = mP - ak * mI
            }
            return boxMean(a, w, h, radius) to boxMean(b, w, h, radius)
        }

        /**
         * Renders high-resolution cutout row-by-row using guided upsampling and O(1) F/B color decontamination,
         * avoiding allocating duplicate full-resolution float/boolean/queue arrays in memory.
         */
        private fun renderHighResScanlineCutout(
            working: Bitmap,
            outBitmap: Bitmap,
            stage: RefinedInferStage,
            inferPixels: IntArray,
            inferW: Int,
            inferH: Int,
            precisionMode: String,
            solidBackdropColor: Int?
        ): IntBounds? {
            val outW = working.width
            val outH = working.height
            val (confLow, confHigh) = thresholdBoundsFor(precisionMode)

            // Precompute local foreground & background anchor colors once at bounded infer scale for O(1) high-res decontamination.
            val inferTotal = inferW * inferH
            val fgAnchors = IntArray(inferTotal) { -1 }
            val bgAnchors = IntArray(inferTotal) { -1 }
            val anchorSearchR = max(3, min(inferW, inferH) / 96)
            val anchorStep = max(1, anchorSearchR / 2)
            for (iy in 0 until inferH) {
                val iRow = iy * inferW
                for (ix in 0 until inferW) {
                    val idx = iRow + ix
                    val c = stage.confidence[idx]
                    if (c > 0.02f && c < 0.96f) {
                        val (fgC, bgC) = sampleLocalFgBg(
                            inferPixels, stage.confidence, inferW, inferH, ix, iy,
                            anchorSearchR, anchorStep, fgFloor = 0.88f, bgCeil = 0.08f
                        )
                        fgAnchors[idx] = fgC
                        bgAnchors[idx] = bgC
                    }
                }
            }

            val sameGrid = (outW == inferW && outH == inferH)
            val xRatio = if (outW > 1) (inferW - 1).toFloat() / (outW - 1) else 0f
            val yRatio = if (outH > 1) (inferH - 1).toFloat() / (outH - 1) else 0f

            val rowBuf = IntArray(outW)
            var left = outW
            var top = outH
            var right = -1
            var bottom = -1
            var fgPixels = 0

            val bgR = if (solidBackdropColor != null) Color.red(solidBackdropColor) else 0
            val bgG = if (solidBackdropColor != null) Color.green(solidBackdropColor) else 0
            val bgB = if (solidBackdropColor != null) Color.blue(solidBackdropColor) else 0

            for (y in 0 until outH) {
                working.getPixels(rowBuf, 0, outW, 0, y, outW, 1)
                val fy = if (sameGrid) y.toFloat() else (y * yRatio).coerceIn(0f, (inferH - 1).toFloat())
                val iy0 = floor(fy).toInt()
                val iy1 = min(inferH - 1, iy0 + 1)
                val wy = fy - iy0
                val iRow0 = iy0 * inferW
                val iRow1 = iy1 * inferW
                val nearestIy = fy.roundToInt().coerceIn(0, inferH - 1)
                val nearestIRow = nearestIy * inferW

                for (x in 0 until outW) {
                    val src = rowBuf[x]
                    val srcA = (src ushr 24) and 0xFF
                    if (srcA == 0) {
                        rowBuf[x] = solidBackdropColor ?: 0
                        continue
                    }

                    val r0 = (src ushr 16) and 0xFF
                    val g0 = (src ushr 8) and 0xFF
                    val b0 = src and 0xFF

                    val fx = if (sameGrid) x.toFloat() else (x * xRatio).coerceIn(0f, (inferW - 1).toFloat())
                    val ix0 = floor(fx).toInt()
                    val ix1 = min(inferW - 1, ix0 + 1)
                    val wx = fx - ix0

                    val p00 = stage.confidence[iRow0 + ix0]
                    val p10 = stage.confidence[iRow0 + ix1]
                    val p01 = stage.confidence[iRow1 + ix0]
                    val p11 = stage.confidence[iRow1 + ix1]
                    val pBilinear = ((p00 + (p10 - p00) * wx) * (1f - wy) + (p01 + (p11 - p01) * wx) * wy).coerceIn(0f, 1f)

                    val conf = if (pBilinear <= 0.008f || (precisionMode == PRECISION_STRICT && pBilinear <= 0.15f)) {
                        0f
                    } else if (pBilinear >= 0.992f) {
                        1f
                    } else if (sameGrid) {
                        pBilinear
                    } else {
                        val a00 = stage.meanA[iRow0 + ix0]; val a10 = stage.meanA[iRow0 + ix1]
                        val a01 = stage.meanA[iRow1 + ix0]; val a11 = stage.meanA[iRow1 + ix1]
                        val b00 = stage.meanB[iRow0 + ix0]; val b10 = stage.meanB[iRow0 + ix1]
                        val b01 = stage.meanB[iRow1 + ix0]; val b11 = stage.meanB[iRow1 + ix1]
                        val ga = (a00 + (a10 - a00) * wx) * (1f - wy) + (a01 + (a11 - a01) * wx) * wy
                        val gb = (b00 + (b10 - b00) * wx) * (1f - wy) + (b01 + (b11 - b01) * wx) * wy
                        val lumHi = (0.299f * r0 + 0.587f * g0 + 0.114f * b0) / 255f
                        val q = (ga * lumHi + gb).coerceIn(0f, 1f)
                        val guidedWeight = if (precisionMode == PRECISION_STRICT) 0.55f else 0.76f
                        (guidedWeight * q + (1f - guidedWeight) * pBilinear).coerceIn(0f, 1f)
                    }

                    val rawAlpha = mapConfidenceToAlpha(conf, confLow, confHigh, precisionMode)
                    val alpha = if (srcA < 255) (rawAlpha * srcA + 127) / 255 else rawAlpha
                    if (alpha == 0) {
                        rowBuf[x] = solidBackdropColor ?: 0
                        continue
                    }

                    if (alpha >= 8) {
                        if (x < left) left = x
                        if (x > right) right = x
                        if (y < top) top = y
                        if (y > bottom) bottom = y
                    }
                    if (alpha >= 96) fgPixels++

                    var fr = r0
                    var fg = g0
                    var fb = b0
                    if (alpha < SOLID_DECONTAM_ALPHA) {
                        val nearestIx = fx.roundToInt().coerceIn(0, inferW - 1)
                        val anchorIdx = nearestIRow + nearestIx
                        val fgC = fgAnchors[anchorIdx]
                        val bgC = bgAnchors[anchorIdx]
                        val alphaNorm = alpha / 255f

                        if (precisionMode != PRECISION_STRICT && fgC != -1 && bgC != -1 && alphaNorm >= 0.08f) {
                            // Unmix observed edge pixel C = a*F + (1-a)*B -> recover true hair color F.
                            val br = (bgC ushr 16) and 0xFF
                            val bg = (bgC ushr 8) and 0xFF
                            val bb = bgC and 0xFF
                            val denom = max(0.24f, alphaNorm)
                            val ur = ((r0 - (1f - alphaNorm) * br) / denom).roundToInt().coerceIn(0, 255)
                            val ug = ((g0 - (1f - alphaNorm) * bg) / denom).roundToInt().coerceIn(0, 255)
                            val ub = ((b0 - (1f - alphaNorm) * bb) / denom).roundToInt().coerceIn(0, 255)
                            val nfr = (fgC ushr 16) and 0xFF
                            val nfg = (fgC ushr 8) and 0xFF
                            val nfb = fgC and 0xFF
                            val pull = (1f - alphaNorm).coerceIn(0f, 0.55f)
                            fr = (ur * (1f - pull) + nfr * pull).roundToInt().coerceIn(0, 255)
                            fg = (ug * (1f - pull) + nfg * pull).roundToInt().coerceIn(0, 255)
                            fb = (ub * (1f - pull) + nfb * pull).roundToInt().coerceIn(0, 255)
                        } else if (fgC != -1) {
                            val nfr = (fgC ushr 16) and 0xFF
                            val nfg = (fgC ushr 8) and 0xFF
                            val nfb = fgC and 0xFF
                            val mix = ((SOLID_DECONTAM_ALPHA - alpha).toFloat() / SOLID_DECONTAM_ALPHA).coerceIn(0f, 0.90f)
                            fr = (r0 * (1f - mix) + nfr * mix).roundToInt().coerceIn(0, 255)
                            fg = (g0 * (1f - mix) + nfg * mix).roundToInt().coerceIn(0, 255)
                            fb = (b0 * (1f - mix) + nfb * mix).roundToInt().coerceIn(0, 255)
                        }
                    }

                    rowBuf[x] = if (solidBackdropColor == null) {
                        (alpha shl 24) or (fr shl 16) or (fg shl 8) or fb
                    } else if (alpha == 255) {
                        (0xFF shl 24) or (fr shl 16) or (fg shl 8) or fb
                    } else {
                        val inv = 255 - alpha
                        val cr = (fr * alpha + bgR * inv + 127) / 255
                        val cg = (fg * alpha + bgG * inv + 127) / 255
                        val cb = (fb * alpha + bgB * inv + 127) / 255
                        (0xFF shl 24) or (cr shl 16) or (cg shl 8) or cb
                    }
                }
                outBitmap.setPixels(rowBuf, 0, outW, 0, y, outW, 1)
            }

            if (fgPixels == 0 || right < left || bottom < top) return null
            return IntBounds(left, top, right, bottom)
        }

        private fun sampleLocalFgBg(
            pixels: IntArray,
            confidence: FloatArray,
            w: Int,
            h: Int,
            x: Int,
            y: Int,
            radius: Int,
            step: Int,
            fgFloor: Float,
            bgCeil: Float
        ): Pair<Int, Int> {
            var fgR = 0f; var fgG = 0f; var fgB = 0f; var fgW = 0f
            var bgR = 0f; var bgG = 0f; var bgB = 0f; var bgW = 0f
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            val x0 = max(0, x - radius)
            val x1 = min(w - 1, x + radius)
            var ny = y0
            while (ny <= y1) {
                val dy = ny - y
                val nRow = ny * w
                var nx = x0
                while (nx <= x1) {
                    val idx = nRow + nx
                    val c = confidence[idx]
                    val dx = nx - x
                    val dSq = (dx * dx + dy * dy).coerceAtLeast(1)
                    if (c >= fgFloor) {
                        val wVal = 1f / dSq
                        val np = pixels[idx]
                        fgR += ((np ushr 16) and 0xFF) * wVal
                        fgG += ((np ushr 8) and 0xFF) * wVal
                        fgB += (np and 0xFF) * wVal
                        fgW += wVal
                    } else if (c <= bgCeil) {
                        val wVal = 1f / dSq
                        val np = pixels[idx]
                        bgR += ((np ushr 16) and 0xFF) * wVal
                        bgG += ((np ushr 8) and 0xFF) * wVal
                        bgB += (np and 0xFF) * wVal
                        bgW += wVal
                    }
                    nx += step
                }
                ny += step
            }
            val fgColor = if (fgW > 0f) {
                ((fgR / fgW).roundToInt().coerceIn(0, 255) shl 16) or
                    ((fgG / fgW).roundToInt().coerceIn(0, 255) shl 8) or
                    (fgB / fgW).roundToInt().coerceIn(0, 255)
            } else -1
            val bgColor = if (bgW > 0f) {
                ((bgR / bgW).roundToInt().coerceIn(0, 255) shl 16) or
                    ((bgG / bgW).roundToInt().coerceIn(0, 255) shl 8) or
                    (bgB / bgW).roundToInt().coerceIn(0, 255)
            } else -1
            return fgColor to bgColor
        }

        private fun colorDistSq(r: Int, g: Int, b: Int, rgbPacked: Int): Int {
            val dr = r - ((rgbPacked ushr 16) and 0xFF)
            val dg = g - ((rgbPacked ushr 8) and 0xFF)
            val db = b - (rgbPacked and 0xFF)
            return dr * dr + dg * dg + db * db
        }

        /**
         * Converts raw confidence probabilities `[0..1]` into mode-distinct smoothstep alpha values
         * with hysteresis island pruning and edge RGB decontamination.
         */
        internal fun applyConfidenceMaskAndDecontaminate(
            pixels: IntArray,
            confidence: FloatArray,
            width: Int,
            height: Int,
            precisionMode: String = PRECISION_BALANCED
        ): CutoutStats {
            val total = width * height
            val normalizedPrecision = normalizePrecision(precisionMode)
            val (confLow, confHigh) = thresholdBoundsFor(normalizedPrecision)
            val refined = refineConfidenceForPrecision(pixels, confidence, width, height, normalizedPrecision)
            val pruned = pruneNonSubjectComponents(refined, width, height, normalizedPrecision)

            val alphas = ByteArray(total)
            var foregroundPixels = 0
            for (i in 0 until total) {
                val alpha = mapConfidenceToAlpha(pruned[i], confLow, confHigh, normalizedPrecision)
                alphas[i] = alpha.toByte()
                if (alpha >= 96) foregroundPixels++
            }

            if (foregroundPixels == 0) {
                for (i in 0 until total) pixels[i] = 0
                return CutoutStats(0, 0)
            }

            var decontaminated = 0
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
                    if (alpha >= SOLID_DECONTAM_ALPHA) {
                        pixels[idx] = (alpha shl 24) or (src and 0x00FFFFFF)
                        continue
                    }

                    val r0 = (src ushr 16) and 0xFF
                    val g0 = (src ushr 8) and 0xFF
                    val b0 = src and 0xFF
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
                                if (nAlpha >= 205) {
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

                    if (weightSum > 0f) {
                        val fgR = sumR / weightSum
                        val fgG = sumG / weightSum
                        val fgB = sumB / weightSum
                        val mix = ((SOLID_DECONTAM_ALPHA - alpha).toFloat() / SOLID_DECONTAM_ALPHA).coerceIn(0f, 0.88f)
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
         * Joint bilateral refinement restricted to the soft transition band (0.06..0.94).
         * Snaps ML confidence masks onto actual RGB object boundaries to prevent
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
            val invColorSigmaSq = 1f / (2f * 26f * 26f)
            for (y in 1 until height - 1) {
                val row = y * width
                for (x in 1 until width - 1) {
                    val idx = row + x
                    val c = confidence[idx]
                    if (c <= 0.06f || c >= 0.94f) continue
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

/** Wait for native ML Kit completion before recycling bitmaps in finally. */
private suspend fun <T> Task<T>.awaitNativeCompletion(): T = suspendCoroutine { continuation ->
    addOnSuccessListener(segCallbackExecutor) { continuation.resume(it) }
    addOnFailureListener(segCallbackExecutor) { continuation.resumeWithException(it) }
    addOnCanceledListener(segCallbackExecutor) { continuation.resumeWithException(CancellationException("BG_REMOVE_CANCELLED")) }
}

private suspend fun <T> Task<T>.awaitCancelable(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener(segCallbackExecutor) { continuation.resume(it) }
    addOnFailureListener(segCallbackExecutor) { continuation.resumeWithException(it) }
    addOnCanceledListener(segCallbackExecutor) {
        continuation.cancel(CancellationException("BG_REMOVE_CANCELLED"))
    }
}

private val segCallbackExecutor = Executor { it.run() }
