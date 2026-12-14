package com.jumlo.app.data

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jumlo.app.core.office.OfficePackageValidator
import com.jumlo.app.core.office.OfficePackageWriter
import com.jumlo.app.core.office.OfficeBlock
import com.jumlo.app.core.office.OfficeCell
import com.jumlo.app.core.office.OfficeDocument
import com.jumlo.app.core.office.OfficeKind
import com.jumlo.app.data.jobs.ExecutionContext
import com.jumlo.app.data.jobs.WorkBudget
import com.jumlo.app.data.local.AppDatabase
import com.jumlo.app.data.ocr.MlKitOcrEngine
import com.jumlo.app.data.output.OutputStore
import com.jumlo.app.data.output.PublicOutputStore
import com.jumlo.app.data.preferences.UserPreferencesRepository
import com.jumlo.app.data.processing.OcrWebHandler
import com.jumlo.app.data.processing.PdfOfficeOperationHandler
import com.jumlo.app.data.processing.OfficeToPdfOperationHandler
import com.jumlo.app.data.processing.OfficeToPdfRenderer
import com.jumlo.app.data.source.SourceStore
import com.jumlo.app.model.ItemStatus
import com.jumlo.app.model.JobRequest
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Uses real PDFBox input, Android rasterization and durable publication. No OCR model is needed. */
@RunWith(AndroidJUnit4::class)
class PdfOfficeHandlerTest {
    @Test fun largeNonLatinOfficeTableRendersInBoundedPageChunks() = withFixture {
        val rows = (0 until 800).map { index ->
            listOf(
                OfficeCell("الاسم رقم $index", bold = index == 0),
                OfficeCell("قيمة عربية قابلة للبحث $index")
            )
        }
        val document = OfficeDocument(
            kind = OfficeKind.DOCX,
            pageWidthPt = 595.0,
            pageHeightPt = 842.0,
            marginPt = 56.0,
            blocks = listOf(OfficeBlock.TableBlock(rows, headerRow = true)),
            unsupported = emptyList()
        )
        OfficeToPdfRenderer.render(document, 16L * 1024 * 1024) {}.use { rendered ->
            assertTrue("A long table must continue onto later pages", rendered.document.numberOfPages > 1)
            assertEquals(1, rendered.stats.rasterizedBlocks)
            assertEquals(0, rendered.stats.droppedImages)
        }
    }

    @Test fun officeToPdfUsesAndroidSaxAndPublishesReadableContent() = withFixture {
        val source=File(folder,"android-parser.docx")
        val documentXml="""<?xml version="1.0" encoding="UTF-8"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body><w:p><w:r><w:t>ANDROID_OFFICE_XML_SAFE_CONTENT</w:t></w:r></w:p></w:body>
</w:document>"""
        writeDocx(source,documentXml)
        val original=source.readBytes()
        val request=request("office_to_pdf",inspect(source))
        val outcomes=OfficeToPdfOperationHandler().execute(request,execution())
        assertEquals(ItemStatus.CREATED,outcomes.single().status)
        val record=outputs.find(request.id,"document")!!
        published(record.uri) { file ->
            PDDocument.load(file).use { output ->
                assertEquals(1,output.numberOfPages)
                assertTrue(PDFTextStripper().getText(output).contains("ANDROID_OFFICE_XML_SAFE_CONTENT"))
            }
        }
        assertArrayEquals(original,source.readBytes())
    }

    @Test fun officeToPdfConvertsRealXlsxAndPptxPackagesToVerifiedReadablePdfs() = withFixture {
        val xlsx = File(folder, "report.xlsx")
        writeOfficePackage(xlsx, linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
</Types>""",
            "xl/workbook.xml" to """<?xml version="1.0" encoding="UTF-8"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="Summary" sheetId="1" r:id="rId1"/></sheets>
</workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
</Relationships>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0" encoding="UTF-8"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>XLSX_OFFICE_TO_PDF_TEXT</t></is></c></row></sheetData>
</worksheet>"""
        ))
        val pptx = File(folder, "slides.pptx")
        writeOfficePackage(pptx, linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
</Types>""",
            "ppt/presentation.xml" to """<?xml version="1.0" encoding="UTF-8"?>
<p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <p:sldSz cx="12192000" cy="6858000"/>
  <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
</p:presentation>""",
            "ppt/_rels/presentation.xml.rels" to """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
</Relationships>""",
            "ppt/slides/slide1.xml" to """<?xml version="1.0" encoding="UTF-8"?>
<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
  <p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>PPTX_OFFICE_TO_PDF_TEXT</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld>
</p:sld>"""
        ))

