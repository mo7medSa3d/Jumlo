package com.jumlo.app.data.pdf

import com.jumlo.app.core.office.EditableOfficeSlide
import com.jumlo.app.core.office.EditableSlideBounds
import com.jumlo.app.core.office.EditableSlideImage
import com.jumlo.app.core.office.EditableSlideParagraph
import com.jumlo.app.core.office.EditableSlideRun
import com.jumlo.app.core.office.EditableSlideShape
import com.jumlo.app.core.office.EditableSlideTable
import com.jumlo.app.core.office.EditableSlideTableCell
import com.jumlo.app.core.office.EditableSlideTextBox
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.OperatorProcessor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorN
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetStrokingColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetStrokingColorN
import com.tom_roush.pdfbox.contentstream.operator.color.SetStrokingColorSpace
import com.tom_roush.pdfbox.contentstream.operator.color.SetStrokingDeviceCMYKColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetStrokingDeviceGrayColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetStrokingDeviceRGBColor
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetLineWidth
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class PdfToPptxMode {
    EDITABLE,
    EXACT_LOOK
}

/**
 * Extracts structured, editable slide geometry (background, shapes, positioned images,
 * ruled/grid tables, column-aware paragraphs with glyph-gap spacing, color & Arabic RTL)
 * directly from a PDF page via PDFBox, with per-page fallback to an exact raster look
 * when a page is scanned, garbled, or overwhelmingly vector-dense.
 */
object PdfSlideExtractor {

    private data class Glyph(
        val ch: String,
        val x: Float,
        val yTop: Float,
        val w: Float,
        val h: Float,
        val fontSize: Float,
        val spaceWidth: Float,
        val bold: Boolean,
        val italic: Boolean,
        val colorRgb: Int,
        val streamOrder: Int
    )

    private data class Word(
        val text: String,
        val x: Float,
        val right: Float,
        val yTop: Float,
        val bottom: Float,
        val fontSize: Float,
        val bold: Boolean,
        val italic: Boolean,
        val colorRgb: Int,
        val isRtl: Boolean
    )

    private data class TextLine(
        val words: List<Word>,
        val text: String,
        val x: Float,
        val right: Float,
        val yTop: Float,
        val bottom: Float,
        val fontSize: Float,
        val isRtl: Boolean
    )

    private data class PageRect(
        val x: Double,
        val yTop: Double,
        val w: Double,
        val h: Double,
        val fillRgb: Int?,
        val strokeRgb: Int?,
        val strokeWidthPt: Double
    )

    private data class HLine(val x1: Double, val x2: Double, val yTop: Double, val colorRgb: Int, val widthPt: Double)
    private data class VLine(val x: Double, val y1Top: Double, val y2Top: Double, val colorRgb: Int, val widthPt: Double)

    private data class ExtractedPageImage(
        val xFrac: Double,
        val yFrac: Double,
        val wFrac: Double,
        val hFrac: Double,
        val bytes: ByteArray,
        val extension: String
    )

