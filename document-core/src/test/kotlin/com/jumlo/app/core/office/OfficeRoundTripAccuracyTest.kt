package com.jumlo.app.core.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * End-to-end structural accuracy and honesty tests for DOCX, XLSX, and PPTX parsing:
 * verifies headings, Arabic RTL text, tables with column spans, Excel dates & sparse columns,
 * multi-slide PPTX separation, chart-omission reporting, and clean failure on invalid/legacy inputs.
 */
class OfficeRoundTripAccuracyTest {

    private fun createZip(dir: File, name: String, entries: Map<String, String>): File {
        val out = File(dir, name)
        ZipOutputStream(FileOutputStream(out)).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out
    }

    @Test
    fun docxPreservesHeadingsArabicRtlTablesAndFlagsEmbeddedCharts() {
        val dir = File(System.getProperty("java.io.tmpdir"), "jumlo-office-docx-${System.nanoTime()}").apply { mkdirs() }
        try {
            val docx = createZip(dir, "report.docx", mapOf(
                "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                    </Types>""",
                "word/document.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body>
                        <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Quarterly Summary</w:t></w:r></w:p>
                        <w:p><w:r><w:t>ملخص التقرير المالي ٢٠٢٦</w:t></w:r></w:p>
                        <w:tbl>
                          <w:tr><w:trPr><w:tblHeader/></w:trPr>
                            <w:tc><w:tcPr><w:gridSpan w:val="2"/></w:tcPr><w:p><w:r><w:b/><w:t>Totals</w:t></w:r></w:p></w:tc>
                          </w:tr>
                          <w:tr>
                            <w:tc><w:p><w:r><w:t>Q1</w:t></w:r></w:p></w:tc>
                            <w:tc><w:p><w:r><w:t>12500</w:t></w:r></w:p></w:tc>
                          </w:tr>
                        </w:tbl>
                      </w:body>
                    </w:document>""",
                "word/charts/chart1.xml" to "<c:chartSpace xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\"/>"
            ))

            assertEquals(OfficeKind.DOCX, OfficeDocumentReader.detect(docx, docx.name))
            val doc = OfficeDocumentReader.read(docx, OfficeKind.DOCX, 16L * 1024 * 1024)

            val paragraphs = doc.blocks.filterIsInstance<OfficeBlock.ParagraphBlock>()
            assertEquals(2, paragraphs.size)
            assertEquals(2, paragraphs[0].paragraph.level)
            assertEquals("Quarterly Summary", paragraphs[0].paragraph.text)
            assertEquals("ملخص التقرير المالي ٢٠٢٦", paragraphs[1].paragraph.text)

            val table = doc.blocks.filterIsInstance<OfficeBlock.TableBlock>().single()
            assertTrue(table.headerRow)
            assertEquals(2, table.rows.size)
            assertEquals(2, table.rows[0][0].colSpan)
            assertEquals("12500", table.rows[1][1].text)
            assertTrue("Embedded chart must be reported honestly", "CHART" in doc.unsupported)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun xlsxPreservesSparseColumnsDatesSharedStringsAndFlagsCharts() {
        val dir = File(System.getProperty("java.io.tmpdir"), "jumlo-office-xlsx-${System.nanoTime()}").apply { mkdirs() }
        try {
            val xlsx = createZip(dir, "sheet.xlsx", mapOf(
                "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                    </Types>""",
                "xl/workbook.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets><sheet name="Sales" sheetId="1" r:id="rId1"/></sheets>
                    </workbook>""",
                "xl/_rels/workbook.xml.rels" to """<?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                    </Relationships>""",
                "xl/sharedStrings.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>Item</t></si></sst>""",
                "xl/styles.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <cellXfs count="2"><xf numFmtId="0"/><xf numFmtId="14"/></cellXfs>
                    </styleSheet>""",
                "xl/worksheets/sheet1.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1">
                          <c r="A1" t="s"><v>0</v></c>
                          <c r="C1" s="1"><v>46022</v></c>
                        </row>
                      </sheetData>
                    </worksheet>""",
                "xl/charts/chart1.xml" to "<c:chartSpace xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\"/>"
            ))

            assertEquals(OfficeKind.XLSX, OfficeDocumentReader.detect(xlsx, xlsx.name))
            val doc = OfficeDocumentReader.read(xlsx, OfficeKind.XLSX, 16L * 1024 * 1024)
            val table = doc.blocks.filterIsInstance<OfficeBlock.TableBlock>().single()
            assertEquals("Item", table.rows[0][0].text)
            assertEquals("Sparse column B must stay empty without shifting C", "", table.rows[0][1].text)
            assertEquals("2025-12-31", table.rows[0][2].text)
            assertTrue("CHART" in doc.unsupported)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pptxSeparatesSlidesAndRejectsCorruptOrLegacyBinaryFiles() {
        val dir = File(System.getProperty("java.io.tmpdir"), "jumlo-office-pptx-${System.nanoTime()}").apply { mkdirs() }
        try {
            val pptx = createZip(dir, "deck.pptx", mapOf(
                "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
                    </Types>""",
                "ppt/presentation.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <p:sldIdLst>
                        <p:sldId id="256" r:id="rId1"/>
                        <p:sldId id="257" r:id="rId2"/>
                      </p:sldIdLst>
                    </p:presentation>""",
                "ppt/_rels/presentation.xml.rels" to """<?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
                      <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide2.xml"/>
                    </Relationships>""",
                "ppt/slides/slide1.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                      <p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:rPr sz="3200"/><a:t>Slide One Title</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld>
                    </p:sld>""",
                "ppt/slides/slide2.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                    <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                      <p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>Slide Two Body</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld>
                    </p:sld>"""
            ))

            val doc = OfficeDocumentReader.read(pptx, OfficeKind.PPTX, 16L * 1024 * 1024)
            assertEquals(1, doc.blocks.count { it is OfficeBlock.PageBreak })
            val texts = doc.blocks.filterIsInstance<OfficeBlock.ParagraphBlock>().map { it.paragraph.text }
            assertEquals(listOf("Slide One Title", "Slide Two Body"), texts)

            val legacyDoc = File(dir, "legacy.doc").apply { writeBytes(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())) }
            assertThrows(IllegalArgumentException::class.java) {
                OfficeDocumentReader.detect(legacyDoc, legacyDoc.name)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