        for ((source, expectedText) in listOf(
            xlsx to "XLSX_OFFICE_TO_PDF_TEXT",
            pptx to "PPTX_OFFICE_TO_PDF_TEXT"
        )) {
            val original = source.readBytes()
            val request = request("office_to_pdf", inspect(source))
            val outcomes = OfficeToPdfOperationHandler().execute(request, execution())
            assertEquals(source.name, ItemStatus.CREATED, outcomes.single().status)
            val record = outputs.find(request.id, "document")!!
            assertEquals(source.name, "application/pdf", record.mimeType)
            published(record.uri) { file ->
                PDDocument.load(file).use { output ->
                    assertTrue("$source must produce at least one page", output.numberOfPages >= 1)
                    assertTrue(
                        "$source text must survive conversion",
                        PDFTextStripper().getText(output).contains(expectedText)
                    )
                }
            }
            assertArrayEquals("$source must remain unchanged", original, source.readBytes())
        }
    }

    private fun writeOfficePackage(file: File, entries: Map<String, String>) {
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    @Test fun officeToPdfRejectsDoctypeAndExternalEntitiesOnAndroidSax() = withFixture {
        val secret=File(folder,"external-secret.txt").apply { writeText("OFFICE_ANDROID_XXE_SECRET") }
        val source=File(folder,"xxe.docx")
        val documentXml="""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE w:document [<!ENTITY xxe SYSTEM "${secret.toURI()}">]>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body>
</w:document>"""
        writeDocx(source,documentXml)
        val original=source.readBytes()
        val request=request("office_to_pdf",inspect(source))
        val failure=runCatching { OfficeToPdfOperationHandler().execute(request,execution()) }.exceptionOrNull()
        assertNotNull(failure)
        assertEquals("OFFICE_INVALID",failure!!.message)
        assertNull(outputs.find(request.id,"document"))
        assertArrayEquals(original,source.readBytes())
        assertEquals("OFFICE_ANDROID_XXE_SECRET",secret.readText())
    }

    private fun writeDocx(file:File,documentXml:String) {
        val contentTypes="""<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""
        ZipOutputStream(file.outputStream()).use { zip ->
            listOf("[Content_Types].xml" to contentTypes,"word/document.xml" to documentXml).forEach { (name,content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    @Test fun digitalPdfFontEvidenceBecomesARealWordHeading() = withFixture {
        val source=File(folder,"heading.pdf")
        PDDocument().use { document ->
            val page=PDPage(PDRectangle.LETTER)
            document.addPage(page)
            PDPageContentStream(document,page).use { content ->
                content.beginText()
                content.setFont(PDType1Font.HELVETICA_BOLD,24f)
                content.newLineAtOffset(40f,730f)
                content.showText("Document heading")
                content.endText()
                content.beginText()
                content.setFont(PDType1Font.HELVETICA,12f)
                content.newLineAtOffset(40f,680f)
                content.showText("This body paragraph establishes the normal text size for heading recovery.")
                content.newLineAtOffset(0f,-18f)
                content.showText("Its words remain editable and must not be promoted into heading styles.")
                content.endText()
            }
            document.save(source)
        }
        val request=request("pdf_to_docx",inspect(source))
        PdfOfficeOperationHandler(MlKitOcrEngine(app)).execute(request,execution())
        val record=outputs.find(request.id,"document")!!
        published(record.uri) { file ->
            val xml=part(file,"word/document.xml")
            val namespace="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
            val headings=xml.getElementsByTagNameNS(namespace,"pStyle")
            assertEquals(1,headings.length)
            assertEquals("Heading1",(headings.item(0) as org.w3c.dom.Element).getAttributeNS(namespace,"val"))
            assertTrue(xml.documentElement.textContent.contains("Document heading"))
            assertTrue(xml.documentElement.textContent.contains("Its words remain editable"))
        }
    }

    @Test fun digitalPdfExportsDocxTextParagraphsAndSelectedPagesWithoutChangingInput() = withFixture {
        val source = document("document.pdf")
        val original = source.readBytes()
        val ref = inspect(source)
        val handler = PdfOfficeOperationHandler(MlKitOcrEngine(app))
        for ((selection, expectedPages) in listOf("all" to 2, "2" to 1)) {
            val request = request("pdf_to_docx", ref, """{"pages":"$selection"}""")
            val progress = mutableListOf<Long>()
            val result = handler.execute(request, execution(report = { progress += it.completedUnits }))
            assertEquals(ItemStatus.CREATED, result.single().status)
            val record = outputs.find(request.id, "document")!!
            assertEquals(OfficePackageWriter.DOCX_MIME, record.mimeType)
            assertEquals(expectedPages, record.metadata.pageCount)
            assertEquals(original.size.toLong(), record.metadata.originalSizeBytes)
            assertEquals((1L..expectedPages.toLong()).toList(), progress)
            published(record.uri) { file ->
                OfficePackageValidator.validateDocx(file, expectedPages)
                val text = part(file, "word/document.xml").documentElement.textContent
                assertTrue(text.contains("Second source page"))
                assertEquals(selection == "all", text.contains("First source page"))
            }
        }
        assertArrayEquals(original, source.readBytes())
    }

    @Test fun powerpointExportContainsRenderedPageImagesAndAnEditableTextLayer() = withFixture {
        val source = document("slides.pdf")
        val original = source.readBytes()
        val ref = inspect(source)
        val editableReq = request("pdf_to_pptx", ref)
        PdfOfficeOperationHandler(MlKitOcrEngine(app)).execute(editableReq, execution())
        val editableRecord = outputs.find(editableReq.id, "document")!!
        assertEquals(OfficePackageWriter.PPTX_MIME, editableRecord.mimeType)
        published(editableRecord.uri) { file ->
            OfficePackageValidator.validatePptx(file, 2)
            repeat(2) { index ->
                val text = part(file, "ppt/slides/slide${index + 1}.xml").documentElement.textContent
                assertTrue(text.contains(if (index == 0) "First source page" else "Second source page"))
            }
        }
        val exactReq = request("pdf_to_pptx", ref, """{"mode":"EXACT_LOOK"}""")
        PdfOfficeOperationHandler(MlKitOcrEngine(app)).execute(exactReq, execution())
        val exactRecord = outputs.find(exactReq.id, "document")!!
        published(exactRecord.uri) { file ->
            OfficePackageValidator.validatePptx(file, 2)
            ZipFile(file).use { zip ->
                repeat(2) { index ->
                    val entry = zip.getEntry("ppt/media/page${index + 1}.jpg") ?: zip.getEntry("ppt/media/slide${index + 1}_bg.jpg")
                    assertNotNull("Expected rendered slide image for slide ${index + 1}", entry)
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 })!!
                    try {
                        assertTrue(bitmap.width > 100 && bitmap.height > 100)
                        var ink = false
                        for (y in 0 until bitmap.height step 2) for (x in 0 until bitmap.width step 2) {
                            if ((bitmap.getPixel(x, y) and 0x00ffffff) < 0x00808080) ink = true
                        }
                        assertTrue("Rendered slide must contain the source text pixels", ink)
                    } finally { bitmap.recycle() }
                }
            }
        }
        assertArrayEquals(original, source.readBytes())
    }

    @Test fun encryptedAndCorruptPdfsCannotPublishOfficeFiles() = withFixture {
        val encrypted = document("encrypted.pdf", password = "user-password")
        val corrupt = File(folder, "corrupt.pdf").apply { writeText("%PDF-1.7\nnot a document") }
        for (source in listOf(encrypted, corrupt)) {
            val original = source.readBytes()
            val request = request("pdf_to_docx", inspect(source))
            val error = runCatching { PdfOfficeOperationHandler(MlKitOcrEngine(app)).execute(request, execution()) }.exceptionOrNull()
            assertNotNull(error)
            assertEquals(if (source == encrypted) "PDF_ENCRYPTED" else "PDF_INVALID", error!!.message)
            assertNull(outputs.find(request.id, "document"))
            assertArrayEquals(original, source.readBytes())
        }
    }

    @Test fun cancellingWhileReportingProgressStopsTheWriterAndDoesNotPublish() = withFixture {
        val source = document("cancel.pdf")
        val original = source.readBytes()
        val request = request("pdf_to_docx", inspect(source), """{"displayName":"Cancel.docx"}""")
        val ticket = outputs.reserve(request.id, "document", "Cancel.docx", OfficePackageWriter.DOCX_MIME)
        val entered = CompletableDeferred<Unit>()
        val worker = CoroutineScope(currentCoroutineContext()).launch(Dispatchers.IO) {
            val parent = currentCoroutineContext()
            PdfOfficeOperationHandler(MlKitOcrEngine(app)).execute(request, execution(report = {
                entered.complete(Unit)
                awaitCancellation()
            }, check = { parent.ensureActive() }))
        }
        withTimeout(10_000) { entered.await() }
        withTimeout(5_000) { worker.cancelAndJoin() }
        assertNull(outputs.find(request.id, "document"))
        assertFalse(ticket.stageFile.exists())
        assertArrayEquals(original, source.readBytes())
    }

    @Test fun digitalPdfOcrPreservesTextWithoutRequiringDownloadedModels() = withFixture {
        val source = document("text.pdf")
        val original = source.readBytes()
        val request = request("pdf_ocr", inspect(source))
        val results = OcrWebHandler(MlKitOcrEngine(app)).execute(request, execution())
        assertEquals(setOf("text"), results.map { it.itemKey }.toSet())
        val text = outputs.find(request.id, "text")!!
        val value = app.contentResolver.openInputStream(Uri.parse(text.uri))!!.bufferedReader().use { it.readText() }
        assertTrue(value.contains("First source page"))
        assertTrue(value.contains("Second source page"))
        assertTrue(value.contains('\u000c'))
        assertArrayEquals(original, source.readBytes())
    }

    private fun withFixture(block: suspend Fixture.() -> Unit) = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        PDFBoxResourceLoader.init(app)
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val folder = File(app.filesDir, "processing/results/fixture/office-${UUID.randomUUID()}").apply { mkdirs() }
        try { Fixture(app, db, folder).block() } finally { db.close(); folder.deleteRecursively() }
    }

    private class Fixture(val app: Context, db: AppDatabase, val folder: File) {
        val budget = WorkBudget()
        val sources = SourceStore(app, db, budget)
        val outputs = OutputStore(app, db, PublicOutputStore(app, UserPreferencesRepository(app)))
        fun execution(report: suspend (com.jumlo.app.model.JobProgress) -> Unit = {}, check: () -> Unit = {}) =
            ExecutionContext(sources, outputs, budget, report, check)
        suspend fun inspect(file: File): String = sources.inspect(FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file).toString(), Intent.FLAG_GRANT_READ_URI_PERMISSION).id
        fun request(tool: String, source: String, settings: String = "{}") = JobRequest(UUID.randomUUID().toString(), tool, listOf(source), 1, settings, System.currentTimeMillis())
        fun document(name: String, password: String? = null): File = File(folder, name).also { file ->
            PDDocument().use { doc ->
                for (text in listOf("First source page", "Second source page")) {
                    val page = PDPage(PDRectangle.LETTER)
                    doc.addPage(page)
                    PDPageContentStream(doc, page).use { content ->
                        content.beginText(); content.setFont(PDType1Font.HELVETICA, 24f)
                        content.newLineAtOffset(48f, 700f); content.showText(text); content.endText()
                    }
                }
                password?.let { doc.protect(StandardProtectionPolicy("owner-password", it, AccessPermission()).apply { encryptionKeyLength = 128 }) }
                doc.save(file)
            }
        }
        fun published(uri: String, block: (File) -> Unit) {
            val copy = File.createTempFile("office-result-", ".zip", app.cacheDir)
            try {
                app.contentResolver.openInputStream(Uri.parse(uri))!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
                block(copy)
            } finally { copy.delete() }
        }
    }

    private fun part(file: File, path: String) = ZipFile(file).use { zip ->
        zip.getInputStream(zip.getEntry(path)).use { input -> DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; isExpandEntityReferences = false; runCatching { setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }; runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } }.newDocumentBuilder().parse(input) }
    }
}
