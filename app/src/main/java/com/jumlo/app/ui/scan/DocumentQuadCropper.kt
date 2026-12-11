package com.jumlo.app.ui.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect as AndroidRect
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jumlo.app.R
import com.jumlo.app.ui.components.QuietPrimaryButton
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.automirrored.rounded.RotateRight
import com.jumlo.app.ui.icons.rounded.AutoAwesome
import com.jumlo.app.ui.icons.rounded.Close
import com.jumlo.app.ui.icons.rounded.ZoomOutMap
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.util.rememberAppHaptics
import com.jumlo.app.ui.workspace.DisposeOwnedPreviewBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class QuadPoint(val x: Float, val y: Float)

internal data class NormalizedQuad(
    val tl: QuadPoint,
    val tr: QuadPoint,
    val br: QuadPoint,
    val bl: QuadPoint
) {
    fun corner(index: Int): QuadPoint = when (index) {
        0 -> tl
        1 -> tr
        2 -> br
        else -> bl
    }

    fun withCorner(index: Int, pt: QuadPoint): NormalizedQuad = when (index) {
        0 -> copy(tl = pt)
        1 -> copy(tr = pt)
        2 -> copy(br = pt)
        else -> copy(bl = pt)
    }

    fun isFullFrame(): Boolean =
        tl.x <= 0.002f && tl.y <= 0.002f &&
            tr.x >= 0.998f && tr.y <= 0.002f &&
            br.x >= 0.998f && br.y >= 0.998f &&
            bl.x <= 0.002f && bl.y >= 0.998f

    fun rotatedCw90(): NormalizedQuad = NormalizedQuad(
        tl = QuadPoint(1f - bl.y, bl.x),
        tr = QuadPoint(1f - tl.y, tl.x),
        br = QuadPoint(1f - tr.y, tr.x),
        bl = QuadPoint(1f - br.y, br.x)
    )

    companion object {
        val FULL = NormalizedQuad(
            tl = QuadPoint(0f, 0f),
            tr = QuadPoint(1f, 0f),
            br = QuadPoint(1f, 1f),
            bl = QuadPoint(0f, 1f)
        )
    }
}

