package com.jumlo.app.data.pdf

import com.jumlo.app.core.PdfCompressionPolicy
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException
import kotlin.math.abs

/**
 * Pure Kotlin/PDFBox image compressor driven through [PdfImageCodec].
 *
 * Key guarantees:
 * - Uses CTM drawn bounds on the page (`PDFStreamEngine`) so small-drawn high-res images are downscaled properly.
 * - Supports JPEG (`DCTDecode`), `/FlateDecode` (including PNG `/Predictor` via `createInputStream()`), `ICCBased`, and `Indexed`.
 * - Preserves `/SMask` alpha transparency by scaling base and `/SMask` streams proportionally together.
 * - Preserves grayscale/1-bit scans without inflating into 3-channel RGB JPEGs.
 * - Never upscales and skips an image if re-encoding does not reduce total byte size.
 */
object PdfImageCompressor {

    data class Report(
        val replaced: Int,
        val skipped: List<String>,
        val pages: Int
    )

    fun compress(
        doc: PDDocument,
        maxDpi: Int,
        jpegQuality: Int,
        onPage: ((Int, Int) -> Unit)? = null,
        codec: PdfImageCodec,
        maxWorkingBytes: Long = minOf(Runtime.getRuntime().maxMemory() / 2, 192L * 1024 * 1024),
        checkCancel: () -> Unit = {},
        walkLadder: Boolean = true
    ): Report {
        require(maxDpi in 36..600) { "INVALID_COMPRESS_SETTINGS" }
        require(jpegQuality in 0..100) { "INVALID_COMPRESS_SETTINGS" }
        require(maxWorkingBytes > 0) { "IMAGE_MEMORY_BUDGET_EXCEEDED" }
        val ladder = if (walkLadder) PdfCompressionPolicy.profiles(maxDpi, jpegQuality) else listOf(maxDpi to jpegQuality)
        var replaced = 0
        val skipped = mutableListOf<String>()
        val pageCount = doc.numberOfPages

        // Collect actual max drawn bounds (points) per COSDictionary via CTM tracking.
        val drawnPtBounds = IdentityHashMap<COSDictionary, Pair<Double, Double>>()
        measureDrawnBounds(doc, drawnPtBounds, checkCancel)

        val targets = IdentityHashMap<COSDictionary, Pair<Int, Int>>()
        fun pageTarget(page: PDPage): Pair<Int, Int> {
            val media = page.mediaBox
            val crop = page.cropBox ?: media
            val unit = page.userUnit.toDouble().takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            val width = maxOf(media.width.toDouble(), crop.width.toDouble()) * unit
            val height = maxOf(media.height.toDouble(), crop.height.toDouble()) * unit
            return (width * maxDpi / 72.0).toInt().coerceAtLeast(16) to
                (height * maxDpi / 72.0).toInt().coerceAtLeast(16)
        }

        fun resolveTargetForImage(image: PDImageXObject, pageFallback: Pair<Int, Int>): Pair<Int, Int> {
            val drawnPt = drawnPtBounds[image.cosObject]
            return if (drawnPt != null && drawnPt.first > 1.0 && drawnPt.second > 1.0) {
                val tw = (drawnPt.first * maxDpi / 72.0).toInt().coerceIn(16, image.width.coerceAtLeast(16))
                val th = (drawnPt.second * maxDpi / 72.0).toInt().coerceIn(16, image.height.coerceAtLeast(16))
                tw to th
            } else {
                pageFallback
            }
        }

        fun collect(
            resources: PDResources?,
            pageFallback: Pair<Int, Int>,
            path: IdentityHashMap<COSDictionary, Boolean>,
            depth: Int
        ) {
            if (resources == null || depth > 8 || path.put(resources.cosObject, true) != null) return
            try {
                for (name in resources.xObjectNames) {
                    checkCancel()
                    when (val obj = runCatching { resources.getXObject(name) }.getOrNull()) {
                        is PDFormXObject -> collect(obj.resources, pageFallback, path, depth + 1)
                        is PDImageXObject -> {
                            val req = resolveTargetForImage(obj, pageFallback)
                            val prev = targets[obj.cosObject]
                            targets[obj.cosObject] = maxOf(req.first, prev?.first ?: 0) to maxOf(req.second, prev?.second ?: 0)
                        }
                    }
                }
            } finally {
                path.remove(resources.cosObject)
            }
        }

        val path = IdentityHashMap<COSDictionary, Boolean>()
        doc.pages.forEach { page ->
            checkCancel()
            collect(page.resources, pageTarget(page), path, 0)
        }

        val visited = IdentityHashMap<COSDictionary, Boolean>()
        val outcomes = IdentityHashMap<COSDictionary, Pair<PDImageXObject?, String?>>()
        fun process(resources: PDResources?, fallbackW: Int, fallbackH: Int, depth: Int) {
            if (resources == null || depth > 8) return
            if (visited.put(resources.cosObject, true) != null) return
            for (name in resources.xObjectNames.toList()) {
                checkCancel()
                val objectRef = runCatching { resources.getXObject(name) }.getOrNull() ?: continue
                when (objectRef) {
                    is PDFormXObject -> process(objectRef.resources, fallbackW, fallbackH, depth + 1)
                    is PDImageXObject -> {
                        val firstUse = !outcomes.containsKey(objectRef.cosObject)
                        val outcome = outcomes[objectRef.cosObject] ?: run {
                            val target = targets[objectRef.cosObject] ?: (fallbackW to fallbackH)
                            compressImage(doc, objectRef, target.first, target.second, ladder, codec, maxWorkingBytes, checkCancel)
                                .also { outcomes[objectRef.cosObject] = it }
                        }
                        val container = resources.cosObject.getDictionaryObject(COSName.XOBJECT) as? COSDictionary
                        if (outcome.first != null) {
                            if (container != null) {
                                container.setItem(name, outcome.first)
                                if (firstUse) replaced++
                            } else {
                                skipped += "${name.name}: XOBJECT dictionary missing"
                            }
                        } else if (firstUse && outcome.second != null) {
                            skipped += "${name.name}: ${outcome.second}"
                        }
                    }
                }
            }
        }

        doc.pages.forEachIndexed { pageIndex, page ->
            checkCancel()
            val (maxWidth, maxHeight) = pageTarget(page)
            process(page.resources, maxWidth, maxHeight, 0)
            onPage?.invoke(pageIndex + 1, pageCount)
        }
        return Report(replaced, skipped, pageCount)
    }