    fun extractSlide(
        doc: PDDocument,
        pageIndex: Int,
        mode: PdfToPptxMode = PdfToPptxMode.EDITABLE,
        codec: PdfImageCodec? = null,
        fullPageRasterizer: (() -> ByteArray?)? = null,
        checkCancel: () -> Unit = {}
    ): EditableOfficeSlide {
        checkCancel()
        require(pageIndex in 0 until doc.numberOfPages) { "INVALID_PAGE_INDEX" }
        val page = doc.getPage(pageIndex)
        val box = page.cropBox ?: page.mediaBox
        val pageW = box.width.toDouble().coerceAtLeast(1.0)
        val pageH = box.height.toDouble().coerceAtLeast(1.0)

        if (mode == PdfToPptxMode.EXACT_LOOK) {
            val raster = fullPageRasterizer?.invoke()
            if (raster != null) {
                return EditableOfficeSlide(
                    widthPt = pageW,
                    heightPt = pageH,
                    fallbackFullPageImage = raster,
                    fallbackImageExtension = "jpg",
                    confidence = 1.0
                )
            }
        }

        val graphics = extractGraphicsAndImages(page, box.lowerLeftX.toDouble(), box.lowerLeftY.toDouble(), pageW, pageH, codec, checkCancel)
        val glyphs = extractGlyphs(doc, pageIndex, checkCancel)

        val totalText = glyphs.joinToString("") { it.ch }
        val hasGarbledText = PdfPageText.isLikelyGarbled(totalText)
        val hasFullPageRaster = graphics.images.any { it.wFrac >= 0.85 && it.hFrac >= 0.85 }
        val scannedPageOnly = hasFullPageRaster && glyphs.none { it.ch.isNotBlank() }
        val overlyDenseVectors = graphics.curveCount > 300 && glyphs.isEmpty()

        if ((scannedPageOnly || hasGarbledText || overlyDenseVectors) && fullPageRasterizer != null) {
            val raster = fullPageRasterizer.invoke()
            if (raster != null) {
                return EditableOfficeSlide(
                    widthPt = pageW,
                    heightPt = pageH,
                    fallbackFullPageImage = raster,
                    fallbackImageExtension = "jpg",
                    confidence = if (scannedPageOnly) 0.98 else 0.72
                )
            }
        }

        // Background candidate: largest filled rect covering >= 85% of slide area
        val bgRect = graphics.rects
            .filter { it.fillRgb != null && it.w >= pageW * 0.85 && it.h >= pageH * 0.85 }
            .maxByOrNull { it.w * it.h }
        val backgroundRgb = bgRect?.fillRgb

        val remainingShapes = graphics.rects
            .filter { it !== bgRect && it.w >= 2.0 && it.h >= 2.0 && (it.fillRgb != null || it.strokeRgb != null) }
            .toMutableList()

        // Detect ruled grid tables first
        val tables = detectRuledTables(graphics.hLines, graphics.vLines, glyphs, pageW, pageH, remainingShapes)
        val tableBoundsList = tables.map { it.bounds }

        // Exclude glyphs inside detected tables from body text boxes
        val nonTableGlyphs = if (tableBoundsList.isEmpty()) glyphs else glyphs.filter { g ->
            val gx = (g.x + g.w * 0.5) / pageW
            val gy = (g.yTop + g.h * 0.5) / pageH
            tableBoundsList.none { tb ->
                gx in (tb.xFrac - 0.005)..(tb.xFrac + tb.widthFrac + 0.005) &&
                    gy in (tb.yFrac - 0.005)..(tb.yFrac + tb.heightFrac + 0.005)
            }
        }

        val words = reconstructWords(nonTableGlyphs)
        val lines = groupWordsIntoLines(words)
        val columns = splitLinesByColumnGutter(lines, pageW)
        val textBoxes = buildTextBoxes(columns, pageW, pageH)

        // If scanned page without rasterizer returned only fullPageRaster, pass that image through cleanly
        val slideImages = graphics.images.map { img ->
            EditableSlideImage(
                bounds = EditableSlideBounds(img.xFrac, img.yFrac, img.wFrac, img.hFrac),
                bytes = img.bytes,
                extension = img.extension
            )
        }

        val slideShapes = remainingShapes.take(48).map { r ->
            EditableSlideShape(
                bounds = EditableSlideBounds(
                    xFrac = (r.x / pageW).coerceIn(0.0, 1.0),
                    yFrac = (r.yTop / pageH).coerceIn(0.0, 1.0),
                    widthFrac = (r.w / pageW).coerceIn(0.002, 1.0),
                    heightFrac = (r.h / pageH).coerceIn(0.002, 1.0)
                ),
                fillRgb = r.fillRgb,
                strokeRgb = r.strokeRgb,
                strokeWidthPt = r.strokeWidthPt
            )
        }

        return EditableOfficeSlide(
            widthPt = pageW,
            heightPt = pageH,
            backgroundRgb = backgroundRgb,
            shapes = slideShapes,
            images = slideImages,
            tables = tables,
            textBoxes = textBoxes,
            confidence = if (hasGarbledText) 0.55 else 0.96
        )
    }

    private fun extractGlyphs(doc: PDDocument, pageIndex: Int, checkCancel: () -> Unit): List<Glyph> {
        val collected = ArrayList<Glyph>(256)
        var order = 0
        val stripper = object : PDFTextStripper() {
            init {
                startPage = pageIndex + 1
                endPage = pageIndex + 1
                sortByPosition = false
                addOperator(SetNonStrokingColorSpace())
                addOperator(SetNonStrokingColor())
                addOperator(SetNonStrokingColorN())
                addOperator(SetNonStrokingDeviceCMYKColor())
                addOperator(SetNonStrokingDeviceGrayColor())
                addOperator(SetNonStrokingDeviceRGBColor())
            }

            override fun processTextPosition(position: TextPosition) {
                checkCancel()
                val raw = position.unicode ?: return
                if (raw.isEmpty()) return
                val fontName = position.font?.name.orEmpty().lowercase()
                val isBold = fontName.contains("bold") || fontName.contains("black") ||
                    fontName.contains("heavy") || (position.font?.fontDescriptor?.fontWeight ?: 400f) >= 600f
                val isItalic = fontName.contains("italic") || fontName.contains("oblique")
                val rgb = pdColorToRgb(graphicsState?.nonStrokingColor) ?: 0x182235
                val fs = position.fontSizeInPt.takeIf { it.isFinite() && it > 0.5f } ?: position.heightDir.coerceAtLeast(8f)
                val sw = position.widthOfSpace.takeIf { it.isFinite() && it > 0.5f } ?: (fs * 0.28f)
                val norm = Normalizer.normalize(raw, Normalizer.Form.NFKC)
                collected += Glyph(
                    ch = norm,
                    x = position.xDirAdj,
                    yTop = (position.yDirAdj - position.heightDir).coerceAtLeast(0f),
                    w = position.widthDirAdj.coerceAtLeast(0.5f),
                    h = position.heightDir.coerceAtLeast(fs * 0.7f),
                    fontSize = fs,
                    spaceWidth = sw,
                    bold = isBold,
                    italic = isItalic,
                    colorRgb = rgb,
                    streamOrder = order++
                )
            }
        }
        stripper.getText(doc)
        return collected
    }

