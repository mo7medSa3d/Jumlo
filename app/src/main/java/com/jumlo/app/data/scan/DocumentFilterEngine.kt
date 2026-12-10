package com.jumlo.app.data.scan

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ScanFilter { ORIGINAL, CLEAN_DOCUMENT, CRISP_BW, MAGIC_COLOR }

/**
 * On-device document enhancement filters using per-channel local paper illumination estimation
 * (white-balance normalization + shadow removal) followed by crisp text/ink tone curves.
 */
object DocumentFilterEngine {
    fun apply(source: Bitmap, filter: ScanFilter): Bitmap {
        require(!source.isRecycled) { "BITMAP_RECYCLED" }
        if (filter == ScanFilter.ORIGINAL) return source
        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val pixels = IntArray(w * h)
            source.getPixels(pixels, 0, w, 0, 0, w, h)

            // Estimate per-channel paper color (R/G/B) on a downscaled grid (~96px max side)
            // so warm indoor lighting or colored shadows normalize cleanly to neutral white paper.
            val bgScale = max(1, max(w, h) / 96)
            val bw = max(1, (w + bgScale - 1) / bgScale)
            val bh = max(1, (h + bgScale - 1) / bgScale)
            val bTotal = bw * bh
            val smallR = IntArray(bTotal)
            val smallG = IntArray(bTotal)
            val smallB = IntArray(bTotal)
            val subStep = max(1, bgScale / 3)
            for (by in 0 until bh) {
                val yStart = by * bgScale
                val yEnd = min(h, yStart + bgScale)
                for (bx in 0 until bw) {
                    val xStart = bx * bgScale
                    val xEnd = min(w, xStart + bgScale)
                    var sumR = 0L
                    var sumG = 0L
                    var sumB = 0L
                    var cnt = 0
                    var y = yStart
                    while (y < yEnd) {
                        var x = xStart
                        val row = y * w
                        while (x < xEnd) {
                            val c = pixels[row + x]
                            sumR += (c ushr 16) and 0xFF
                            sumG += (c ushr 8) and 0xFF
                            sumB += c and 0xFF
                            cnt++
                            x += subStep
                        }
                        y += subStep
                    }
                    val idx = by * bw + bx
                    if (cnt > 0) {
                        smallR[idx] = (sumR / cnt).toInt()
                        smallG[idx] = (sumG / cnt).toInt()
                        smallB[idx] = (sumB / cnt).toInt()
                    } else {
                        smallR[idx] = 128; smallG[idx] = 128; smallB[idx] = 128
                    }
                }
            }

            val radius = max(4, min(bw, bh) / 8)
            val bgR = smoothDilatedChannel(smallR, bw, bh, radius)
            val bgG = smoothDilatedChannel(smallG, bw, bh, radius)
            val bgB = smoothDilatedChannel(smallB, bw, bh, radius)

            // Compute compact 1-byte/px luminance map for 3x3 ink-edge sharpening (saves 75% peak RAM vs IntArray).
            val origLum = if (w >= 8 && h >= 8) {
                ByteArray(w * h) { i ->
                    val c = pixels[i]
                    ((((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8).toByte()
                }
            } else null

            val invBgScale = 1f / bgScale.toFloat()
            for (y in 0 until h) {
                val fyPos = ((y + 0.5f) * invBgScale - 0.5f).coerceIn(0f, (bh - 1).toFloat())
                val by0 = fyPos.toInt()
                val by1 = min(bh - 1, by0 + 1)
                val wy = fyPos - by0
                val row0 = by0 * bw
                val row1 = by1 * bw
                val rowOff = y * w
                for (x in 0 until w) {
                    val fxPos = ((x + 0.5f) * invBgScale - 0.5f).coerceIn(0f, (bw - 1).toFloat())
                    val bx0 = fxPos.toInt()
                    val bx1 = min(bw - 1, bx0 + 1)
                    val wx = fxPos - bx0

                    val localPaperR = bilerpChannel(bgR, row0, row1, bx0, bx1, wx, wy)
                    val localPaperG = bilerpChannel(bgG, row0, row1, bx0, bx1, wx, wy)
                    val localPaperB = bilerpChannel(bgB, row0, row1, bx0, bx1, wx, wy)

                    val idx = rowOff + x
                    val c = pixels[idx]
                    val a0 = c ushr 24
                    val r0 = (c ushr 16) and 0xFF
                    val g0 = (c ushr 8) and 0xFF
                    val b0 = c and 0xFF

                    val nr = (r0 * 255 / localPaperR).coerceIn(0, 255)
                    val ng = (g0 * 255 / localPaperG).coerceIn(0, 255)
                    val nb = (b0 * 255 / localPaperB).coerceIn(0, 255)
                    val inkDetail = if (origLum != null && x in 1 until w - 1 && y in 1 until h - 1) {
                        val avg4 = (
                            (origLum[idx - 1].toInt() and 0xFF) +
                            (origLum[idx + 1].toInt() and 0xFF) +
                            (origLum[idx - w].toInt() and 0xFF) +
                            (origLum[idx + w].toInt() and 0xFF)
                        ) shr 2
                        (origLum[idx].toInt() and 0xFF) - avg4
                    } else 0

                    val fr: Int
                    val fg: Int
                    val fb: Int
                    when (filter) {
                        ScanFilter.ORIGINAL -> { fr = r0; fg = g0; fb = b0 }
                        ScanFilter.CLEAN_DOCUMENT -> {
                            val sharp = (inkDetail * 0.24f).roundToInt()
                            fr = (cleanPaperCurve(nr) + sharp).coerceIn(0, 255)
                            fg = (cleanPaperCurve(ng) + sharp).coerceIn(0, 255)
                            fb = (cleanPaperCurve(nb) + sharp).coerceIn(0, 255)
                        }
                        ScanFilter.CRISP_BW -> {
                            val rawLum = (nr * 77 + ng * 150 + nb * 29) shr 8
                            val lum = (rawLum + (inkDetail * 0.55f).roundToInt()).coerceIn(0, 255)
                            val crisp = when {
                                lum >= 216 -> 255
                                lum <= 90 -> 0
                                else -> {
                                    val t = (lum - 90) / 126f
                                    val s = t * t * (3f - 2f * t)
                                    (s * 255f).roundToInt().coerceIn(0, 255)
                                }
                            }
                            fr = crisp; fg = crisp; fb = crisp
                        }
                        ScanFilter.MAGIC_COLOR -> {
                            val lum = (nr * 77 + ng * 150 + nb * 29) shr 8
                            val sat = 1.38f
                            val sharp = (inkDetail * 0.22f).roundToInt()
                            val sr = (lum + (nr - lum) * sat).roundToInt().coerceIn(0, 255)
                            val sg = (lum + (ng - lum) * sat).roundToInt().coerceIn(0, 255)
                            val sb = (lum + (nb - lum) * sat).roundToInt().coerceIn(0, 255)
                            fr = (if (sr >= 232) 255 else (((sr - 126) * 1.26f) + 136f).roundToInt() + sharp).coerceIn(0, 255)
                            fg = (if (sg >= 232) 255 else (((sg - 126) * 1.26f) + 136f).roundToInt() + sharp).coerceIn(0, 255)
                            fb = (if (sb >= 232) 255 else (((sb - 126) * 1.26f) + 136f).roundToInt() + sharp).coerceIn(0, 255)
                        }
                    }
                    pixels[idx] = (a0 shl 24) or (fr shl 16) or (fg shl 8) or fb
                }
            }

            out.setPixels(pixels, 0, w, 0, 0, w, h)
            return out
        } catch (t: Throwable) {
            out.recycle()
            throw t
        }
    }

    private fun cleanPaperCurve(v: Int): Int = when {
        v >= 224 -> 255
        v <= 24 -> 0
        else -> (((v - 126) * 1.32f) + 138f).roundToInt().coerceIn(0, 255)
    }

    private fun bilerpChannel(
        ch: IntArray,
        row0: Int,
        row1: Int,
        bx0: Int,
        bx1: Int,
        wx: Float,
        wy: Float
    ): Int {
        val top = ch[row0 + bx0] + (ch[row0 + bx1] - ch[row0 + bx0]) * wx
        val bot = ch[row1 + bx0] + (ch[row1 + bx1] - ch[row1 + bx0]) * wx
        return (top + (bot - top) * wy).roundToInt().coerceAtLeast(72)
    }

    private fun smoothDilatedChannel(src: IntArray, bw: Int, bh: Int, radius: Int): IntArray {
        val total = bw * bh
        val horizMax = IntArray(total)
        for (by in 0 until bh) {
            val row = by * bw
            for (bx in 0 until bw) {
                var peak = 64
                val x0 = max(0, bx - radius)
                val x1 = min(bw - 1, bx + radius)
                for (xx in x0..x1) {
                    val v = src[row + xx]
                    if (v > peak) peak = v
                }
                horizMax[row + bx] = peak
            }
        }
        val dilated = IntArray(total)
        for (by in 0 until bh) {
            val y0 = max(0, by - radius)
            val y1 = min(bh - 1, by + radius)
            for (bx in 0 until bw) {
                var peak = 64
                for (yy in y0..y1) {
                    val v = horizMax[yy * bw + bx]
                    if (v > peak) peak = v
                }
                dilated[by * bw + bx] = peak
            }
        }
        val smoothed = IntArray(total)
        for (by in 0 until bh) {
            val y0 = max(0, by - 1)
            val y1 = min(bh - 1, by + 1)
            for (bx in 0 until bw) {
                val x0 = max(0, bx - 1)
                val x1 = min(bw - 1, bx + 1)
                var acc = 0
                var cnt = 0
                for (yy in y0..y1) {
                    val row = yy * bw
                    for (xx in x0..x1) {
                        acc += dilated[row + xx]
                        cnt++
                    }
                }
                smoothed[by * bw + bx] = (acc / cnt).coerceAtLeast(72)
            }
        }
        return smoothed
    }
}