    private fun measureDrawnBounds(
        doc: PDDocument,
        outBounds: IdentityHashMap<COSDictionary, Pair<Double, Double>>,
        checkCancel: () -> Unit
    ) {
        val engine = object : PDFStreamEngine() {
            init {
                addOperator(Concatenate())
                addOperator(Save())
                addOperator(Restore())
                addOperator(SetMatrix())
                addOperator(object : com.tom_roush.pdfbox.contentstream.operator.OperatorProcessor() {
                    override fun getName(): String = "Do"
                    override fun process(operator: Operator, operands: MutableList<COSBase>) {
                        if (operands.isEmpty()) return
                        val xobjName = operands[0] as? COSName ?: return
                        val xobj = runCatching { resources?.getXObject(xobjName) }.getOrNull() ?: return
                        when (xobj) {
                            is PDImageXObject -> {
                                val ctm = graphicsState.currentTransformationMatrix
                                val drawnW = abs(ctm.scalingFactorX.toDouble()).coerceAtLeast(1.0)
                                val drawnH = abs(ctm.scalingFactorY.toDouble()).coerceAtLeast(1.0)
                                val prev = outBounds[xobj.cosObject]
                                outBounds[xobj.cosObject] = maxOf(drawnW, prev?.first ?: 0.0) to
                                    maxOf(drawnH, prev?.second ?: 0.0)
                            }
                            is PDFormXObject -> showForm(xobj)
                        }
                    }
                })
            }
        }
        for (page in doc.pages) {
            checkCancel()
            runCatching { engine.processPage(page) }
        }
    }

