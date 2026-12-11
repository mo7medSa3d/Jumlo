package com.jumlo.app.data.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
import java.security.MessageDigest
import java.util.IdentityHashMap
import kotlin.math.roundToInt

data class PdfCompressionAnalysis(
    val fileBytes: Long,
    val pageCount: Int,
    val imageBytes: Long,
    val fontBytes: Long,
    val contentStreamBytes: Long,
    val metadataBytes: Long,
    val embeddedFileBytes: Long,
    val otherBytes: Long,
    val duplicateStreamBytes: Long,
    val imageCount: Int,
    val minAchievableNonRasterBytes: Long,
    val minAchievableRasterBytes: Long,
    val maxNonRasterReductionPercent: Int,
    val maxRasterReductionPercent: Int
)

/**
 * Inspects a PDF before compression to quantify what consumes space and give honest
 * achievable savings estimates for both lossless/image optimization and raster fallback.
 */
object PdfCompressionAnalyzer {
    private enum class Bucket { IMAGE, FONT, CONTENT, METADATA, EMBEDDED, OTHER }

    fun analyze(
        source: File,
        password: String? = null,
        scratchDir: File = source.parentFile ?: File("."),
        checkCancel: () -> Unit = {}
    ): PdfCompressionAnalysis {
        require(source.isFile && source.length() > 0L) { "PDF_INVALID" }
        val fileBytes = source.length()
        val mem = MemoryUsageSetting.setupTempFileOnly().setTempDir(scratchDir)
        val doc = try {
            PDDocument.load(source, password.orEmpty(), mem)
        } catch (inv: InvalidPasswordException) {
            throw IllegalArgumentException("PDF_ENCRYPTED", inv)
        } catch (e: Exception) {
            throw IllegalArgumentException("PDF_INVALID", e)
        }
        doc.use { pd ->
            if (pd.isEncrypted && password.isNullOrEmpty()) {
                throw IllegalArgumentException("PDF_ENCRYPTED")
            }
            val pageCount = pd.numberOfPages
            require(pageCount > 0) { "EMPTY_PDF" }

            val streamBuckets = IdentityHashMap<COSStream, Bucket>()
            val imageStreams = IdentityHashMap<COSStream, Boolean>()

            fun markStream(base: COSBase?, bucket: Bucket) {
                val resolved = (base as? COSObject)?.`object` ?: base
                if (resolved is COSStream) {
                    val prev = streamBuckets[resolved]
                    if (prev == null || bucket == Bucket.IMAGE) {
                        streamBuckets[resolved] = bucket
                        if (bucket == Bucket.IMAGE) imageStreams[resolved] = true
                    }
                }
            }

            fun walkResources(res: PDResources?, visited: IdentityHashMap<COSDictionary, Boolean>, depth: Int) {
                if (res == null || depth > 8 || visited.put(res.cosObject, true) != null) return
                val dict = res.cosObject
                val xobjs = dict.getDictionaryObject(COSName.XOBJECT) as? COSDictionary
                xobjs?.keySet()?.forEach { key ->
                    checkCancel()
                    val obj = (xobjs.getDictionaryObject(key) as? COSObject)?.`object`
                        ?: xobjs.getDictionaryObject(key)
                    if (obj is COSStream) {
                        val subtype = obj.getCOSName(COSName.SUBTYPE)
                        when (subtype) {
                            COSName.IMAGE -> {
                                markStream(obj, Bucket.IMAGE)
                                markStream(obj.getDictionaryObject(COSName.SMASK), Bucket.IMAGE)
                                markStream(obj.getDictionaryObject(COSName.MASK), Bucket.IMAGE)
                                val cs = obj.getDictionaryObject(COSName.COLORSPACE)
                                if (cs is COSArray && cs.size() >= 2 && cs.getObject(0) == COSName.ICCBASED) {
                                    markStream(cs.getObject(1), Bucket.IMAGE)
                                }
                            }
                            COSName.FORM -> {
                                markStream(obj, Bucket.CONTENT)
                                val innerRes = obj.getDictionaryObject(COSName.RESOURCES) as? COSDictionary
                                if (innerRes != null) walkResources(PDResources(innerRes), visited, depth + 1)
                            }
                        }
                    }
                }
                val fonts = dict.getDictionaryObject(COSName.FONT) as? COSDictionary
                fonts?.keySet()?.forEach { key ->
                    val fObj = fonts.getDictionaryObject(key) as? COSDictionary ?: return@forEach
                    val desc = fObj.getDictionaryObject(COSName.FONT_DESC) as? COSDictionary
                    if (desc != null) {
                        markStream(desc.getDictionaryObject(COSName.FONT_FILE), Bucket.FONT)
                        markStream(desc.getDictionaryObject(COSName.FONT_FILE2), Bucket.FONT)
                        markStream(desc.getDictionaryObject(COSName.FONT_FILE3), Bucket.FONT)
                    }
                    markStream(fObj.getDictionaryObject(COSName.TO_UNICODE), Bucket.FONT)
                    val descendents = fObj.getDictionaryObject(COSName.DESCENDANT_FONTS) as? COSArray
                    for (i in 0 until (descendents?.size() ?: 0)) {
                        val df = descendents?.getObject(i) as? COSDictionary ?: continue
                        val d2 = df.getDictionaryObject(COSName.FONT_DESC) as? COSDictionary
                        if (d2 != null) {
                            markStream(d2.getDictionaryObject(COSName.FONT_FILE), Bucket.FONT)
                            markStream(d2.getDictionaryObject(COSName.FONT_FILE2), Bucket.FONT)
                            markStream(d2.getDictionaryObject(COSName.FONT_FILE3), Bucket.FONT)
                        }
                    }
                }
            }

            // Catalog-level metadata & embedded files
            markStream(pd.documentCatalog.cosObject.getDictionaryObject(COSName.METADATA), Bucket.METADATA)
            val namesDict = pd.documentCatalog.cosObject.getDictionaryObject(COSName.NAMES) as? COSDictionary
            val embeddedTree = namesDict?.getDictionaryObject(COSName.EMBEDDED_FILES) as? COSDictionary
            if (embeddedTree != null) {
                markEmbeddedTree(embeddedTree, ::markStream)
            }

            val resVisited = IdentityHashMap<COSDictionary, Boolean>()
            var totalPageAreaPtSq = 0.0
            for (page in pd.pages) {
                checkCancel()
                val box = page.cropBox ?: page.mediaBox
                if (box != null) {
                    totalPageAreaPtSq += box.width.toDouble().coerceAtLeast(72.0) * box.height.toDouble().coerceAtLeast(72.0)
                }
                val pageDict = page.cosObject
                markStream(pageDict.getDictionaryObject(COSName.METADATA), Bucket.METADATA)
                markStream(pageDict.getDictionaryObject(COSName.THUMB), Bucket.METADATA)
                markStream(pageDict.getDictionaryObject(COSName.PIECE_INFO), Bucket.METADATA)
                val contents = pageDict.getDictionaryObject(COSName.CONTENTS)
                when (contents) {
                    is COSStream -> markStream(contents, Bucket.CONTENT)
                    is COSArray -> for (i in 0 until contents.size()) markStream(contents.getObject(i), Bucket.CONTENT)
                }
                walkResources(page.resources, resVisited, 0)
            }

            var imageBytes = 0L
            var fontBytes = 0L
            var contentBytes = 0L
            var metadataBytes = 0L
            var embeddedBytes = 0L
            var otherStreamBytes = 0L
            var duplicateBytes = 0L
            var uncompressedContentBytes = 0L
            var compressibleImageBytes = 0L
            val seenHashes = HashSet<String>()
            val seenCosObjects = IdentityHashMap<COSStream, Boolean>()

            for (cosObj in pd.document.objects) {
                checkCancel()
                val base = cosObj.`object`
                if (base !is COSStream || seenCosObjects.put(base, true) != null) continue
                val len = base.length.coerceAtLeast(0L)
                val subtype = base.getCOSName(COSName.SUBTYPE)
                val bucket = streamBuckets[base] ?: when {
                    subtype == COSName.IMAGE -> Bucket.IMAGE
                    subtype == COSName.getPDFName("XML") -> Bucket.METADATA
                    subtype == COSName.getPDFName("EmbeddedFile") -> Bucket.EMBEDDED
                    base.getDictionaryObject(COSName.LENGTH1) != null || base.getDictionaryObject(COSName.LENGTH2) != null -> Bucket.FONT
                    else -> Bucket.OTHER
                }
                when (bucket) {
                    Bucket.IMAGE -> {
                        imageBytes += len
                        val filter = base.getCOSName(COSName.FILTER)
                        // Large JPEGs/Flate images above ~8KB can usually shrink significantly; tiny already-small JPEGs cannot.
                        val w = base.getInt(COSName.WIDTH).coerceAtLeast(1)
                        val h = base.getInt(COSName.HEIGHT).coerceAtLeast(1)
                        val minSensible = (w.toLong() * h.toLong() * 0.04).toLong().coerceIn(2_048L, len)
                        val expectedMin = if (filter == COSName.DCT_DECODE && len <= minSensible * 2) (len * 0.85).toLong() else minSensible
                        compressibleImageBytes += (len - expectedMin).coerceAtLeast(0L)
                    }
                    Bucket.FONT -> fontBytes += len
                    Bucket.CONTENT -> {
                        contentBytes += len
                        if (base.getDictionaryObject(COSName.FILTER) == null && len > 256L) {
                            uncompressedContentBytes += (len * 0.65).toLong()
                        }
                    }
                    Bucket.METADATA -> metadataBytes += len
                    Bucket.EMBEDDED -> embeddedBytes += len
                    Bucket.OTHER -> {
                        otherStreamBytes += len
                        if (base.getDictionaryObject(COSName.FILTER) == null && len > 512L) {
                            uncompressedContentBytes += (len * 0.55).toLong()
                        }
                    }
                }

                // Fingerprint streams for duplicate detection (skip streams > 16MB to bound memory)
                if (len in 256L..16_777_216L) {
                    val digest = runCatching {
                        val md = MessageDigest.getInstance("SHA-256")
                        base.createRawInputStream().use { inp ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val r = inp.read(buf)
                                if (r < 0) break
                                md.update(buf, 0, r)
                            }
                        }
                        md.update((base.getCOSName(COSName.SUBTYPE)?.name ?: "").toByteArray())
                        md.update((base.getCOSName(COSName.FILTER)?.name ?: "").toByteArray())
                        md.digest().joinToString("") { "%02x".format(it) }
                    }.getOrNull()
                    if (digest != null && !seenHashes.add(digest)) {
                        duplicateBytes += len
                    }
                }
            }

            val categorizedSum = imageBytes + fontBytes + contentBytes + metadataBytes + embeddedBytes + otherStreamBytes
            val otherBytes = (fileBytes - imageBytes - fontBytes - contentBytes - metadataBytes - embeddedBytes).coerceAtLeast(otherStreamBytes)

            val estimatedSavableNonRaster = (metadataBytes + duplicateBytes + uncompressedContentBytes + compressibleImageBytes)
                .coerceAtMost((fileBytes * 0.96).toLong())
            val minNonRaster = (fileBytes - estimatedSavableNonRaster).coerceIn(2_048L, fileBytes)
            val rasterEst = ((totalPageAreaPtSq / (72.0 * 72.0)) * 72.0 * 72.0 * 0.10).toLong()
                .coerceIn(pageCount * 6_144L, fileBytes)
            val minRaster = minOf(minNonRaster, rasterEst).coerceAtLeast(1024L)

            val maxNonRasterPct = if (fileBytes > 0L) (((fileBytes - minNonRaster) * 100.0) / fileBytes).roundToInt().coerceIn(0, 95) else 0
            val maxRasterPct = if (fileBytes > 0L) (((fileBytes - minRaster) * 100.0) / fileBytes).roundToInt().coerceIn(0, 95) else 0

            return PdfCompressionAnalysis(
                fileBytes = fileBytes,
                pageCount = pageCount,
                imageBytes = imageBytes,
                fontBytes = fontBytes,
                contentStreamBytes = contentBytes,
                metadataBytes = metadataBytes,
                embeddedFileBytes = embeddedBytes,
                otherBytes = otherBytes,
                duplicateStreamBytes = duplicateBytes,
                imageCount = imageStreams.size,
                minAchievableNonRasterBytes = minNonRaster,
                minAchievableRasterBytes = minRaster,
                maxNonRasterReductionPercent = maxNonRasterPct,
                maxRasterReductionPercent = maxRasterPct
            )
        }
    }

    private fun markEmbeddedTree(dict: COSDictionary, mark: (COSBase?, Bucket) -> Unit) {
        val names = dict.getDictionaryObject(COSName.NAMES) as? COSArray
        if (names != null) {
            for (i in 1 until names.size() step 2) {
                val spec = names.getObject(i) as? COSDictionary ?: continue
                val ef = spec.getDictionaryObject(COSName.EF) as? COSDictionary ?: continue
                ef.keySet().forEach { k -> mark(ef.getDictionaryObject(k), Bucket.EMBEDDED) }
            }
        }
        val kids = dict.getDictionaryObject(COSName.KIDS) as? COSArray
        if (kids != null) {
            for (i in 0 until kids.size()) {
                val kid = kids.getObject(i) as? COSDictionary ?: continue
                markEmbeddedTree(kid, mark)
            }
        }
    }
}
