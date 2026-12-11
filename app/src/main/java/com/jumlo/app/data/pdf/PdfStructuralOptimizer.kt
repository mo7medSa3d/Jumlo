package com.jumlo.app.data.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.IdentityHashMap
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * Performs safe, loss-free structural and stream optimization on an open [PDDocument]:
 * - Strips metadata, page thumbnails (/Thumb), and /PieceInfo
 * - Re-compresses uncompressed or weakly deflated content/form/font/ICC/image streams at max Deflate level 9
 * - Deduplicates identical indirect [COSStream]s across pages/resources
 * - Enables compressed XRef streams (PDF 1.5+)
 */
object PdfStructuralOptimizer {

    data class Summary(
        val strippedMetadata: Boolean,
        val removedThumbnails: Int,
        val recompressedStreams: Int,
        val deduplicatedStreams: Int
    )

    fun optimizeBeforeImages(doc: PDDocument, checkCancel: () -> Unit = {}): Summary {
        var thumbs = 0
        PdfBoxBackend.scrubMetadata(doc, keepTitle = false)
        val catalog = doc.documentCatalog.cosObject
        catalog.removeItem(COSName.PIECE_INFO)
        for (page in doc.pages) {
            checkCancel()
            val d = page.cosObject
            if (d.getDictionaryObject(COSName.THUMB) != null) {
                d.removeItem(COSName.THUMB)
                thumbs++
            }
            d.removeItem(COSName.METADATA)
            d.removeItem(COSName.PIECE_INFO)
        }
        val recompressed = recompressNonLossyStreams(doc, checkCancel)
        return Summary(
            strippedMetadata = true,
            removedThumbnails = thumbs,
            recompressedStreams = recompressed,
            deduplicatedStreams = 0
        )
    }

    fun optimizeAfterImages(doc: PDDocument, useXRefStream: Boolean = true, checkCancel: () -> Unit = {}): Int {
        val deduped = deduplicateStreams(doc, checkCancel)
        if (useXRefStream && doc.numberOfPages > 0) {
            if (doc.version < 1.5f) doc.version = 1.5f
            doc.document.setIsXRefStream(true)
        }
        return deduped
    }

    private fun recompressNonLossyStreams(doc: PDDocument, checkCancel: () -> Unit): Int {
        var count = 0
        val seen = IdentityHashMap<COSStream, Boolean>()
        val skipFilters = setOf(COSName.DCT_DECODE, COSName.JPX_DECODE, COSName.JBIG2_DECODE, COSName.CCITTFAX_DECODE)
        for (cosObj in doc.document.objects) {
            checkCancel()
            val stream = cosObj.`object` as? COSStream ?: continue
            if (seen.put(stream, true) != null) continue
            val currentLen = stream.length
            if (currentLen !in 128L..16_777_216L) continue

            val filter = stream.getDictionaryObject(COSName.FILTER)
            val hasSkipped = when (filter) {
                is COSName -> filter in skipFilters
                is COSArray -> (0 until filter.size()).any { (filter.getObject(it) as? COSName) in skipFilters }
                else -> false
            }
            if (hasSkipped) continue

            val decodeParms = stream.getDictionaryObject(COSName.DECODE_PARMS)
            // Keep PNG/TIFF predictors or crypt filters untouched during generic stream re-deflate
            if (decodeParms != null) continue
            val isUncompressedOrFlate = filter == null || filter == COSName.FLATE_DECODE ||
                (filter is COSArray && filter.size() == 1 && filter.getObject(0) == COSName.FLATE_DECODE)
            if (!isUncompressedOrFlate) continue

            val decoded = runCatching {
                stream.createInputStream().use { inp ->
                    val out = ByteArrayOutputStream(currentLen.toInt().coerceAtMost(2 * 1024 * 1024))
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        checkCancel()
                        val r = inp.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > 32L * 1024 * 1024) return@use null
                        out.write(buf, 0, r)
                    }
                    out.toByteArray()
                }
            }.getOrNull() ?: continue

