package com.jumlo.app.core.office

import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** A single rendered PDF page. The producer releases each page after the writer consumes it. */
data class OfficeSlide(val widthPt: Double, val heightPt: Double, val jpeg: ByteArray, val text: String)

/** Normalized 0..1 box on a PDF/PPTX slide (top-left origin). */
data class EditableSlideBounds(
    val xFrac: Double,
    val yFrac: Double,
    val widthFrac: Double,
    val heightFrac: Double
)

data class EditableSlideRun(
    val text: String,
    val fontSizePt: Double = 14.0,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val colorRgb: Int = 0x182235,
    val isRtl: Boolean = false
)

data class EditableSlideParagraph(
    val runs: List<EditableSlideRun>,
    val align: String = "left",
    val rtl: Boolean = false
)

data class EditableSlideTextBox(
    val bounds: EditableSlideBounds,
    val paragraphs: List<EditableSlideParagraph>
)

data class EditableSlideShape(
    val bounds: EditableSlideBounds,
    val fillRgb: Int? = null,
    val strokeRgb: Int? = null,
    val strokeWidthPt: Double = 1.0,
    val roundRect: Boolean = false
)

data class EditableSlideImage(
    val bounds: EditableSlideBounds,
    val bytes: ByteArray,
    val extension: String = "jpg"
)

data class EditableSlideTableCell(
    val text: String,
    val bold: Boolean = false,
    val colorRgb: Int = 0x182235,
    val fillRgb: Int? = null,
    val align: String = "left",
    val rtl: Boolean = false,
    val fontSizePt: Double = 12.0,
    val colSpan: Int = 1
)

data class EditableSlideTable(
    val bounds: EditableSlideBounds,
    val colWidthFracs: List<Double>,
    val rowHeightFracs: List<Double>,
    val rows: List<List<EditableSlideTableCell>>,
    val borderRgb: Int = 0x94A3B8,
    val borderWidthPt: Double = 1.0,
    val headerRow: Boolean = true
)

data class EditableOfficeSlide(
    val widthPt: Double,
    val heightPt: Double,
    val backgroundRgb: Int? = null,
    val shapes: List<EditableSlideShape> = emptyList(),
    val images: List<EditableSlideImage> = emptyList(),
    val tables: List<EditableSlideTable> = emptyList(),
    val textBoxes: List<EditableSlideTextBox> = emptyList(),
    val fallbackFullPageImage: ByteArray? = null,
    val fallbackImageExtension: String = "jpg",
    val confidence: Double = 1.0
)

/**
 * Small, streaming OOXML implementation. No Android, PDF parser or Office SDK types cross this seam.
 * Callers supply one PDF page at a time; images are never retained for the whole presentation.
 * Complex PDF layout cannot be reconstructed as editable Word tables or PowerPoint shapes.
 */
object OfficePackageWriter {
    const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val PPTX_MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    const val MAX_PAGES = 10_000
    const val MAX_PAGE_TEXT = 1_000_000
    private const val WIDESCREEN_WIDTH_EMU = 12_192_000L
    private const val WIDESCREEN_HEIGHT_EMU = 6_858_000L
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val P = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PACKAGE_REL = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val CONTENT = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    private val BLANK_LINE_SPLIT = Regex("\n[\\t ]*\n+")
    private val LTR_RUN_REGEX = Regex("[A-Za-z0-9]+(?:[._:/@+%\\- ][A-Za-z0-9]+)*")

    fun writeDocx(destination: File, pageCount: Int, pageText: (Int) -> String, checkCancel: () -> Unit = {}) {
        writeStructuredDocx(destination, pageCount, { OfficeTextPage.fromPlainText(pageText(it)) }, checkCancel)
    }

