package com.jumlo.app.data.scan

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ScanFilter { ORIGINAL, CLEAN_DOCUMENT, CRISP_BW, MAGIC_COLOR }

/**
 * On-device CamScanner-grade document enhancement filters using fast local illumination
 * normalization (shadow removal + white-paper recovery) followed by mode-specific tone curves.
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

            // Estimate local paper illumination on a downscaled grid (~96px max side) via block averaging,
            // 2-pass morphological dilation, and 3x3 smoothing to prevent grid blocks & specular blowouts.
            val bgScale = max(1, max(w, h) / 96)
            val bw = max(1, (w + bgScale - 1) / bgScale)
            val bh = max(1, (h + bgScale - 1) / bgScale)
            val smallLum = IntArray(bw * bh)
            val subStep = max(1, bgScale / 3)
            for (by in 0 until bh) {
                val yStart = by * bgScale
                val yEnd = min(h, yStart + bgScale)
                for (bx in 0 until bw) {
                    val xStart = bx * bgScale
                    val xEnd = min(w, xStart + bgScale)
                    var sum = 0L
                    var cnt = 0
                    var y = yStart
                    while (y < yEnd) {
                        var x = xStart
                        val row = y * w
                        while (x < xEnd) {
                            val c = pixels[row + x]
                            val r = (c ushr 16) and 0xFF
                            val g = (c ushr 8) and 0xFF
                            val b = c and 0xFF
                            sum += max(r, max(g, b))
                            cnt++
                            x += subStep
                        }
                        y += subStep
                    }
                    smallLum[by * bw + bx] = if (cnt > 0) (sum / cnt).toInt() else 128
                }
            }
            val radius = max(4, min(bw, bh) / 8)
            val horizMax = IntArray(bw * bh)
            for (by in 0 until bh) {
                val row = by * bw
                for (bx in 0 until bw) {
                    var peak = 64
                    val x0 = max(0, bx - radius)
                    val x1 = min(bw - 1, bx + radius)
                    for (xx in x0..x1) {
                        val v = smallLum[row + xx]
                        if (v > peak) peak = v
                    }
                    horizMax[row + bx] = peak
                }
            }
            val dilated = IntArray(bw * bh)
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
            // Smooth dilated background field to damp bright specular highlights/holograms.
            val bgLum = IntArray(bw * bh)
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
                    bgLum[by * bw + bx] = (acc / cnt).coerceAtLeast(80)
                }
            }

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
                    val topLum = bgLum[row0 + bx0] + (bgLum[row0 + bx1] - bgLum[row0 + bx0]) * wx
                    val botLum = bgLum[row1 + bx0] + (bgLum[row1 + bx1] - bgLum[row1 + bx0]) * wx
                    val localPaper = (topLum + (botLum - topLum) * wy).roundToInt().coerceAtLeast(80)

                    val c = pixels[rowOff + x]
                    val a0 = c ushr 24
                    val r0 = (c ushr 16) and 0xFF
                    val g0 = (c ushr 8) and 0xFF
                    val b0 = c and 0xFF

                    // Normalize against smooth local paper brightness to strip uneven shadows.
                    val nr = (r0 * 255 / localPaper).coerceIn(0, 255)
                    val ng = (g0 * 255 / localPaper).coerceIn(0, 255)
                    val nb = (b0 * 255 / localPaper).coerceIn(0, 255)

                    val (fr, fg, fb) = when (filter) {
                        ScanFilter.ORIGINAL -> Triple(r0, g0, b0)
                        ScanFilter.CLEAN_DOCUMENT -> {
                            val cr = (((nr - 128) * 1.28f) + 136f).roundToInt().coerceIn(0, 255)
                            val cg = (((ng - 128) * 1.28f) + 136f).roundToInt().coerceIn(0, 255)
                            val cb = (((nb - 128) * 1.28f) + 136f).roundToInt().coerceIn(0, 255)
                            Triple(cr, cg, cb)
                        }
                        ScanFilter.CRISP_BW -> {
                            val lum = (nr * 77 + ng * 150 + nb * 29) shr 8
                            val crisp = when {
                                lum >= 220 -> 255
                                lum <= 85 -> 0
                                else -> {
                                    // Smooth S-curve preserves faint ink and portrait midtones while whiten-crisp paper.
                                    val t = (lum - 85) / 135f
                                    val s = t * t * (3f - 2f * t)
                                    (s * 255f).roundToInt().coerceIn(0, 255)
                                }
                            }
                            Triple(crisp, crisp, crisp)
                        }
                        ScanFilter.MAGIC_COLOR -> {
                            val lum = (nr * 77 + ng * 150 + nb * 29) shr 8
                            val sat = 1.32f
                            val sr = (lum + (nr - lum) * sat).roundToInt().coerceIn(0, 255)
                            val sg = (lum + (ng - lum) * sat).roundToInt().coerceIn(0, 255)
                            val sb = (lum + (nb - lum) * sat).roundToInt().coerceIn(0, 255)
                            val cr = (((sr - 128) * 1.22f) + 134f).roundToInt().coerceIn(0, 255)
                            val cg = (((sg - 128) * 1.22f) + 134f).roundToInt().coerceIn(0, 255)
                            val cb = (((sb - 128) * 1.22f) + 134f).roundToInt().coerceIn(0, 255)
                            Triple(cr, cg, cb)
                        }
                    }
                    pixels[rowOff + x] = (a0 shl 24) or (fr shl 16) or (fg shl 8) or fb
                }
            }

            out.setPixels(pixels, 0, w, 0, 0, w, h)
            return out
        } catch (t: Throwable) {
            out.recycle()
            throw t
        }
    }
}