            val deflated = deflateBest(decoded)
            if (deflated.size in 1 until currentLen.toInt()) {
                runCatching {
                    stream.removeItem(COSName.FILTER)
                    stream.setItem(COSName.FILTER, COSName.FLATE_DECODE)
                    stream.createRawOutputStream().use { it.write(deflated) }
                    count++
                }
            }
        }
        return count
    }

    internal fun deflateBest(raw: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream(raw.size / 2 + 64)
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            DeflaterOutputStream(baos, deflater).use { it.write(raw) }
        } finally {
            deflater.end()
        }
        return baos.toByteArray()
    }

    private fun deduplicateStreams(doc: PDDocument, checkCancel: () -> Unit): Int {
        // Map identical COSStream objects to the canonical COSObject/COSStream wrapper
        val canonicalByKey = HashMap<String, COSBase>()
        val replacements = IdentityHashMap<COSStream, COSBase>()

        for (cosObj in doc.document.objects) {
            checkCancel()
            val stream = cosObj.`object` as? COSStream ?: continue
            val len = stream.length
            if (len !in 64L..16_777_216L) continue
            // Never deduplicate streams carrying references to different SMask/Mask objects
            val hasSmask = stream.getDictionaryObject(COSName.SMASK) != null || stream.getDictionaryObject(COSName.MASK) != null
            if (hasSmask) continue

            val key = fingerprintStream(stream) ?: continue
            val existing = canonicalByKey[key]
            if (existing == null) {
                canonicalByKey[key] = cosObj
            } else {
                val existingStream = (existing as? COSObject)?.`object` ?: existing
                if (existingStream !== stream) {
                    replacements[stream] = existing
                }
            }
        }
        if (replacements.isEmpty()) return 0

        val visited = IdentityHashMap<COSBase, Boolean>()
        fun rewrite(node: COSBase?) {
            if (node == null || visited.put(node, true) != null) return
            when (node) {
                is COSObject -> rewrite(node.`object`)
                is COSDictionary -> {
                    for (k in node.keySet().toList()) {
                        val raw = node.getItem(k)
                        val deref = (raw as? COSObject)?.`object` ?: raw
                        if (deref is COSStream) {
                            val replacement = replacements[deref]
                            if (replacement != null && replacement !== raw) {
                                node.setItem(k, replacement)
                            }
                        } else if (deref is COSDictionary || deref is COSArray) {
                            rewrite(deref)
                        }
                    }
                }
                is COSArray -> {
                    for (i in 0 until node.size()) {
                        val raw = node.get(i)
                        val deref = (raw as? COSObject)?.`object` ?: raw
                        if (deref is COSStream) {
                            val replacement = replacements[deref]
                            if (replacement != null && replacement !== raw) {
                                node.set(i, replacement)
                            }
                        } else if (deref is COSDictionary || deref is COSArray) {
                            rewrite(deref)
                        }
                    }
                }
            }
        }

        rewrite(doc.document.trailer)
        return replacements.size
    }

    private fun fingerprintStream(stream: COSStream): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        stream.createRawInputStream().use { inp ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val r = inp.read(buf)
                if (r < 0) break
                md.update(buf, 0, r)
            }
        }
        val attrs = listOf(
            stream.getCOSName(COSName.SUBTYPE)?.name.orEmpty(),
            stream.getCOSName(COSName.FILTER)?.name.orEmpty(),
            stream.getInt(COSName.WIDTH).toString(),
            stream.getInt(COSName.HEIGHT).toString(),
            stream.getInt(COSName.BITS_PER_COMPONENT).toString(),
            stream.getCOSName(COSName.COLORSPACE)?.name.orEmpty(),
            stream.getDictionaryObject(COSName.DECODE)?.toString().orEmpty()
        ).joinToString("|")
        md.update(attrs.toByteArray())
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}