    fun writeStructuredDocx(destination: File, pageCount: Int, page: (Int) -> OfficeTextPage, checkCancel: () -> Unit = {}) {
        require(pageCount in 1..MAX_PAGES) { "OFFICE_PAGE_LIMIT" }
        publishPackage(destination, checkCancel, { OfficePackageValidator.validateDocx(it, pageCount, checkCancel) }) { zip ->
            zip.xml("[Content_Types].xml", "<Types xmlns=\"$CONTENT\">${defaults()}<Default Extension=\"jpg\" ContentType=\"image/jpeg\"/>" +
                override("/word/document.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml") +
                override("/word/styles.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml") + "</Types>")
            zip.xml("_rels/.rels", relationships(listOf(Triple("rId1", "officeDocument", "word/document.xml"))))
            zip.xml("word/styles.xml", """<w:styles xmlns:w="$W"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:cs="Arial"/><w:sz w:val="22"/><w:szCs w:val="22"/><w:lang w:val="en-US" w:bidi="ar-SA"/></w:rPr></w:rPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:pPr><w:spacing w:after="160"/></w:pPr></w:style>${headingStyles()}</w:styles>""")
            val docRels = mutableListOf(Triple("rId1", "styles", "styles.xml"))
            val docXml = StringBuilder()
            val wp = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
            val pic = "http://schemas.openxmlformats.org/drawingml/2006/picture"
            docXml.append("$HEADER<w:document xmlns:w=\"$W\" xmlns:r=\"$R\" xmlns:wp=\"$wp\" xmlns:a=\"$A\" xmlns:pic=\"$pic\"><w:body>")
            var hasContent = false
            var imgId = 1
            for (index in 0 until pageCount) {
                checkCancel()
                val current = page(index)
                require(current.paragraphs.size <= MAX_PAGE_TEXT && current.paragraphs.sumOf { it.text.length.toLong() } <= MAX_PAGE_TEXT) { "OFFICE_TEXT_BUDGET_EXCEEDED" }
                val validJpeg = current.pageImageJpeg?.takeIf { it.size >= 4 && it[0] == 0xff.toByte() && it[1] == 0xd8.toByte() }
                hasContent = hasContent || !current.isBlank || validJpeg != null
                if (index > 0) docXml.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
                current.paragraphs.forEach { paragraph ->
                    checkCancel()
                    require(paragraph.headingLevel in 0..3) { "OFFICE_VERIFY_FAILED" }
                    val rtl = containsRtl(paragraph.text)
                    val properties = (if (paragraph.headingLevel > 0) "<w:pStyle w:val=\"Heading${paragraph.headingLevel}\"/>" else "") +
                        (if (rtl) "<w:bidi/><w:jc w:val=\"right\"/>" else "")
                    docXml.append("<w:p>" + if (properties.isNotEmpty()) "<w:pPr>$properties</w:pPr>" else "")
                    paragraph.text.split('\n').forEachIndexed { line, value ->
                        if (line > 0) docXml.append("<w:r><w:br/></w:r>")
                        if (rtl) {
                            splitBidiRuns(value).forEach { (segment, isLtrRun) ->
                                val runProps = if (isLtrRun) {
                                    "<w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Arial\"/><w:rtl w:val=\"0\"/><w:lang w:val=\"en-US\"/></w:rPr>"
                                } else {
                                    "<w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Arial\"/><w:rtl/><w:lang w:bidi=\"ar-SA\"/></w:rPr>"
                                }
                                docXml.append("<w:r>$runProps<w:t xml:space=\"preserve\">${escape(segment, stripIllegal = true)}</w:t></w:r>")
                            }
                        } else {
                            docXml.append("<w:r><w:t xml:space=\"preserve\">${escape(value, stripIllegal = true)}</w:t></w:r>")
                        }
                    }
                    docXml.append("</w:p>")
                }
                if (validJpeg != null) {
                    val relId = "rIdImg$imgId"
                    val mediaName = "media/page$imgId.jpg"
                    docRels += Triple(relId, "image", mediaName)
                    zip.putNextEntry(ZipEntry("word/$mediaName"))
                    zip.write(validJpeg)
                    zip.closeEntry()
                    val maxW = 6_650_000L // ~7.27 in (A4 width minus margins)
                    val maxH = 8_600_000L
                    val srcW = current.imageWidthPt.takeIf { it.isFinite() && it > 0.0 } ?: 595.0
                    val srcH = current.imageHeightPt.takeIf { it.isFinite() && it > 0.0 } ?: 842.0
                    val scale = minOf(maxW / srcW, maxH / srcH)
                    val cx = (srcW * scale).toLong().coerceAtLeast(1L)
                    val cy = (srcH * scale).toLong().coerceAtLeast(1L)
                    docXml.append("<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$imgId\" name=\"Page ${index + 1}\"/><a:graphic><a:graphicData uri=\"$pic\"><pic:pic><pic:nvPicPr><pic:cNvPr id=\"$imgId\" name=\"page$imgId.jpg\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed=\"$relId\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
                    imgId++
                }
            }
            require(hasContent) { "OCR_NO_TEXT" }
            docXml.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"720\" w:right=\"720\" w:bottom=\"720\" w:left=\"720\" w:header=\"360\" w:footer=\"360\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>")
            zip.xml("word/_rels/document.xml.rels", relationships(docRels))
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.utf8(docXml.toString())
            zip.closeEntry()
        }
    }

    fun writePptx(destination: File, pageCount: Int, page: (Int) -> OfficeSlide, checkCancel: () -> Unit = {}) {
        writeStructuredPptx(
            destination = destination,
            pageCount = pageCount,
            page = { index ->
                val legacy = page(index)
                EditableOfficeSlide(
                    widthPt = legacy.widthPt,
                    heightPt = legacy.heightPt,
                    fallbackFullPageImage = legacy.jpeg,
                    fallbackImageExtension = "jpg",
                    confidence = 1.0
                )
            },
            checkCancel = checkCancel
        )
    }

