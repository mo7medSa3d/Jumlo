package com.jumlo.app.data.pdf

import com.jumlo.app.core.PdfCompressionPolicy
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.roundToInt

/**
 * Multi-pass PDF compression engine supporting:
 * - Pass 0 structural optimization (deduplication, Flate level 9, metadata/thumb removal, XRef stream)
 * - CTM-aware image optimization with binary search over DPI & JPEG quality to hit exact target %/size
 * - Optional adaptive page rasterization fallback when vector/text PDFs cannot reach extreme targets losslessly
 */
object PdfCompressionRunner {
    data class Result(
        val originalBytes: Long,
        val outputBytes: Long,
        val pageCount: Int,
        val replacedImages: Int,
        val skippedImages: Int,
        val usedDpi: Int?,
        val usedQuality: Int?,
        val usedRasterFallback: Boolean = false,
        val reachedTarget: Boolean = true,
        val maxNonRasterBytes: Long = outputBytes,
        val actionSummary: String = ""
    )

    fun interface PageRasterizer {
        /** Render 0-based [pageIndex] from [source] at [dpi] and JPEG [quality], returning encoded JPEG + pixel dims. */
        fun renderPageJpeg(source: File, password: String?, pageIndex: Int, dpi: Int, quality: Int): RecodedImage?
    }

