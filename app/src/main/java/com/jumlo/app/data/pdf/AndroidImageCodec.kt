package com.jumlo.app.data.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.jumlo.app.core.ImageWorkPolicy
import java.io.ByteArrayOutputStream

/**
 * Android bitmap codec: decodes sampled JPEG/BMP/PNG bytes within [maxBitmapBytes],
 * scales down cleanly without enlarging, and encodes JPEG output.
 */
class AndroidImageCodec(private val maxBitmapBytes: Long) : PdfImageCodec {

    override fun recode(source: ByteArray, maxWidth: Int, maxHeight: Int, quality: Int): RecodedImage? =
        recode(source, maxWidth, maxHeight, quality, preferGrayscale = false)

    override fun recode(
        source: ByteArray,
        maxWidth: Int,
        maxHeight: Int,
        quality: Int,
        preferGrayscale: Boolean
    ): RecodedImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
        val sourceWidth = bounds.outWidth
        val sourceHeight = bounds.outHeight
        if (sourceWidth <= 0 || sourceHeight <= 0) return null
        if (maxWidth <= 0 || maxHeight <= 0 || maxBitmapBytes < 4) return null
        val sample = sampleSize(sourceWidth, sourceHeight, maxWidth, maxHeight)
        if (sample == 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
            inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        }
        val decoded = BitmapFactory.decodeByteArray(source, 0, source.size, options) ?: return null
        try {
            val scale = minOf(
                1.0,
                minOf(maxWidth.toDouble() / decoded.width.coerceAtLeast(1), maxHeight.toDouble() / decoded.height.coerceAtLeast(1))
            )
            val targetWidth = maxOf(1, (decoded.width * scale).toInt())
            val targetHeight = maxOf(1, (decoded.height * scale).toInt())
            val scaling = targetWidth < decoded.width || targetHeight < decoded.height
            require(decoded.allocationByteCount.toLong() <= maxBitmapBytes) { "IMAGE_MEMORY_BUDGET_EXCEEDED" }
            ImageWorkPolicy.requireFits(
                targetWidth,
                targetHeight,
                if (scaling) decoded.allocationByteCount.toLong() else 0L,
                maxBitmapBytes
            )
            val work = if (scaling) {
                Bitmap.createScaledBitmap(decoded, targetWidth, targetHeight, true)
            } else {
                decoded
            }
            try {
                if (preferGrayscale && work.width * work.height <= 4_500_000) {
                    desaturateInPlace(work)
                }
                val out = ByteArrayOutputStream()
                if (!work.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(10, 100), out)) return null
                if (out.size() <= 0) return null
                return RecodedImage(targetWidth, targetHeight, out.toByteArray(), isGrayscale = preferGrayscale)
            } finally {
                if (work !== decoded && !work.isRecycled) work.recycle()
            }
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    private fun desaturateInPlace(bitmap: Bitmap) {
        if (!bitmap.isMutable) return
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val p = row[x]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                val luma = (77 * r + 150 * g + 29 * b) ushr 8
                row[x] = (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
            }
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    private fun sampleSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Int {
        val scale = minOf(1.0, maxWidth.toDouble() / width, maxHeight.toDouble() / height)
        val requestedW = maxOf(1, (width * scale).toInt())
        val requestedH = maxOf(1, (height * scale).toInt())
        fun sampled(value: Int, sample: Int) = ((value.toLong() + sample - 1) / sample).toInt()
        var step = 1
        while (step < (1 shl 30) && step * 2 <= maxOf(width, height) &&
            sampled(width, step * 2) >= requestedW && sampled(height, step * 2) >= requestedH) step *= 2
        while (true) {
            val w = sampled(width, step); val h = sampled(height, step)
            val factor = minOf(1.0, maxWidth.toDouble() / w, maxHeight.toDouble() / h)
            val tw = maxOf(1, (w * factor).toInt()); val th = maxOf(1, (h * factor).toInt())
            val sourcePixels = w.toLong() * h
            val extraPixels = if (tw == w && th == h) 0L else tw.toLong() * th
            if (sourcePixels <= maxBitmapBytes / 4 && extraPixels <= maxBitmapBytes / 4 - sourcePixels) return step
            if (step >= (1 shl 30)) return 0
            step *= 2
        }
    }
}