    fun writeStructuredPptx(destination: File, pageCount: Int, page: (Int) -> EditableOfficeSlide, checkCancel: () -> Unit = {}) {
        require(pageCount in 1..MAX_PAGES) { "OFFICE_PAGE_LIMIT" }
        publishPackage(destination, checkCancel, { OfficePackageValidator.validatePptx(it, pageCount, checkCancel) }) { zip ->
            val types = buildString {
                append("<Types xmlns=\"$CONTENT\">${defaults()}<Default Extension=\"jpg\" ContentType=\"image/jpeg\"/><Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/><Default Extension=\"png\" ContentType=\"image/png\"/>")
                append(override("/ppt/presentation.xml", "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"))
                append(override("/ppt/presProps.xml", "application/vnd.openxmlformats-officedocument.presentationml.presProps+xml"))
                append(override("/ppt/slideMasters/slideMaster1.xml", "application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"))
                append(override("/ppt/slideLayouts/slideLayout1.xml", "application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"))
                append(override("/ppt/theme/theme1.xml", "application/vnd.openxmlformats-officedocument.theme+xml"))
                repeat(pageCount) { append(override("/ppt/slides/slide${it + 1}.xml", "application/vnd.openxmlformats-officedocument.presentationml.slide+xml")) }
                append("</Types>")
            }
            zip.xml("[Content_Types].xml", types)
            zip.xml("_rels/.rels", relationships(listOf(Triple("rId1", "officeDocument", "ppt/presentation.xml"))))
            zip.xml("ppt/presProps.xml", "<p:presentationPr xmlns:p=\"$P\"/>")
            zip.xml("ppt/theme/theme1.xml", theme())
            zip.xml("ppt/slideMasters/slideMaster1.xml", """<p:sldMaster xmlns:a="$A" xmlns:r="$R" xmlns:p="$P"><p:cSld><p:spTree>${group()}</p:spTree></p:cSld><p:clrMap accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" bg1="lt1" bg2="lt2" folHlink="folHlink" hlink="hlink" tx1="dk1" tx2="dk2"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle/><p:bodyStyle/><p:otherStyle/></p:txStyles></p:sldMaster>""")
            zip.xml("ppt/slideMasters/_rels/slideMaster1.xml.rels", relationships(listOf(
                Triple("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"), Triple("rId2", "theme", "../theme/theme1.xml"))))
            zip.xml("ppt/slideLayouts/slideLayout1.xml", """<p:sldLayout xmlns:a="$A" xmlns:r="$R" xmlns:p="$P" type="blank" preserve="1"><p:cSld name="Blank"><p:spTree>${group()}</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>""")
            zip.xml("ppt/slideLayouts/_rels/slideLayout1.xml.rels", relationships(listOf(Triple("rId1", "slideMaster", "../slideMasters/slideMaster1.xml"))))
            var canvasWidth = 0L
            var canvasHeight = 0L
            repeat(pageCount) { index ->
                checkCancel()
                val current = page(index)
                require(current.widthPt.isFinite() && current.heightPt.isFinite() && current.widthPt > 0 && current.heightPt > 0) { "INVALID_PDF_PAGE_GEOMETRY" }
                val totalChars = current.textBoxes.sumOf { box -> box.paragraphs.sumOf { p -> p.runs.sumOf { r -> r.text.length } } } +
                    current.tables.sumOf { t -> t.rows.sumOf { r -> r.sumOf { c -> c.text.length } } }
                require(totalChars <= MAX_PAGE_TEXT) { "OFFICE_TEXT_BUDGET_EXCEEDED" }
                if (index == 0) {
                    val aspect = current.widthPt / current.heightPt
                    if (current.widthPt > current.heightPt && aspect >= 1.5 && aspect <= 2.5) {
                        canvasWidth = WIDESCREEN_WIDTH_EMU
                        canvasHeight = WIDESCREEN_HEIGHT_EMU
                    } else {
                        val scale = 9_144_000.0 / maxOf(current.widthPt, current.heightPt)
                        canvasWidth = (current.widthPt * scale).toLong()
                        canvasHeight = (current.heightPt * scale).toLong()
                        require(minOf(canvasWidth, canvasHeight) >= 914_400) { "OFFICE_PAGE_ASPECT_UNSUPPORTED" }
                    }
                }
                val fit = minOf(canvasWidth / current.widthPt, canvasHeight / current.heightPt)
                val slideContentW = (current.widthPt * fit).toLong().coerceAtLeast(1)
                val slideContentH = (current.heightPt * fit).toLong().coerceAtLeast(1)
                val originX = (canvasWidth - slideContentW) / 2
                val originY = (canvasHeight - slideContentH) / 2

                fun mapBounds(b: EditableSlideBounds): LongArray {
                    val x = originX + (b.xFrac.coerceIn(0.0, 1.0) * slideContentW).toLong()
                    val y = originY + (b.yFrac.coerceIn(0.0, 1.0) * slideContentH).toLong()
                    val w = (b.widthFrac.coerceIn(0.002, 1.0) * slideContentW).toLong().coerceAtLeast(12_700L)
                    val h = (b.heightFrac.coerceIn(0.002, 1.0) * slideContentH).toLong().coerceAtLeast(12_700L)
                    return longArrayOf(x, y, w, h)
                }

                val slideRels = mutableListOf(Triple("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"))
                var relNum = 2
                var spId = 2
                val ptScaleToEmu = fit

                val fallback = current.fallbackFullPageImage
                val bodyXml = if (fallback != null) {
                    requireValidImageBytes(fallback, current.fallbackImageExtension)
                    val ext = if (current.fallbackImageExtension.lowercase(Locale.ROOT) == "png") "png" else "jpg"
                    val mediaName = "media/page${index + 1}.$ext"
                    val relId = "rId${relNum++}"
                    slideRels += Triple(relId, "image", "../$mediaName")
                    zip.putNextEntry(ZipEntry("ppt/$mediaName"))
                    zip.write(fallback)
                    zip.closeEntry()
                    """<p:pic><p:nvPicPr><p:cNvPr id="${spId++}" name="Slide ${index + 1}"/><p:cNvPicPr><a:picLocks noChangeAspect="1"/></p:cNvPicPr><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed="$relId"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr>${transform(originX, originY, slideContentW, slideContentH)}<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic>"""
                } else {
                    val parts = StringBuilder()
                    for (shape in current.shapes) {
                        val b = mapBounds(shape.bounds)
                        val prst = if (shape.roundRect) "roundRect" else "rect"
                        val fillXml = shape.fillRgb?.let { "<a:solidFill><a:srgbClr val=\"${rgbHex(it)}\"/></a:solidFill>" } ?: "<a:noFill/>"
                        val strokeXml = shape.strokeRgb?.let {
                            val wEmu = (shape.strokeWidthPt.coerceAtLeast(0.5) * 12700.0).toLong()
                            "<a:ln w=\"$wEmu\"><a:solidFill><a:srgbClr val=\"${rgbHex(it)}\"/></a:solidFill></a:ln>"
                        } ?: "<a:ln><a:noFill/></a:ln>"
                        parts.append("""<p:sp><p:nvSpPr><p:cNvPr id="${spId++}" name="Shape"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr>${transform(b[0], b[1], b[2], b[3])}<a:prstGeom prst="$prst"><a:avLst/></a:prstGeom>$fillXml$strokeXml</p:spPr></p:sp>""")
                    }
                    current.images.forEachIndexed { imgIdx, img ->
                        requireValidImageBytes(img.bytes, img.extension)
                        val ext = if (img.extension.lowercase(Locale.ROOT) == "png") "png" else "jpg"
                        val mediaName = "media/slide${index + 1}_img${imgIdx + 1}.$ext"
                        val relId = "rId${relNum++}"
                        slideRels += Triple(relId, "image", "../$mediaName")
                        zip.putNextEntry(ZipEntry("ppt/$mediaName"))
                        zip.write(img.bytes)
                        zip.closeEntry()
                        val b = mapBounds(img.bounds)
                        parts.append("""<p:pic><p:nvPicPr><p:cNvPr id="${spId++}" name="Image ${imgIdx + 1}"/><p:cNvPicPr><a:picLocks noChangeAspect="1"/></p:cNvPicPr><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed="$relId"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr>${transform(b[0], b[1], b[2], b[3])}<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic>""")
                    }
                    val orderedElements = buildList<Pair<Double, () -> Unit>> {
                        current.tables.forEachIndexed { tblIdx, table ->
                            add(table.bounds.yFrac to {
                                val b = mapBounds(table.bounds)
                                val totalCols = table.colWidthFracs.sum().takeIf { it > 0.0 } ?: 1.0
                                val colEmus = table.colWidthFracs.map { ((it / totalCols) * b[2]).toLong().coerceAtLeast(25_400L) }
                                val totalRows = table.rowHeightFracs.sum().takeIf { it > 0.0 } ?: 1.0
                                val rowEmus = table.rowHeightFracs.map { ((it / totalRows) * b[3]).toLong().coerceAtLeast(25_400L) }
                                val lnW = (table.borderWidthPt.coerceAtLeast(0.5) * 12700.0).toLong()
                                val borderClr = rgbHex(table.borderRgb)
                                val borderXml = listOf("lnL", "lnR", "lnT", "lnB").joinToString("") { side ->
                                    "<a:$side w=\"$lnW\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\"><a:solidFill><a:srgbClr val=\"$borderClr\"/></a:solidFill></a:$side>"
                                }
                                parts.append("""<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="${spId++}" name="Table ${tblIdx + 1}"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp="1"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x="${b[0]}" y="${b[1]}"/><a:ext cx="${b[2]}" cy="${b[3]}"/></p:xfrm><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table"><a:tbl><a:tblPr firstRow="${if (table.headerRow) "1" else "0"}" bandRow="1"/><a:tblGrid>${colEmus.joinToString("") { "<a:gridCol w=\"$it\"/>" }}</a:tblGrid>""")
                                table.rows.forEachIndexed { rIdx, rowCells ->
                                    val rowH = rowEmus.getOrElse(rIdx) { 300_000L }
                                    parts.append("""<a:tr h="$rowH">""")
                                    rowCells.forEach { cell ->
                                        val algn = ooXmlAlign(cell.align)
                                        val pPr = if (cell.rtl || containsRtl(cell.text)) "<a:pPr algn=\"${if (cell.align == "left") "r" else algn}\" rtl=\"1\"/>" else "<a:pPr algn=\"$algn\"/>"
                                        val sz = (cell.fontSizePt * (ptScaleToEmu / 12700.0)).toInt().coerceIn(800, 4800)
                                        val boldAttr = if (cell.bold) " b=\"1\"" else ""
                                        val fill = cell.fillRgb?.let { "<a:solidFill><a:srgbClr val=\"${rgbHex(it)}\"/></a:solidFill>" } ?: "<a:noFill/>"
                                        val gridSpan = if (cell.colSpan > 1) " gridSpan=\"${cell.colSpan}\"" else ""
                                        parts.append("""<a:tc$gridSpan><a:txBody><a:bodyPr wrap="square" lIns="45720" rIns="45720" tIns="27432" bIns="27432" anchor="ctr"/><a:lstStyle/><a:p>$pPr<a:r><a:rPr lang="${if (cell.rtl || containsRtl(cell.text)) "ar-SA" else "en-US"}" sz="$sz"$boldAttr><a:solidFill><a:srgbClr val="${rgbHex(cell.colorRgb)}"/></a:solidFill><a:latin typeface="Arial"/><a:cs typeface="Arial"/></a:rPr><a:t>${escape(cell.text, stripIllegal = true)}</a:t></a:r></a:p></a:txBody><a:tcPr>$borderXml$fill</a:tcPr></a:tc>""")
                                    }
                                    parts.append("</a:tr>")
                                }
                                parts.append("""</a:tbl></a:graphicData></a:graphic></p:graphicFrame>""")
                            })
                        }
                        current.textBoxes.forEachIndexed { tbIdx, tb ->
                            add(tb.bounds.yFrac to {
                                val b = mapBounds(tb.bounds)
                                val parasXml = tb.paragraphs.joinToString("") { p ->
                                    val isRtl = p.rtl || containsRtl(p.runs.joinToString("") { it.text })
                                    val algn = ooXmlAlign(p.align)
                                    val pPr = if (isRtl) "<a:pPr rtl=\"1\" algn=\"${if (p.align == "left") "r" else algn}\"/>" else "<a:pPr algn=\"$algn\"/>"
                                    val runsXml = p.runs.joinToString("") { run ->
                                        val sz = (run.fontSizePt * (ptScaleToEmu / 12700.0)).toInt().coerceIn(700, 9600)
                                        val bAttr = if (run.bold) " b=\"1\"" else ""
                                        val iAttr = if (run.italic) " i=\"1\"" else ""
                                        val colorXml = "<a:solidFill><a:srgbClr val=\"${rgbHex(run.colorRgb)}\"/></a:solidFill>"
                                        if (isRtl || run.isRtl || containsRtl(run.text)) {
                                            splitBidiRuns(run.text).joinToString("") { (segment, isLtrRun) ->
                                                val lang = if (isLtrRun) "en-US" else "ar-SA"
                                                "<a:r><a:rPr lang=\"$lang\" altLang=\"ar-SA\" sz=\"$sz\"$bAttr$iAttr>$colorXml<a:latin typeface=\"Arial\"/><a:cs typeface=\"Arial\"/></a:rPr><a:t>${escape(segment, stripIllegal = true)}</a:t></a:r>"
                                            }
                                        } else {
                                            "<a:r><a:rPr lang=\"en-US\" sz=\"$sz\"$bAttr$iAttr>$colorXml<a:latin typeface=\"Arial\"/><a:cs typeface=\"Arial\"/></a:rPr><a:t>${escape(run.text, stripIllegal = true)}</a:t></a:r>"
                                        }
                                    }
                                    "<a:p>$pPr$runsXml</a:p>"
                                }
                                parts.append("""<p:sp><p:nvSpPr><p:cNvPr id="${spId++}" name="TextBox ${tbIdx + 1}"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr><p:spPr>${transform(b[0], b[1], b[2], b[3])}<a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap="square" lIns="0" tIns="0" rIns="0" bIns="0" anchor="t"/><a:lstStyle/>$parasXml</p:txBody></p:sp>""")
                            })
                        }
                    }
                    if (current.tables.isEmpty()) {
                        orderedElements.forEach { it.second() }
                    } else {
                        orderedElements.sortedBy { it.first }.forEach { it.second() }
                    }
                    parts.toString()
                }

                val bgXml = current.backgroundRgb?.let {
                    "<p:bg><p:bgPr><a:solidFill><a:srgbClr val=\"${rgbHex(it)}\"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>"
                } ?: ""

                zip.xml("ppt/slides/slide${index + 1}.xml", """<p:sld xmlns:a="$A" xmlns:r="$R" xmlns:p="$P"><p:cSld>$bgXml<p:spTree>${group()}$bodyXml</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>""")
                zip.xml("ppt/slides/_rels/slide${index + 1}.xml.rels", relationships(slideRels))
            }
            zip.xml("ppt/presentation.xml", """<p:presentation xmlns:a="$A" xmlns:r="$R" xmlns:p="$P"><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>${(0 until pageCount).joinToString("") { "<p:sldId id=\"${256 + it}\" r:id=\"rId${it + 3}\"/>" }}</p:sldIdLst><p:sldSz cx="$canvasWidth" cy="$canvasHeight"/><p:notesSz cx="6858000" cy="9144000"/><p:defaultTextStyle/></p:presentation>""")
            zip.xml("ppt/_rels/presentation.xml.rels", relationships(listOf(
                Triple("rId1", "slideMaster", "slideMasters/slideMaster1.xml"), Triple("rId2", "presProps", "presProps.xml")) +
                (0 until pageCount).map { Triple("rId${it + 3}", "slide", "slides/slide${it + 1}.xml") }))
        }
    }

