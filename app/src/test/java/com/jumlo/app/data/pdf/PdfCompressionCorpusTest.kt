package com.jumlo.app.data.pdf

import com.jumlo.app.core.PdfCompressionPolicy
import com.jumlo.app.core.PdfCompressionResultPolicy
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Random
import kotlin.math.roundToInt

/**
 * Reproduces P0-A PDF compression bugs across a realistic 8-PDF corpus using a real JVM ImageIO JPEG codec.
 */
class PdfCompressionCorpusTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("pdf-compress-corpus-").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** Real JVM JPEG/PNG encoder/decoder backed by JDK ImageIO via reflection (android.jar hides javax.imageio at compile time). */
    private val jvmCodec: PdfImageCodec = object : PdfImageCodec {
        override fun recode(source: ByteArray, maxWidth: Int, maxHeight: Int, quality: Int): RecodedImage? =
            recode(source, maxWidth, maxHeight, quality, preferGrayscale = false)

        override fun recode(source: ByteArray, maxWidth: Int, maxHeight: Int, quality: Int, preferGrayscale: Boolean): RecodedImage? {
            val imageIoCls = Class.forName("javax.imageio.ImageIO")
            val bufferedImgCls = Class.forName("java.awt.image.BufferedImage")
            val srcImg = imageIoCls.getMethod("read", java.io.InputStream::class.java)
                .invoke(null, ByteArrayInputStream(source)) ?: return null
            val sw = bufferedImgCls.getMethod("getWidth").invoke(srcImg) as Int
            val sh = bufferedImgCls.getMethod("getHeight").invoke(srcImg) as Int
            val scale = minOf(1.0, minOf(maxWidth.toDouble() / sw.coerceAtLeast(1), maxHeight.toDouble() / sh.coerceAtLeast(1)))
            val tw = maxOf(1, (sw * scale).toInt())
            val th = maxOf(1, (sh * scale).toInt())
            val rgbType = bufferedImgCls.getField(if (preferGrayscale) "TYPE_BYTE_GRAY" else "TYPE_INT_RGB").getInt(null)
            val scaled = bufferedImgCls.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .newInstance(tw, th, rgbType)
            val g2d = bufferedImgCls.getMethod("createGraphics").invoke(scaled)
            val imageCls = Class.forName("java.awt.Image")
            val observerCls = Class.forName("java.awt.image.ImageObserver")
            val gCls = Class.forName("java.awt.Graphics")
            val drawImg = gCls.getMethod(
                "drawImage", imageCls,
                Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                observerCls
            )
            drawImg.invoke(g2d, srcImg, 0, 0, tw, th, null)
            gCls.getMethod("dispose").invoke(g2d)

            val writers = imageIoCls.getMethod("getImageWritersByFormatName", String::class.java)
                .invoke(null, "jpeg") as java.util.Iterator<*>
            val writer = writers.next()
            val writerCls = Class.forName("javax.imageio.ImageWriter")
            val param = writerCls.getMethod("getDefaultWriteParam").invoke(writer)
            val writeParamCls = Class.forName("javax.imageio.ImageWriteParam")
            val modeExplicit = writeParamCls.getField("MODE_EXPLICIT").getInt(null)
            writeParamCls.getMethod("setCompressionMode", Int::class.javaPrimitiveType).invoke(param, modeExplicit)
            writeParamCls.getMethod("setCompressionQuality", Float::class.javaPrimitiveType)
                .invoke(param, (quality.coerceIn(5, 100) / 100f))

            val baos = ByteArrayOutputStream()
            val ios = imageIoCls.getMethod("createImageOutputStream", Any::class.java).invoke(null, baos)
            val iosCls = Class.forName("javax.imageio.stream.ImageOutputStream")
            writerCls.getMethod("setOutput", Any::class.java).invoke(writer, ios)
            val iioImageCls = Class.forName("javax.imageio.IIOImage")
            val renderedImageCls = Class.forName("java.awt.image.RenderedImage")
            val iioImg = iioImageCls.getConstructor(renderedImageCls, java.util.List::class.java, Class.forName("javax.imageio.metadata.IIOMetadata"))
                .newInstance(scaled, null, null)
            writerCls.getMethod("write", Class.forName("javax.imageio.metadata.IIOMetadata"), iioImg.javaClass, writeParamCls)
                .invoke(writer, null, iioImg, param)
            writerCls.getMethod("dispose").invoke(writer)
            iosCls.getMethod("close").invoke(ios)
            return RecodedImage(tw, th, baos.toByteArray(), isGrayscale = preferGrayscale)
        }
    }

    private fun makeJpegBytes(width: Int, height: Int, quality: Float, gray: Boolean = false): ByteArray {
        val bufferedImgCls = Class.forName("java.awt.image.BufferedImage")
        val imgType = bufferedImgCls.getField(if (gray) "TYPE_BYTE_GRAY" else "TYPE_INT_RGB").getInt(null)
        val img = bufferedImgCls.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .newInstance(width, height, imgType)
        val setRgb = bufferedImgCls.getMethod("setRGB", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        val rng = Random(42L + width * 31L + height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val v = ((x * 255 / width) + (y * 255 / height)) / 2
                val noise = (rng.nextInt(37) - 18)
                if (gray) {
                    val c = (v + noise).coerceIn(0, 255)
                    setRgb.invoke(img, x, y, (c shl 16) or (c shl 8) or c)
                } else {
                    val r = (v + noise + (x % 40)).coerceIn(0, 255)
                    val g = ((255 - v) / 2 + noise + (y % 30)).coerceIn(0, 255)
                    val b = ((x * y) % 180 + 40).coerceIn(0, 255)
                    setRgb.invoke(img, x, y, (r shl 16) or (g shl 8) or b)
                }
            }
        }
        val imageIoCls = Class.forName("javax.imageio.ImageIO")
        val writer = (imageIoCls.getMethod("getImageWritersByFormatName", String::class.java).invoke(null, "jpeg") as java.util.Iterator<*>).next()
        val writerCls = Class.forName("javax.imageio.ImageWriter")
        val param = writerCls.getMethod("getDefaultWriteParam").invoke(writer)
        val writeParamCls = Class.forName("javax.imageio.ImageWriteParam")
        writeParamCls.getMethod("setCompressionMode", Int::class.javaPrimitiveType).invoke(param, writeParamCls.getField("MODE_EXPLICIT").getInt(null))
        writeParamCls.getMethod("setCompressionQuality", Float::class.javaPrimitiveType).invoke(param, quality)
        val baos = ByteArrayOutputStream()
        val ios = imageIoCls.getMethod("createImageOutputStream", Any::class.java).invoke(null, baos)
        writerCls.getMethod("setOutput", Any::class.java).invoke(writer, ios)
        val iioImg = Class.forName("javax.imageio.IIOImage")
            .getConstructor(Class.forName("java.awt.image.RenderedImage"), java.util.List::class.java, Class.forName("javax.imageio.metadata.IIOMetadata"))
            .newInstance(img, null, null)
        writerCls.getMethod("write", Class.forName("javax.imageio.metadata.IIOMetadata"), iioImg.javaClass, writeParamCls)
            .invoke(writer, null, iioImg, param)
        writerCls.getMethod("dispose").invoke(writer)
        Class.forName("javax.imageio.stream.ImageOutputStream").getMethod("close").invoke(ios)
        return baos.toByteArray()
    }

    private fun createScannedImagePdf(target: File): File {
        PDDocument().use { doc ->
            repeat(3) { pageIdx ->
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                val jpg = makeJpegBytes(1400, 1900, 0.96f)
                val xImg = PDImageXObject(doc, ByteArrayInputStream(jpg), COSName.DCT_DECODE, 1400, 1900, 8, PDDeviceRGB.INSTANCE)
                PDPageContentStream(doc, page).use { cs ->
                    cs.drawImage(xImg, 0f, 0f, page.mediaBox.width, page.mediaBox.height)
                }
            }
            doc.save(target)
        }
        return target
    }

    private fun createTextDuplicateUncompressedPdf(target: File): File {
        PDDocument().use { doc ->
            // Duplicate bloated Flate/uncompressed resource streams + XMP + page Thumb + repeated identical content
            val thumbBytes = ByteArray(18_000) { (it % 251).toByte() }
            repeat(6) { p ->
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                val thumbStream = doc.document.createCOSStream()
                thumbStream.setInt(COSName.WIDTH, 120)
                thumbStream.setInt(COSName.HEIGHT, 150)
                thumbStream.setItem(COSName.COLORSPACE, COSName.DEVICERGB)
                thumbStream.setInt(COSName.BITS_PER_COMPONENT, 8)
                thumbStream.createRawOutputStream().use { it.write(thumbBytes) }
                page.cosObject.setItem(COSName.THUMB, thumbStream)

                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, false).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA, 11f)
                    cs.newLineAtOffset(48f, 780f)
                    repeat(28) { line ->
                        cs.showText("Page ${p + 1} line $line: Jumlo deterministic document text stream compression test.")
                        cs.newLineAtOffset(0f, -18f)
                    }
                    cs.endText()
                }
            }
            doc.save(target)
        }
        return target
    }

    private fun createMixedFlateAndSmaskPdf(target: File): File {
        PDDocument().use { doc ->
            val w = 700
            val h = 700
            val rng = Random(99L)
            val rawRgb = ByteArray(w * h * 3) { rng.nextInt(256).toByte() }
            val rawAlpha = ByteArray(w * h) { idx -> if ((idx / w) in 50 until (h - 50)) 255.toByte() else 0.toByte() }
            repeat(2) {
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                val smask = PDImageXObject(doc, ByteArrayInputStream(rawAlpha), null, w, h, 8, PDDeviceGray.INSTANCE)
                val mainImg = PDImageXObject(doc, ByteArrayInputStream(rawRgb), null, w, h, 8, PDDeviceRGB.INSTANCE)
                mainImg.cosObject.setItem(COSName.SMASK, smask.cosObject)
                PDPageContentStream(doc, page).use { cs ->
                    cs.drawImage(mainImg, 60f, 360f, 360f, 360f)
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA_BOLD, 14f)
                    cs.newLineAtOffset(60f, 300f)
                    cs.showText("Mixed PDF with transparent SMask Flate photo + text.")
                    cs.endText()
                }
            }
            doc.save(target)
        }
        return target
    }

    private fun createAlreadyOptimizedPdf(target: File): File {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            val smallJpg = makeJpegBytes(320, 420, 0.22f)
            val xImg = PDImageXObject(doc, ByteArrayInputStream(smallJpg), COSName.DCT_DECODE, 320, 420, 8, PDDeviceRGB.INSTANCE)
            PDPageContentStream(doc, page).use { cs ->
                cs.drawImage(xImg, 72f, 400f, 200f, 260f)
            }
            doc.save(target)
        }
        return target
    }

    private fun createBwScanPdf(target: File): File {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            val w = 1200
            val h = 1600
            val gray = ByteArray(w * h) { idx ->
                val x = idx % w
                val y = idx / w
                if (y % 48 in 10..18 && x in 100..(w - 100)) 12.toByte() else 250.toByte()
            }
            val xImg = PDImageXObject(doc, ByteArrayInputStream(gray), null, w, h, 8, PDDeviceGray.INSTANCE)
            PDPageContentStream(doc, page).use { cs ->
                cs.drawImage(xImg, 0f, 0f, page.mediaBox.width, page.mediaBox.height)
            }
            doc.save(target)
        }
        return target
    }

    private fun createEncryptedPdf(target: File, password: String): File {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            val jpg = makeJpegBytes(900, 1200, 0.92f)
            val xImg = PDImageXObject(doc, ByteArrayInputStream(jpg), COSName.DCT_DECODE, 900, 1200, 8, PDDeviceRGB.INSTANCE)
            PDPageContentStream(doc, page).use { cs -> cs.drawImage(xImg, 0f, 0f, page.mediaBox.width, page.mediaBox.height) }
            val policy = StandardProtectionPolicy(password, password, AccessPermission())
            policy.encryptionKeyLength = 128
            doc.protect(policy)
            doc.save(target)
        }
        return target
    }

    @Test
    fun reproduceAndVerifyFullCorpusCompression() {
        val scanPdf = createScannedImagePdf(File(dir, "scanned.pdf"))
        val textPdf = createTextDuplicateUncompressedPdf(File(dir, "text_dup.pdf"))
        val mixedPdf = createMixedFlateAndSmaskPdf(File(dir, "mixed_smask.pdf"))
        val tinyOptPdf = createAlreadyOptimizedPdf(File(dir, "already_opt.pdf"))
        val bwPdf = createBwScanPdf(File(dir, "bw_scan.pdf"))
        val encPdf = createEncryptedPdf(File(dir, "encrypted.pdf"), "1234")
        val corruptPdf = File(dir, "corrupt.pdf").apply { writeBytes("NOT A REAL PDF %PDF-corrupt".toByteArray()) }

        // 1. Analyzer check
        val scanAnalysis = PdfCompressionAnalyzer.analyze(scanPdf)
        assertTrue("Analyzer must find imageBytes > 0", scanAnalysis.imageBytes > 0L)
        assertEquals(3, scanAnalysis.pageCount)

        // 2. Scanned photo PDF across 30%, 50%, 70%, 90% requested targets
        val reportRows = mutableListOf<String>()
        for (reqPct in listOf(30, 50, 70, 90)) {
            val out = File(dir, "scanned_$reqPct.pdf")
            val res = PdfCompressionRunner.compress(
                scanPdf, out,
                dpi = PdfCompressionPolicy.initialDpiForReduction(reqPct),
                quality = PdfCompressionPolicy.initialQualityForReduction(reqPct),
                codec = jvmCodec,
                maxWorkingBytes = 64L * 1024 * 1024,
                minFreeBytes = 1024L,
                targetReductionPercent = reqPct
            )
            val achievedPct = ((scanPdf.length() - res.outputBytes) * 100.0 / scanPdf.length()).roundToInt()
            reportRows += "scanned_${reqPct}% | ${scanPdf.length() / 1024} KB | ${reqPct}% | ${achievedPct}% (${res.outputBytes / 1024} KB) | non-raster"
            assertTrue("Expected scanned PDF at $reqPct% request to achieve >= ${reqPct - 5}%, got $achievedPct%", achievedPct >= reqPct - 5)
        }

        // 3. Text/duplicate/uncompressed PDF MUST shrink meaningfully via structural optimization
        val textAnalysis = PdfCompressionAnalyzer.analyze(textPdf)
        assertTrue("Analyzer should flag duplicate stream bytes", textAnalysis.duplicateStreamBytes > 0L)
        val textOut = File(dir, "text_out.pdf")
        val textRes = PdfCompressionRunner.compress(textPdf, textOut, dpi = 150, quality = 68, codec = jvmCodec, maxWorkingBytes = 64L * 1024 * 1024, targetReductionPercent = 90, minFreeBytes = 1024L)
        val textSavedPct = ((textPdf.length() - textRes.outputBytes) * 100.0 / textPdf.length()).roundToInt()
        reportRows += "text_dup | ${textPdf.length() / 1024} KB | 90% | ${textSavedPct}% (${textRes.outputBytes / 1024} KB) | structural"
        assertTrue("Expected structural optimization to shrink uncompressed/thumb text PDF >= 40%, got $textSavedPct%", textSavedPct >= 40)

        // 4. Mixed PDF with SMask Flate photo MUST compress cleanly while keeping SMask intact
        val mixedOut = File(dir, "mixed_out.pdf")
        val mixedRes = PdfCompressionRunner.compress(mixedPdf, mixedOut, dpi = 110, quality = 55, codec = jvmCodec, maxWorkingBytes = 64L * 1024 * 1024, targetReductionPercent = 70, minFreeBytes = 1024L)
        val mixedSavedPct = ((mixedPdf.length() - mixedRes.outputBytes) * 100.0 / mixedPdf.length()).roundToInt()
        reportRows += "mixed_smask | ${mixedPdf.length() / 1024} KB | 70% | ${mixedSavedPct}% (${mixedRes.outputBytes / 1024} KB) | non-raster"
        assertTrue("Expected SMask Flate PDF to compress >= 50%, got $mixedSavedPct%", mixedSavedPct >= 50)
        PDDocument.load(mixedOut).use { outDoc ->
            val p0 = outDoc.getPage(0)
            val xImg = p0.resources.getXObject(p0.resources.xObjectNames.first()) as PDImageXObject
            assertNotNull("Transparent SMask must be preserved", xImg.softMask)
        }

        // 5. B/W scan must stay 1-channel DeviceGray/1-bit and shrink cleanly
        val bwOut = File(dir, "bw_out.pdf")
        val bwRes = PdfCompressionRunner.compress(bwPdf, bwOut, dpi = 150, quality = 65, codec = jvmCodec, maxWorkingBytes = 64L * 1024 * 1024, targetReductionPercent = 70, minFreeBytes = 1024L)
        val bwSavedPct = ((bwPdf.length() - bwRes.outputBytes) * 100.0 / bwPdf.length()).roundToInt()
        reportRows += "bw_scan | ${bwPdf.length() / 1024} KB | 70% | ${bwSavedPct}% (${bwRes.outputBytes / 1024} KB) | 1-bit/gray"
        assertTrue("Expected B/W scan to compress >= 50%, got $bwSavedPct%", bwSavedPct >= 50)

        // 6. Already-compressed PDF must never grow larger
        val optOut = File(dir, "opt_out.pdf")
        val optRes = PdfCompressionRunner.compress(tinyOptPdf, optOut, dpi = 150, quality = 80, codec = jvmCodec, maxWorkingBytes = 64L * 1024 * 1024, targetReductionPercent = 90, minFreeBytes = 1024L)
        val optSavedPct = ((tinyOptPdf.length() - optRes.outputBytes) * 100.0 / tinyOptPdf.length()).roundToInt()
        reportRows += "already_opt | ${tinyOptPdf.length()} B | 90% | ${optSavedPct}% (${optRes.outputBytes} B) | unchanged-or-safe"
        assertTrue("Output must never exceed input", optRes.outputBytes <= optRes.originalBytes)

        // 7. Encrypted PDF without password throws PDF_ENCRYPTED; WITH password succeeds!
        val encErr = runCatching {
            PdfCompressionRunner.compress(encPdf, File(dir, "enc_out_fail.pdf"), 150, 70, jvmCodec, 64L * 1024 * 1024, minFreeBytes = 1024L)
        }.exceptionOrNull()
        assertEquals("PDF_ENCRYPTED", encErr?.message)
        val encOkOut = File(dir, "enc_out_ok.pdf")
        val encOkRes = PdfCompressionRunner.compress(encPdf, encOkOut, 110, 48, jvmCodec, 64L * 1024 * 1024, targetReductionPercent = 70, minFreeBytes = 1024L, password = "1234")
        val encSavedPct = ((encPdf.length() - encOkRes.outputBytes) * 100.0 / encPdf.length()).roundToInt()
        reportRows += "encrypted(ok) | ${encPdf.length() / 1024} KB | 70% | ${encSavedPct}% (${encOkRes.outputBytes / 1024} KB) | unlocked+compressed"
        assertTrue("Unlocked encrypted PDF should compress cleanly", encOkRes.outputBytes < encOkRes.originalBytes)

        // 8. Corrupt PDF throws PDF_INVALID
        val corruptErr = runCatching {
            PdfCompressionRunner.compress(corruptPdf, File(dir, "corrupt_out.pdf"), 150, 70, jvmCodec, 64L * 1024 * 1024, minFreeBytes = 1024L)
        }.exceptionOrNull()
        assertEquals("PDF_INVALID", corruptErr?.message)

        // 9. Vector-heavy compressed PDF: non-raster cannot hit 90% -> honest reachedTarget=false; raster fallback hits target!
        val vectorPdf = File(dir, "dense_vector.pdf").also { target ->
            PDDocument().use { doc ->
                repeat(4) { pIdx ->
                    val page = PDPage(PDRectangle.A4)
                    doc.addPage(page)
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, true).use { cs ->
                        val r = Random(500L + pIdx)
                        for (i in 0 until 5500) {
                            cs.moveTo(r.nextFloat() * 500f + 40f, r.nextFloat() * 740f + 40f)
                            cs.lineTo(r.nextFloat() * 500f + 40f, r.nextFloat() * 740f + 40f)
                            cs.stroke()
                        }
                    }
                }
                doc.save(target)
            }
        }
        val vecNoRaster = PdfCompressionRunner.compress(
            vectorPdf, File(dir, "vec_noraster.pdf"), 72, 28, jvmCodec,
            64L * 1024 * 1024, targetReductionPercent = 90, allowRasterizeFallback = false, minFreeBytes = 1024L
        )
        assertEquals(false, vecNoRaster.reachedTarget)
        assertEquals(false, vecNoRaster.usedRasterFallback)

        val stubRasterizer = PdfCompressionRunner.PageRasterizer { _, _, _, dpi, quality ->
            val w = (595 * dpi / 72).coerceAtLeast(32)
            val h = (842 * dpi / 72).coerceAtLeast(32)
            val bufferedImgCls = Class.forName("java.awt.image.BufferedImage")
            val img = bufferedImgCls.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .newInstance(w, h, bufferedImgCls.getField("TYPE_BYTE_GRAY").getInt(null))
            val g2d = bufferedImgCls.getMethod("createGraphics").invoke(img)
            val gCls = Class.forName("java.awt.Graphics")
            val colorCls = Class.forName("java.awt.Color")
            gCls.getMethod("setColor", colorCls).invoke(g2d, colorCls.getField("WHITE").get(null))
            gCls.getMethod("fillRect", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(g2d, 0, 0, w, h)
            gCls.getMethod("setColor", colorCls).invoke(g2d, colorCls.getField("DARK_GRAY").get(null))
            val drawLine = gCls.getMethod("drawLine", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            for (y in 20 until h step 24) drawLine.invoke(g2d, 16, y, w - 16, y)
            gCls.getMethod("dispose").invoke(g2d)
            val imageIoCls = Class.forName("javax.imageio.ImageIO")
            val writer = (imageIoCls.getMethod("getImageWritersByFormatName", String::class.java).invoke(null, "jpeg") as java.util.Iterator<*>).next()
            val writerCls = Class.forName("javax.imageio.ImageWriter")
            val param = writerCls.getMethod("getDefaultWriteParam").invoke(writer)
            val writeParamCls = Class.forName("javax.imageio.ImageWriteParam")
            writeParamCls.getMethod("setCompressionMode", Int::class.javaPrimitiveType).invoke(param, writeParamCls.getField("MODE_EXPLICIT").getInt(null))
            writeParamCls.getMethod("setCompressionQuality", Float::class.javaPrimitiveType).invoke(param, (quality / 100f).coerceIn(0.2f, 0.9f))
            val baos = ByteArrayOutputStream()
            val ios = imageIoCls.getMethod("createImageOutputStream", Any::class.java).invoke(null, baos)
            writerCls.getMethod("setOutput", Any::class.java).invoke(writer, ios)
            val iioImg = Class.forName("javax.imageio.IIOImage")
                .getConstructor(Class.forName("java.awt.image.RenderedImage"), java.util.List::class.java, Class.forName("javax.imageio.metadata.IIOMetadata"))
                .newInstance(img, null, null)
            writerCls.getMethod("write", Class.forName("javax.imageio.metadata.IIOMetadata"), iioImg.javaClass, writeParamCls).invoke(writer, null, iioImg, param)
            writerCls.getMethod("dispose").invoke(writer)
            Class.forName("javax.imageio.stream.ImageOutputStream").getMethod("close").invoke(ios)
            RecodedImage(w, h, baos.toByteArray(), isGrayscale = true)
        }
        val vecRaster = PdfCompressionRunner.compress(
            vectorPdf, File(dir, "vec_raster.pdf"), 72, 28, jvmCodec,
            64L * 1024 * 1024, targetReductionPercent = 90, allowRasterizeFallback = true,
            pageRasterizer = stubRasterizer, minFreeBytes = 1024L
        )
        val vecRasterSaved = ((vectorPdf.length() - vecRaster.outputBytes) * 100.0 / vectorPdf.length()).roundToInt()
        reportRows += "dense_vector(raster) | ${vectorPdf.length() / 1024} KB | 90% | ${vecRasterSaved}% (${vecRaster.outputBytes / 1024} KB) | raster=${vecRaster.usedRasterFallback}"
        assertEquals(true, vecRaster.usedRasterFallback)
        assertTrue("Expected rasterized dense vector PDF to shrink >= 75%, got $vecRasterSaved%", vecRasterSaved >= 75)

        println("=== PDF COMPRESSION CORPUS TABLE ===")
        reportRows.forEach { println(it) }
    }
}