internal object DocumentQuadGeometry {
    fun area(q: NormalizedQuad): Float {
        val pts = arrayOf(q.tl, q.tr, q.br, q.bl)
        var sum = 0f
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) * 0.5f
    }

    fun isValid(q: NormalizedQuad): Boolean {
        val pts = arrayOf(q.tl, q.tr, q.br, q.bl)
        if (pts.any { it.x !in 0f..1f || it.y !in 0f..1f }) return false
        if (area(q) < 0.04f) return false
        var sign = 0f
        for (i in 0 until 4) {
            val p0 = pts[i]
            val p1 = pts[(i + 1) % 4]
            val p2 = pts[(i + 2) % 4]
            val dx1 = p1.x - p0.x
            val dy1 = p1.y - p0.y
            val dx2 = p2.x - p1.x
            val dy2 = p2.y - p1.y
            if (hypot(dx1, dy1) < 0.08f) return false
            val cross = dx1 * dy2 - dy1 * dx2
            if (abs(cross) < 1e-4f) return false
            if (sign == 0f) sign = cross
            else if (cross * sign <= 0f) return false
        }
        return sign > 0f // Clockwise in screen Y-down coords.
    }

    fun targetDimensions(q: NormalizedQuad, srcW: Int, srcH: Int, maxEdge: Int = 3200): Pair<Int, Int> {
        val wTop = hypot((q.tr.x - q.tl.x) * srcW, (q.tr.y - q.tl.y) * srcH)
        val wBot = hypot((q.br.x - q.bl.x) * srcW, (q.br.y - q.bl.y) * srcH)
        val hLeft = hypot((q.bl.x - q.tl.x) * srcW, (q.bl.y - q.tl.y) * srcH)
        val hRight = hypot((q.br.x - q.tr.x) * srcW, (q.br.y - q.tr.y) * srcH)
        var outW = max(wTop, wBot).roundToInt().coerceAtLeast(64)
        var outH = max(hLeft, hRight).roundToInt().coerceAtLeast(64)

        // Perspective foreshortening recovery (White / Zhang planar rectangle aspect estimation):
        // when the camera tilts steeply relative to the page, the foreshortened axis needs de-squashing.
        val minW = min(wTop, wBot).coerceAtLeast(1f)
        val minH = min(hLeft, hRight).coerceAtLeast(1f)
        val horizSkew = max(wTop, wBot) / minW
        val vertSkew = max(hLeft, hRight) / minH
        if (horizSkew >= 1.12f || vertSkew >= 1.12f) {
            estimatePerspectiveAspect(q, srcW.toFloat(), srcH.toFloat())?.let { trueAspect ->
                val rawAspect = outW.toFloat() / outH.toFloat().coerceAtLeast(1f)
                val correctedRatio = trueAspect.coerceIn(rawAspect * 0.62f, rawAspect * 1.65f)
                if (vertSkew > horizSkew && correctedRatio > 0.25f) {
                    outW = (outH * correctedRatio).roundToInt().coerceAtLeast(64)
                } else if (correctedRatio > 0.25f) {
                    outH = (outW / correctedRatio).roundToInt().coerceAtLeast(64)
                }
            }
        }

        val longest = max(outW, outH)
        if (longest > maxEdge) {
            val s = maxEdge.toFloat() / longest.toFloat()
            outW = (outW * s).roundToInt().coerceAtLeast(1)
            outH = (outH * s).roundToInt().coerceAtLeast(1)
        }
        return outW to outH
    }

    /** Estimates true rectangular width/height ratio from 4 perspective-projected corners using principal point center. */
    private fun estimatePerspectiveAspect(q: NormalizedQuad, srcW: Float, srcH: Float): Float? {
        val u0 = srcW * 0.5
        val v0 = srcH * 0.5
        val m1x = q.tl.x * srcW - u0; val m1y = q.tl.y * srcH - v0
        val m2x = q.tr.x * srcW - u0; val m2y = q.tr.y * srcH - v0
        val m3x = q.br.x * srcW - u0; val m3y = q.br.y * srcH - v0
        val m4x = q.bl.x * srcW - u0; val m4y = q.bl.y * srcH - v0
        fun cross(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Double =
            ax * (by - cy) - ay * (bx - cx) + (bx * cy - by * cx)
        val den = cross(m1x, m1y, m2x, m2y, m3x, m3y)
        val k2 = cross(m1x, m1y, m4x, m4y, m3x, m3y) / (cross(m2x, m2y, m4x, m4y, m3x, m3y).takeIf { abs(it) > 1e-6 } ?: return null)
        val k3 = cross(m1x, m1y, m4x, m4y, m2x, m2y) / (cross(m3x, m3y, m4x, m4y, m2x, m2y).takeIf { abs(it) > 1e-6 } ?: return null)
        if (abs(den) < 1e-6 || !k2.isFinite() || !k3.isFinite()) return null
        val n2x = k2 * m2x - m1x; val n2y = k2 * m2y - m1y; val n2z = k2 - 1.0
        val n3x = k3 * m4x - m1x; val n3y = k3 * m4y - m1y; val n3z = k3 - 1.0
        val fDen = n2z * n3z
        if (abs(fDen) < 1e-6) return null
        val fSq = -(n2x * n3x + n2y * n3y) / fDen
        if (!fSq.isFinite() || fSq < 100.0) return null
        val wSq = n2x * n2x + n2y * n2y + fSq * n2z * n2z
        val hSq = n3x * n3x + n3y * n3y + fSq * n3z * n3z
        if (wSq <= 1.0 || hSq <= 1.0) return null
        val ratio = kotlin.math.sqrt(wSq / hSq).toFloat()
        return ratio.takeIf { it.isFinite() && it in 0.2f..5f }
    }

    /**
     * Conservative outer-boundary document detector on a luminance grid.
     * Combines 2D Sobel gradient scoring across 6 perimeter bands per side with outlier-pruned
     * linear least-squares fitting and 4-line corner intersections so angled pages snap accurately
     * without ever shrinking onto interior tables/text. Falls back to FULL on weak edges (< 42% area).
     */
    fun detectQuadFromLuma(lum: IntArray, w: Int, h: Int): NormalizedQuad =
        detectQuadInternal(lum, null, w, h)

    fun detectQuadFromRgb(pixels: IntArray, w: Int, h: Int): NormalizedQuad {
        if (w < 40 || h < 40 || pixels.size < w * h) return NormalizedQuad.FULL
        val lum = IntArray(w * h) { i ->
            val c = pixels[i]
            (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
        }
        return detectQuadInternal(lum, pixels, w, h)
    }

    private fun detectQuadInternal(lum: IntArray, rgb: IntArray?, w: Int, h: Int): NormalizedQuad {
        if (w < 40 || h < 40 || lum.size < w * h) return NormalizedQuad.FULL

        fun pixelDiff(idxA: Int, idxB: Int): Int {
            val lDiff = abs(lum[idxA] - lum[idxB])
            if (rgb == null) return lDiff
            val a = rgb[idxA]; val b = rgb[idxB]
            val dr = abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF))
            val dg = abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF))
            val db = abs((a and 0xFF) - (b and 0xFF))
            return max(lDiff, max(dr, max(dg, db)))
        }

        fun rowGradient(y: Int, x0: Int, x1: Int): Float {
            if (y <= 1 || y >= h - 2 || x1 <= x0) return 0f
            var sum = 0L
            for (x in x0 until x1) {
                val dy = pixelDiff((y + 1) * w + x, (y - 1) * w + x)
                val dx = pixelDiff(y * w + (x + 1), y * w + (x - 1)) / 3
                sum += dy + dx
            }
            return sum.toFloat() / (x1 - x0)
        }

        fun colGradient(x: Int, y0: Int, y1: Int): Float {
            if (x <= 1 || x >= w - 2 || y1 <= y0) return 0f
            var sum = 0L
            for (y in y0 until y1) {
                val dx = pixelDiff(y * w + (x + 1), y * w + (x - 1))
                val dy = pixelDiff((y + 1) * w + x, (y - 1) * w + x) / 3
                sum += dx + dy
            }
            return sum.toFloat() / (y1 - y0)
        }

        fun outerEdgeCandidates(range: IntProgression, scorer: (Int) -> Float): List<Pair<Float, Float>> {
            val raw = ArrayList<Pair<Int, Float>>()
            var sum = 0f
            for (pos in range) {
                val s = scorer(pos)
                raw += pos to s
                sum += s
            }
            if (raw.size < 3) return emptyList()
            val smoothed = FloatArray(raw.size) { i ->
                val prev = raw[(i - 1).coerceAtLeast(0)].second
                val curr = raw[i].second
                val next = raw[(i + 1).coerceAtMost(raw.lastIndex)].second
                prev * 0.25f + curr * 0.5f + next * 0.25f
            }
            val avg = sum / raw.size
            val maxScore = smoothed.maxOrNull() ?: 0f
            val threshold = max(11.5f, avg * 1.75f)
            if (maxScore < threshold) return emptyList()

            // Collect local maxima sorted by outer-first preference & gradient strength.
            val peaks = ArrayList<Pair<Int, Float>>()
            val minPeak = max(threshold, maxScore * 0.58f)
            for (i in smoothed.indices) {
                val left = smoothed[(i - 1).coerceAtLeast(0)]
                val curr = smoothed[i]
                val right = smoothed[(i + 1).coerceAtMost(smoothed.lastIndex)]
                if (curr >= minPeak && curr >= left && curr >= right) {
                    peaks += raw[i].first to curr
                }
            }
            if (peaks.isEmpty()) {
                val firstIdx = smoothed.indexOfFirst { it >= max(threshold, maxScore * 0.68f) }
                if (firstIdx >= 0) peaks += raw[firstIdx].first to smoothed[firstIdx]
            }
            // Prefer outermost strong peak plus the globally strongest peak (up to 2 hypotheses per slice).
            val chosen = ArrayList<Pair<Float, Float>>(2)
            peaks.firstOrNull()?.let { chosen += it.first.toFloat() to it.second }
            val strongest = peaks.maxByOrNull { it.second }
            if (strongest != null && chosen.none { abs(it.first - strongest.first) <= 2f }) {
                chosen += strongest.first.toFloat() to strongest.second
            }
            return chosen
        }

        // RANSAC 2-point consensus + weighted OLS refinement so 1-3 busy desk/shadow slices cannot skew the page edge.
        fun fitLineRansac(
            sliceCandidates: List<Pair<Float, List<Pair<Float, Float>>>>,
            maxResidual: Float,
            fallbackConst: Float
        ): Pair<Float, Float> {
            val primaryPts = sliceCandidates.mapNotNull { (indep, cands) ->
                cands.firstOrNull()?.let { indep to it.first }
            }
            if (primaryPts.size < 3) return 0f to fallbackConst

            fun ols(pts: List<Pair<Float, Float>>): Pair<Float, Float> {
                val n = pts.size.toDouble()
                var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
                for ((x, y) in pts) {
                    sx += x; sy += y; sxx += x * x; sxy += x * y
                }
                val denom = n * sxx - sx * sx
                if (abs(denom) < 1e-4) return 0f to (sy / n).toFloat()
                val slope = ((n * sxy - sx * sy) / denom).toFloat().coerceIn(-0.68f, 0.68f)
                val intercept = ((sy - slope * sx) / n).toFloat()
                return slope to intercept
            }

            // Build all flat candidate points for RANSAC verification (up to 2 peaks per slice).
            var bestInliers: List<Pair<Float, Float>> = emptyList()
            var bestScore = -1f
            val nSlices = sliceCandidates.size
            for (i in 0 until nSlices) {
                val x1 = sliceCandidates[i].first
                for ((y1, w1) in sliceCandidates[i].second) {
                    for (j in i + 1 until nSlices) {
                        val x2 = sliceCandidates[j].first
                        val dx = x2 - x1
                        if (abs(dx) < 2f) continue
                        for ((y2, w2) in sliceCandidates[j].second) {
                            val slope = (y2 - y1) / dx
                            if (abs(slope) > 0.68f) continue
                            val intercept = y1 - slope * x1
                            val inliers = ArrayList<Pair<Float, Float>>(nSlices)
                            var score = 0f
                            for (k in 0 until nSlices) {
                                val xk = sliceCandidates[k].first
                                val pred = slope * xk + intercept
                                var bestCand: Pair<Float, Float>? = null
                                var bestDist = maxResidual
                                for ((yk, wk) in sliceCandidates[k].second) {
                                    val d = abs(yk - pred)
                                    if (d <= bestDist) {
                                        bestDist = d
                                        bestCand = yk to wk
                                    }
                                }
                                if (bestCand != null) {
                                    inliers += xk to bestCand.first
                                    // Slightly favor closer outer border & higher gradient strength.
                                    score += 1f + (bestCand.second / 255f) * 0.25f - (bestDist / maxResidual) * 0.20f
                                }
                            }
                            if (inliers.size > bestInliers.size || (inliers.size == bestInliers.size && score > bestScore)) {
                                bestInliers = inliers
                                bestScore = score
                            }
                        }
                    }
                }
            }

            return if (bestInliers.size >= 3) {
                ols(bestInliers)
            } else {
                val sortedDep = primaryPts.map { it.second }.sorted()
                val medianDep = sortedDep[sortedDep.size / 2]
                val initial = ols(primaryPts)
                val inliers = primaryPts.filter { (x, y) ->
                    abs(y - (initial.first * x + initial.second)) <= maxResidual
                }
                if (inliers.size >= 3) ols(inliers) else 0f to medianDep
            }
        }

        val maxInY = (h * 0.42f).toInt().coerceAtLeast(6)
        val maxInX = (w * 0.42f).toInt().coerceAtLeast(6)
        val sliceCount = 10

        val topSlices = mutableListOf<Pair<Float, List<Pair<Float, Float>>>>()
        val botSlices = mutableListOf<Pair<Float, List<Pair<Float, Float>>>>()
        for (i in 0 until sliceCount) {
            val f0 = 0.12f + (0.76f * i / sliceCount)
            val f1 = 0.12f + (0.76f * (i + 1) / sliceCount)
            val x0 = (w * f0).toInt().coerceIn(2, w - 3)
            val x1 = (w * f1).toInt().coerceIn(x0 + 1, w - 2)
            val midX = (x0 + x1) * 0.5f
            val tc = outerEdgeCandidates(2..maxInY) { rowGradient(it, x0, x1) }
            if (tc.isNotEmpty()) topSlices += midX to tc
            val bc = outerEdgeCandidates((h - 3) downTo (h - 1 - maxInY)) { rowGradient(it, x0, x1) }
            if (bc.isNotEmpty()) botSlices += midX to bc
        }

        val leftSlices = mutableListOf<Pair<Float, List<Pair<Float, Float>>>>()
        val rightSlices = mutableListOf<Pair<Float, List<Pair<Float, Float>>>>()
        for (i in 0 until sliceCount) {
            val f0 = 0.12f + (0.76f * i / sliceCount)
            val f1 = 0.12f + (0.76f * (i + 1) / sliceCount)
            val y0 = (h * f0).toInt().coerceIn(2, h - 3)
            val y1 = (h * f1).toInt().coerceIn(y0 + 1, h - 2)
            val midY = (y0 + y1) * 0.5f
            val lc = outerEdgeCandidates(2..maxInX) { colGradient(it, y0, y1) }
            if (lc.isNotEmpty()) leftSlices += midY to lc
            val rc = outerEdgeCandidates((w - 3) downTo (w - 1 - maxInX)) { colGradient(it, y0, y1) }
            if (rc.isNotEmpty()) rightSlices += midY to rc
        }

        val edgesDetected = listOf(topSlices, botSlices, leftSlices, rightSlices).count { it.size >= 3 }
        if (edgesDetected < 2 || topSlices.size + botSlices.size + leftSlices.size + rightSlices.size < 10) {
            return NormalizedQuad.FULL
        }

        val topLine = fitLineRansac(topSlices, max(2.8f, h * 0.032f), 0f)
        val botLine = fitLineRansac(botSlices, max(2.8f, h * 0.032f), (h - 1).toFloat())
        val leftLine = fitLineRansac(leftSlices, max(2.8f, w * 0.032f), 0f)
        val rightLine = fitLineRansac(rightSlices, max(2.8f, w * 0.032f), (w - 1).toFloat())

        fun intersect(horiz: Pair<Float, Float>, vert: Pair<Float, Float>): QuadPoint {
            val a = horiz.first; val b = horiz.second
            val c = vert.first; val d = vert.second
            val denom = 1f - a * c
            val x = if (abs(denom) > 1e-4f) (c * b + d) / denom else d
            val y = a * x + b
            return QuadPoint((x / (w - 1)).coerceIn(0f, 1f), (y / (h - 1)).coerceIn(0f, 1f))
        }

        val tl = intersect(topLine, leftLine)
        val tr = intersect(topLine, rightLine)
        val br = intersect(botLine, rightLine)
        val bl = intersect(botLine, leftLine)
        val quad = NormalizedQuad(
            tl = QuadPoint(tl.x.coerceIn(0f, 0.44f), tl.y.coerceIn(0f, 0.44f)),
            tr = QuadPoint(tr.x.coerceIn(0.56f, 1f), tr.y.coerceIn(0f, 0.44f)),
            br = QuadPoint(br.x.coerceIn(0.56f, 1f), br.y.coerceIn(0.56f, 1f)),
            bl = QuadPoint(bl.x.coerceIn(0f, 0.44f), bl.y.coerceIn(0.56f, 1f))
        )
        return if (isValid(quad) && area(quad) >= 0.20f) quad else NormalizedQuad.FULL
    }
}