    private fun ooXmlAlign(align: String): String = when (align.lowercase(Locale.ROOT)) {
        "center", "ctr" -> "ctr"
        "right", "r" -> "r"
        "justify", "just" -> "just"
        else -> "l"
    }

    private fun rgbHex(rgb: Int): String = String.format(Locale.ROOT, "%06X", rgb and 0xFFFFFF)

    private fun requireValidImageBytes(bytes: ByteArray, ext: String) {
        val isPng = ext.equals("png", ignoreCase = true)
        val ok = if (isPng) {
            bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        } else {
            bytes.size >= 4 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
                bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte()
        }
        require(ok) { "OFFICE_IMAGE_INVALID" }
    }

    private fun publishPackage(destination: File, checkCancel: () -> Unit, validate: (File) -> Unit, body: (ZipOutputStream) -> Unit) {
        checkCancel()
        val parent = destination.absoluteFile.parentFile
        parent?.mkdirs()
        val temporary = File.createTempFile("office-", ".partial", parent)
        try {
            ZipOutputStream(temporary.outputStream().buffered()).use { zip -> body(zip) }
            checkCancel()
            validate(temporary)
            checkCancel()
            // Publication only sees a completed, reopened package. A failure preserves an earlier output.
            Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }
    private fun paragraphs(text: String): List<String> = text.replace("\r\n", "\n").replace('\r', '\n').trim('\n')
        .split(BLANK_LINE_SPLIT).ifEmpty { listOf("") }
    private fun containsRtl(text: String): Boolean {
        var rtl = 0
        var ltr = 0
        var firstStrongRtl: Boolean? = null
        for (character in text) {
            when (Character.getDirectionality(character)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> {
                    rtl++
                    if (firstStrongRtl == null) firstStrongRtl = true
                }
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> {
                    ltr++
                    if (firstStrongRtl == null) firstStrongRtl = false
                }
            }
        }
        return rtl > ltr || (rtl > 0 && rtl == ltr && firstStrongRtl == true)
    }

    /** Splits an RTL line into (segment, isLtrRun) pairs so Latin/digit runs render LTR in OOXML without Unicode isolates. */
    internal fun splitBidiRuns(line: String): List<Pair<String, Boolean>> {
        if (line.isEmpty()) return listOf("" to false)
        val runs = ArrayList<Pair<String, Boolean>>()
        var cursor = 0
        for (match in LTR_RUN_REGEX.findAll(line)) {
            if (match.range.first > cursor) {
                runs += line.substring(cursor, match.range.first) to false
            }
            runs += match.value to true
            cursor = match.range.last + 1
        }
        if (cursor < line.length) {
            runs += line.substring(cursor) to false
        }
        return if (runs.isEmpty()) listOf(line to false) else runs
    }

    private fun escape(text: String, stripIllegal: Boolean = false): String = buildString(text.length) {
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            index += Character.charCount(cp)
            when (cp) {
                38 -> append("&amp;"); 60 -> append("&lt;"); 62 -> append("&gt;"); 34 -> append("&quot;")
                9, 10, 13 -> append(cp.toChar())
                in 0x2066..0x2069 -> if (!stripIllegal) append(cp.toChar())
                in 32..0xd7ff, in 0xe000..0xfffd -> append(cp.toChar())
                in 0x10000..0x10ffff -> append(String(Character.toChars(cp)))
                else -> if (!stripIllegal) append('\ufffd')
            }
        }
    }
    private fun ZipOutputStream.utf8(value: String) { write(value.toByteArray(Charsets.UTF_8)) }
    private fun ZipOutputStream.xml(name: String, value: String) { putNextEntry(ZipEntry(name)); utf8(HEADER + value); closeEntry() }
    private fun defaults() = "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>"
    private fun headingStyles() = (1..3).joinToString("") { level ->
        val size = listOf(36, 30, 26)[level - 1]
        """<w:style w:type="paragraph" w:styleId="Heading$level"><w:name w:val="heading $level"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:keepLines/><w:spacing w:before="240" w:after="120"/><w:outlineLvl w:val="${level - 1}"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val="$size"/><w:szCs w:val="$size"/></w:rPr></w:style>"""
    }
    private fun override(part: String, type: String) = "<Override PartName=\"$part\" ContentType=\"$type\"/>"
    private fun relationships(items: List<Triple<String, String, String>>) = "<Relationships xmlns=\"$PACKAGE_REL\">" +
        items.joinToString("") { (id, type, target) -> "<Relationship Id=\"$id\" Type=\"$R/$type\" Target=\"$target\"/>" } + "</Relationships>"
    private fun group() = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"1\" cy=\"1\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"1\" cy=\"1\"/></a:xfrm></p:grpSpPr>"
    private fun transform(x: Long, y: Long, width: Long, height: Long) = "<a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$width\" cy=\"$height\"/></a:xfrm>"
    private fun theme(): String {
        val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
        val line = "<a:ln w=\"6350\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\">$fill<a:prstDash val=\"solid\"/><a:miter lim=\"800000\"/></a:ln>"
        val colors = listOf("dk1" to "000000", "lt1" to "FFFFFF", "dk2" to "333333", "lt2" to "EEEEEE", "accent1" to "3056D3", "accent2" to "A53D48", "accent3" to "33805B", "accent4" to "7850A3", "accent5" to "198F99", "accent6" to "D08030", "hlink" to "0000FF", "folHlink" to "800080")
        return """<a:theme xmlns:a="$A" name="Jumlo"><a:themeElements><a:clrScheme name="Jumlo">${colors.joinToString("") { (name,color)->"<a:$name><a:srgbClr val=\"$color\"/></a:$name>" }}</a:clrScheme><a:fontScheme name="Jumlo"><a:majorFont><a:latin typeface="Arial"/><a:ea typeface=""/><a:cs typeface="Arial"/></a:majorFont><a:minorFont><a:latin typeface="Arial"/><a:ea typeface=""/><a:cs typeface="Arial"/></a:minorFont></a:fontScheme><a:fmtScheme name="Jumlo"><a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst><a:lnStyleLst>${line.repeat(3)}</a:lnStyleLst><a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements><a:objectDefaults/><a:extraClrSchemeLst/></a:theme>"""
    }
}