    fun measure(
        source: File,
        scratchDirectory: File,
        dpi: Int,
        quality: Int,
        codec: PdfImageCodec,
        maxWorkingBytes: Long,
        targetBytes: Long = 0L,
        minFreeBytes: Long = 64L * 1024 * 1024,
        password: String? = null,
        checkCancel: () -> Unit = {}
    ): Result {
        checkCancel()
        require(scratchDirectory.isDirectory) { "DISK_BUDGET_EXCEEDED" }
        val directory = Files.createTempDirectory(scratchDirectory.toPath(), "pdf-measure-").toFile()
        try {
            return compress(
                source = source,
                destination = File(directory, "measured.pdf"),
                dpi = dpi,
                quality = quality,
                codec = codec,
                maxWorkingBytes = maxWorkingBytes,
                targetBytes = targetBytes,
                minFreeBytes = minFreeBytes,
                password = password,
                checkCancel = checkCancel
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    fun compress(
        source: File,
        destination: File,
        dpi: Int,
        quality: Int,
        codec: PdfImageCodec,
        maxWorkingBytes: Long,
        targetBytes: Long = 0L,
        minFreeBytes: Long = 64L * 1024 * 1024,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        checkCancel: () -> Unit = {},
        password: String? = null,
        targetReductionPercent: Int? = null,
        allowRasterizeFallback: Boolean = false,
        pageRasterizer: PageRasterizer? = null
    ): Result {
        require(dpi in 36..600 && quality in 1..100 && targetBytes >= 0L) { "INVALID_COMPRESS_SETTINGS" }
        require(maxWorkingBytes > 0 && minFreeBytes >= 0L) { "IMAGE_MEMORY_BUDGET_EXCEEDED" }
        require(source.canonicalFile != destination.canonicalFile) { "OUTPUT_SOURCE_CONFLICT" }
        val parent = requireNotNull(destination.absoluteFile.parentFile)
        require(parent.isDirectory) { "DISK_BUDGET_EXCEEDED" }
        fun check() {
            checkCancel()
            require(parent.usableSpace >= minFreeBytes) { "DISK_BUDGET_EXCEEDED" }
        }
        check()
        val directory = Files.createTempDirectory(parent.toPath(), "pdf-compress-").toFile()
        try {
            val originalBytes = source.length()
            val pageCount = open(source, directory, minFreeBytes, password).use { it.numberOfPages }
            require(pageCount > 0 && originalBytes > 0L) { "EMPTY_PDF" }

            val effectiveTargetBytes = when {
                targetBytes > 0L -> targetBytes
                targetReductionPercent != null -> PdfCompressionPolicy.targetBytesForReduction(originalBytes, targetReductionPercent)
                else -> 0L
            }
            val effectiveTargetPct = targetReductionPercent ?: if (effectiveTargetBytes in 1 until originalBytes) {
                (((originalBytes - effectiveTargetBytes) * 100.0) / originalBytes).roundToInt().coerceIn(5, 95)
            } else null

            val candidate = File(directory, "candidate.pdf")
            val best = File(directory, "best.pdf")
            var bestBytes = originalBytes
            var selected: Pair<Int, Int>? = null
            var selectedReport: PdfImageCompressor.Report? = null
            var lastReport: PdfImageCompressor.Report? = null
            var structSummary: PdfStructuralOptimizer.Summary? = null

            fun runCandidatePass(passDpi: Int, passQuality: Int, progressOffset: Long, progressTotal: Long, applyImages: Boolean): Long {
                check()
                candidate.delete()
                open(source, directory, minFreeBytes, password).use { document ->
                    // Remove encryption wrapper once unlocked with user's password so saved optimized PDF is valid and viewable.
                    document.isAllSecurityToBeRemoved = true
                    structSummary = PdfStructuralOptimizer.optimizeBeforeImages(document, ::check)
                    if (applyImages) {
                        lastReport = PdfImageCompressor.compress(
                            document,
                            passDpi,
                            passQuality,
                            onPage = { done, total ->
                                check()
                                onProgress(progressOffset + done, progressTotal)
                            },
                            codec = codec,
                            maxWorkingBytes = maxWorkingBytes,
                            checkCancel = ::check,
                            walkLadder = false
                        )
                    } else {
                        onProgress(progressOffset + pageCount, progressTotal)
                    }
                    check()
                    PdfStructuralOptimizer.optimizeAfterImages(document, useXRefStream = true, checkCancel = ::check)
                    document.save(candidate)
                }
                check()
                val candLen = candidate.length()
                val candPages = runCatching { open(candidate, directory, minFreeBytes, null).use { it.numberOfPages } }.getOrDefault(-1)
                if (PdfCompressionPolicy.betterCandidate(originalBytes, bestBytes, candLen, pageCount, candPages)) {
                    Files.move(candidate.toPath(), best.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    bestBytes = best.length()
                    selected = passDpi to passQuality
                    selectedReport = lastReport
                }
                return candLen
            }

            fun hitTarget(bytesNow: Long): Boolean {
                if (effectiveTargetBytes <= 0L) return true
                if (bytesNow <= effectiveTargetBytes) return true
                val pct = effectiveTargetPct ?: return false
                return PdfCompressionPolicy.isWithinTolerance(originalBytes, bytesNow, pct, tolerancePoints = 5)
            }

            if (effectiveTargetBytes <= 0L) {
                // Single requested profile (+ Pass 0 comparison implicitly via structural cleanup)
                runCandidatePass(dpi, quality, 0L, pageCount.toLong(), applyImages = true)
            } else {
                // Adaptive DPI tiers + JPEG quality binary search to hit exact target reduction cleanly
                val dpiLadder = listOf(dpi, 220, 150, 110, 72)
                    .filter { it <= maxOf(dpi, 220) }
                    .distinct()
                    .sortedDescending()
                // Run structural-only probe first to measure text/structural savings ceiling
                runCandidatePass(dpiLadder.first(), quality, 0L, pageCount.toLong() * 5L, applyImages = false)
                val hasImages = open(source, directory, minFreeBytes, password).use { doc ->
                    var count = 0
                    for (p in doc.pages) {
                        if (p.resources?.xObjectNames?.any() == true) { count++; break }
                    }
                    count > 0
                }

                if (hasImages && !hitTarget(bestBytes)) {
                    var stepCounter = 1L
                    outer@ for (tierDpi in dpiLadder) {
                        // First probe top quality (min(quality, 85)) at this DPI, then binary search down to 20 if needed
                        var qLow = 20
                        var qHigh = minOf(quality.coerceIn(20, 92), 88)
                        // Fast probe at lower bound first for last tier, or midpoint probe for binary search
                        val hiLen = runCandidatePass(tierDpi, qHigh, stepCounter++ * pageCount, pageCount.toLong() * 6L, applyImages = true)
                        if (hitTarget(bestBytes)) {
                            // If compressed much more aggressively than requested at tierDpi/qHigh, no need to go lower
                            break@outer
                        }
                        val loLen = runCandidatePass(tierDpi, qLow, stepCounter++ * pageCount, pageCount.toLong() * 6L, applyImages = true)
                        if (loLen <= effectiveTargetBytes || hitTarget(bestBytes)) {
                            // Binary search between qLow..qHigh to preserve maximum sharpness while still hitting target
                            var lo = qLow
                            var hi = qHigh
                            for (iter in 0 until 2) {
                                if (hi - lo <= 10) break
                                val mid = (lo + hi) / 2
                                val midLen = runCandidatePass(tierDpi, mid, stepCounter++ * pageCount, pageCount.toLong() * 6L, applyImages = true)
                                if (midLen <= effectiveTargetBytes) {
                                    lo = mid
                                } else {
                                    hi = mid
                                }
                            }
                            break@outer
                        }
                    }
                }
            }

            val maxNonRasterBytes = bestBytes
            var usedRasterFallback = false
            var reached = hitTarget(bestBytes)

            if (!reached && allowRasterizeFallback && pageRasterizer != null) {
                val rasterDpis = listOf(150, 110, 84, 72, 56)
                val rasterQualities = listOf(65, 45, 30, 20)
                rasterLoop@ for (rDpi in rasterDpis) {
                    for (rQ in rasterQualities) {
                        check()
                        val rasterCand = File(directory, "raster-cand.pdf")
                        val built = buildRasterizedPdf(source, password, pageCount, rDpi, rQ, pageRasterizer, rasterCand, directory, minFreeBytes, ::check) { done, tot ->
                            onProgress(done.toLong(), tot.toLong())
                        }
                        if (!built) continue
                        val rPages = runCatching { open(rasterCand, directory, minFreeBytes, null).use { it.numberOfPages } }.getOrDefault(-1)
                        if (PdfCompressionPolicy.betterCandidate(originalBytes, bestBytes, rasterCand.length(), pageCount, rPages)) {
                            Files.move(rasterCand.toPath(), best.toPath(), StandardCopyOption.REPLACE_EXISTING)
                            bestBytes = best.length()
                            selected = rDpi to rQ
                            usedRasterFallback = true
                            reached = hitTarget(bestBytes)
                            if (reached) break@rasterLoop
                        } else {
                            rasterCand.delete()
                        }
                    }
                }
            }

            check()
            val ready = if (best.isFile && best.length() < originalBytes) {
                best
            } else {
                File(directory, "unchanged.pdf").also { copy(source, it, ::check) }
            }
            require(ready.length() in 1..originalBytes) { "PDF_VERIFY_FAILED" }
            val report = selectedReport ?: lastReport
            val parts = buildList {
                structSummary?.let {
                    if (it.removedThumbnails > 0 || it.recompressedStreams > 0) add("streams")
                    if (it.strippedMetadata) add("metadata")
                }
                if ((report?.replaced ?: 0) > 0) add("images")
                if (usedRasterFallback) add("raster")
            }.joinToString("+")

            val result = Result(
                originalBytes = originalBytes,
                outputBytes = ready.length(),
                pageCount = pageCount,
                replacedImages = if (selected == null) 0 else report?.replaced ?: 0,
                skippedImages = report?.skipped?.size ?: 0,
                usedDpi = selected?.first,
                usedQuality = selected?.second,
                usedRasterFallback = usedRasterFallback,
                reachedTarget = reached,
                maxNonRasterBytes = maxNonRasterBytes,
                actionSummary = parts
            )
            check()
            Files.move(ready.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return result
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun buildRasterizedPdf(
        source: File,
        password: String?,
        pageCount: Int,
        dpi: Int,
        quality: Int,
        rasterizer: PageRasterizer,
        dest: File,
        scratch: File,
        minFreeBytes: Long,
        checkCancel: () -> Unit,
        onPage: (Int, Int) -> Unit
    ): Boolean {
        val pageSizesPt = open(source, scratch, minFreeBytes, password).use { doc ->
            (0 until doc.numberOfPages).map { idx ->
                val box = doc.getPage(idx).cropBox ?: doc.getPage(idx).mediaBox ?: PDRectangle.A4
                box.width to box.height
            }
        }
        PDDocument(MemoryUsageSetting.setupTempFileOnly(maxOf(1024L, scratch.usableSpace - minFreeBytes)).setTempDir(scratch)).use { outDoc ->
            for (i in 0 until pageCount) {
                checkCancel()
                val rendered = rasterizer.renderPageJpeg(source, password, i, dpi, quality) ?: return false
                val (wPt, hPt) = pageSizesPt[i]
                val page = PDPage(PDRectangle(wPt, hPt))
                outDoc.addPage(page)
                val xImg = PDImageXObject(
                    outDoc,
                    ByteArrayInputStream(rendered.bytes),
                    com.tom_roush.pdfbox.cos.COSName.DCT_DECODE,
                    rendered.width,
                    rendered.height,
                    8,
                    if (rendered.isGrayscale) com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray.INSTANCE
                    else com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB.INSTANCE
                )
                PDPageContentStream(outDoc, page).use { cs ->
                    cs.drawImage(xImg, 0f, 0f, wPt, hPt)
                }
                onPage(i + 1, pageCount)
            }
            PdfStructuralOptimizer.optimizeAfterImages(outDoc, useXRefStream = true, checkCancel = checkCancel)
            outDoc.save(dest)
        }
        return dest.isFile && dest.length() > 0L
    }

    private fun open(file: File, scratch: File, minFreeBytes: Long, password: String?): PDDocument {
        val storageLimit = scratch.usableSpace - minFreeBytes
        require(storageLimit > 0) { "DISK_BUDGET_EXCEEDED" }
        val document = try {
            PDDocument.load(file, password.orEmpty(), MemoryUsageSetting.setupTempFileOnly(storageLimit).setTempDir(scratch))
        } catch (failure: InvalidPasswordException) {
            throw IllegalArgumentException("PDF_ENCRYPTED", failure)
        } catch (failure: FileNotFoundException) {
            throw failure
        } catch (failure: IOException) {
            val exhausted = generateSequence<Throwable>(failure) { it.cause }.take(8).any {
                it is IOException && it.message == "Maximum allowed scratch file memory exceeded."
            }
            throw IllegalArgumentException(if (exhausted) "DISK_BUDGET_EXCEEDED" else "PDF_INVALID", failure)
        }
        if (document.isEncrypted && password.isNullOrEmpty()) {
            document.close()
            throw IllegalArgumentException("PDF_ENCRYPTED")
        }
        return document
    }

    private fun copy(source: File, destination: File, check: () -> Unit) {
        source.inputStream().buffered().use { input ->
            destination.outputStream().buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    check()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) output.write(buffer, 0, count)
                }
            }
        }
    }
}
