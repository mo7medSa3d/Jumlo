package com.jumlo.app.data.processing

import android.graphics.Bitmap
import com.jumlo.app.core.AutoOutputName
import com.jumlo.app.core.PageSelection
import com.jumlo.app.core.SafeNames
import com.jumlo.app.core.office.OfficePackageValidator
import com.jumlo.app.core.office.OfficePackageWriter
import com.jumlo.app.core.office.OfficeSlide
import com.jumlo.app.core.office.OfficeTextPage
import com.jumlo.app.data.jobs.ExecutionContext
import com.jumlo.app.data.jobs.OperationFailure
import com.jumlo.app.data.jobs.OperationHandler
import com.jumlo.app.data.ocr.MlKitOcrEngine
import com.jumlo.app.data.ocr.OcrScript
import com.jumlo.app.data.pdf.PdfPageRasterizer
import com.jumlo.app.data.pdf.PdfPageText
import com.jumlo.app.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Android adapters feed the reusable streaming OOXML writer. Input PDFs are always read-only. */
@Singleton
class PdfOfficeOperationHandler @Inject constructor(private val ocr: MlKitOcrEngine) : OperationHandler {
    override suspend fun execute(request: JobRequest, context: ExecutionContext): List<ItemOutcome> = withContext(Dispatchers.IO) {
        // The writer is synchronous; its suspend adapters must remain children of this worker.
        val workerContext = currentCoroutineContext()
        require(request.sourceIds.size == 1) { "ONE_PDF_REQUIRED" }
        require(request.toolId in setOf("pdf_to_docx", "pdf_to_pptx")) { "CAPABILITY_UNAVAILABLE" }
        val key = "document"
        context.outputs.find(request.id, key)?.let { return@withContext listOf(ItemOutcome(key, ItemStatus.CREATED, it.id)) }
        val settings = JSONObject(request.settingsJson.ifBlank { "{}" })
        val ocrScript = OcrScript.fromId(settings.optString("ocrScript", "AUTO"))
        val source = context.sources.get(request.sourceIds.single())
        val word = request.toolId == "pdf_to_docx"
        val extension = if (word) "docx" else "pptx"
        val mime = if (word) OfficePackageWriter.DOCX_MIME else OfficePackageWriter.PPTX_MIME
        val base = settings.optString("displayName").trim().takeUnless { it.isBlank() || it in setOf("Document.pdf", "Document.docx", "Document.pptx", "download.bin") }
        val resolvedName = base?.let { "${it.substringBeforeLast('.')}.$extension" }
            ?: AutoOutputName.fromSource(request.toolId, source.displayName)
            ?: "Document.$extension"
        val pptxMode = if (settings.optString("mode", "EDITABLE").equals("EXACT_LOOK", ignoreCase = true)) {
            com.jumlo.app.data.pdf.PdfToPptxMode.EXACT_LOOK
        } else {
            com.jumlo.app.data.pdf.PdfToPptxMode.EDITABLE
        }
        val ticket = context.outputs.reserve(request.id, key, SafeNames.fromDisplayName(resolvedName, "Document.$extension"), mime)
        var pageCount = 0
        var ocrPages = 0
        var emptyPages = 0
        var arabicModelMissing = false
        var originalBytes = 0L
        try {
            context.sources.withSeekable(source.id, request.id) { input ->
                require(input.canonicalPath != ticket.stageFile.canonicalPath) { "OUTPUT_SOURCE_CONFLICT" }
                originalBytes = input.length()
                PdfPageText.open(input).use { doc ->
                    val spec = settings.optString("pages", "all")
                    val pages = if (spec.isBlank() || spec.equals("all", true)) (1..doc.numberOfPages).toList() else PageSelection.parse(spec, doc.numberOfPages)
                    pageCount = pages.size
                    require(pageCount in 1..OfficePackageWriter.MAX_PAGES) { "OFFICE_PAGE_LIMIT" }
                    var rasterizer: PdfPageRasterizer? = null
                    fun raster() = rasterizer ?: PdfPageRasterizer(input, context.checkCancellation).also { rasterizer = it }
                    fun check() {
                        context.checkCancellation()
                        require(requireNotNull(ticket.stageFile.parentFile) { "OUTPUT_CREATE_FAILED" }.usableSpace >= context.budget.minFreeBytes) { "DISK_BUDGET_EXCEEDED" }
                    }
                    fun progress(index: Int) { runBlocking(workerContext) { context.report(JobProgress(JobStage.RUNNING, (index + 1).toLong(), pageCount.toLong())) } }
                    fun recognizeOcr(bitmap: Bitmap): String {
                        ocrPages++
                        return try {
                            runBlocking(workerContext) { ocr.recognize(bitmap, ocrScript) }
                        } catch (c: kotlinx.coroutines.CancellationException) {
                            throw c
                        } catch (oom: OutOfMemoryError) {
                            throw oom
                        } catch (failure: OperationFailure) {
                            if (failure.code == "OCR_ARABIC_MODEL_MISSING" || failure.code == "OCR_MODEL_UNAVAILABLE") {
                                arabicModelMissing = true
                            }
                            ""
                        } catch (_: Exception) {
                            ""
                        }
                    }
                    try {
                        if (word) OfficePackageWriter.writeStructuredDocx(ticket.stageFile, pageCount, { index ->
                            check()
                            val page = pages[index] - 1
                            var text = PdfPageText.extractStructured(doc, page, context.checkCancellation)
                            val needsOcr = text.isBlank || PdfPageText.isLikelyGarbled(text.paragraphs.joinToString("\n") { it.text })
                            var pageJpeg: ByteArray? = null
                            var imgW = 0.0
                            var imgH = 0.0
                            // Only rasterize for OCR fallback; only embed full-page image when both extraction and OCR are empty.
                            if (needsOcr) {
                                val size = raster().pageSize(page)
                                imgW = size.first.toDouble()
                                imgH = size.second.toDouble()
                                    val bitmap = raster().render(page, 2000, minOf(context.budget.maxBitmapBytes / 2, 24L * 1024 * 1024))
                                    try {
                                        val recognized = recognizeOcr(bitmap)
                                        text = if (recognized.isNotBlank()) OfficeTextPage.fromPlainText(recognized) else OfficeTextPage(emptyList())
                                        if (text.isBlank) {
                                            pageJpeg = ByteArrayOutputStream().use { bytes ->
                                                if (bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes)) bytes.toByteArray() else null
                                            }
                                        }
                                    } finally { bitmap.recycle() }
                                }
                                if (text.isBlank && pageJpeg == null) emptyPages++
                            progress(index)
                            text.copy(pageImageJpeg = pageJpeg, imageWidthPt = imgW, imageHeightPt = imgH)
                        }, ::check)
                        else {
                            val codec = com.jumlo.app.data.pdf.AndroidImageCodec(context.budget.maxBitmapBytes)
                            OfficePackageWriter.writeStructuredPptx(ticket.stageFile, pageCount, { index ->
                                check()
                                val pageIndex = pages[index] - 1
                                val extracted = com.jumlo.app.data.pdf.PdfSlideExtractor.extractSlide(
                                    doc = doc,
                                    pageIndex = pageIndex,
                                    mode = pptxMode,
                                    codec = codec,
                                    fullPageRasterizer = {
                                        val bitmap = raster().render(pageIndex, 2400, minOf(context.budget.maxBitmapBytes / 2, 32L * 1024 * 1024))
                                        try {
                                            ByteArrayOutputStream().use { bytes ->
                                                require(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, bytes)) { "OFFICE_IMAGE_INVALID" }
                                                bytes.toByteArray()
                                            }
                                        } finally { bitmap.recycle() }
                                    },
                                    checkCancel = ::check
                                )
                                progress(index)
                                extracted
                            }, ::check)
                        }
                    } finally { rasterizer?.close() }
                }
            }
            context.checkCancellation()
            if (word && emptyPages >= pageCount) {
                if (arabicModelMissing) throw OperationFailure("OCR_ARABIC_MODEL_MISSING")
                throw OperationFailure("OCR_NO_TEXT")
            }
            val record = context.outputs.publish(ticket) { output ->
                if (word) OfficePackageValidator.validateDocx(output, pageCount, context.checkCancellation)
                else OfficePackageValidator.validatePptx(output, pageCount, context.checkCancellation)
                OutputMetadata(pageCount = pageCount, originalSizeBytes = originalBytes)
            }
            listOf(ItemOutcome(key, ItemStatus.CREATED, record.id, when {
                emptyPages > 0 && arabicModelMissing -> "OCR_ARABIC_MODEL_MISSING"
                emptyPages > 0 -> "OFFICE_EMPTY_TEXT_PAGES"
                ocrPages > 0 -> "OFFICE_OCR_REVIEW"
                else -> null
            }))
        } catch (error: Throwable) {
            ticket.stageFile.delete()
            if (error is OutOfMemoryError) throw OperationFailure("LOW_MEMORY")
            throw error
        }
    }
}