/** Reopens each part, checks XML and internal relationships; keeps no page images in memory. */
object OfficePackageValidator {
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val P = "http://schemas.openxmlformats.org/presentationml/2006/main"
    fun validateDocx(file: File, pages: Int, checkCancel: () -> Unit = {}) {
        require(pages in 1..OfficePackageWriter.MAX_PAGES) { "OFFICE_VERIFY_FAILED" }
        validate(file, setOf("[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/styles.xml"), checkCancel) { name, uri, local, attributes ->
            if (name == "word/document.xml" && uri == W && local == "br" && attributes.getValue(W, "type") == "page") 1 else 0
        }.also { require(it == pages - 1) { "OFFICE_VERIFY_FAILED" } }
    }
    fun validatePptx(file: File, pages: Int, checkCancel: () -> Unit = {}) {
        checkCancel()
        require(pages in 1..OfficePackageWriter.MAX_PAGES) { "OFFICE_VERIFY_FAILED" }
        val required = setOf("[Content_Types].xml", "_rels/.rels", "ppt/presentation.xml", "ppt/presProps.xml", "ppt/theme/theme1.xml", "ppt/slideMasters/slideMaster1.xml", "ppt/slideLayouts/slideLayout1.xml") +
            (1..pages).flatMap { listOf("ppt/slides/slide$it.xml", "ppt/slides/_rels/slide$it.xml.rels") }
        validate(file, required, checkCancel) { name, uri, local, _ -> if (name == "ppt/presentation.xml" && uri == P && local == "sldId") 1 else 0 }
            .also { require(it == pages) { "OFFICE_VERIFY_FAILED" } }
    }
    private fun validate(file: File, required: Set<String>, checkCancel: () -> Unit, count: (String, String, String, Attributes) -> Int): Int {
        checkCancel()
        require(file.isFile && file.length() > 0) { "OFFICE_VERIFY_FAILED" }
        var counted = 0
        ZipFile(file).use { zip ->
            require(zip.size() <= OfficePackageWriter.MAX_PAGES * 4 + 64) { "OFFICE_VERIFY_FAILED" }
            val entries = zip.entries().asSequence().toList()
            val names = entries.map { it.name }.toSet()
            val foldedNames = entries.map { it.name.removeSuffix("/").lowercase(Locale.ROOT) }.toSet()
            require(entries.size == foldedNames.size && names.containsAll(required)) { "OFFICE_VERIFY_FAILED" }
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { isXIncludeAware = false }
            }
            var totalExpandedBytes = 0L
            var actualExpandedBytes = 0L
            for (entry in entries) {
                checkCancel()
                require(!entry.isDirectory && entry.name.isNotEmpty() && !entry.name.startsWith('/') &&
                    '\\' !in entry.name && '\u0000' !in entry.name &&
                    entry.name.split('/').none { it.isEmpty() || it == "." || it == ".." } &&
                    entry.size in 0..128L * 1024 * 1024) { "OFFICE_VERIFY_FAILED" }
                require(entry.size <= OfficeDocumentReader.MAX_EXPANDED_PACKAGE_BYTES - totalExpandedBytes) { "OFFICE_VERIFY_FAILED" }
                totalExpandedBytes += entry.size
                val entryLimit = minOf(entry.size, OfficeDocumentReader.MAX_EXPANDED_PACKAGE_BYTES - actualExpandedBytes)
                zip.getInputStream(entry).use { raw ->
                    val input = LimitedInput(raw, entryLimit, checkCancel)
                    if (entry.name.endsWith(".xml") || entry.name.endsWith(".rels")) {
                        val reader = factory.newSAXParser().xmlReader
                        // External entities are never needed by an Office package. The resolver is a second guard on parsers that don't support the flags.
                        reader.setFeature("http://xml.org/sax/features/external-general-entities", false)
                        reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                        require(!reader.getFeature("http://xml.org/sax/features/external-general-entities") &&
                            !reader.getFeature("http://xml.org/sax/features/external-parameter-entities")) { "OFFICE_VERIFY_FAILED" }
                        runCatching { reader.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                        runCatching { reader.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                        runCatching { reader.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
                        reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> throw SAXException("OFFICE_EXTERNAL_ENTITY") }
                        reader.contentHandler = object : DefaultHandler() {
                            override fun startElement(uri: String, local: String, qName: String, attributes: Attributes) {
                                counted += count(entry.name, uri, local, attributes)
                                if (local == "Relationship") {
                                    require(attributes.getValue("TargetMode") != "External") { "OFFICE_VERIFY_FAILED" }
                                    val base = if (entry.name == "_rels/.rels") "/" else "/" + entry.name.substringBeforeLast("/_rels/") + "/"
                                    val rawTarget = requireNotNull(attributes.getValue("Target")) { "OFFICE_VERIFY_FAILED" }
                                    val resolved = java.net.URI(base).resolve(rawTarget).normalize()
                                    require(resolved.scheme == null && resolved.authority == null) { "OFFICE_VERIFY_FAILED" }
                                    val target = resolved.path.removePrefix("/")
                                    require(target in names) { "OFFICE_RELATIONSHIP_MISSING" }
                                }
                            }
                        }
                        try {
                            reader.parse(org.xml.sax.InputSource(OfficeDocumentReader.rejectDoctype(input)))
                        } catch (e: java.io.IOException) {
                            if (e.message == "OFFICE_DTD_NOT_ALLOWED") throw IllegalArgumentException("OFFICE_VERIFY_FAILED", e)
                            throw e
                        }
                    } else {
                        val buffer = ByteArray(32 * 1024)
                        while (input.read(buffer) >= 0) Unit
                    }
                    actualExpandedBytes += input.bytesRead
                }
            }
        }
        return counted
    }
    private class LimitedInput(input: InputStream, private val limit: Long, private val checkCancel: () -> Unit) : FilterInputStream(input) {
        private var total = 0L
        val bytesRead: Long get() = total
        override fun read(): Int {
            checkCancel()
            return super.read().also { if (it >= 0) checkSize(1) }
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            checkCancel()
            return `in`.read(buffer, offset, length).also { if (it > 0) checkSize(it) }
        }
        private fun checkSize(count: Int) { total += count; require(total <= limit) { "OFFICE_TEXT_BUDGET_EXCEEDED" } }
    }
}
