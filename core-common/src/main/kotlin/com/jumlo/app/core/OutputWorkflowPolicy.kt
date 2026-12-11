package com.jumlo.app.core

import java.util.Locale
import java.util.UUID

/** A selected result is an immutable, verified output, never an arbitrary filesystem path. */
data class OutputFileChoice(val id: String, val name: String, val mime: String, val bytes: Long)

/** The same constraints govern the Files toolbar, Quick Actions, and the asynchronous ViewModel handoff. */
object OutputWorkflowPolicy {
    // Align with JobStore admission. Large byte counts are constrained by real free space at processing time.
    private const val maxFiles = 1000
    private val zipMimes = setOf("application/zip", "application/x-zip-compressed")
    private val imageExts = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp")
    private val officeExts = setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "csv", "txt", "md")

    private val singlePdfTools = setOf(
        "pdf_signature", "pdf_compress", "pdf_ocr", "pdf_to_docx", "pdf_to_pptx",
        "pdf_07", "pdf_long_image", "pdf_protect", "pdf_nup", "pdf_stamp",
        "pdf_privacy_redact", "pdf_05", "pdf_06", "pdf_04", "pdf_crop", "pdf_01"
    )
    private val singleImageTools = setOf(
        "img_bg_remove", "img_04", "img_01", "img_02", "img_watermark", "pdf_ocr"
    )
    private val multiImageTools = setOf("pdf_02", "img_join")
    private val officeTools = setOf("office_to_pdf")
    private val archiveTools = setOf("file_08")
    private val universalTools = setOf("file_07", "file_batch_rename")

    private val supportedTools =
        singlePdfTools + setOf("pdf_03") + singleImageTools + multiImageTools + officeTools + archiveTools + universalTools

    private fun extOf(name: String): String =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun isPdf(mime: String, name: String = ""): Boolean =
        mime.equals("application/pdf", ignoreCase = true) || extOf(name) == "pdf"

    fun isImage(mime: String, name: String = ""): Boolean =
        mime.startsWith("image/", ignoreCase = true) || extOf(name) in imageExts

    fun isOfficeOrText(mime: String, name: String = ""): Boolean {
        val m = mime.lowercase(Locale.ROOT)
        return m.contains("word") || m.contains("spreadsheet") || m.contains("presentation") ||
            m.contains("officedocument") || m.contains("msword") || m.contains("ms-excel") ||
            m.contains("ms-powerpoint") || m == "text/plain" || m == "text/csv" ||
            extOf(name) in officeExts
    }

    fun isArchive(mime: String, name: String = ""): Boolean =
        mime.lowercase(Locale.ROOT) in zipMimes || extOf(name) == "zip"

    fun adaptiveToolIds(mimeType: String, displayName: String = ""): List<String> = when {
        isPdf(mimeType, displayName) -> listOf(
            "pdf_signature", "pdf_compress", "pdf_ocr", "pdf_to_docx", "pdf_to_pptx",
            "pdf_07", "pdf_long_image", "pdf_protect", "pdf_nup", "pdf_stamp",
            "pdf_privacy_redact", "pdf_05", "pdf_06", "pdf_04", "pdf_crop", "file_07", "file_batch_rename"
        )
        isImage(mimeType, displayName) -> listOf(
            "pdf_02", "img_bg_remove", "img_04", "img_01", "img_02",
            "img_watermark", "img_join", "pdf_ocr", "file_07", "file_batch_rename"
        )
        isOfficeOrText(mimeType, displayName) -> listOf(
            "office_to_pdf", "file_07", "file_batch_rename"
        )
        isArchive(mimeType, displayName) -> listOf(
            "file_08", "file_07", "file_batch_rename"
        )
        else -> listOf("file_07", "file_batch_rename")
    }

    fun reuseTool(mimeType: String, displayName: String = ""): String = when {
        isPdf(mimeType, displayName) -> "pdf_04"
        isImage(mimeType, displayName) -> "img_04"
        isOfficeOrText(mimeType, displayName) -> "office_to_pdf"
        isArchive(mimeType, displayName) -> "file_08"
        else -> "file_07"
    }

    fun validate(files: List<OutputFileChoice>, toolId: String): List<OutputFileChoice> {
        require(toolId in supportedTools) { "UNSUPPORTED_OUTPUT_WORKFLOW" }
        require(files.isNotEmpty()) { "NO_SOURCES" }
        require(files.size <= maxFiles) { "BUNDLE_TOO_MANY_ITEMS" }
        require(files.all { isId(it.id) && it.bytes >= 0L && it.name.isNotBlank() }) { "BUNDLE_INVALID_SELECTION" }
        require(files.distinctBy { it.id }.size == files.size) { "BUNDLE_DUPLICATE_ITEM" }
        val one = files.size == 1
        val allPdf = files.all { isPdf(it.mime, it.name) }
        val allImages = files.all { isImage(it.mime, it.name) }
        val allOffice = files.all { isOfficeOrText(it.mime, it.name) }
        val allArchives = files.all { isArchive(it.mime, it.name) }
        val compatible = when {
            toolId in universalTools -> true
            toolId == "pdf_03" -> files.size >= 2 && allPdf
            toolId == "pdf_ocr" -> one && (allPdf || allImages)
            toolId in singlePdfTools -> one && allPdf
            toolId in multiImageTools -> allImages
            toolId in singleImageTools -> one && allImages
            toolId in officeTools -> one && allOffice
            toolId in archiveTools -> one && allArchives
            else -> false
        }
        require(compatible) { "BUNDLE_INCOMPATIBLE_SELECTION" }
        return files // Intentionally preserve the ordering shown to the user.
    }

    fun isId(value: String): Boolean = runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)
}

/** A bounded local-only favorite list. Deleting original outputs never grants file access. */
object OutputFavorites {
    const val maxItems = 500

    fun sanitize(ids: List<String>): List<String> = ids
        .filter(OutputWorkflowPolicy::isId).distinct().takeLast(maxItems)

    fun toggle(current: List<String>, id: String): List<String> {
        require(OutputWorkflowPolicy.isId(id)) { "INVALID_OUTPUT_ID" }
        val old = sanitize(current)
        return if (id in old) old - id else (old + id).takeLast(maxItems)
    }
}