    /** Parse JPEG SOF marker to detect actual channel count (1 = Grayscale, 3 = YCbCr/RGB). */
    private fun jpegComponentCount(bytes: ByteArray): Int? {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) return null
        var i = 2
        while (i + 3 < bytes.size) {
            if ((bytes[i].toInt() and 0xFF) != 0xFF) { i++; continue }
            while (i < bytes.size && (bytes[i].toInt() and 0xFF) == 0xFF) i++
            if (i >= bytes.size) break
            val marker = bytes[i++].toInt() and 0xFF
            if (marker == 0xD9 || marker == 0xDA) break
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            if (i + 1 >= bytes.size) break
            val segLen = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            if (segLen < 2 || i + segLen > bytes.size) break
            val isSof = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (isSof && segLen >= 8) {
                return bytes[i + 7].toInt() and 0xFF
            }
            i += segLen
        }
        return null
    }

    private fun resolveColorChannels(dict: COSDictionary): ColorInfo? {
        val cs = dict.getDictionaryObject(COSName.COLORSPACE)
        return when {
            cs == COSName.DEVICERGB -> ColorInfo(channels = 3, isGray = false, indexedPalette = null)
            cs == COSName.DEVICEGRAY -> ColorInfo(channels = 1, isGray = true, indexedPalette = null)
            cs == COSName.DEVICECMYK -> ColorInfo(channels = 4, isGray = false, indexedPalette = null)
            cs is COSArray && cs.size() >= 2 && cs.getObject(0) == COSName.ICCBASED -> {
                val iccStream = cs.getObject(1) as? COSStream
                val n = iccStream?.getInt(COSName.N) ?: -1
                when (n) {
                    1 -> ColorInfo(channels = 1, isGray = true, indexedPalette = null)
                    3 -> ColorInfo(channels = 3, isGray = false, indexedPalette = null)
                    4 -> ColorInfo(channels = 4, isGray = false, indexedPalette = null)
                    else -> null
                }
            }
            cs is COSArray && cs.size() >= 4 && cs.getObject(0) == COSName.INDEXED -> {
                val base = cs.getObject(1)
                val lookup = cs.getObject(3)
                val rawPalette: ByteArray? = when (lookup) {
                    is COSStream -> runCatching { lookup.createInputStream().use { it.readBytes() } }.getOrNull()
                    is com.tom_roush.pdfbox.cos.COSString -> lookup.bytes
                    else -> null
                }
                if (rawPalette != null && (base == COSName.DEVICERGB || (base is COSArray && base.getObject(0) == COSName.ICCBASED))) {
                    ColorInfo(channels = 1, isGray = false, indexedPalette = rawPalette)
                } else null
            }
            else -> null
        }
    }

    private class ColorInfo(val channels: Int, val isGray: Boolean, val indexedPalette: ByteArray?)

    private fun compressImage(
        doc: PDDocument,
        image: PDImageXObject,
        maxWidth: Int,
        maxHeight: Int,
        ladder: List<Pair<Int, Int>>,
        codec: PdfImageCodec,
        maxWorkingBytes: Long,
        checkCancel: () -> Unit
    ): Pair<PDImageXObject?, String?> {
        val origStream = image.cosObject as? COSStream ?: return null to "UNREADABLE"
        val dict = origStream as COSDictionary
        val smaskObj = dict.getDictionaryObject(COSName.SMASK)
        val smaskStream = ((smaskObj as? COSObject)?.`object` ?: smaskObj) as? COSStream
        val originalLength = origStream.length + (smaskStream?.length ?: 0L)

        // 1-bit stencil / explicit mask images: preserve crispness (only re-deflate if helpful)
        if (dict.getDictionaryObject(COSName.MASK) != null) return null to "MASK"
        if (dict.getInt(COSName.BITS_PER_COMPONENT) == 1) return null to "BITMAP_1BIT"
        if (dict.getDictionaryObject(COSName.DECODE) != null) return null to "DECODE_MAPPING"

        val baseDpi = ladder.first().first
        val isJpeg = image.suffix == "jpg"

        // Resolve color info for JPEG or non-JPEG streams
        val colorInfo = resolveColorChannels(dict)
        if (isJpeg && colorInfo == null) return null to "COLORSPACE"

        if (!isJpeg) {
            // Non-JPEG (Flate / Uncompressed / PNG-Predicted / Indexed / CMYK / Grayscale / SMask)
            return compressLosslessOrRawImage(
                doc = doc,
                image = image,
                origStream = origStream,
                smaskStream = smaskStream,
                originalLength = originalLength,
                maxWidth = maxWidth,
                maxHeight = maxHeight,
                ladder = ladder,
                colorInfo = colorInfo,
                codec = codec,
                maxWorkingBytes = maxWorkingBytes,
                checkCancel = checkCancel
            )
        }

        if (dict.getDictionaryObject(COSName.DECODE_PARMS) != null) return null to "DECODE_PARAMETERS"
        val encodedLimit = minOf(maxWorkingBytes / 4, 64L * 1024 * 1024).coerceAtLeast(1)
        if (origStream.length > encodedLimit) return null to "IMAGE_MEMORY_BUDGET_EXCEEDED"
        val bytes = try {
            readBoundedStream(origStream, encodedLimit, checkCancel)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (oom: OutOfMemoryError) {
            return null to "OUT_OF_MEMORY"
        } catch (failure: Exception) {
            return null to (failure.message ?: "UNREADABLE")
        }

        val preferGray = colorInfo?.isGray == true
        for ((dpi, quality) in ladder) {
            checkCancel()
            val scale = dpi.toDouble() / baseDpi
            val targetWidth = (maxWidth * scale).toInt().coerceIn(16, image.width.coerceAtLeast(16))
            val targetHeight = (maxHeight * scale).toInt().coerceIn(16, image.height.coerceAtLeast(16))
            val recoded = try {
                codec.recode(bytes, targetWidth, targetHeight, quality, preferGrayscale = preferGray)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: OutOfMemoryError) {
                return null to "OUT_OF_MEMORY"
            } catch (failure: Exception) {
                return null to (failure.message ?: "DECODE_FAILED")
            } ?: return null to "DECODE_FAILED"
            checkCancel()
            if (recoded.bytes.isEmpty()) continue

            var candidateSmask: PDImageXObject? = null
            var candidateSmaskLen = 0L
            if (smaskStream != null) {
                candidateSmask = buildScaledSmask(doc, smaskStream, recoded.width, recoded.height, ladder.first().second, maxWorkingBytes, checkCancel)
                if (candidateSmask == null) continue
                candidateSmaskLen = candidateSmask.cosObject.length
            }
            if (recoded.bytes.size.toLong() + candidateSmaskLen >= originalLength) {
                candidateSmask?.cosObject?.close()
                continue
            }

            val outputColorSpace = if ((preferGray || recoded.isGrayscale) && jpegComponentCount(recoded.bytes) != 3) {
                PDDeviceGray.INSTANCE
            } else {
                PDDeviceRGB.INSTANCE
            }
            val candidate = PDImageXObject(
                doc,
                ByteArrayInputStream(recoded.bytes),
                COSName.DCT_DECODE,
                recoded.width,
                recoded.height,
                8,
                outputColorSpace
            )
            if (candidateSmask != null) {
                candidate.cosObject.setItem(COSName.SMASK, candidateSmask.cosObject)
            }
            val newLength = ((candidate.cosObject as? COSStream)?.length ?: Long.MAX_VALUE) + candidateSmaskLen
            if (newLength in 1 until originalLength) {
                copyImageAttrs(dict, candidate.cosObject)
                return candidate to null
            } else {
                candidate.cosObject.close()
                candidateSmask?.cosObject?.close()
            }
        }
        return null to "NOT_SMALLER"
    }

    private fun compressLosslessOrRawImage(
        doc: PDDocument,
        image: PDImageXObject,
        origStream: COSStream,
        smaskStream: COSStream?,
        originalLength: Long,
        maxWidth: Int,
        maxHeight: Int,
        ladder: List<Pair<Int, Int>>,
        colorInfo: ColorInfo?,
        codec: PdfImageCodec,
        maxWorkingBytes: Long,
        checkCancel: () -> Unit
    ): Pair<PDImageXObject?, String?> {
        if (colorInfo == null) return null to "UNSUPPORTED_CODEC"
        val bpc = (origStream.getDictionaryObject(COSName.BITS_PER_COMPONENT) as? COSNumber)?.intValue() ?: return null to "UNSUPPORTED_CODEC"
        if (bpc != 8) return null to "UNSUPPORTED_CODEC"
        val sw = image.width
        val sh = image.height
        if (sw <= 0 || sh <= 0) return null to "UNREADABLE"

        val pixels = sw.toLong() * sh.toLong()
        val srcChannels = colorInfo.channels
        if (pixels > minOf(Int.MAX_VALUE.toLong(), maxWorkingBytes / 3L) / maxOf(1, srcChannels)) {
            return null to "IMAGE_MEMORY_BUDGET_EXCEEDED"
        }
        val raw = ByteArray((pixels * srcChannels).toInt())
        val decodedOk = try {
            image.createInputStream().use { input ->
                var read = 0
                while (read < raw.size) {
                    checkCancel()
                    val n = input.read(raw, read, raw.size - read)
                    if (n < 0) break
                    read += n
                }
                read == raw.size
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: OutOfMemoryError) {
            return null to "OUT_OF_MEMORY"
        } catch (_: Exception) {
            return null to "UNSUPPORTED_CODEC"
        }
        if (!decodedOk) return null to "UNREADABLE"

        // Normalize into either 1-channel Gray or 3-channel RGB
        val rgbOrGray: ByteArray
        val isGray: Boolean
        when {
            colorInfo.indexedPalette != null -> {
                val pal = colorInfo.indexedPalette
                val outRgb = ByteArray((pixels * 3).toInt())
                var looksGray = true
                for (i in 0 until pixels.toInt()) {
                    val idx = (raw[i].toInt() and 0xFF) * 3
                    val r = if (idx + 2 < pal.size) pal[idx] else 0
                    val g = if (idx + 2 < pal.size) pal[idx + 1] else 0
                    val b = if (idx + 2 < pal.size) pal[idx + 2] else 0
                    outRgb[i * 3] = r
                    outRgb[i * 3 + 1] = g
                    outRgb[i * 3 + 2] = b
                    if (looksGray && (abs((r.toInt() and 0xFF) - (g.toInt() and 0xFF)) > 3 ||
                            abs((r.toInt() and 0xFF) - (b.toInt() and 0xFF)) > 3)) {
                        looksGray = false
                    }
                }
                if (looksGray) {
                    isGray = true
                    rgbOrGray = ByteArray(pixels.toInt()) { outRgb[it * 3] }
                } else {
                    isGray = false
                    rgbOrGray = outRgb
                }
            }
            srcChannels == 4 -> {
                isGray = false
                val outRgb = ByteArray((pixels * 3).toInt())
                for (i in 0 until pixels.toInt()) {
                    val c = (raw[i * 4].toInt() and 0xFF) / 255f
                    val m = (raw[i * 4 + 1].toInt() and 0xFF) / 255f
                    val y = (raw[i * 4 + 2].toInt() and 0xFF) / 255f
                    val k = (raw[i * 4 + 3].toInt() and 0xFF) / 255f
                    outRgb[i * 3] = (255f * (1f - c) * (1f - k)).toInt().coerceIn(0, 255).toByte()
                    outRgb[i * 3 + 1] = (255f * (1f - m) * (1f - k)).toInt().coerceIn(0, 255).toByte()
                    outRgb[i * 3 + 2] = (255f * (1f - y) * (1f - k)).toInt().coerceIn(0, 255).toByte()
                }
                rgbOrGray = outRgb
            }
            srcChannels == 1 -> {
                isGray = true
                rgbOrGray = raw
            }
            else -> {
                // Check if 3-channel pixels are actually monochrome/grayscale
                var allGray = true
                for (i in 0 until minOf(pixels.toInt(), 4096)) {
                    val p = ((i * pixels.toInt()) / minOf(pixels.toInt(), 4096))
                    val r = raw[p * 3].toInt() and 0xFF
                    val g = raw[p * 3 + 1].toInt() and 0xFF
                    val b = raw[p * 3 + 2].toInt() and 0xFF
                    if (abs(r - g) > 3 || abs(r - b) > 3) { allGray = false; break }
                }
                if (allGray) {
                    var verifiedGray = true
                    val gBuf = ByteArray(pixels.toInt())
                    for (i in 0 until pixels.toInt()) {
                        val r = raw[i * 3].toInt() and 0xFF
                        val g = raw[i * 3 + 1].toInt() and 0xFF
                        val b = raw[i * 3 + 2].toInt() and 0xFF
                        if (abs(r - g) > 4 || abs(r - b) > 4) { verifiedGray = false; break }
                        gBuf[i] = r.toByte()
                    }
                    isGray = verifiedGray
                    rgbOrGray = if (verifiedGray) gBuf else raw
                } else {
                    isGray = false
                    rgbOrGray = raw
                }
            }
        }

        // Fast 1-bit bi-tonal scan path when image is grayscale AND predominantly B&W document
        if (isGray && smaskStream == null && isBiTonalDocument(rgbOrGray)) {
            val scale = minOf(1.0, minOf(maxWidth.toDouble() / sw, maxHeight.toDouble() / sh))
            val tw = maxOf(1, (sw * scale).toInt())
            val th = maxOf(1, (sh * scale).toInt())
            val scaledGray = if (tw == sw && th == sh) rgbOrGray else boxDownscale(rgbOrGray, sw, sh, tw, th, 1, 95, checkCancel)
            val packed = pack1BitScan(scaledGray, tw, th)
            val candidate = create1BitFlateImage(doc, packed, tw, th)
            if (candidate.cosObject.length in 1 until originalLength) {
                copyImageAttrs(origStream, candidate.cosObject)
                return candidate to null
            } else {
                candidate.cosObject.close()
            }
        }

        // Convert to JPEG via codec if opaque or SMask can be compressed separately; compare against Flate downscale too.
        val bmpBytes = encodeBmp24(rgbOrGray, sw, sh, isGray)
        val baseDpi = ladder.first().first
        for ((dpi, quality) in ladder) {
            checkCancel()
            val scale = dpi.toDouble() / baseDpi
            val tw = (maxWidth * scale).toInt().coerceIn(16, sw)
            val th = (maxHeight * scale).toInt().coerceIn(16, sh)

            // Try JPEG re-encoding
            val jpegCandidate = runCatching {
                codec.recode(bmpBytes, tw, th, quality, preferGrayscale = isGray)
            }.getOrNull()

            var bestImg: PDImageXObject? = null
            var bestLen = originalLength

            if (jpegCandidate != null && jpegCandidate.bytes.isNotEmpty()) {
                var cSmask: PDImageXObject? = null
                var cSmaskLen = 0L
                val smaskOk = if (smaskStream != null) {
                    cSmask = buildScaledSmask(doc, smaskStream, jpegCandidate.width, jpegCandidate.height, quality, maxWorkingBytes, checkCancel)
                    cSmaskLen = cSmask?.cosObject?.length ?: 0L
                    cSmask != null
                } else true

                if (smaskOk) {
                    val outCs = if ((isGray || jpegCandidate.isGrayscale) && jpegComponentCount(jpegCandidate.bytes) != 3) {
                        PDDeviceGray.INSTANCE
                    } else PDDeviceRGB.INSTANCE
                    val imgObj = PDImageXObject(
                        doc, ByteArrayInputStream(jpegCandidate.bytes), COSName.DCT_DECODE,
                        jpegCandidate.width, jpegCandidate.height, 8, outCs
                    )
                    if (cSmask != null) imgObj.cosObject.setItem(COSName.SMASK, cSmask.cosObject)
                    val len = imgObj.cosObject.length + cSmaskLen
                    if (len in 1 until bestLen) {
                        bestImg = imgObj
                        bestLen = len
                    } else {
                        imgObj.cosObject.close()
                        cSmask?.cosObject?.close()
                    }
                }
            }

            // Also compare Flate-9 downscale (great for graphics/grayscale/screenshots at high quality)
            if (bestImg == null || (isGray && quality >= 70)) {
                val cpp = if (isGray) 1 else 3
                val scaledRaw = if (tw == sw && th == sh) rgbOrGray else boxDownscale(rgbOrGray, sw, sh, tw, th, cpp, quality, checkCancel)
                var cSmask: PDImageXObject? = null
                var cSmaskLen = 0L
                val smaskOk = if (smaskStream != null) {
                    cSmask = buildScaledSmask(doc, smaskStream, tw, th, quality, maxWorkingBytes, checkCancel)
                    cSmaskLen = cSmask?.cosObject?.length ?: 0L
                    cSmask != null
                } else true

                if (smaskOk) {
                    val flateObj = createFlateImage(doc, scaledRaw, tw, th, isGray)
                    if (cSmask != null) flateObj.cosObject.setItem(COSName.SMASK, cSmask.cosObject)
                    val len = flateObj.cosObject.length + cSmaskLen
                    if (len in 1 until bestLen) {
                        bestImg?.cosObject?.close()
                        bestImg = flateObj
                        bestLen = len
                    } else {
                        flateObj.cosObject.close()
                        cSmask?.cosObject?.close()
                    }
                }
            }

            if (bestImg != null && bestLen < originalLength) {
                copyImageAttrs(origStream, bestImg.cosObject)
                return bestImg to null
            }
        }
        return null to "NOT_SMALLER"
    }

    private fun buildScaledSmask(
        doc: PDDocument,
        smaskStream: COSStream,
        targetW: Int,
        targetH: Int,
        quality: Int,
        maxWorkingBytes: Long,
        checkCancel: () -> Unit
    ): PDImageXObject? {
        val w = smaskStream.getInt(COSName.WIDTH)
        val h = smaskStream.getInt(COSName.HEIGHT)
        val bpc = smaskStream.getInt(COSName.BITS_PER_COMPONENT)
        if (w <= 0 || h <= 0 || bpc != 8) return null
        val pixels = w.toLong() * h.toLong()
        if (pixels > minOf(Int.MAX_VALUE.toLong(), maxWorkingBytes / 4L)) return null
        val raw = ByteArray(pixels.toInt())
        val ok = runCatching {
            smaskStream.createInputStream().use { inp ->
                var read = 0
                while (read < raw.size) {
                    checkCancel()
                    val n = inp.read(raw, read, raw.size - read)
                    if (n < 0) break
                    read += n
                }
                read == raw.size
            }
        }.getOrDefault(false)
        if (!ok) return null
        val scaled = if (targetW == w && targetH == h) raw else boxDownscale(raw, w, h, targetW, targetH, 1, quality.coerceAtLeast(80), checkCancel)
        return createFlateImage(doc, scaled, targetW, targetH, isGray = true)
    }

    private fun createFlateImage(doc: PDDocument, raw: ByteArray, w: Int, h: Int, isGray: Boolean): PDImageXObject {
        val stream = PDStream(doc).cosObject
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE)
        stream.setInt(COSName.WIDTH, w)
        stream.setInt(COSName.HEIGHT, h)
        stream.setItem(COSName.COLORSPACE, if (isGray) COSName.DEVICEGRAY else COSName.DEVICERGB)
        stream.setInt(COSName.BITS_PER_COMPONENT, 8)
        stream.setItem(COSName.FILTER, COSName.FLATE_DECODE)
        val deflated = PdfStructuralOptimizer.deflateBest(raw)
        stream.createRawOutputStream().use { it.write(deflated) }
        return PDImageXObject(PDStream(stream), null)
    }

    private fun create1BitFlateImage(doc: PDDocument, packedBits: ByteArray, w: Int, h: Int): PDImageXObject {
        val stream = PDStream(doc).cosObject
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE)
        stream.setInt(COSName.WIDTH, w)
        stream.setInt(COSName.HEIGHT, h)
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY)
        stream.setInt(COSName.BITS_PER_COMPONENT, 1)
        stream.setItem(COSName.FILTER, COSName.FLATE_DECODE)
        val deflated = PdfStructuralOptimizer.deflateBest(packedBits)
        stream.createRawOutputStream().use { it.write(deflated) }
        return PDImageXObject(PDStream(stream), null)
    }

    private fun isBiTonalDocument(gray: ByteArray): Boolean {
        if (gray.isEmpty()) return false
        var mid = 0
        val step = maxOf(1, gray.size / 8192)
        var samples = 0
        var i = 0
        while (i < gray.size) {
            val v = gray[i].toInt() and 0xFF
            if (v in 75..180) mid++
            samples++
            i += step
        }
        return samples > 0 && (mid.toDouble() / samples) < 0.08
    }

    private fun pack1BitScan(gray: ByteArray, w: Int, h: Int): ByteArray {
        val rowBytes = (w + 7) / 8
        val out = ByteArray(rowBytes * h)
        for (y in 0 until h) {
            val rowIn = y * w
            val rowOut = y * rowBytes
            for (x in 0 until w) {
                val lum = gray[rowIn + x].toInt() and 0xFF
                if (lum >= 128) {
                    val bIdx = rowOut + (x ushr 3)
                    out[bIdx] = (out[bIdx].toInt() or (0x80 ushr (x and 7))).toByte()
                }
            }
        }
        return out
    }

    /** Encode raw RGB or 1-channel Gray pixels into an uncompressed top-down 24-bit BMP readable by BitmapFactory & ImageIO. */
    private fun encodeBmp24(pixels: ByteArray, w: Int, h: Int, isGray: Boolean): ByteArray {
        val rowSize = ((w * 3 + 3) / 4) * 4
        val dataSize = rowSize * h
        val total = 54 + dataSize
        val out = ByteArray(total)
        out[0] = 'B'.code.toByte()
        out[1] = 'M'.code.toByte()
        writeLeInt(out, 2, total)
        writeLeInt(out, 10, 54)
        writeLeInt(out, 14, 40)
        writeLeInt(out, 18, w)
        writeLeInt(out, 22, -h) // top-down scanlines
        out[26] = 1; out[27] = 0
        out[28] = 24; out[29] = 0
        writeLeInt(out, 34, dataSize)
        for (y in 0 until h) {
            val srcRow = y * w * (if (isGray) 1 else 3)
            val dstRow = 54 + y * rowSize
            if (isGray) {
                for (x in 0 until w) {
                    val v = pixels[srcRow + x]
                    val p = dstRow + x * 3
                    out[p] = v; out[p + 1] = v; out[p + 2] = v
                }
            } else {
                for (x in 0 until w) {
                    val s = srcRow + x * 3
                    val p = dstRow + x * 3
                    out[p] = pixels[s + 2]
                    out[p + 1] = pixels[s + 1]
                    out[p + 2] = pixels[s]
                }
            }
        }
        return out
    }

    private fun writeLeInt(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun copyImageAttrs(from: COSDictionary, to: COSStream) {
        for (key in listOf(
            COSName.INTERPOLATE, COSName.INTENT, COSName.METADATA,
            COSName.getPDFName("OC"), COSName.getPDFName("StructParent")
        )) {
            from.getItem(key)?.let { to.setItem(key, it) }
        }
    }

    private fun readBoundedStream(stream: COSStream, limit: Long, checkCancel: () -> Unit): ByteArray {
        return stream.createInputStream().use { input ->
            val out = ByteArrayOutputStream(minOf(limit, 64L * 1024).toInt())
            val buffer = ByteArray(minOf(limit, 64L * 1024).toInt())
            while (true) {
                checkCancel()
                val count = input.read(buffer)
                if (count < 0) break
                require(count.toLong() <= limit - out.size()) { "IMAGE_MEMORY_BUDGET_EXCEEDED" }
                if (count > 0) out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
    }

    private fun boxDownscale(
        src: ByteArray,
        sw: Int,
        sh: Int,
        tw: Int,
        th: Int,
        cpp: Int,
        quality: Int,
        checkCancel: () -> Unit
    ): ByteArray {
        val out = ByteArray(tw * th * cpp)
        val step = if (quality in 1..65) ((85 - quality) / 14).coerceAtLeast(1) else 1
        val sums = LongArray(cpp)
        for (y in 0 until th) {
            checkCancel()
            val y0 = (y.toLong() * sh / th).toInt()
            val y1 = ((y + 1L) * sh / th).toInt().coerceAtLeast(y0 + 1).coerceAtMost(sh)
            for (x in 0 until tw) {
                val x0 = (x.toLong() * sw / tw).toInt()
                val x1 = ((x + 1L) * sw / tw).toInt().coerceAtLeast(x0 + 1).coerceAtMost(sw)
                sums.fill(0L)
                for (yy in y0 until y1) {
                    for (xx in x0 until x1) {
                        val base = (yy * sw + xx) * cpp
                        for (c in 0 until cpp) sums[c] += src[base + c].toInt() and 0xFF
                    }
                }
                val count = (y1 - y0) * (x1 - x0)
                val base = (y * tw + x) * cpp
                for (c in 0 until cpp) {
                    val avg = sums[c] / count
                    val quantized = if (step > 1) (avg / step) * step else avg
                    out[base + c] = quantized.toByte()
                }
            }
        }
        return out
    }
}
