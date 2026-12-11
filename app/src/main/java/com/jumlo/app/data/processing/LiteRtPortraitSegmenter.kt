package com.jumlo.app.data.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.google.android.gms.tasks.Task
import com.google.android.gms.tflite.java.TfLite
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.tensorflow.lite.InterpreterApi
import org.tensorflow.lite.InterpreterApi.Options
import org.tensorflow.lite.InterpreterApi.Options.TfLiteRuntime
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.floor

/**
 * Google Play Services TFLite runner executing MediaPipe's quantized selfie segmenter
 * (`assets/ml/selfie_segmenter.tflite`, 256x256 float16) via system Play Services XNNPACK
 * without bundling heavy C++ native `.so` runtimes in the APK.
 */
@Singleton
class LiteRtPortraitSegmenter @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private var interpreter: InterpreterApi? = null
    private var lastFailureAtMs = 0L
    private val lock = Any()

    suspend fun segmentMask(bitmap: Bitmap): FloatArray? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        if (getOrCreateInterpreter() == null) return null
        // Letterbox into 256x256 with aspect preserved so tall/wide portraits are never squashed.
        val scale = minOf(INPUT_SIZE.toFloat() / bitmap.width, INPUT_SIZE.toFloat() / bitmap.height)
        val fitW = (bitmap.width * scale).toInt().coerceIn(1, INPUT_SIZE)
        val fitH = (bitmap.height * scale).toInt().coerceIn(1, INPUT_SIZE)
        val padX = (INPUT_SIZE - fitW) / 2
        val padY = (INPUT_SIZE - fitH) / 2
        val letterboxed = Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
        return try {
            Canvas(letterboxed).apply {
                drawColor(Color.BLACK)
                drawBitmap(
                    bitmap,
                    null,
                    RectF(padX.toFloat(), padY.toFloat(), (padX + fitW).toFloat(), (padY + fitH).toFloat()),
                    Paint(Paint.FILTER_BITMAP_FLAG)
                )
            }
            val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
            letterboxed.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)

            val inputBuffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3 * 4)
                .order(ByteOrder.nativeOrder())
            for (c in pixels) {
                inputBuffer.putFloat(((c ushr 16) and 0xFF) / 255f)
                inputBuffer.putFloat(((c ushr 8) and 0xFF) / 255f)
                inputBuffer.putFloat((c and 0xFF) / 255f)
            }
            inputBuffer.rewind()

            val outputBuffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 4)
                .order(ByteOrder.nativeOrder())

            synchronized(lock) {
                val liveEngine = interpreter ?: return null
                liveEngine.run(inputBuffer, outputBuffer)
            }
            outputBuffer.rewind()
            val fullMask = FloatArray(INPUT_SIZE * INPUT_SIZE)
            outputBuffer.asFloatBuffer().get(fullMask)
            val activeMask = FloatArray(fitW * fitH)
            for (y in 0 until fitH) {
                System.arraycopy(fullMask, (padY + y) * INPUT_SIZE + padX, activeMask, y * fitW, fitW)
            }
            upsampleMaskBilinear(activeMask, fitW, fitH, bitmap.width, bitmap.height)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        } finally {
            if (!letterboxed.isRecycled) letterboxed.recycle()
        }
    }

    fun close() {
        synchronized(lock) {
            runCatching { interpreter?.close() }
            interpreter = null
        }
    }

    private suspend fun getOrCreateInterpreter(): InterpreterApi? {
        synchronized(lock) {
            interpreter?.let { return it }
            val now = android.os.SystemClock.elapsedRealtime()
            if (lastFailureAtMs != 0L && now - lastFailureAtMs < RETRY_COOLDOWN_MS) return null
        }
        try {
            TfLite.initialize(context).awaitTask()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            synchronized(lock) { lastFailureAtMs = android.os.SystemClock.elapsedRealtime() }
            return null
        }
        return synchronized(lock) {
            interpreter?.let { return it }
            try {
                val modelBuffer = loadModelBuffer(MODEL_ASSET_PATH)
                val opts = Options()
                    .setRuntime(TfLiteRuntime.FROM_SYSTEM_ONLY)
                    .setUseXNNPACK(true)
                    .setNumThreads(4)
                val created = InterpreterApi.create(modelBuffer, opts)
                interpreter = created
                lastFailureAtMs = 0L
                created
            } catch (_: Exception) {
                lastFailureAtMs = android.os.SystemClock.elapsedRealtime()
                null
            }
        }
    }

    private fun loadModelBuffer(assetPath: String): ByteBuffer {
        return runCatching {
            context.assets.openFd(assetPath).use { afd ->
                FileInputStream(afd.fileDescriptor).use { fis ->
                    fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
                }
            }
        }.getOrElse {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
                put(bytes)
                rewind()
            }
        }
    }

    companion object {
        private const val MODEL_ASSET_PATH = "ml/selfie_segmenter.tflite"
        const val INPUT_SIZE = 256
        private const val RETRY_COOLDOWN_MS = 15_000L

        /** Bilinearly upsamples a `[srcW x srcH]` probability mask to `[dstW x dstH]`. */
        internal fun upsampleMaskBilinear(
            src: FloatArray,
            srcW: Int,
            srcH: Int,
            dstW: Int,
            dstH: Int
        ): FloatArray {
            if (srcW == dstW && srcH == dstH) return src.copyOf()
            val dst = FloatArray(dstW * dstH)
            val xRatio = if (dstW > 1) (srcW - 1).toFloat() / (dstW - 1) else 0f
            val yRatio = if (dstH > 1) (srcH - 1).toFloat() / (dstH - 1) else 0f
            for (y in 0 until dstH) {
                val sy = (y * yRatio).coerceIn(0f, (srcH - 1).toFloat())
                val y0 = floor(sy).toInt()
                val y1 = minOf(y0 + 1, srcH - 1)
                val fy = sy - y0
                val row0 = y0 * srcW
                val row1 = y1 * srcW
                val outRow = y * dstW
                for (x in 0 until dstW) {
                    val sx = (x * xRatio).coerceIn(0f, (srcW - 1).toFloat())
                    val x0 = floor(sx).toInt()
                    val x1 = minOf(x0 + 1, srcW - 1)
                    val fx = sx - x0
                    val v00 = src[row0 + x0]
                    val v10 = src[row0 + x1]
                    val v01 = src[row1 + x0]
                    val v11 = src[row1 + x1]
                    val top = v00 + (v10 - v00) * fx
                    val bot = v01 + (v11 - v01) * fx
                    dst[outRow + x] = (top + (bot - top) * fy).coerceIn(0f, 1f)
                }
            }
            return dst
        }
    }
}

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { if (cont.isActive) cont.resume(it) }
    addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel(CancellationException("TFLITE_CANCELLED")) }
}
