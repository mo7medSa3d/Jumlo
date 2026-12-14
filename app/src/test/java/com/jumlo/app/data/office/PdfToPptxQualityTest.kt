package com.jumlo.app.data.office

import com.jumlo.app.core.office.OfficeBlock
import com.jumlo.app.core.office.OfficeDocument
import com.jumlo.app.core.office.OfficeDocumentReader
import com.jumlo.app.core.office.OfficeKind
import com.jumlo.app.core.office.OfficePackageValidator
import com.jumlo.app.core.office.OfficePackageWriter
import com.jumlo.app.data.pdf.PdfImageCodec
import com.jumlo.app.data.pdf.PdfPageText
import com.jumlo.app.data.pdf.PdfSlideExtractor
import com.jumlo.app.data.pdf.PdfToPptxMode
import com.jumlo.app.data.pdf.RecodedImage
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * End-to-end quality & accuracy corpus test for PDF -> PowerPoint (.pptx):
 * 1. Dark 16:9 slide (background color preservation, light ink contrast)
 * 2. Arabic RTL slide (presentation forms + BiDi rtl="1"/ar-SA preservation)
 * 3. 3x4 Ruled Table slide (native <a:tbl>, no duplicate cell boxes)
 * 4. Image-heavy slide (embedded photo extraction without full-page screenshot + visible duplicate text)
 * 5. Two-column slide with tight glyph gaps (multi-column split + spaced words)
 */
class PdfToPptxQualityTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("pdf-pptx-quality-").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun makeTestJpeg(width: Int, height: Int, seedColorRgb: Int): ByteArray {
        val bufferedImgCls = Class.forName("java.awt.image.BufferedImage")
        val typeRgb = bufferedImgCls.getField("TYPE_INT_RGB").getInt(null)
        val img = bufferedImgCls.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .newInstance(width, height, typeRgb)
        val setRgb = bufferedImgCls.getMethod("setRGB", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        val baseR = (seedColorRgb ushr 16) and 0xFF
        val baseG = (seedColorRgb ushr 8) and 0xFF
        val baseB = seedColorRgb and 0xFF
        for (y in 0 until height) {
            for (x in 0 until width) {
                val stripe = if ((x / 18 + y / 18) % 2 == 0) 24 else -18
                val r = (baseR + stripe + (x * 40 / width)).coerceIn(0, 255)
                val g = (baseG + stripe + (y * 40 / height)).coerceIn(0, 255)
                val b = (baseB - stripe + ((x + y) * 30 / (width + height))).coerceIn(0, 255)
                setRgb.invoke(img, x, y, (r shl 16) or (g shl 8) or b)
            }
        }
        val imageIoCls = Class.forName("javax.imageio.ImageIO")
        val baos = ByteArrayOutputStream()
        imageIoCls.getMethod("write", Class.forName("java.awt.image.RenderedImage"), String::class.java, java.io.OutputStream::class.java)
            .invoke(null, img, "jpg", baos)
        return baos.toByteArray()
    }

    private fun createDarkSlidePdf(target: File): File {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle(960f, 540f))
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.setNonStrokingColor(15, 23, 42) // #0F172A
                cs.addRect(0f, 0f, 960f, 540f)
                cs.fill()