internal object DocumentQuadProcessor {
    fun detectConservativeQuad(src: Bitmap): NormalizedQuad {
        if (src.isRecycled || src.width < 40 || src.height < 40) return NormalizedQuad.FULL
        val maxSide = max(src.width, src.height)
        val scale = if (maxSide > 420) 420f / maxSide else 1f
        val work = if (scale < 1f) {
            Bitmap.createScaledBitmap(src, (src.width * scale).toInt().coerceAtLeast(1), (src.height * scale).toInt().coerceAtLeast(1), true)
        } else src
        return try {
            val w = work.width
            val h = work.height
            val pixels = IntArray(w * h)
            work.getPixels(pixels, 0, w, 0, 0, w, h)
            DocumentQuadGeometry.detectQuadFromRgb(pixels, w, h)
        } finally {
            if (work !== src && !work.isRecycled) work.recycle()
        }
    }

    private fun cropBoundingRect(src: Bitmap, quad: NormalizedQuad, maxEdge: Int): Bitmap {
        if (src.width < 2 || src.height < 2) return Bitmap.createBitmap(src)
        val left = (min(quad.tl.x, quad.bl.x) * src.width).roundToInt().coerceIn(0, src.width - 2)
        val top = (min(quad.tl.y, quad.tr.y) * src.height).roundToInt().coerceIn(0, src.height - 2)
        val right = (max(quad.tr.x, quad.br.x) * src.width).roundToInt().coerceIn(left + 1, src.width)
        val bottom = (max(quad.bl.y, quad.br.y) * src.height).roundToInt().coerceIn(top + 1, src.height)
        val cropped = Bitmap.createBitmap(src, left, top, right - left, bottom - top)
        val longest = max(cropped.width, cropped.height)
        if (longest <= maxEdge) return cropped
        val scale = maxEdge.toFloat() / longest.toFloat()
        val sw = (cropped.width * scale).roundToInt().coerceAtLeast(1)
        val sh = (cropped.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(cropped, sw, sh, true)
        if (scaled !== cropped && !cropped.isRecycled) cropped.recycle()
        return scaled
    }

    fun warp(src: Bitmap, quad: NormalizedQuad, maxEdge: Int = 3200): Bitmap {
        require(!src.isRecycled) { "BITMAP_RECYCLED" }
        if (quad.isFullFrame() || !DocumentQuadGeometry.isValid(quad)) {
            return src.copy(Bitmap.Config.ARGB_8888, false)
        }
        val isAxisAligned = abs(quad.tl.x - quad.bl.x) < 0.004f &&
            abs(quad.tr.x - quad.br.x) < 0.004f &&
            abs(quad.tl.y - quad.tr.y) < 0.004f &&
            abs(quad.bl.y - quad.br.y) < 0.004f
        if (isAxisAligned) {
            return cropBoundingRect(src, quad, maxEdge)
        }
        val srcPts = floatArrayOf(
            quad.tl.x * src.width, quad.tl.y * src.height,
            quad.tr.x * src.width, quad.tr.y * src.height,
            quad.br.x * src.width, quad.br.y * src.height,
            quad.bl.x * src.width, quad.bl.y * src.height
        )
        var currentMaxEdge = maxEdge
        while (true) {
            val (outW, outH) = DocumentQuadGeometry.targetDimensions(quad, src.width, src.height, currentMaxEdge)
            val dstPts = floatArrayOf(0f, 0f, outW.toFloat(), 0f, outW.toFloat(), outH.toFloat(), 0f, outH.toFloat())
            val m = Matrix()
            if (!m.setPolyToPoly(srcPts, 0, dstPts, 0, 4)) {
                return cropBoundingRect(src, quad, currentMaxEdge)
            }
            try {
                val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                try {
                    Canvas(out).drawBitmap(src, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                    return out
                } catch (t: Throwable) {
                    out.recycle()
                    throw t
                }
            } catch (oom: OutOfMemoryError) {
                val nextEdge = (currentMaxEdge * 2) / 3
                if (nextEdge < 1024) throw oom
                currentMaxEdge = nextEdge
            }
        }
    }
}

@Composable
internal fun InteractiveDocumentCropDialog(
    initialBitmap: Bitmap,
    autoDetectInitial: Boolean = true,
    onApply: (Bitmap) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberAppHaptics()
    var workingBitmap by remember(initialBitmap) { mutableStateOf(initialBitmap) }
    var quad by remember(initialBitmap) { mutableStateOf(NormalizedQuad.FULL) }
    LaunchedEffect(initialBitmap, autoDetectInitial) {
        if (autoDetectInitial) {
            val detected = withContext(Dispatchers.Default) {
                runCatching { DocumentQuadProcessor.detectConservativeQuad(initialBitmap) }.getOrDefault(NormalizedQuad.FULL)
            }
            if (workingBitmap === initialBitmap) quad = detected
        }
    }
    var activeCorner by remember { mutableIntStateOf(-1) }
    var busy by remember { mutableStateOf(false) }
    var cropFailed by remember(initialBitmap) { mutableStateOf(false) }

    DisposeOwnedPreviewBitmap(workingBitmap.takeUnless { it === initialBitmap })

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = com.jumlo.app.ui.theme.QuietTheme.documents.cropperBackdrop
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(enabled = !busy, onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.action_close), tint = Color.White)
                    }
                    Text(
                        text = stringResource(R.string.scan_crop_title),
                        style = QuietTheme.typography.sectionTitle,
                        color = Color.White,
                        modifier = Modifier.weight(1f).semantics { heading() }
                    )
                    IconButton(
                        enabled = !busy,
                        onClick = {
                            val src = workingBitmap
                            if (!src.isRecycled) {
                                val m = Matrix().apply { postRotate(90f) }
                                val rotatedQuad = quad.rotatedCw90()
                                workingBitmap = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
                                quad = if (DocumentQuadGeometry.isValid(rotatedQuad)) rotatedQuad else NormalizedQuad.FULL
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.RotateRight, stringResource(R.string.visual_rotate), tint = Color.White)
                    }
                    IconButton(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            cropFailed = false
                            val src = workingBitmap
                            scope.launch {
                                val detected = withContext(Dispatchers.Default) {
                                    runCatching { DocumentQuadProcessor.detectConservativeQuad(src) }
                                        .getOrDefault(NormalizedQuad.FULL)
                                }
                                if (workingBitmap === src) quad = detected
                                busy = false
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, stringResource(R.string.scan_crop_auto), tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(
                        enabled = !busy,
                        onClick = { quad = NormalizedQuad.FULL }
                    ) {
                        Icon(Icons.Rounded.ZoomOutMap, stringResource(R.string.scan_crop_full), tint = Color.White)
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = workingBitmap
                    val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                    val areaW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val areaH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                    val bmpRatio = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
                    val areaRatio = areaW / areaH
                    val imgW = if (bmpRatio > areaRatio) areaW else areaH * bmpRatio
                    val imgH = if (bmpRatio > areaRatio) areaW / bmpRatio else areaH
                    val imgLeft = (areaW - imgW) * 0.5f
                    val imgTop = (areaH - imgH) * 0.5f
                    val primaryColor = MaterialTheme.colorScheme.primary

                    Image(
                        bitmap = imageBitmap,
                        contentDescription = stringResource(R.string.scan_crop_title),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )

                    com.jumlo.app.ui.components.RegistrationMarksOverlay(
                        modifier = Modifier.matchParentSize(),
                        color = Color.White.copy(alpha = 0.42f),
                        inset = 12.dp
                    )
                    ComposeCanvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(bmp, busy, imgLeft, imgTop, imgW, imgH) {
                                if (busy) return@pointerInput
                                val touchSlopPx = 56.dp.toPx()
                                detectDragGestures(
                                    onDragStart = { start ->
                                        var bestIdx = -1
                                        var bestDist = touchSlopPx
                                        for (i in 0 until 4) {
                                            val c = quad.corner(i)
                                            val cx = imgLeft + c.x * imgW
                                            val cy = imgTop + c.y * imgH
                                            val d = hypot(start.x - cx, start.y - cy)
                                            if (d < bestDist) {
                                                bestDist = d
                                                bestIdx = i
                                            }
                                        }
                                        activeCorner = bestIdx
                                        if (bestIdx in 0..3) haptics.snap()
                                    },
                                    onDragEnd = { activeCorner = -1 },
                                    onDragCancel = { activeCorner = -1 },
                                    onDrag = { change, _ ->
                                        val idx = activeCorner
                                        if (idx in 0..3) {
                                            change.consume()
                                            val nx = ((change.position.x - imgLeft) / imgW).coerceIn(0f, 1f)
                                            val ny = ((change.position.y - imgTop) / imgH).coerceIn(0f, 1f)
                                            val candidate = quad.withCorner(idx, QuadPoint(nx, ny))
                                            if (DocumentQuadGeometry.isValid(candidate)) {
                                                quad = candidate
                                            }
                                        }
                                    }
                                )
                            }
                    ) {
                        val pts = List(4) { i ->
                            val c = quad.corner(i)
                            Offset(imgLeft + c.x * imgW, imgTop + c.y * imgH)
                        }
                        val maskPath = Path().apply {
                            fillType = PathFillType.EvenOdd
                            addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
                            moveTo(pts[0].x, pts[0].y)
                            lineTo(pts[1].x, pts[1].y)
                            lineTo(pts[2].x, pts[2].y)
                            lineTo(pts[3].x, pts[3].y)
                            close()
                        }
                        drawPath(maskPath, Color.Black.copy(alpha = 0.56f))

                        val quadPath = Path().apply {
                            moveTo(pts[0].x, pts[0].y)
                            lineTo(pts[1].x, pts[1].y)
                            lineTo(pts[2].x, pts[2].y)
                            lineTo(pts[3].x, pts[3].y)
                            close()
                        }
                        drawPath(
                            quadPath,
                            color = primaryColor,
                            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )

                        pts.forEachIndexed { i, p ->
                            val active = i == activeCorner
                            val outerR = if (active) 16.dp.toPx() else 12.dp.toPx()
                            drawCircle(Color.White, radius = outerR, center = p)
                            drawCircle(primaryColor, radius = outerR - 3.dp.toPx(), center = p)
                            if (active) {
                                drawCircle(
                                    primaryColor.copy(alpha = 0.25f),
                                    radius = 28.dp.toPx(),
                                    center = p
                                )
                            }
                        }

                        // Precision 2.2x magnifier loupe positioned opposite the active thumb corner.
                        if (activeCorner in 0..3 && !bmp.isRecycled) {
                            val activePt = quad.corner(activeCorner)
                            val loupeRadius = 46.dp.toPx()
                            val loupePad = 14.dp.toPx()
                            val activeScreenX = imgLeft + activePt.x * imgW
                            val loupeCx = if (activeScreenX < size.width * 0.5f) {
                                size.width - loupeRadius - loupePad
                            } else {
                                loupeRadius + loupePad
                            }
                            val loupeCy = loupeRadius + loupePad
                            val loupeCenter = Offset(loupeCx, loupeCy)

                            val patchRadiusPx = max(18, (min(bmp.width, bmp.height) * 0.08f).roundToInt())
                            val srcX = (activePt.x * bmp.width).roundToInt().coerceIn(0, bmp.width - 1)
                            val srcY = (activePt.y * bmp.height).roundToInt().coerceIn(0, bmp.height - 1)
                            val srcRect = AndroidRect(
                                (srcX - patchRadiusPx).coerceAtLeast(0),
                                (srcY - patchRadiusPx).coerceAtLeast(0),
                                (srcX + patchRadiusPx).coerceAtMost(bmp.width),
                                (srcY + patchRadiusPx).coerceAtMost(bmp.height)
                            )
                            val dstRect = AndroidRect(
                                (loupeCx - loupeRadius).roundToInt(),
                                (loupeCy - loupeRadius).roundToInt(),
                                (loupeCx + loupeRadius).roundToInt(),
                                (loupeCy + loupeRadius).roundToInt()
                            )
                            val loupeClip = Path().apply {
                                addOval(
                                    androidx.compose.ui.geometry.Rect(
                                        loupeCx - loupeRadius,
                                        loupeCy - loupeRadius,
                                        loupeCx + loupeRadius,
                                        loupeCy + loupeRadius
                                    )
                                )
                            }
                            drawCircle(com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.cropperBackdrop, radius = loupeRadius + 3.dp.toPx(), center = loupeCenter)
                            clipPath(loupeClip) {
                                drawIntoCanvas { canvas ->
                                    canvas.nativeCanvas.drawBitmap(
                                        bmp,
                                        srcRect,
                                        dstRect,
                                        Paint(Paint.FILTER_BITMAP_FLAG)
                                    )
                                }
                            }
                            drawCircle(primaryColor, radius = loupeRadius, center = loupeCenter, style = Stroke(width = 2.5.dp.toPx()))
                            val crossLen = 11.dp.toPx()
                            drawLine(primaryColor, Offset(loupeCx - crossLen, loupeCy), Offset(loupeCx + crossLen, loupeCy), 1.8.dp.toPx())
                            drawLine(primaryColor, Offset(loupeCx, loupeCy - crossLen), Offset(loupeCx, loupeCy + crossLen), 1.8.dp.toPx())
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(com.jumlo.app.ui.theme.QuietTheme.documents.cropperLoupeSurface)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.scan_crop_hint),
                        style = QuietTheme.typography.metadata,
                        color = Color.White.copy(alpha = 0.72f)
                    )
                    if (cropFailed) {
                        Text(
                            text = stringResource(R.string.scan_capture_failed),
                            style = QuietTheme.typography.metadataStrong,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    QuietPrimaryButton(
                        text = stringResource(R.string.scan_crop_apply),
                        enabled = !busy,
                        onClick = {
                            busy = true
                            cropFailed = false
                            val targetBmp = workingBitmap
                            val targetQuad = quad
                            scope.launch {
                                val cropped = withContext(Dispatchers.IO) {
                                    try {
                                        DocumentQuadProcessor.warp(targetBmp, targetQuad)
                                    } catch (_: Exception) {
                                        null
                                    } catch (_: OutOfMemoryError) {
                                        null
                                    }
                                }
                                busy = false
                                if (cropped != null) onApply(cropped) else cropFailed = true
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