    private fun pdColorToRgb(color: PDColor?): Int? {
        color ?: return null
        val c = color.components ?: return null
        if (c.isEmpty()) return null
        val csName = color.colorSpace?.name.orEmpty()
        val r: Int
        val g: Int
        val b: Int
        if (csName.contains("CMYK", true) || c.size == 4) {
            val cyan = c.getOrElse(0) { 0f }.coerceIn(0f, 1f)
            val magenta = c.getOrElse(1) { 0f }.coerceIn(0f, 1f)
            val yellow = c.getOrElse(2) { 0f }.coerceIn(0f, 1f)
            val key = c.getOrElse(3) { 0f }.coerceIn(0f, 1f)
            r = ((1f - cyan) * (1f - key) * 255f + 0.5f).toInt().coerceIn(0, 255)
            g = ((1f - magenta) * (1f - key) * 255f + 0.5f).toInt().coerceIn(0, 255)
            b = ((1f - yellow) * (1f - key) * 255f + 0.5f).toInt().coerceIn(0, 255)
        } else if (c.size == 1) {
            val v = (c[0].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            r = v; g = v; b = v
        } else {
            r = (c[0].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            g = (c.getOrElse(1) { c[0] }.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            b = (c.getOrElse(2) { c[0] }.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
        }
        return (r shl 16) or (g shl 8) or b
    }

    /** Reconstructs words using both explicit space chars AND glyph horizontal gaps (> 0.25 * fontSize / 0.35 * spaceWidth). */
    private fun reconstructWords(glyphs: List<Glyph>): List<Word> {
        if (glyphs.isEmpty()) return emptyList()
        // Cluster into visual lines by baseline/yTop proximity
        val byY = glyphs.filter { !it.ch.all(Char::isWhitespace) || it.ch == " " }
            .sortedWith(compareBy<Glyph> { (it.yTop / max(4f, it.fontSize * 0.45f)).toInt() }.thenBy { it.x })

        val lineClusters = ArrayList<MutableList<Glyph>>()
        for (g in byY) {
            val target = lineClusters.lastOrNull()?.let { cluster ->
                val refY = cluster.first().yTop
                val refH = max(cluster.first().fontSize, g.fontSize)
                if (abs(g.yTop - refY) <= refH * 0.55f) cluster else null
            }
            if (target != null) target += g else lineClusters += mutableListOf(g)
        }

        val words = ArrayList<Word>()
        for (cluster in lineClusters) {
            val sorted = cluster.sortedBy { it.x }
            var buf = StringBuilder()
            var startX = 0f
            var endX = 0f
            var minY = Float.MAX_VALUE
            var maxBottom = 0f
            var fontSizeSum = 0f
            var glyphCount = 0
            var boldVotes = 0
            var italicVotes = 0
            var firstColor = 0x182235
            var firstStreamOrder = 0
            var lastStreamOrder = 0
            var prevGlyph: Glyph? = null

            fun flushWord() {
                val raw = buf.toString().trim()
                if (raw.isNotEmpty() && glyphCount > 0) {
                    val avgFs = fontSizeSum / glyphCount
                    val hasRtl = containsRtlChar(raw)
                    val finalStr = if (hasRtl && firstStreamOrder <= lastStreamOrder) {
                        // Visual LTR glyph extraction for Arabic -> convert to logical Unicode
                        PdfPageText.restoreVisualRtlToLogical(raw)
                    } else raw
                    words += Word(
                        text = finalStr,
                        x = startX,
                        right = endX,
                        yTop = minY,
                        bottom = maxBottom,
                        fontSize = avgFs,
                        bold = boldVotes * 2 >= glyphCount,
                        italic = italicVotes * 2 >= glyphCount,
                        colorRgb = firstColor,
                        isRtl = hasRtl
                    )
                }
                buf = StringBuilder()
                prevGlyph = null
                glyphCount = 0
                fontSizeSum = 0f
                boldVotes = 0
                italicVotes = 0
                minY = Float.MAX_VALUE
                maxBottom = 0f
            }

            for (g in sorted) {
                if (g.ch.isBlank()) {
                    flushWord()
                    continue
                }
                val prev = prevGlyph
                if (prev != null) {
                    val gap = g.x - (prev.x + prev.w)
                    val threshold = min(prev.spaceWidth * 0.48f, prev.fontSize * 0.22f)
                        .coerceAtLeast(prev.fontSize * 0.14f)
                    if (gap > threshold) {
                        flushWord()
                    }
                }
                if (buf.isEmpty()) {
                    startX = g.x
                    firstColor = g.colorRgb
                    firstStreamOrder = g.streamOrder
                }
                buf.append(g.ch)
                endX = max(endX, g.x + g.w)
                minY = min(minY, g.yTop)
                maxBottom = max(maxBottom, g.yTop + g.h)
                fontSizeSum += g.fontSize
                glyphCount++
                if (g.bold) boldVotes++
                if (g.italic) italicVotes++
                lastStreamOrder = g.streamOrder
                prevGlyph = g
            }
            flushWord()
        }
        return words
    }

    private fun groupWordsIntoLines(words: List<Word>): List<TextLine> {
        if (words.isEmpty()) return emptyList()
        val sorted = words.sortedWith(compareBy<Word> { it.yTop }.thenBy { it.x })
        val rawClusters = ArrayList<MutableList<Word>>()
        for (w in sorted) {
            val match = rawClusters.lastOrNull()?.takeIf { row ->
                val refY = row.first().yTop
                val tol = max(row.first().fontSize, w.fontSize) * 0.55f
                abs(w.yTop - refY) <= tol
            }
            if (match != null) match += w else rawClusters += mutableListOf(w)
        }

        // Split wide horizontal gaps inside the same visual row so columns stay separate TextLines!
        val result = ArrayList<TextLine>()
        for (row in rawClusters) {
            row.sortBy { it.x }
            val segments = ArrayList<MutableList<Word>>()
            var cur = mutableListOf(row.first())
            for (i in 1 until row.size) {
                val prev = cur.last()
                val next = row[i]
                val colGap = next.x - prev.right
                val maxSameLineGap = max(prev.fontSize, next.fontSize) * 2.2f
                if (colGap > maxSameLineGap) {
                    segments += cur
                    cur = mutableListOf(next)
                } else {
                    cur += next
                }
            }
            segments += cur
            for (seg in segments) {
                val segRtl = seg.count { it.isRtl } > seg.size / 2
                val ordered = if (segRtl) seg.asReversed() else seg
                val lineText = ordered.joinToString(" ") { it.text }
                result += TextLine(
                    words = ordered,
                    text = lineText,
                    x = seg.minOf { it.x },
                    right = seg.maxOf { it.right },
                    yTop = seg.minOf { it.yTop },
                    bottom = seg.maxOf { it.bottom },
                    fontSize = seg.map { it.fontSize }.average().toFloat(),
                    isRtl = segRtl
                )
            }
        }
        return result
    }

    /** XY-cut vertical gutter splitting so multi-column slides read column-by-column. */
    private fun splitLinesByColumnGutter(lines: List<TextLine>, pageW: Double): List<List<TextLine>> {
        if (lines.size <= 1) return if (lines.isEmpty()) emptyList() else listOf(lines)
        // Simple recursive XY-cut on X intervals when two non-empty groups have a clear > 20pt vertical gutter
        val sortedByX = lines.sortedBy { it.x }
        var bestSplitX = Double.NaN
        var maxGutter = 0.0
        var prefixMaxRight = sortedByX.first().right.toDouble()
        for (i in 1 until sortedByX.size) {
            val curX = sortedByX[i].x.toDouble()
            val gutter = curX - prefixMaxRight
            if (gutter > max(22.0, pageW * 0.025) && gutter > maxGutter) {
                maxGutter = gutter
                bestSplitX = (prefixMaxRight + curX) * 0.5
            }
            prefixMaxRight = max(prefixMaxRight, sortedByX[i].right.toDouble())
        }
        if (bestSplitX.isNaN()) return listOf(lines.sortedBy { it.yTop })
        val left = lines.filter { it.right <= bestSplitX }.sortedBy { it.yTop }
        val right = lines.filter { it.x >= bestSplitX }.sortedBy { it.yTop }
        if (left.isEmpty() || right.isEmpty()) return listOf(lines.sortedBy { it.yTop })
        return listOf(left, right)
    }

    private fun buildTextBoxes(columns: List<List<TextLine>>, pageW: Double, pageH: Double): List<EditableSlideTextBox> {
        val boxes = ArrayList<EditableSlideTextBox>()
        for (col in columns) {
            if (col.isEmpty()) continue
            val groups = ArrayList<MutableList<TextLine>>()
            var cur = mutableListOf(col.first())
            for (i in 1 until col.size) {
                val prev = cur.last()
                val next = col[i]
                val vGap = next.yTop - prev.bottom
                val sizeDiff = abs(prev.fontSize - next.fontSize)
                val indentDiff = abs(prev.x - next.x)
                val sameStyleBlock = vGap <= max(prev.fontSize, next.fontSize) * 0.9f &&
                    sizeDiff <= 2.5f &&
                    indentDiff <= 18f
                if (sameStyleBlock) {
                    cur += next
                } else {
                    groups += cur
                    cur = mutableListOf(next)
                }
            }
            groups += cur

            for (paraLines in groups) {
                val minX = paraLines.minOf { it.x }.toDouble()
                val maxR = paraLines.maxOf { it.right }.toDouble()
                val minY = paraLines.minOf { it.yTop }.toDouble()
                val maxB = paraLines.maxOf { it.bottom }.toDouble()
                val padX = 4.0
                val padY = 2.0
                val isRtl = paraLines.any { it.isRtl }
                val avgX = (minX + maxR) * 0.5
                val align = when {
                    isRtl -> "right"
                    abs(avgX - pageW * 0.5) <= pageW * 0.06 && minX > pageW * 0.2 -> "center"
                    else -> "left"
                }

                // Merge runs inside the paragraph (preserving bold/italic/color/size transitions, de-hyphenating line breaks)
                val runs = ArrayList<EditableSlideRun>()
                paraLines.forEachIndexed { lineIdx, line ->
                    var joinedLine = line.text
                    if (lineIdx > 0 && runs.isNotEmpty() && runs.last().text.endsWith("-") &&
                        joinedLine.firstOrNull()?.isLetter() == true
                    ) {
                        val lastRun = runs.removeAt(runs.lastIndex)
                        runs += lastRun.copy(text = lastRun.text.dropLast(1))
                    } else if (lineIdx > 0 && runs.isNotEmpty()) {
                        val lastRun = runs.removeAt(runs.lastIndex)
                        runs += lastRun.copy(text = lastRun.text + " ")
                    }

                    line.words.forEachIndexed { wIdx, word ->
                        val wText = if (wIdx > 0) " ${word.text}" else word.text
                        val prevRun = runs.lastOrNull()
                        if (prevRun != null &&
                            prevRun.bold == word.bold &&
                            prevRun.italic == word.italic &&
                            prevRun.colorRgb == word.colorRgb &&
                            abs(prevRun.fontSizePt - word.fontSize) <= 1.0 &&
                            prevRun.isRtl == word.isRtl
                        ) {
                            runs[runs.lastIndex] = prevRun.copy(text = prevRun.text + wText)
                        } else {
                            runs += EditableSlideRun(
                                text = wText,
                                fontSizePt = word.fontSize.toDouble(),
                                bold = word.bold,
                                italic = word.italic,
                                colorRgb = word.colorRgb,
                                isRtl = word.isRtl
                            )
                        }
                    }
                }

                boxes += EditableSlideTextBox(
                    bounds = EditableSlideBounds(
                        xFrac = ((minX - padX) / pageW).coerceIn(0.0, 0.98),
                        yFrac = ((minY - padY) / pageH).coerceIn(0.0, 0.98),
                        widthFrac = ((maxR - minX + padX * 4) / pageW).coerceIn(0.04, 1.0 - ((minX - padX) / pageW).coerceIn(0.0, 0.98)),
                        heightFrac = ((maxB - minY + padY * 4) / pageH).coerceIn(0.03, 1.0)
                    ),
                    paragraphs = listOf(EditableSlideParagraph(runs = runs, align = align, rtl = isRtl))
                )
            }
        }
        return boxes
    }

    private fun detectRuledTables(
        hLines: List<HLine>,
        vLines: List<VLine>,
        glyphs: List<Glyph>,
        pageW: Double,
        pageH: Double,
        remainingShapes: MutableList<PageRect>
    ): List<EditableSlideTable> {
        if (hLines.size < 3 || vLines.size < 3) return emptyList()
        val ys = clusterCoords(hLines.map { it.yTop }, tolerance = 3.5)
        val xs = clusterCoords(vLines.map { it.x }, tolerance = 3.5)
        if (xs.size < 3 || ys.size < 3) return emptyList()

        // Verify intersections span a real grid (>= 2 rows x 2 cols where boundary lines exist)
        val rowCount = ys.size - 1
        val colCount = xs.size - 1
        if (rowCount < 2 || colCount < 2 || rowCount > 40 || colCount > 20) return emptyList()

        val tableLeft = xs.first()
        val tableRight = xs.last()
        val tableTop = ys.first()
        val tableBottom = ys.last()
        val tableW = (tableRight - tableLeft).coerceAtLeast(1.0)
        val tableH = (tableBottom - tableTop).coerceAtLeast(1.0)

        val rows = (0 until rowCount).map { r ->
            val rTop = ys[r]
            val rBottom = ys[r + 1]
            (0 until colCount).map { c ->
                val cLeft = xs[c]
                val cRight = xs[c + 1]
                val cellGlyphs = glyphs.filter { g ->
                    val cx = g.x + g.w * 0.5
                    val cy = g.yTop + g.h * 0.5
                    cx in (cLeft - 1.5)..(cRight + 1.5) && cy in (rTop - 1.5)..(rBottom + 1.5)
                }
                val cellWords = reconstructWords(cellGlyphs)
                val text = groupWordsIntoLines(cellWords).joinToString("\n") { it.text }.trim()
                val firstBold = cellWords.any { it.bold }
                val rgb = cellWords.firstOrNull()?.colorRgb ?: 0x182235
                val fs = cellWords.firstOrNull()?.fontSize?.toDouble() ?: 12.0
                val rtl = containsRtlChar(text)
                EditableSlideTableCell(
                    text = text,
                    bold = firstBold || r == 0,
                    colorRgb = rgb,
                    align = if (rtl) "right" else "left",
                    rtl = rtl,
                    fontSizePt = fs
                )
            }
        }

        // Remove grid cell backdrop rects overlapping this table so they don't duplicate
        remainingShapes.removeAll { rect ->
            rect.x >= tableLeft - 4 && rect.x + rect.w <= tableRight + 4 &&
                rect.yTop >= tableTop - 4 && rect.yTop + rect.h <= tableBottom + 4 &&
                rect.fillRgb == null
        }

        val borderColor = hLines.firstOrNull()?.colorRgb ?: 0x94A3B8
        val borderWidth = hLines.firstOrNull()?.widthPt ?: 1.0
        return listOf(
            EditableSlideTable(
                bounds = EditableSlideBounds(
                    xFrac = (tableLeft / pageW).coerceIn(0.0, 1.0),
                    yFrac = (tableTop / pageH).coerceIn(0.0, 1.0),
                    widthFrac = (tableW / pageW).coerceIn(0.05, 1.0),
                    heightFrac = (tableH / pageH).coerceIn(0.05, 1.0)
                ),
                colWidthFracs = (0 until colCount).map { (xs[it + 1] - xs[it]) / tableW },
                rowHeightFracs = (0 until rowCount).map { (ys[it + 1] - ys[it]) / tableH },
                rows = rows,
                borderRgb = borderColor,
                borderWidthPt = borderWidth,
                headerRow = true
            )
        )
    }

    private fun clusterCoords(values: List<Double>, tolerance: Double): List<Double> {
        if (values.isEmpty()) return emptyList()
        val sorted = values.sorted()
        val clusters = ArrayList<MutableList<Double>>()
        for (v in sorted) {
            val last = clusters.lastOrNull()
            if (last != null && abs(v - last.average()) <= tolerance) last += v
            else clusters += mutableListOf(v)
        }
        return clusters.map { it.average() }
    }

    private data class GraphicsExtractResult(
        val rects: List<PageRect>,
        val hLines: List<HLine>,
        val vLines: List<VLine>,
        val images: List<ExtractedPageImage>,
        val curveCount: Int
    )

    private fun extractGraphicsAndImages(
        page: PDPage,
        originX: Double,
        originY: Double,
        pageW: Double,
        pageH: Double,
        codec: PdfImageCodec?,
        checkCancel: () -> Unit
    ): GraphicsExtractResult {
        val rects = ArrayList<PageRect>()
        val hLines = ArrayList<HLine>()
        val vLines = ArrayList<VLine>()
        val images = ArrayList<ExtractedPageImage>()
        var curves = 0

        data class SubPath(
            val points: MutableList<Pair<Double, Double>> = ArrayList(),
            var isRect: Boolean = false,
            var rectX: Double = 0.0,
            var rectYTop: Double = 0.0,
            var rectW: Double = 0.0,
            var rectH: Double = 0.0
        )

        var activeSubPaths = ArrayList<SubPath>()
        var currentX = 0.0
        var currentYTop = 0.0

        val engine = object : PDFStreamEngine() {
            fun toPageCoords(px: Float, py: Float): Pair<Double, Double> {
                val ctm = graphicsState.currentTransformationMatrix
                val v = ctm.transform(com.tom_roush.pdfbox.util.Vector(px, py))
                val x = v.x.toDouble() - originX
                val yTop = pageH - (v.y.toDouble() - originY)
                return x to yTop
            }

            fun flushPath(doFill: Boolean, doStroke: Boolean) {
                val fill = if (doFill) pdColorToRgb(graphicsState?.nonStrokingColor) else null
                val stroke = if (doStroke) pdColorToRgb(graphicsState?.strokingColor) else null
                val lw = (graphicsState?.lineWidth ?: 1f).toDouble().coerceIn(0.5, 12.0)
                for (sp in activeSubPaths) {
                    if (sp.isRect) {
                        rects += PageRect(sp.rectX, sp.rectYTop, sp.rectW, sp.rectH, fill, stroke, lw)
                    } else if (sp.points.size >= 2) {
                        for (i in 0 until sp.points.lastIndex) {
                            val p1 = sp.points[i]
                            val p2 = sp.points[i + 1]
                            if (doStroke && stroke != null) {
                                if (abs(p1.second - p2.second) <= 1.2 && abs(p2.first - p1.first) >= 8.0) {
                                    hLines += HLine(min(p1.first, p2.first), max(p1.first, p2.first), (p1.second + p2.second) * 0.5, stroke, lw)
                                } else if (abs(p1.first - p2.first) <= 1.2 && abs(p2.second - p1.second) >= 8.0) {
                                    vLines += VLine((p1.first + p2.first) * 0.5, min(p1.second, p2.second), max(p1.second, p2.second), stroke, lw)
                                }
                            }
                        }
                        if (doFill && fill != null && sp.points.size >= 3) {
                            val minX = sp.points.minOf { it.first }
                            val maxX = sp.points.maxOf { it.first }
                            val minY = sp.points.minOf { it.second }
                            val maxY = sp.points.maxOf { it.second }
                            if (maxX - minX >= 4.0 && maxY - minY >= 4.0) {
                                rects += PageRect(minX, minY, maxX - minX, maxY - minY, fill, stroke, lw)
                            }
                        }
                    }
                }
                activeSubPaths = ArrayList()
            }

            init {
                addOperator(Concatenate())
                addOperator(Save())
                addOperator(Restore())
                addOperator(SetMatrix())
                addOperator(SetLineWidth())
                addOperator(SetNonStrokingColorSpace())
                addOperator(SetNonStrokingColor())
                addOperator(SetNonStrokingColorN())
                addOperator(SetNonStrokingDeviceCMYKColor())
                addOperator(SetNonStrokingDeviceGrayColor())
                addOperator(SetNonStrokingDeviceRGBColor())
                addOperator(SetStrokingColorSpace())
                addOperator(SetStrokingColor())
                addOperator(SetStrokingColorN())
                addOperator(SetStrokingDeviceCMYKColor())
                addOperator(SetStrokingDeviceGrayColor())
                addOperator(SetStrokingDeviceRGBColor())

                addOperator(object : OperatorProcessor() {
                    override fun getName() = "re"
                    override fun process(operator: Operator, operands: MutableList<COSBase>) {
                        if (operands.size < 4) return
                        val x = (operands[0] as? COSNumber)?.floatValue() ?: return
                        val y = (operands[1] as? COSNumber)?.floatValue() ?: return
                        val w = (operands[2] as? COSNumber)?.floatValue() ?: return
                        val h = (operands[3] as? COSNumber)?.floatValue() ?: return
                        val p0 = toPageCoords(x, y)
                        val p1 = toPageCoords(x + w, y + h)
                        val rx = min(p0.first, p1.first)
                        val ry = min(p0.second, p1.second)
                        val rw = abs(p1.first - p0.first)
                        val rh = abs(p1.second - p0.second)
                        activeSubPaths += SubPath(isRect = true, rectX = rx, rectYTop = ry, rectW = rw, rectH = rh)
                    }
                })
                addOperator(object : OperatorProcessor() {
                    override fun getName() = "m"
                    override fun process(operator: Operator, operands: MutableList<COSBase>) {
                        if (operands.size < 2) return
                        val x = (operands[0] as? COSNumber)?.floatValue() ?: return
                        val y = (operands[1] as? COSNumber)?.floatValue() ?: return
                        val p = toPageCoords(x, y)
                        currentX = p.first; currentYTop = p.second
                        activeSubPaths += SubPath(mutableListOf(p))
                    }
                })
                addOperator(object : OperatorProcessor() {
                    override fun getName() = "l"
                    override fun process(operator: Operator, operands: MutableList<COSBase>) {
                        if (operands.size < 2) return
                        val x = (operands[0] as? COSNumber)?.floatValue() ?: return
                        val y = (operands[1] as? COSNumber)?.floatValue() ?: return
                        val p = toPageCoords(x, y)
                        currentX = p.first; currentYTop = p.second
                        val sp = activeSubPaths.lastOrNull() ?: SubPath(mutableListOf(currentX to currentYTop)).also { activeSubPaths += it }
                        sp.points += p
                    }
                })
                for (curveOp in listOf("c", "v", "y")) {
                    addOperator(object : OperatorProcessor() {
                        override fun getName() = curveOp
                        override fun process(operator: Operator, operands: MutableList<COSBase>) {
                            curves++
                        }
                    })
                }
                addOperator(object : OperatorProcessor() {
                    override fun getName() = "h"
                    override fun process(operator: Operator, operands: MutableList<COSBase>) {
                        val sp = activeSubPaths.lastOrNull() ?: return
                        if (sp.points.size >= 2) sp.points += sp.points.first()
                    }
                })
                for (fillOp in listOf("f", "F", "f*")) {
                    addOperator(object : OperatorProcessor() {
                        override fun getName() = fillOp
                        override fun process(operator: Operator, operands: MutableList<COSBase>) = flushPath(doFill = true, doStroke = false)
                    })
                }
                for (strokeOp in listOf("S", "s")) {
                    addOperator(object : OperatorProcessor() {
                        override fun getName() = strokeOp
                        override fun process(operator: Operator, operands: MutableList<COSBase>) = flushPath(doFill = false, doStroke = true)
                    })
                }
                for (bothOp in listOf("B", "B*", "b", "b*")) {
                    addOperator(object : OperatorProcessor() {
                        override fun getName() = bothOp
                        override fun process(operator: Operator, operands: MutableList<COSBase>) = flushPath(doFill = true, doStroke = true)
                    })
                }
                addOperator(object : OperatorProcessor() {
                    override fun getName() = "n"
                    override fun process(operator: Operator, operands: MutableList<COSBase>) {
                        activeSubPaths = ArrayList()
                    }
                })
                addOperator(object : OperatorProcessor() {
                    override fun getName() = "Do"
                    override fun process(operator: Operator, operands: MutableList<COSBase>) {
                        checkCancel()
                        val name = (operands.firstOrNull() as? COSName) ?: return
                        val xobj = resources?.getXObject(name) ?: return
                        when (xobj) {
                            is PDFormXObject -> {
                                saveGraphicsState()
                                graphicsState.currentTransformationMatrix.concatenate(xobj.matrix ?: Matrix())
                                processChildStream(xobj, page)
                                restoreGraphicsState()
                            }
                            is PDImageXObject -> {
                                val p0 = toPageCoords(0f, 0f)
                                val p1 = toPageCoords(1f, 1f)
                                val ix = min(p0.first, p1.first)
                                val iy = min(p0.second, p1.second)
                                val iw = abs(p1.first - p0.first)
                                val ih = abs(p1.second - p0.second)
                                if (iw < 4.0 || ih < 4.0) return
                                val encoded = encodeXObjectImage(xobj, codec) ?: return
                                images += ExtractedPageImage(
                                    xFrac = (ix / pageW).coerceIn(0.0, 1.0),
                                    yFrac = (iy / pageH).coerceIn(0.0, 1.0),
                                    wFrac = (iw / pageW).coerceIn(0.01, 1.0),
                                    hFrac = (ih / pageH).coerceIn(0.01, 1.0),
                                    bytes = encoded.first,
                                    extension = encoded.second
                                )
                            }
                        }
                    }
                })
            }
        }
        engine.processPage(page)
        return GraphicsExtractResult(rects, hLines, vLines, images, curves)
    }

    private fun encodeXObjectImage(xobj: PDImageXObject, codec: PdfImageCodec?): Pair<ByteArray, String>? {
        return runCatching {
            val suffix = xobj.suffix?.lowercase()
            if (suffix == "jpg" || suffix == "jpeg") {
                val raw = xobj.createInputStream(listOf(COSName.DCT_DECODE.name)).use { it.readBytes() }
                if (raw.size >= 4 && raw[0] == 0xff.toByte() && raw[1] == 0xd8.toByte()) {
                    return raw to "jpg"
                }
            }
            val rawPixels = xobj.createInputStream().use { it.readBytes() }
            val w = xobj.width
            val h = xobj.height
            val bpc = xobj.bitsPerComponent
            val numComponents = xobj.colorSpace?.numberOfComponents ?: 3
            if (bpc == 8 && (numComponents == 1 || numComponents == 3) && w > 0 && h > 0 && rawPixels.size >= w * h * numComponents) {
                val png = encodeRawPixelsToPng(w, h, numComponents, rawPixels)
                val reencoded = codec?.recode(png, min(w, 1920), min(h, 1920), 88, numComponents == 1)
                if (reencoded != null) return reencoded.bytes to "jpg"
                return png to "png"
            }
            null
        }.getOrNull()
    }

    /** Pure Kotlin uncompressed/deflated PNG encoder so Flate/uncompressed PDF images work identically on host JVM & Android. */
    private fun encodeRawPixelsToPng(w: Int, h: Int, channels: Int, pixels: ByteArray): ByteArray {
        val colorType = if (channels == 1) 0 else 2
        val rawScanlines = ByteArray(h * (1 + w * channels))
        val stride = w * channels
        for (row in 0 until h) {
            val dstOff = row * (1 + stride)
            rawScanlines[dstOff] = 0
            System.arraycopy(pixels, row * stride, rawScanlines, dstOff + 1, stride)
        }
        val deflater = Deflater()
        deflater.setInput(rawScanlines)
        deflater.finish()
        val idat = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) idat.write(buf, 0, n)
        }
        deflater.end()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun writeInt(b: ByteArrayOutputStream, v: Int) {
            b.write((v ushr 24) and 0xFF); b.write((v ushr 16) and 0xFF); b.write((v ushr 8) and 0xFF); b.write(v and 0xFF)
        }
        fun writeChunk(type: String, data: ByteArray) {
            writeInt(out, data.size)
            val tBytes = type.toByteArray(Charsets.US_ASCII)
            out.write(tBytes)
            out.write(data)
            val crc = CRC32().apply { update(tBytes); update(data) }.value.toInt()
            writeInt(out, crc)
        }
        val ihdr = ByteArrayOutputStream()
        writeInt(ihdr, w); writeInt(ihdr, h)
        ihdr.write(8); ihdr.write(colorType); ihdr.write(0); ihdr.write(0); ihdr.write(0)
        writeChunk("IHDR", ihdr.toByteArray())
        writeChunk("IDAT", idat.toByteArray())
        writeChunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun containsRtlChar(text: String): Boolean = text.any { ch ->
        when (Character.getDirectionality(ch)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
            else -> false
        }
    }
}