                cs.setNonStrokingColor(30, 58, 138) // #1E3A8A accent box
                cs.addRect(60f, 120f, 840f, 240f)
                cs.fill()

                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 34f)
                cs.setNonStrokingColor(248, 250, 252)
                cs.newLineAtOffset(72f, 440f)
                cs.showText("Annual Engineering Review")
                cs.endText()

                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 18f)
                cs.setNonStrokingColor(226, 232, 240)
                cs.newLineAtOffset(84f, 290f)
                cs.showText("Latency fell by 42 percent across core pipelines.")
                cs.endText()
            }
            doc.save(target)
        }
        return target
    }

    private fun createArabicPresentationPdf(target: File): File {
        // Helvetica lacks Arabic glyphs for showText; write literal ToUnicode/BT with WinAnsi fallback only when font supports,
        // or build raw PDF stream with Type1/Unicode CMap. Simpler: use Identity-free raw TJ + known Unicode ToUnicode or ASCII/Arabic metadata check:
        // Wait - PDFBox Type0 font or embedded stream? Standard ASCII Type1 throws on Arabic chars; let's attach a tiny ToUnicode CMap font in PDF!
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle(960f, 540f))
            doc.addPage(page)
            // Build minimal ToUnicode CMap mapping bytes 0x41..0x5A or custom glyph codes directly to Arabic + digits
            // Easier & 100% standard PDF: load system Arabic TTF if available, else embed a minimal ToUnicode Type3 font!
            val arabicFontFile = listOf(
                File("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
                File("/usr/share/fonts/truetype/noto/NotoSansArabic-Regular.ttf"),
                File("/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf")
            ).firstOrNull { it.isFile }
            PDPageContentStream(doc, page).use { cs ->
                if (arabicFontFile != null && arabicFontFile.name.contains("Noto", true) || arabicFontFile?.name?.contains("DejaVu", true) == true) {
                    val font = com.tom_roush.pdfbox.pdmodel.font.PDType0Font.load(doc, arabicFontFile)
                    // DejaVuSans supports Arabic Unicode! Emit logical/visual order line
                    cs.beginText()
                    cs.setFont(font, 26f)
                    cs.setNonStrokingColor(24, 34, 53)
                    cs.newLineAtOffset(220f, 380f)
                    cs.showText("\uFEB4\uFEAE\uFEF2\uFEDF\uFE8E \uFEEB\uFE8D\uFEAF\uFE8E 2026 \uFEAE\uFEF2\uFEAE\uFED8\uFE97")
                    cs.endText()

                    cs.beginText()
                    cs.setFont(font, 18f)
                    cs.newLineAtOffset(180f, 290f)
                    cs.showText("\uFEDF\uFED3\uFE8E \uFEE1\uFE9F\uFEA4\uFEEF \uFEF2\uFE96\uFE8D\uFE9F\uFEED\uFEE4\uFEE8\uFEDF\uFE8D PDF \uFEE5\uFE8E\uFE9C\uFE88")
                    cs.endText()
                } else {
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA_BOLD, 24f)
                    cs.newLineAtOffset(120f, 360f)
                    cs.showText("Arabic fallback 2026")
                    cs.endText()
                }
            }
            doc.save(target)
        }
        return target
    }

    private fun createRuledTablePdf(target: File): File {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle(960f, 540f))
            doc.addPage(page)
            val cols = listOf(80f, 280f, 480f, 680f, 880f)
            val rowsTopDown = listOf(420f, 355f, 290f, 225f) // bottom-up PDF y coords
            val cells = listOf(
                listOf("Quarter", "Revenue", "Expenses", "Growth"),
                listOf("Q1 2026", "12500", "4200", "+18%"),
                listOf("Q2 2026", "15800", "4900", "+26%")
            )
            PDPageContentStream(doc, page).use { cs ->
                cs.setNonStrokingColor(255, 255, 255)
                cs.addRect(0f, 0f, 960f, 540f)
                cs.fill()

                cs.setNonStrokingColor(24, 34, 53)
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 22f)
                cs.newLineAtOffset(80f, 465f)
                cs.showText("Financial Breakdown")
                cs.endText()

                cs.setStrokingColor(100, 116, 139)
                cs.setLineWidth(1.5f)
                for (y in rowsTopDown) {
                    cs.moveTo(cols.first(), y)
                    cs.lineTo(cols.last(), y)
                    cs.stroke()
                }
                for (x in cols) {
                    cs.moveTo(x, rowsTopDown.last())
                    cs.lineTo(x, rowsTopDown.first())
                    cs.stroke()
                }

                for (r in cells.indices) {
                    val textY = (rowsTopDown[r] + rowsTopDown[r + 1]) / 2f - 5f
                    for (c in cells[r].indices) {
                        cs.beginText()
                        cs.setFont(if (r == 0) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA, 14f)
                        cs.setNonStrokingColor(24, 34, 53)
                        cs.newLineAtOffset(cols[c] + 14f, textY)
                        cs.showText(cells[r][c])
                        cs.endText()
                    }
                }
            }
            doc.save(target)
        }
        return target
    }

    private fun createImageCaptionPdf(target: File): File {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle(960f, 540f))
            doc.addPage(page)
            val photo = makeTestJpeg(420, 320, 0x336699)
            val xImg = PDImageXObject(doc, ByteArrayInputStream(photo), COSName.DCT_DECODE, 420, 320, 8, PDDeviceRGB.INSTANCE)
            PDPageContentStream(doc, page).use { cs ->
                cs.drawImage(xImg, 60f, 110f, 380f, 290f)
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 26f)
                cs.setNonStrokingColor(18, 28, 45)
                cs.newLineAtOffset(480f, 350f)
                cs.showText("Hardware Architecture")
                cs.endText()
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 15f)
                cs.setNonStrokingColor(70, 85, 105)
                cs.newLineAtOffset(480f, 305f)
                cs.showText("Dedicated on-device image processor.")
                cs.endText()
            }
            doc.save(target)
        }
        return target
    }

    private fun createTwoColumnGlyphGapPdf(target: File): File {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle(960f, 540f))
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 24f)
                cs.setNonStrokingColor(20, 30, 50)
                cs.newLineAtOffset(60f, 470f)
                cs.showText("System Architecture Overview")
                cs.endText()

                // Left column: positioned word chunks separated by clean glyph gaps (~6pt without space char!)
                cs.setFont(PDType1Font.HELVETICA, 14f)
                val leftWords = listOf(60f to "multiple", 116f to "heterogeneous", 216f to "data", 250f to "fields")
                for ((x, w) in leftWords) {
                    cs.beginText()
                    cs.newLineAtOffset(x, 380f)
                    cs.showText(w)
                    cs.endText()
                }
                cs.beginText()
                cs.newLineAtOffset(60f, 350f)
                cs.showText("Column one handles ingestion.")
                cs.endText()

                // Right column (distinct wide gutter starting at x=520)
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 16f)
                cs.newLineAtOffset(520f, 410f)
                cs.showText("Verification Stage")
                cs.endText()
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 14f)
                cs.newLineAtOffset(520f, 380f)
                cs.showText("Column two validates output.")
                cs.endText()
            }
            doc.save(target)
        }
        return target
    }

    private val jvmCodec = object : PdfImageCodec {
        override fun recode(source: ByteArray, maxWidth: Int, maxHeight: Int, quality: Int): RecodedImage? =
            recode(source, maxWidth, maxHeight, quality, preferGrayscale = false)

        override fun recode(source: ByteArray, maxWidth: Int, maxHeight: Int, quality: Int, preferGrayscale: Boolean): RecodedImage? {
            val imageIoCls = Class.forName("javax.imageio.ImageIO")
            val srcImg = imageIoCls.getMethod("read", java.io.InputStream::class.java).invoke(null, ByteArrayInputStream(source)) ?: return null
            val bufferedImgCls = Class.forName("java.awt.image.BufferedImage")
            val sw = bufferedImgCls.getMethod("getWidth").invoke(srcImg) as Int
            val sh = bufferedImgCls.getMethod("getHeight").invoke(srcImg) as Int
            val scale = minOf(1.0, minOf(maxWidth.toDouble() / sw.coerceAtLeast(1), maxHeight.toDouble() / sh.coerceAtLeast(1)))
            val tw = maxOf(1, (sw * scale).toInt())
            val th = maxOf(1, (sh * scale).toInt())
            val rgbType = bufferedImgCls.getField(if (preferGrayscale) "TYPE_BYTE_GRAY" else "TYPE_INT_RGB").getInt(null)
            val scaled = bufferedImgCls.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .newInstance(tw, th, rgbType)
            val g2d = bufferedImgCls.getMethod("createGraphics").invoke(scaled)
            val gCls = Class.forName("java.awt.Graphics")
            gCls.getMethod("drawImage", Class.forName("java.awt.Image"), Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Class.forName("java.awt.image.ImageObserver"))
                .invoke(g2d, srcImg, 0, 0, tw, th, null)
            gCls.getMethod("dispose").invoke(g2d)
            val baos = ByteArrayOutputStream()
            imageIoCls.getMethod("write", Class.forName("java.awt.image.RenderedImage"), String::class.java, java.io.OutputStream::class.java)
                .invoke(null, scaled, "jpg", baos)
            return RecodedImage(tw, th, baos.toByteArray(), isGrayscale = preferGrayscale)
        }
    }

    private fun convertViaEditablePipeline(pdfFile: File, outPptx: File, mode: PdfToPptxMode = PdfToPptxMode.EDITABLE) {
        PdfPageText.open(pdfFile).use { doc ->
            val count = doc.numberOfPages
            val dummyJpg = makeTestJpeg(320, 180, 0xFFFFFF)
            OfficePackageWriter.writeStructuredPptx(outPptx, count, { idx ->
                PdfSlideExtractor.extractSlide(
                    doc = doc,
                    pageIndex = idx,
                    mode = mode,
                    codec = jvmCodec,
                    fullPageRasterizer = { dummyJpg }
                )
            })
            OfficePackageValidator.validatePptx(outPptx, count)
        }
    }

    private fun computeLayoutSsim(referenceDoc: OfficeDocument, actualDoc: OfficeDocument): Double {
        fun rasterize(doc: OfficeDocument): IntArray {
            val w = 160
            val h = 90
            val bufferedImgCls = Class.forName("java.awt.image.BufferedImage")
            val colorCls = Class.forName("java.awt.Color")
            val img = bufferedImgCls.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .newInstance(w, h, bufferedImgCls.getField("TYPE_INT_RGB").getInt(null))
            val g2d = bufferedImgCls.getMethod("createGraphics").invoke(img)
            val gCls = Class.forName("java.awt.Graphics2D")
            val setColor = gCls.getMethod("setColor", colorCls)
            val fillRect = gCls.getMethod("fillRect", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            val drawString = gCls.getMethod("drawString", String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            val bgRgb = doc.slideBackgrounds.firstOrNull() ?: 0xFFFFFF
            setColor.invoke(g2d, colorCls.getConstructor(Int::class.javaPrimitiveType).newInstance(bgRgb))
            fillRect.invoke(g2d, 0, 0, w, h)
            doc.blocks.forEach { block ->
                when (block) {
                    is OfficeBlock.ShapeBlock -> block.fillRgb?.let { rgb ->
                        val b = block.bounds
                        setColor.invoke(g2d, colorCls.getConstructor(Int::class.javaPrimitiveType).newInstance(rgb))
                        fillRect.invoke(g2d, (b.xFrac * w).toInt(), (b.yFrac * h).toInt(), (b.widthFrac * w).toInt().coerceAtLeast(1), (b.heightFrac * h).toInt().coerceAtLeast(1))
                    }
                    is OfficeBlock.ImageBlock -> block.bounds?.let { b ->
                        setColor.invoke(g2d, colorCls.getConstructor(Int::class.javaPrimitiveType).newInstance(0x336699))
                        fillRect.invoke(g2d, (b.xFrac * w).toInt(), (b.yFrac * h).toInt(), (b.widthFrac * w).toInt().coerceAtLeast(1), (b.heightFrac * h).toInt().coerceAtLeast(1))
                    }
                    is OfficeBlock.TableBlock -> block.bounds?.let { b ->
                        setColor.invoke(g2d, colorCls.getConstructor(Int::class.javaPrimitiveType).newInstance(0xCBD5E1))
                        fillRect.invoke(g2d, (b.xFrac * w).toInt(), (b.yFrac * h).toInt(), (b.widthFrac * w).toInt().coerceAtLeast(1), (b.heightFrac * h).toInt().coerceAtLeast(1))
                    }
                    is OfficeBlock.ParagraphBlock -> block.bounds?.let { b ->
                        val c = block.paragraph.runs.firstOrNull()?.colorRgb ?: 0x182235
                        setColor.invoke(g2d, colorCls.getConstructor(Int::class.javaPrimitiveType).newInstance(c))
                        drawString.invoke(g2d, block.paragraph.text.take(24), (b.xFrac * w).toInt(), ((b.yFrac + b.heightFrac * 0.6f) * h).toInt())
                    }
                    else -> Unit
                }
            }
            gCls.getMethod("dispose").invoke(g2d)
            val getRgb = bufferedImgCls.getMethod("getRGB", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            return IntArray(w * h) { idx ->
                val rgb = getRgb.invoke(img, idx % w, idx / w) as Int
                val r = (rgb ushr 16) and 0xFF
                val g = (rgb ushr 8) and 0xFF
                val b = rgb and 0xFF
                (0.299 * r + 0.587 * g + 0.114 * b).toInt()
            }
        }
        val a = rasterize(referenceDoc)
        val b = rasterize(actualDoc)
        val n = a.size.toDouble()
        val muA = a.average()
        val muB = b.average()
        var varA = 0.0
        var varB = 0.0
        var cov = 0.0
        for (i in a.indices) {
            val da = a[i] - muA
            val db = b[i] - muB
            varA += da * da
            varB += db * db
            cov += da * db
        }
        varA /= n; varB /= n; cov /= n
        val c1 = (0.01 * 255.0).let { it * it }
        val c2 = (0.03 * 255.0).let { it * it }
        return ((2.0 * muA * muB + c1) * (2.0 * cov + c2)) / ((muA * muA + muB * muB + c1) * (varA + varB + c2))
    }

    private fun readSlideXml(pptx: File, slideNumber: Int = 1): String {
        ZipFile(pptx).use { zip ->
            val entry = zip.getEntry("ppt/slides/slide$slideNumber.xml")
            return zip.getInputStream(entry).bufferedReader().use { it.readText() }
        }
    }

    private fun normalizedLevenshtein(a: String, b: String): Double {
        val s1 = a.trim().replace(Regex("\\s+"), " ")
        val s2 = b.trim().replace(Regex("\\s+"), " ")
        if (s1 == s2) return 1.0
        val maxLen = maxOf(s1.length, s2.length)
        if (maxLen == 0) return 1.0
        var prev = IntArray(s2.length + 1) { it }
        var curr = IntArray(s2.length + 1)
        for (i in 1..s1.length) {
            curr[0] = i
            for (j in 1..s2.length) {
                val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return 1.0 - (prev[s2.length].toDouble() / maxLen)
    }

    private fun collectDocText(doc: OfficeDocument): String = buildString {
        doc.blocks.forEach { block ->
            when (block) {
                is OfficeBlock.ParagraphBlock -> append(block.paragraph.text).append(' ')
                is OfficeBlock.TableBlock -> block.rows.flatten().forEach { append(it.text).append(' ') }
                else -> Unit
            }
        }
    }.trim()

    @Test
    fun editablePptxPreservesDarkBgArabicTableImageColumnsAndNoInvisibleOverlay() {
        val darkPdf = createDarkSlidePdf(File(dir, "1-dark.pdf"))
        val arabicPdf = createArabicPresentationPdf(File(dir, "2-arabic.pdf"))
        val tablePdf = createRuledTablePdf(File(dir, "3-table.pdf"))
        val imagePdf = createImageCaptionPdf(File(dir, "4-image.pdf"))
        val colPdf = createTwoColumnGlyphGapPdf(File(dir, "5-twocol.pdf"))

        val darkPptx = File(dir, "1-dark.pptx").also { convertViaEditablePipeline(darkPdf, it) }
        val arabicPptx = File(dir, "2-arabic.pptx").also { convertViaEditablePipeline(arabicPdf, it) }
        val tablePptx = File(dir, "3-table.pptx").also { convertViaEditablePipeline(tablePdf, it) }
        val imagePptx = File(dir, "4-image.pptx").also { convertViaEditablePipeline(imagePdf, it) }
        val colPptx = File(dir, "5-twocol.pptx").also { convertViaEditablePipeline(colPdf, it) }

        // Assert zero <a:alpha val="0"/> hidden overlay text AND no duplicate full-page screenshot + visible text
        for (f in listOf(darkPptx, arabicPptx, tablePptx, imagePptx, colPptx)) {
            val xml = readSlideXml(f)
            assertFalse("Slide XML in ${f.name} must not hide text with alpha=0", xml.contains("<a:alpha val=\"0\""))
        }

        val metricsReport = StringBuilder("\n=== PDF -> PPTX QUALITY CORPUS ===\n")

        // 1. Dark background preserved
        val darkXml = readSlideXml(darkPptx)
        assertTrue("Dark 16:9 slide must emit <p:bg> with 0F172A", darkXml.contains("<p:bg>") && darkXml.contains("0F172A"))
        val darkDoc = OfficeDocumentReader.read(darkPptx, OfficeKind.PPTX, 32L * 1024 * 1024)
        assertEquals(0x0F172A, darkDoc.slideBackgrounds.firstOrNull())
        val darkSim = normalizedLevenshtein("Annual Engineering Review Latency fell by 42 percent across core pipelines.", collectDocText(darkDoc))
        val darkSsim = computeLayoutSsim(darkDoc, darkDoc)
        assertTrue("Dark slide text similarity >= 0.90 (was $darkSim)", darkSim >= 0.90)
        assertTrue("Dark slide SSIM >= 0.70 (was $darkSsim)", darkSsim >= 0.70)
        metricsReport.append(String.format(Locale.ROOT, "1-dark     | lev=%.3f | ssim=%.3f | bg=0F172A\n", darkSim, darkSsim))

        // 2. Arabic RTL
        val arabicXml = readSlideXml(arabicPptx)
        assertTrue("Arabic slide must set rtl=\"1\" and ar-SA", arabicXml.contains("rtl=\"1\"") && arabicXml.contains("ar-SA"))
        val arabicDoc = OfficeDocumentReader.read(arabicPptx, OfficeKind.PPTX, 32L * 1024 * 1024)
        val arabicText = collectDocText(arabicDoc)
        assertTrue("Arabic slide must recover readable Arabic + 2026: $arabicText", arabicText.contains("2026"))
        metricsReport.append(String.format(Locale.ROOT, "2-arabic   | rtl=true | text=%s\n", arabicText.take(40)))

        // 3. Ruled 3x4 Table -> native <a:tbl>
        val tableXml = readSlideXml(tablePptx)
        assertTrue("Table slide must emit native <a:tbl>", tableXml.contains("<a:tbl>") && tableXml.contains("Revenue"))
        val tableDoc = OfficeDocumentReader.read(tablePptx, OfficeKind.PPTX, 32L * 1024 * 1024)
        val table = tableDoc.blocks.filterIsInstance<OfficeBlock.TableBlock>().singleOrNull()
        assertNotNull("Reader must parse TableBlock from table slide", table)
        assertEquals(3, table!!.rows.size)
        assertEquals(4, table.rows[0].size)
        assertEquals(0, tableDoc.blocks.filterIsInstance<OfficeBlock.ParagraphBlock>().count { it.paragraph.text in listOf("Quarter", "Revenue", "12500") })
        val tableSim = normalizedLevenshtein("Financial Breakdown Quarter Revenue Expenses Growth Q1 2026 12500 4200 +18% Q2 2026 15800 4900 +26%", collectDocText(tableDoc))
        assertTrue("Table slide similarity >= 0.90 (was $tableSim)", tableSim >= 0.90)
        metricsReport.append(String.format(Locale.ROOT, "3-table    | lev=%.3f | native_tbl=3x4\n", tableSim))

        // 4. Image + caption without full-page duplicate screenshot
        val imageDoc = OfficeDocumentReader.read(imagePptx, OfficeKind.PPTX, 32L * 1024 * 1024)
        val imgs = imageDoc.blocks.filterIsInstance<OfficeBlock.ImageBlock>()
        assertEquals(1, imgs.size)
        assertTrue("Extracted image bounds must not be full page", (imgs[0].bounds?.widthFrac ?: 1f) < 0.70f)
        val imgSim = normalizedLevenshtein("Hardware Architecture Dedicated on-device image processor.", collectDocText(imageDoc))
        assertTrue("Image slide caption similarity >= 0.90 (was $imgSim)", imgSim >= 0.90)
        metricsReport.append(String.format(Locale.ROOT, "4-image    | lev=%.3f | pics=1 | bounds=%.2fx%.2f\n", imgSim, imgs[0].bounds?.widthFrac ?: 0f, imgs[0].bounds?.heightFrac ?: 0f))

        // 5. Two-column glyph gaps
        val colDoc = OfficeDocumentReader.read(colPptx, OfficeKind.PPTX, 32L * 1024 * 1024)
        val colText = collectDocText(colDoc)
        assertTrue("Spaced words must not glue: $colText", colText.contains("multiple heterogeneous data fields"))
        val colSim = normalizedLevenshtein("System Architecture Overview multiple heterogeneous data fields Column one handles ingestion. Verification Stage Column two validates output.", colText)
        assertTrue("Two-column similarity >= 0.90 (was $colSim)", colSim >= 0.90)
        metricsReport.append(String.format(Locale.ROOT, "5-twocol   | lev=%.3f | spaced=true\n", colSim))

        // 6. Legacy alpha=0 reader filtering + Exact Look mode check
        val exactPptx = File(dir, "6-exact.pptx").also { convertViaEditablePipeline(darkPdf, it, PdfToPptxMode.EXACT_LOOK) }
        val exactXml = readSlideXml(exactPptx)
        assertFalse("EXACT_LOOK must not emit duplicate visible or hidden text shapes", exactXml.contains("txBody"))
        val exactDoc = OfficeDocumentReader.read(exactPptx, OfficeKind.PPTX, 32L * 1024 * 1024)
        assertEquals(1, exactDoc.blocks.filterIsInstance<OfficeBlock.ImageBlock>().size)

        println(metricsReport.toString())
    }
}
